# 05 — Device QA & Verification Runbook

## Reference Hardware Target

| Field | Verified Value |
| :--- | :--- |
| **Device** | Motorola Moto G 2025 (model `kansas`) |
| **ADB Serial** | `ZT4222BMWN` *(always target explicitly with `-s` to leave sibling devices like Blu B160V untouched)* |
| **OS / ABI** | Android 16 (SDK 36), `arm64-v8a` |
| **Package** | `com.sovereign.lexiforge` (`0.1.0-alpha`, `minSdk 26`, `targetSdk 35`) |

## End-to-End Build & Install Checklist

```bash
# 1. Verify Python ETL suite (98 tests)
python -m pytest etl -q

# 2. Run Android JVM tests (381 active, 1 gated cloud skipped; 382 @Test annotations total across 41 files) & compile arm64 APK
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug

# 3. Install on Moto G
adb -s ZT4222BMWN install -r app/build/outputs/apk/debug/app-debug.apk

# 4. Sideload full 777 MB lexicon.db (if not already present)
python ../etl/push_lexicon.py --serial ZT4222BMWN --db ../etl/lexicon.db
```

## Deterministic Word Verification via Deep-Link

Avoid flaky touch-input injection by launching any word directly via intent extra:
```bash
adb -s ZT4222BMWN shell am start -n com.sovereign.lexiforge/.MainActivity --es word vigilant
```

## Logcat & APK Health Checks

```bash
# Confirm native llama.cpp + ggml libraries are packaged in APK
unzip -l android/app/build/outputs/apk/debug/app-debug.apk | grep "\.so$"

# Confirm zero runtime/JNI/SQLite errors after launch
adb -s ZT4222BMWN logcat -d | grep -E "FATAL|AndroidRuntime|UnsatisfiedLinkError|SQLiteException"

# Capture fresh UI screenshot
adb -s ZT4222BMWN exec-out screencap -p > docs/screenshots/verify.png
```

## GGUF Cold/Warm System-Prefix Benchmark (Debug APK)

Select **On-Device GGUF** in Settings and install the LITE model first. The debug-only `ai_prompt` extra uses the same routing as voice input. In PowerShell, pass the whole remote shell command as one string to preserve spaces:

```powershell
$adb = 'C:\android\sdk\platform-tools\adb.exe'
& $adb -s ZT4222BMWN shell am force-stop com.sovereign.lexiforge
& $adb -s ZT4222BMWN shell "am start -W --activity-clear-top -n com.sovereign.lexiforge/.MainActivity --es ai_prompt 'Write a single vivid sentence about petrichor and rain.'"
& $adb -s ZT4222BMWN shell pidof com.sovereign.lexiforge
```

Wait for the reply and `generated … tok/s` in `LexiForgeLlama`. Then launch the second prompt **without force-stopping or switching engines**:

```powershell
& $adb -s ZT4222BMWN shell "am start -W --activity-clear-top -n com.sovereign.lexiforge/.MainActivity --es ai_prompt 'Write a single vivid sentence about moonlight and snow.'"
& $adb -s ZT4222BMWN shell pidof com.sovereign.lexiforge
& $adb -s ZT4222BMWN logcat -d -v threadtime -s LexiForgeLlama:I '*:S'
```

Verify both launches retain the same PID. `--activity-clear-top` recreates the standard Activity so the debug extra is consumed again, but retains the Application/native engine. Expect `cache_hit=0` then `cache_hit=1`, with `decoded_tokens` falling from prefix + suffix to suffix only. Compare `total_ms` (which includes cold prefix work), not only `suffix_ms`; model load is logged separately. Confirm both full transcripts/replies in the UI and check logcat for native/JNI crashes. This caches the static instructions, **not** conversation history.

Recorded results: [Moto G cold/warm prefix benchmark](benchmarks/moto_gguf_prefix.md).

## Frame & Trace Profiling — gfxinfo + Perfetto (PF-1, PF-m5)

PF-1 added `LexiForge.*` trace sections on the five hot paths (startup,
GGUF load/generate, lexicon open, dossier render, Mind Map gestures) and
`<profileable android:shell="true"/>` in the manifest, so Perfetto can
attach to a **release** APK. Debug builds are profileable by default.
The checked-in Perfetto config is `android/perfetto-lexiforge.pbtxt`.

### Quick frame check (gfxinfo)

```bash
# Reset frame stats, exercise the UI (open a dossier, pan/zoom the Mind Map),
# then dump the frame histogram.
adb -s ZT4222BMWN shell dumpsys gfxinfo com.sovereign.lexiforge reset
adb -s ZT4222BMWN shell dumpsys gfxinfo com.sovereign.lexiforge framestats
```

`framestats` reports per-frame draw times; look at the 90th/99th-percentile
buckets and the jank count (frames over the panel-rate budget — 8.3 ms on
the 120 Hz Moto G, not the 16.7 ms 60 Hz figure; see JankStats below).
This is the cheap first pass — it says *whether* frames are slow, not *why*.

### JankStats (GX-P1 — live frame telemetry)

GX-P1 wires `androidx.metrics:metrics-performance:1.0.0` into
`MainActivity` (`JankStatsTracker`, `JankTelemetry` in `util/`):

- `JankStats.createAndTrack(window, jankHeuristicMultiplier = 1.0f)` with
  a `FrameDataApi31` cast for overrun/GPU nanos; a
  `Window.OnFrameMetricsAvailableListener` on a dedicated
  `LexiForge-JankStats` `HandlerThread` records the §4.3 bucket split
  (input / layout / draw / sync / command-issue / GPU).
- The jank budget is read from the device refresh rate at runtime
  (`1_000 / refreshRate` ms) — **8.3 ms on the 120 Hz Moto G**. The book's
  16.6 ms snippet threshold is a two-frame miss on this panel; never grade
  against it. The BLU B160V's panel rate is unstated — record it on first
  measurement rather than assuming 60 Hz.
- Frames are tagged with the active tab (`Screen` = DOSSIER / ETYMOLOGY /
  MINDMAP) and with `Gesture=active` while a Mind Map / Root Map transform
  gesture is in progress; the `Screen` tag is removed before each switch,
  so no tag leaks into the next tab's bucket.

Read it from logcat — one summary line per session, on pause:

```bash
adb -s ZT4222BMWN logcat -d -v threadtime -s LexiForgeJank:I '*:S'
# LexiForgeJank: session frames=512 p95TotalMs=9.1 p99TotalMs=14.2 jank>8.33ms=41
#   budgetMs=8.33 refreshRateHz=120.0 bucketsMs input=.. layout=.. draw=.. sync=..
#   commandIssue=.. gpu=.. (debug build: plumbing only — grade p95 on the P2 release build)
```

**Debug vs release (GX-M3):** the wiring tracks on a debug build for
plumbing, but a p95 read on a Debug build is not a measurement of the
shipped app. Grade p95 only on the P2 minified-release build, and label
every reported number with its build variant and panel rate. The G1-1
measurement is: drag/pinch/pan a 20+ node Mind Map, read
`frameDurationOverrunNanos` p95 and the bucket split before/after Q1.

### Perfetto trace (why frames are slow)

```bash
# 1. Push the checked-in config to the device.
adb -s ZT4222BMWN push android/perfetto-lexiforge.pbtxt /data/local/tmp/perfetto-lexiforge.pbtxt

# 2. Capture 15 s while exercising the path under test
#    (cold start, GGUF turn, dossier open, Mind Map pan/zoom).
adb -s ZT4222BMWN shell perfetto -c /data/local/tmp/perfetto-lexiforge.pbtxt -o /data/misc/perfetto-traces/lexiforge-trace.perfetto-trace

# 3. Pull it back and open at https://ui.perfetto.dev
adb -s ZT4222BMWN pull /data/misc/perfetto-traces/lexiforge-trace.perfetto-trace /tmp/lexiforge-trace.perfetto-trace
```

In the Perfetto UI, search for the `LexiForge.*` slices on the app's main
and IO threads:

| Slice | Hot path | What it measures |
| :--- | :--- | :--- |
| `LexiForge.startup.onCreate` | Startup | Whole `Application.onCreate` (budget: <100 ms, debug-logged as `LexiForgeStartup` on overrun) |
| `LexiForge.gguf.prepare` | GGUF load | Prompt budgeting + native token count (touches the model) |
| `LexiForge.gguf.generate` | GGUF load | Native generate call — model load on the first turn, decode after |
| `LexiForge.lexicon.open` | Lexicon open | First-run asset copy + validation, or a plain open |
| `LexiForge.dossier.lookup` / `.rhymes` / `.ontology` / `.reverseSearch` | Dossier render | Which leg of a dossier load is slow |
| `LexiForge.mindmap.gesture` / `.nodeDrag` | Mind Map gesture path | Per-event cost of pan/zoom and node drags (G1-1's per-frame `drawWithCache` invalidation is measured here; fixed in Q1 / GX-P4) |

Slices are no-ops when tracing is not active, so they cost nothing on an
untraced run. A release APK only shows up in Perfetto because of the
`<profileable>` flag — if the app process is missing from the trace, check
the built release APK actually carries it:

```bash
# From the android/ directory, against the release APK:
aapt2 dump xmltree app/build/outputs/apk/release/app-release.apk AndroidManifest.xml | grep -i profileable
```

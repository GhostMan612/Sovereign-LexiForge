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
## TTFD measurement (PF-6)

TTFD (time to fully drawn) = process start -> splash overlay gone.
`ReportDrawnWhen` in `MainActivity` reports it to the framework, and the
app logs the same number; no extra tooling is needed beyond logcat.

```sh
adb -s ZT4222BMWN shell am start -W --activity-clear-top -n com.sovereign.lexiforge/.MainActivity
adb -s ZT4222BMWN logcat -s LexiForgeStartup
# LexiForgeStartup: TTFD: 812ms (splash hidden)
# LexiForgeStartup: Splash fade: 421ms (420ms tween)
```

- `am start -W` TotalTime is the framework-side number; the `TTFD:` log
  line is the app-side number. They should agree within a frame or two;
  a large gap means the framework waited on something the app did not
  (e.g. the system splash keep-condition).
- The `Splash fade:` line separates the 420 ms tween from the readiness
  gate: TTFD minus fade is (roughly) gate + first-frame cost.
- There is no TTFD budget in the repo yet (X-M7's <500 ms gate is still
  open): record the number in the S9 results ledger
  (`docs/qa/runs/`) on the first device run so a future budget has a
  measured floor to ratchet from, the same way PF-7's coverage ratchet
  works.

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

## AU-P2 — Audio latency + RSS + tick-jitter measurement pack (au-m11, au-m12; gates AU-P9)

Fold into S9: these legs live here until the S9 smoke script
(`tools/smoke.sh`, which does not exist yet) lands — do not build a second
script. Devices: Moto G (`adb -s ZT4222BMWN`) + BLU B160V (serial: record
Glenn's actual serial at run time — never a handbook placeholder). Package
is `com.sovereign.lexiforge` throughout. Record one row per leg per device
in [benchmarks/au-p2-audio-measurement.md](benchmarks/au-p2-audio-measurement.md);
AU-M4 gets a measured jitter bound from leg 3 (or the measurement that
justifies building AU-P9 Phase 1).

### Leg 1 — STT round-trip (5 turns per device)

Speak a fixed phrase into the orb; record the wall-clock time from the mic
opening to the final text landing in the UI. Capture `logcat -v threadtime`
during the turns and read the start/end off the logcat clock against the
operator-observed UI changes — there is no instrumented STT timestamp log
in the app today, so this leg is operator-observed (~100 ms precision), not
instrumented. If Glenn wants tighter numbers, the follow-up is a debug
timestamp log on `startListening()` / `onResults`, not a re-run of this leg.

### Leg 2 — TTS first-audio latency

From the `speakNormal()` call (voice turn reply) to the `onStart` callback
— same operator-observed method as leg 1 (logcat threadtime + the moment
audio is first heard), same precision caveat. Record per turn, 5 turns per
device.

### Leg 3 — Metronome tick jitter (60 s run at 92 BPM)

Debug build only. The ticker logs one line per tick via `onDebugLog`
(`LexiForgeFlow`, gated on `BuildConfig.DEBUG`):

```bash
adb -s ZT4222BMWN shell am force-stop com.sovereign.lexiforge
adb -s ZT4222BMWN shell am start -n com.sovereign.lexiforge/.MainActivity
# Start the metronome at 92 BPM (Spit Flow or the metronome control), run 60 s.
adb -s ZT4222BMWN logcat -d -v threadtime -s LexiForgeFlow:I '*:S' | grep "metronome tick"
# metronome tick pulse=12 beat=0 t=7812 periodMs=652
```

Compute inter-tick error vs `period` (652 ms at 92 BPM): p50 / p95 / max.
Do not quote the handbook's "15–50 ms scheduler jitter" (Pack 8 §8.1) as
an app figure — it is unsourced (handbook §11.10 says so itself). The
measured bound from this leg is the only jitter figure the repo may cite.
Correlate with indicator-flash timestamps for AU-P6 if the indicator
offset is in question.

### Leg 4 — RSS before/after a 5-turn voice session (X-M5 measurement half)

```bash
adb -s ZT4222BMWN shell dumpsys meminfo com.sovereign.lexiforge | grep -E "TOTAL|Native Heap"
# …run 5 voice turns…
adb -s ZT4222BMWN shell dumpsys meminfo com.sovereign.lexiforge | grep -E "TOTAL|Native Heap"
```

Record both snapshots per device. The GGUF model itself dominates RSS;
this leg measures the session delta, not the model footprint.

### GGUF memory rule — 4 GB LMK (X-M5)

The Moto G 2025 has 4 GB of RAM; a loaded GGUF model holds 491 MB–2.1 GB
resident (LITE–PRO; R2 spec,
`docs/decisions/r2-gguf-release-on-background-spec-2026-12-06.md`). A
backgrounded LexiForge holding the model is a prime LMK-kill candidate,
and the kill loses the session unless P4's restore holds on device (P4
code landed; the device leg is still open — see "Process-Death Leg"
above).

- **Measurement (no figure yet):** Leg 4 above records the session RSS
  delta; the R5 leg (`dumpsys meminfo` before/after backgrounding, LITE
  loaded + one onboard turn completed) measures the backgrounded
  footprint. Neither has a recorded run —
  `docs/benchmarks/au-p2-audio-measurement.md` Leg 4 is empty and
  `docs/qa/runs/` holds no run file. Do not quote a figure until one
  exists.
- **Release path (half built, half decided):** `LexiForgeApp.onTrimMemory`
  already drops the cached lexicon handle at `TRIM_MEMORY_UI_HIDDEN`+
  and frees the native GGUF engine at severe pressure only
  (`TRIM_MEMORY_BACKGROUND`+ / `TRIM_MEMORY_RUNNING_CRITICAL`). Releasing
  the engine in `MainActivity.onStop()` is decision **R2** (Option A
  recommended) — still Glenn's call; until it lands, `onTrimMemory`
  plus the LMK is the backstop.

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

## Process-Death Leg — `am kill` + Rotation (R4, closes X-M9; folds into S9)

Runnable by Glenn in under 2 minutes. No code change was needed to write this
leg down. Record the **actual** behaviour in
[`benchmarks/process_death.md`](benchmarks/process_death.md) — do not assert
the fixed behaviour until P4 lands. P4 is not done until this leg passes on
device; re-run after P4 to prove the fix.

### `am kill` leg

```bash
# 1. Open a word via deep link (any word; melancholy is the worked example)
adb -s ZT4222BMWN shell am start -n com.sovereign.lexiforge/.MainActivity --es word melancholy

# 2. Open the orb, then background the app with Home
adb -s ZT4222BMWN shell input keyevent KEYCODE_HOME

# 3. Kill the process (do NOT force-stop: am kill preserves the saved state path)
adb -s ZT4222BMWN shell am kill com.sovereign.lexiforge

# 4. Reopen from Recents (do NOT relaunch from the launcher icon — Recents
#    restores the task; a cold launcher start is a different leg)
adb -s ZT4222BMWN shell input keyevent KEYCODE_APP_SWITCH
# ... tap the LexiForge card ...
```

Expected (pre-P4): the app returns to the Word of the Day, **not** the word
that was open — the saved word is not restored, and "this word" pronoun
resolution recovers only to the Word of the Day (pronoun drift, silent, no
UI signal). Expected (post-P4): same word, same tab, orb state as left.

Record per item in `benchmarks/process_death.md`: same word? same tab? orb
open? pronoun ("this word") resolves to the user's word or to WOTD?

### Rotation leg (QA-M16, same section)

```bash
# 1. Open a word, open the orb, open Settings — then rotate the device
adb -s ZT4222BMWN shell settings put system accelerometer_rotation 0
adb -s ZT4222BMWN shell settings put system user_rotation 1
# ... check tab / orb / settings / splash state, then rotate back ...
adb -s ZT4222BMWN shell settings put system user_rotation 0
adb -s ZT4222BMWN shell settings put system accelerometer_rotation 1
```

Expected (pre-P4): rotation resets to the Dossier tab and re-shows the
splash (`MainActivity` chrome is plain `remember`, not `rememberSaveable`).
Expected (post-P4): same tab, orb open, same word, no splash re-show.

### Notes

- P4 binding constraints this leg proves (audit #6 §R4): (1)
  **restore-before-WOTD** — the saved word must be restored before
  `DossierViewModel.init`'s unconditional `loadWordOfTheDay()` fires, or the
  init load clobbers it; (2) **payload rule** — SavedStateHandle entries are
  a word `String`, a tab enum, a node id `Long` — never a dossier, rhyme
  list, or ontology; (3) **stretch keys** — persona drafts (X-m9) and Root
  Map selected-node/bloomed ids (X-m10) belong in P4 if cheap; viewports
  (scale/pan) stay `remember` unless Glenn asks.
- The S9 smoke script (`tools/smoke.sh`) does not exist yet; when it lands,
  this leg moves into it (R4's scope is the runbook + record, not a second
  script).

## BG-P5 — Background / thermal ADB drills (Pack 9, subjects only)

Device: Moto G, `adb -s ZT4222BMWN`. No drill in this section is a gate
until its subject exists — BG-P1/BG-P2 are the subjects, and a drill whose
subject has not landed is recorded as "no subject", not as a pass.

### Doze negative check (runnable now — no BG-P1/BG-P2 subject needed)

Background the app mid-download (lexicon or GGUF) and force idle:

```bash
adb -s ZT4222BMWN shell dumpsys deviceidle force-idle
# …wait for the download to settle, then:
adb -s ZT4222BMWN shell dumpsys deviceidle unforce
```

Assert: clean stop, no crash, no corrupt partial (the next launch resumes
or restarts the download from its `.part` / `.download` anchor; the
installed lexicon still passes `PRAGMA quick_check`). Record the outcome
in `docs/benchmarks/` with the tier and the download state at force-idle.

### Thermal drill (GATED on BG-P1 — do not run before it lands)

Once BG-P1's ThermalGuard instrumentation exists, mid-generation:

```bash
adb -s ZT4222BMWN shell cmd thermalservice override-status 3
# …read logcat -s LexiForgeThermal:I for the SEVERE band line…
adb -s ZT4222BMWN shell cmd thermalservice reset
```

Assert: the SEVERE step fires in the log (band change NONE/LIGHT →
SEVERE at the override) and resets cleanly. The shedding ladder itself
is BG-P1's follow-up behind the LA-P8 threshold run — this drill only
proves the instrumentation sees the override.

### JobScheduler check (GATED on BG-P2 — do not run before it lands)

Once BG-P2 wraps a download in WorkManager or UDT:

```bash
adb -s ZT4222BMWN shell dumpsys jobscheduler | grep -A 10 com.sovereign.lexiforge
```

Assert: the job is listed with the expected constraints (metered network
per LA-D7) and survives a process kill (`am kill`) with its checkpoint
intact.

### Batterystats profile (alongside LA-P8)

```bash
adb -s ZT4222BMWN shell dumpsys batterystats --reset
# …run the LA-P8 bench (llama-bench -t 2 vs -t 4 + peak RSS)…
adb -s ZT4222BMWN shell dumpsys batterystats com.sovereign.lexiforge
```

Record alongside the LA-P8 numbers in `docs/benchmarks/`, not as a
standalone gate.

### Merged-manifest FGS audit (one-line check)

```bash
aapt2 dump xmltree app/build/outputs/apk/debug/app-debug.apk AndroidManifest.xml | grep -i "foregroundServiceType\|FOREGROUND_SERVICE"
```

Expected today: no FGS in the manifest (foreground-only scope, AU-P1/P15)
— trivially clean. If a service ever appears, it must name its
`foregroundServiceType` here and in the AU-P1 decision record.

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
# 1. Verify Python ETL suite (33 tests)
python -m pytest etl -q

# 2. Run Android JVM tests (154 active, 1 gated cloud skipped; 155 @Test annotations total) & compile arm64 APK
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

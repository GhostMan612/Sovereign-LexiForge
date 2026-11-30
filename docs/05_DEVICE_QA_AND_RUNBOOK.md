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
# 1. Verify Python ETL suite (14 tests)
python -m pytest etl -q

# 2. Run Android JVM tests (14 active, 1 gated cloud skipped) & compile arm64 APK
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug

# 3. Install on Moto G
adb -s ZT4222BMWN install -r app/build/outputs/apk/debug/app-debug.apk

# 4. Sideload full 763 MB lexicon.db (if not already present)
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

# Contributing & Developer Setup

## Local Toolchain Requirements

- **Android Tooling** (installed under `C:\android` on primary dev host):
  - JDK 17+ (or Android Studio Ladybug+ bundled JBR)
  - Android SDK (`compileSdk 35`, `build-tools`, `platform-tools` / `adb`)
  - Android NDK 27 + CMake 3.22 (required for `android/app/src/main/cpp/` `llama.cpp` JNI build)
- **Python 3.11+**: For `etl/` scripts and `pytest`.

Create `android/local.properties` (gitignored):
```properties
sdk.dir=C:\android\sdk
# NDK version is pinned in android/app/build.gradle.kts (ndkVersion = "27.0.12077973")
```

## Mandatory Verification Gates

Every change must pass both test suites and compile a clean `arm64-v8a` debug APK before committing:

```bash
# 1. Python ETL & Schema Tests (33 tests)
python -m pytest etl -q

# 2. Android JVM Unit Tests (154 active tests, 1 gated cloud test; 155 @Test annotations total) & Debug APK Build
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

## Multi-Device ADB Rule

Always target a specific device serial (`adb -s <SERIAL>`) when multiple phones are connected so sibling test devices are untouched:
```bash
adb devices -l
adb -s ZT4222BMWN install -r android/app/build/outputs/apk/debug/app-debug.apk
```

## Git Hygiene

- Primary branch is `main`.
- Never commit full `.db`, `.db.gz`, `.gguf`, `.onnx`, or raw `.jsonl` corpora (the 196 KB seed `android/app/src/main/assets/lexicon.db` is the sole intentional exception in `.gitignore`).
- Keep CMake `.cxx/` build intermediates gitignored.

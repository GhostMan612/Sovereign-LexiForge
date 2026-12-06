# GD-P2 — Minified-release verification in CI (SPEC-ONLY, workflow half)

- **Plan:** GD-P2 (audit #8, GD-M2 / GD-M3 / gd-m6; extends audit #3 P2;
  folds QA S8 — do not build separately). **Sequenced after GD-P1.**
- **Status:** SPEC-ONLY for the CI-job half — the job lives in
  `.github/workflows/ci.yml`, and this VM's token cannot push workflow
  files (403, verified 30 Nov 2026). Glenn applies it from his browser or
  laptop. Do not attempt an API push of this file.
- **Code halves already landed (not this spec):** the release-block
  hardening (`isShrinkResources = true`,
  `ndk { debugSymbolLevel = "FULL" }`), `@Keep` on the four ViewModels
  (`AiVoiceViewModel`, `DossierViewModel`, `EtymologyViewModel`,
  `StudioViewModel`), and the redundant `LocalGgufLlmProvider` keep-line
  trim land in this wave's GD-P1/GD-P2 code PR. The 16 KB gate script
  (`scripts/check_16kb.py`) lands in the same code PR — **apply this job
  only after that PR is on `main`**, or the gate step fails on a missing
  file.
- **Base verified:** `main` at `af315c4` (6 Dec 2026). CI still runs only
  `testDebugUnitTest`; no `assembleRelease`, `lint`, or `connectedCheck`
  anywhere in the file.

## Why

The release block exists but is never executed: `isMinifyEnabled = true`
with ProGuard files, and R8 is entirely unexercised. Any release-only R8
break (e.g. the three `ui.**` ViewModels instantiated only via
reflection — now `@Keep`-protected by the code PR, but nothing would have
caught a break before shipping) ships uncaught. There is no
`assembleRelease`, no `mapping.txt` handling, and no lint leg in CI.

## The job (draft — Glenn applies)

Add an `android-release` job to `.github/workflows/ci.yml`, stacked on
the M18 patch (same file, same Glenn apply session as M18 + GD-P4 +
GC-P1). Translated for this repo: `assembleRelease` /
`lintVitalRelease`, **not** the handbooks' `assembleProRelease` /
`lintProDebug` / `lintProRelease` — no flavors exist (gd-m5). The gate
needs **both** `lintVitalRelease` **and** `assembleRelease`:
`lintVitalRelease` runs lint, not R8 (gd-m6 / QA-M11).

```yaml
  android-release:
    runs-on: ubuntu-latest
    permissions: { contents: read }
    steps:
      - uses: actions/checkout@<SHA>  # SHA-pinned per GD-M6 / Q5 decision
      - uses: actions/setup-java@<SHA>
        with: { distribution: temurin, java-version: "17" }
      - uses: android-actions/setup-android@<SHA>
        with: { packages: platform-tools }
      - uses: gradle/actions/setup-gradle@<SHA>  # SHA resolved at apply time (was 404 at audit #4)
      - name: Install pinned Android toolchain
        run: sdkmanager "platforms;android-35" "build-tools;35.0.0" "ndk;27.0.12077973" "cmake;3.22.1"
      - name: Lint release variant and assemble minified release
        run: ./gradlew :app:lintVitalRelease :app:assembleRelease --no-daemon
        working-directory: android
      - name: Enforce 16 KB ELF gate (fixed script -- no strtonum)
        run: python3 scripts/check_16kb.py android/app/build/outputs/apk/release/app-release.apk
      - name: Upload mapping.txt
        uses: actions/upload-artifact@<SHA>
        with: { name: mapping-release, path: android/app/build/outputs/mapping/release/mapping.txt, retention-days: 7 }
```

Notes on the shape:

- **SHA pins:** `<SHA>` placeholders, not pasted values. Re-verify every
  SHA against current tags at apply time (GC-m2 — the handbook's printed
  checkout SHA `11bd7190…` v4.2.2 differs from audit #4's live-resolved
  `11d5960a…`; both are real, different commits). Audit #4's resolved
  SHAs: checkout `11d5960a…`, setup-python `a26af69b…`, setup-java
  `cf277c60…`, setup-android `9fc6c4e9…`. The `gradle/actions/setup-gradle`
  SHA was unresolved at audit #4 (tag-ref lookup 404'd) — resolve it at
  apply time, never guess it.
- **16 KB gate:** `scripts/check_16kb.py` parses `readelf -lW` output
  with Python and checks every `LOAD` alignment >= `0x4000` for **every**
  `.so` in the APK (all ABIs — gd-m4), then runs
  `zipalign -c -P 16 -v 4` when `zipalign` is on PATH. Do NOT copy the
  Pack 6 §6.2 script verbatim: its `strtonum()` is gawk-only and
  ubuntu-latest's awk is mawk, which exits 2 on it (GD-M2, verified
  empirically). The script was verified on this VM against a real 4 KB
  `.so` (fails, exit 1, all 4 LOAD segments reported) and a stubbed
  0x4000 readelf (passes, exit 0).
- **`mapping.txt` path** is `android/app/build/outputs/mapping/release/mapping.txt`
  (no flavors — not `mapping/proRelease/`). 7-day CI retention here;
  whether it also becomes a permanent private release asset is decision
  D7, decided with GC-P8 — not in this job.
- **Signing:** this job builds an **unsigned** release APK. There is no
  `signingConfig` anywhere in the repo (GD-M5) and the keystore is
  Glenn-side. Signing config shape (env-var `signingConfigs` block, Pack 7
  §7.2) and the signing route decision (Azure Trusted Signing vs SignPath
  vs unsigned — D2/D6) belong to GD-P5 / GC-P8, not this job. No key,
  password, or base64 blob ever enters the repo or a PR.
- **Not required at first.** Branch protection does not exist yet
  (GC-M5 / QA-M12); make this job required only when Glenn enables
  protection with PR-head scoping (GC-P3).

## Acceptance

- CI builds a minified release on every PR to `main`; the release APK
  exists as a build output; `mapping.txt` is retained as a CI artifact
  with 7-day retention.
- A deliberately 4 KB-aligned `.so` fails the gate (regression proof —
  do not claim alignment from the NDK version alone).
- Hosted CI green on the PR head that applies this job.

## Out of scope (follow-ups, not this job)

- Minified smoke (install the release APK on an emulator and exercise
  cold start → dossier → orb) and the Moto G / BLU install check are
  Glenn-side device steps, not CI steps.
- The 16 KB emulator/device boot check (`adb shell getconf PAGE_SIZE` →
  `16384`) and the Play 16 KB pre-launch check are GD-P1 verifications,
  Glenn-side.
- `release.yml` automation (GC-P8 / GD-P5) sequences **after** this job —
  an automated release must ship the minified build, not a debug APK.

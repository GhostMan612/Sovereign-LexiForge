# Audit Remediation — 2026-12-01

This follows the [original read-only audit](lexiforge-deep-audit-2026-12-01.md). It covers the specifically requested remediation batch, not a claim that every observation in the original audit is resolved.

## Implemented & Locally Verified

| Findings | Remediation / Evidence |
| :--- | :--- |
| F4 | `.github/workflows/ci.yml`: Python 3.11 ETL tests and JDK 17 Android unit tests on pushes/PRs to main; wrapper mode is executable and native SDK/NDK/CMake versions are installed explicitly. |
| A3, A4 | Cloud fields remain local drafts until Apply/engine toggle. Rate-only saves update TTS without `configureAi()`. Offline/no-model responses explain setup, retain fast-path commands and expose Open Settings. |
| A6 | Android Keystore AES-GCM, random IV per write, ciphertext-only secret preferences; successful legacy migration removes plaintext. On Moto G `ZT4222BMWN`, a pre-existing non-empty legacy key was migrated: plaintext absent, ciphertext present, app launched normally. No credential value was logged or committed. Unit tests cover migration order, failed migration and rate-only saves. |
| A1, A2, A5, A11 | Default slim-release URL, connect/read rather than whole-call deadline, compressed-byte progress capped below completion until validation, gzip/declared length and SQLite quick-check/schema checks before atomic swap. GGUF length/magic validation has positive/negative tests. |
| A7, A8 | Full cursor lifetimes are protected by read locks; invalidation waits for the write lock (concurrency regression test). Prior dossier/etymology jobs are cancelled and cancellation is checked before publishing state. |
| A10, A15, A17 | 68-word seed includes tested three-syllable `vigilant`. Removed 2,936,589 bytes of BGM; six SFX remain and voice wake/done are wired. SoundPool queues first play until load completion. |
| A13, A19, A25 | Shared Room transactional pin method for UI/tools; transactional lyric replacement. Dictionary syllable counts are used for both persisted lines and UI totals; unknown words are explicitly estimated. Lookup normalization uses `Locale.ROOT`, including a Turkish-locale regression test. |
| E2–E6, F5/F6, N1/N4/N6/N7 | Atomic corpus staging with length/gzip checks and verified-cache SHA-256 receipts; missing archive tolerated and probe failures fail verify-only. QLoRA default filename aligned. Schema/slim/seed docstrings, UI-vs-data wording and dated historical test milestones corrected. [Committed full-DB output](benchmarks/lexicon_queries.md) includes `pie_roots=0`, `lexicon_fts=933629` and desktop timings. ReAct caps are documented as 2 GGUF / 4 cloud tool hops, plus final completion. |

Local gates: **21 Python tests passed**, **36 Android JVM tests passed / 1 environment-gated cloud test skipped**, and `:app:assembleDebug` succeeded on JDK 17. The new APK was installed on Moto G; the documented `vigilant` deep link displayed its dossier. The bundled APK seed is 68 words / 200,704 bytes; this upgrade retained the existing full on-device lexicon.

## Distribution Verification

The prepared release asset is documented with hashes and provenance in [release notes](releases/v0.1.0-alpha.md). Remote CI and live release verification are pending the remediation push; they must not be inferred from local test success.

## Remaining Limits (Not Hidden by a Green CI Run)

- The full corpus has **zero `pie_roots` rows**. The seed has curated PIE lineages; a complete full PIE atlas is not claimed.
- Desktop SQL timings vary by query/cache state; no device-wide `~1 ms` or `<15 ms` guarantee is asserted. Some rhyme queries are much slower.
- Android platform STT's offline preference is not a guarantee. Neural offline voice, broader Unicode fast-path parsing, full localization and the original audit's remaining cosmetic/dead-code observations are outside this batch.
- AES-GCM/Keystore migration and structural download validation do not imply cryptographic authenticity of third-party models/data. Failed legacy migration preserves the old plaintext pending explicit recovery and reports a warning.
- JVM tests do not replace real-device stress testing of every cancellation, Room transaction or SoundPool/audio-focus interleaving.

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

Final local gates: **21 Python tests passed**, **37 Android JVM tests passed / 1 environment-gated cloud test skipped**, and `:app:assembleDebug` succeeded on JDK 17. The final credential-recovery guard added one passing regression to the initial 36-test remediation suite. The initial remediated APK was installed on Moto G; the documented `vigilant` deep link displayed its dossier and key migration was verified. The bundled APK seed is 68 words / 200,704 bytes; this upgrade retained the existing full on-device lexicon. The recovery guard was tested locally after that device disconnected, not reinstalled on-device.

## Distribution Verification

- Published [`v0.1.0-alpha`](https://github.com/GhostMan612/Sovereign-LexiForge/releases/tag/v0.1.0-alpha) at source commit `d1a5ddb505b0367b832cb8ed88311085e4b0174b`.
- `https://github.com/GhostMan612/Sovereign-LexiForge/releases/latest/download/lexicon_slim.db.gz` returned **HTTP 200** after publication.
- GitHub asset ID `817588379`: **142,288,059 bytes**, uploaded state, SHA-256 `763252ae2d86f5d2b6741e533cb7a1bb7091d9180573d0887d60494d8fff7a2d`, exactly matching the locally validated archive.
- APK inspection confirmed six raw SFX, no BGM, and a 68-word seed with three-syllable `vigilant` and SQLite quick-check `ok`.
- First remote run [46658635247](https://github.com/GhostMan612/Sovereign-LexiForge/actions/runs/46658635247) passed ETL but failed before Android tests: the setup action's default legacy `tools` package no longer exists. The workflow now explicitly requests `platform-tools`, then installs the pinned project toolchain.
- Replacement run **[46659094022](https://github.com/GhostMan612/Sovereign-LexiForge/actions/runs/46659094022)** at `7295313bd55da43cbbd8f1e7e7f130c6fb1cdc6e` completed with **success** on 2026-12-01: `etl-tests` passed (21 tests), and `android-unit-tests` passed (`BUILD SUCCESSFUL`, JDK 17). This is hosted-run evidence, not an inference from local success.
- Final-head check status is available on the [CI workflow page](https://github.com/GhostMan612/Sovereign-LexiForge/actions/workflows/ci.yml); the above run records the initial remediated batch before the extra credential-recovery regression.

Asset hashes/provenance: [release notes](releases/v0.1.0-alpha.md).

## Remaining Limits (Not Hidden by a Green CI Run)

- The full corpus has **zero `pie_roots` rows**. The seed has curated PIE lineages; a complete full PIE atlas is not claimed.
- Desktop SQL timings vary by query/cache state; no device-wide `~1 ms` or `<15 ms` guarantee is asserted. Some rhyme queries are much slower.
- Android platform STT's offline preference is not a guarantee. Neural offline voice, broader Unicode fast-path parsing, full localization and the original audit's remaining cosmetic/dead-code observations are outside this batch.
- AES-GCM/Keystore migration and structural download validation do not imply cryptographic authenticity of third-party models/data. Failed legacy migration preserves the old plaintext pending explicit recovery and reports a warning. Applying other settings with the blank recovery draft must not erase that recoverable key; the warning remains until a successful secret update.
- JVM tests do not replace real-device stress testing of every cancellation, Room transaction or SoundPool/audio-focus interleaving.
- Hosted CI currently emits action-runtime/setup-java deprecation warnings; the recorded run passed, but these dependencies will need routine maintenance.

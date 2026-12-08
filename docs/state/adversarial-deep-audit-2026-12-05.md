# Adversarial Deep Audit — Double-Recursive Deep Sweep (2026-12-05)

- **Repo:** GhostMan612/Sovereign-LexiForge
- **Head audited:** remote `main` @ `e3191d8` (PR #54 "fix(hardening): close pre-release silent-failure traps", merge commit; single-commit delta `20a91db..e3191d8`, commit `f7ae7fa`, 32 files, +976/−108). Local clone `~/workspace/sovereign-lexiforge-docs/voice-build/repo` synced and current at `e3191d8`, clean tree — local reads authoritative; no fetch/pull/clone run during the audit.
- **Scope:** Pass 1 — re-verify EVERY open finding/plan/decision from audits #2–#23 against `e3191d8` (9 slices, tracks A–I). Pass 2 — adversarial hunt for NEW findings using the full masterbook knowledge: the #54 delta itself (track J), cross-finding interactions + full decoder sweep across all 20+ books (track K), ETL/data assets + under-audited surfaces (track L). Pass 3 — fix sweep (sequential draft PRs off `e3191d8`; §10).
- **Prior reports consulted (cite, don't re-derive):** all reports in `audit-2026-12-04/` (adversarial #2; #3 Kotlin; #4 Graphics/CI-CD; #5 QA; #6 Kotlin 10-pack; #7 Perf+MCP; #8 Gradle+Audio; #9 KG; #10 Graphics 10-pack; #11 SQL; #12 Git/CI-CD; #13 Testing/QA; #14 Android Security; #15 Local AI; #16 Doc Publishing; #17 Play Billing; #18 OSINT; #19 OSS Licensing; #20 Multimedia; #21 MCP Bridges; #22 Background/Sensors; #23 OSINT v1.1 re-audit) plus `reconciliation-wave-2-specs.md` and all handbook notes in `~/workspace/research_notes/`.
- **Labels:** **verified** = read in code at the cited line, or measured via read-only runs / live API reads; **inferred** = judgement from code shape or documented upstream behaviour; **unverifiable-from-repo** = needs a build, a device, or an external source.
- **Standing exclusion:** no dedicated build/hygiene/security track; incidental observations recorded as-is only. SE-T2 (audit #14, Packs 1/2/8) still not produced — do NOT re-create it here; D7 stands.

## Verdict

**NOT RECONCILED — no green light. 0 Blockers, 7 NEW Majors, 30 NEW Minors** (SW-* set, §4–§5), on top of the standing Majors from audits #2–#23.

PR #54 did real work: it **closed SE-M2's GGUF half** (SHA-256 pins verified live against HuggingFace by three independent tracks), landed the JNI cancel flag (M4/MC-M7 half), closed the traceEtymology dedupe half of KG-M2/SQ-m1, killed the SFX reflection path (MM-m2/au-m9), and closed or narrowed a long tail of audit #2 minors. But it also **introduced new silent-failure shapes of its own** — a quarantine that discards a 138–323 MB download without telling the user, a process-global cancel flag that can spuriously cancel a fresh generation after an engine switch, a turn-cancel that still cannot stop native generation, and a column-fingerprint gate that turns any future ETL column addition into a startup failure — and its own guard test is red in the prescribed venv (SW-L1). The sweep's headline is therefore two-sided: the hardening PR hardened, and the hardening PR needs hardening.

**One prior finding is WITHDRAWN as wrong at its own head:** audit #1 M22 (SplashScreen API) — `installSplashScreen()` was already present at 269d193 (track K §5).

## 1. Pass 1 — re-verification tally by slice

Per-slice counts (findings = Majors+Minors in the slice; plans separately). Counts overlap across slices where the same finding is cited in several audits (SE-M2 is counted closed in F, G, H and I; M4/MC-M7 in D and G) — the slices agree on the verdicts, so the overlap is corroboration, not double-counting of distinct defects. Full per-finding tables live in the track files; this report carries the headlines.

| Slice | Audits | Findings closed / changed / standing | Plans closed / advanced / open | New obs. |
|---|---|---|---|---|
| A — Kotlin + adversarial #2 | #2, #3, #6 + wave-2 specs | 52 / 9 / 80 (of 141) | P1, P3, P8 narrowed; 12 P + 9 R standing | NEW-1–3 |
| B — Graphics / Gradle / Audio | #4, #10, #8 | 0 / 3 / 92 (of 95) | 0 / 3 / 33 (of 36) | NEW-1–6 |
| C — QA + Testing | #5, #13 | 1 / 11 / 63 (of 75) | 0 / 10 / 17 (of 27) | NEW-1–11 |
| D — Perf + MCP + Bridges | #7, #21 | 0 / 2 / 65 (of 67) | all open | NEW-D1–D6 |
| E — KG + SQL | #9, #11 | 0 / 2 / 36 (of 38) | 0 / 2 / 26 (of 28) | NEW-1–3 |
| F — Git/CI-CD + Play Billing | #12, #17 | 1 / 1 / 69 (of 71) | all 25 standing | NEW-F1–F5 |
| G — Security + Local AI + BG | #14, #15, #22 | 1 / 5 / 33 (of 39) | 1 / 5 / 20 (of 26) | NEW-1–5 |
| H — DocPub + OSINT + OV | #16, #18, #23 | 0 / 1 / 32 (of 33) + §3 rows 1 / 3 / 18 | all 29 standing | NEW-1–5 |
| I — Licensing + Multimedia | #19, #20 | 0 / 3 / 22 (of 25) | 0 / 2 / 22 (of 24) | NEW-1–4 |
| **Track files** | | `track-sweep-a-kotlin.md`, `track-sweep-b-graphics-gradle-audio.md`, `track-sweep-c-qa.md`, `track-sweep-d-perf-mcp.md`, `track-sweep-e-kg-sql.md`, `track-sweep-f-git-playbilling.md`, `track-sweep-g-security-localai-bg.md`, `track-sweep-h-docpub-osint.md`, `track-sweep-i-licensing-multimedia.md`, `track-sweep-j-pr54-regression.md`, `track-sweep-k-decoders-interactions.md`, `track-sweep-l-etl-data.md` | | |

## 2. Closures — what PR #54 (and the 20a91db gap) actually closed

Verified by at least one track each; pins re-verified live against HuggingFace by three tracks independently (0.5B `74a4da8c…`, 1.5B `6a1a2eb6…`, 3B `626b4a66…`, sizes matching).

- **SE-M2 CLOSED (GGUF half)** — per-tier `expectedSha256` in `ModelCatalog.kt:10,20,30,40`, enforced in `ModelDownloadManager.kt:133–135` via the existing `DownloadIntegrity.requireSha256` before the atomic rename, with a wrong-SHA rejection test. Caveat (all tracks): pin *values* are verified live; a wrong pin fails closed at download time. SE-P1 closed with it. **MEMORY.md is now stale on this point** ("SE-M2 GGUF downloads have no SHA-256 check") — update owed.
- **M4 / MC-M7 — JNI stop-flag half CLOSED, abort half OPEN (see SW-K2).** `std::atomic<bool> g_cancel_requested` (`jni.cpp:40`), per-token poll (`:298`), `GGUF_CANCELLED` sentinel (`:336`), `nativeClose` signals before taking the mutex (`:350`); async `ProviderSwapper` close; `parseGenerated` converts every `GGUF_*` sentinel into `OnDeviceAiException`. What did NOT land: a dedicated abort entry, and no turn-cancel path reaches the flag. BG-M2's blocker is satisfied in form only.
- **Audit #2 majors M1/M2/M3, M5, M6, M7, M8, M9, M22** — closed (guard no-history early-return, dedup, `spokenReplyFor`, tier-chip `configureAi`, splash Download/Retry/Open Settings/Continue-anyway, reverse-search fallback, `activeWord`, fast-path pin intents, `installSplashScreen`). Minors m9, m14, m16, m17, m19, m26, m30, m32, m33 closed, mostly by #54.
- **qa-m2 CLOSED — not by #54 but by PR #45** (`a8e187a`): real-time poll loop in the M4 cancel test replaced by `CompletableDeferred` latches + OkHttp `EventListener`.
- **m25** — local `etl/lexicon.db.gz` now byte-identical to the published FULL pin (SHA `a8f56afd…`, 322,615,004 B).
- **KG-M2 / SQ-m1 dedupe half CLOSED** — `traceEtymology` Kotlin-level post-materialization dedupe by node id keeping shallowest depth (`LexiconRepository.kt:836–838`), with test. Cycle guard and LIMIT untouched; dedupe happens after full materialization, so unbounded-materialization cost is unchanged.
- **MM-m2 / au-m9 reflection half CLOSED** — `SoundscapeManager.kt:49–56` static compile-time `rawSounds` map; a missing asset now fails the build instead of silently muting. The `OnLoadCompleteListener` silent drop (`:30–39`, no log) remains.
- **OE-M3 rationale defeated (narrowed)** — redirect validation still absent on all three clients, but the GGUF leg can no longer install a tampered redirect payload (SHA gate + Content-Length hard-fail). Remaining impact is availability-only plus the unchanged LLM 307/308 re-POST residual. Track H recommends downgrading OE-M3 to Minor; severity call is Glenn's.
- **M11/B1 STRENGTHENED** — `REQUIRED_COLUMNS` PRAGMA column-fingerprint check (`LexiconRepository.kt:81,163–178`) + quarantine-and-reinstall for corrupt installs + `installBundledSeed` (synced temp file, validate-before-rename). See SW-K3/SW-k1/SW-J1 for the sharp edges.
- **MB-m7 duplicate-pin half ANSWERED** — `StudioDao.pinWord` idempotent via `getNodeByLabel` (`StudioDao.kt:38–52`), test-locked. Caller-supplied `idempotency_key` half still stands.

## 3. Changes — narrowed or widened by the delta

- **GC-M6 WIDENED** — squash-only practice broke: `git log --merges` now returns 11 merge commits (was 8 at 269d193); PRs #45 (`010d90f`), #46 (`20a91db`), #54 (`e3191d8`) are all true merges. Revert-shape note now covers them too (`git revert -m 1` each). G4-1 widened the same way; Q7 must now name #45/#46/#54.
- **K1 / GD-M1 NARROWED — not by #54 but by PR #46** — `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON` landed (`build.gradle.kts:31`). Still no `-Wl,-z,max-page-size=16384`, no `target_link_options`, no `readelf` gate, NDK still r27, built `.so` alignment unverifiable-from-repo.
- **K3 NARROWED** — lexicon downloads now app-scoped (`downloadAsync` + `StateFlow`); rotation/sheet dismissal no longer aborts them. No WorkManager, no persisted progress, no resume, and now no cancel either (SW-j5).
- **BG-M2 NARROWED (buildable, not built)** — M4 dependency satisfied in form; thermal ladder still unbuilt, and its shed action needs LA-P5 or SW-K2's `cancelGeneration` first (track K §3.3).
- **BG-m5 NARROWED + one widening** — app-scoped downloads survive dismissal, but there is still no Cancel button and the returned `Job` is discarded at both call sites, so a user now has *no* UI way to stop a 323 MB download (dismissal no longer aborts either).
- **BG-m6 NARROWED** — pin confirms only after the Room write commits; failures user-visible (`FastPathRouter.kt:235`). Process-death window (no persisted queue) remains.
- **SE-m2 WIDENED** — unguarded `Log.w` count grew 3 → 4 (`LexiconRepository.kt:493,508,537` + `AndroidVoiceEngines.kt:393`); still no strip rule, shrink, or explicit non-debuggable.
- **QA-M2 WIDENED** — StudioDao grew 19 → 21 methods (`getNodeByLabel`, `getEdge`), still zero real-SQL coverage; new `StudioDaoPinTest` exercises pin-dedupe against a hand-written fake that re-implements the queries in Kotlin (fake/real divergence risk, track C NEW-2).
- **QA-M16 / TQ-M7, TQ-M2 / TQ-M3, QA-M15 / TQ-M18 NARROWED** — app-scoped downloads (rotation leg), JNI cancel flag real + `downloadAsync(Job)` cancel API existing (production only, no JVM test covers either), one device record added by PR #45 (unrecorded PRs now 30 of 34, was 24 of 31).
- **LA-m8 NARROWED** — SHA deterministic test now exists; prompt-budget boundary test still absent. **LA-P2 advanced** (SHA half done; resume/free-space/Wi-Fi outstanding), **LA-P9 step 1 done**, **BG-P1/P4/P6 advanced** (dependency satisfied / app-scoped half / failure-surfacing half).
- **PF-M15 / KG-M2 / SQ-m1 cluster NARROWED** — dedupe half only; CTE unchanged (no path guard, no LIMIT, `UNION ALL` re-walk, depth < 10).
- **M20** — hops and `pie_roots` reconciled, but test totals re-staled: CHANGELOG claims 33 ETL / 155 JVM `@Test`; fresh counts are 51 ETL collected and 273 `@Test` annotations (track A) — track C counts 273 `@Test` in 32 files (239/27 at 269d193; 258/29 at 20a91db; #54 added 15 tests). ETL suite: 50 passed, **1 failed** (SW-L1).
- **k2** — DossierViewModel load paths now rethrow `CancellationException`, but 6 StudioViewModel sites, 4 AiOrchestrator sites, and the SettingsSheet save still swallow.
- **DP decoder row 22, model half NARROWED** — SHA gate present; only Range resume (LA-M2) still fails.
- **MM-S3 drift** — audit #20's G7 "zero `atomic|cancel` hits in `jni.cpp`" is now false (cancel flag landed).
- **MC-M7 correction (track D NEW-D6):** audit #7's "no timeout" was overstated — a native 30 s deadline `MAX_GENERATION_MS` already existed at 20a91db.
- **#37 PF-1 rebase picture WORSE** — still CONFLICTING, head 14f4f93; 4 of its 11 files moved under it in #54 (`LexiForgeApp.kt`, `LocalGgufLlmProvider.kt`, `LexiconRepository.kt`, `DossierViewModel.kt`), verified at hunk level (track K). #36 MC-1 UNCHANGED — head ea0d255, `mergeable: true` against e3191d8, zero file overlap with #54.

## 4. NEW Majors (Pass 2)

### SW-J1 — Quarantine silently discards a downloaded lexicon; the quarantined file is never cleaned up (track J)
`LexiconRepository.kt:481–514` — when the installed `lexicon.db` fails to open, `ensureOpen` moves it to `lexicon.db.bad` (`:509`) and reinstalls the 68-word bundled seed. The user is never told their download was corrupt and removed; the only signal is the generic starter-seed banner. `lexicon.db.bad` is referenced exactly once repo-wide — no cleanup, no re-validation/retry, no UI surface; a re-download does not delete it. Inferred: every open failure is treated as corruption, including transient I/O errors — a transient failure permanently discards a good download. Fix shape (SW-P2): surface the event with a re-download action; retry once / distinguish transient errors before quarantining; delete or age out `lexicon.db.bad`.

### SW-K1 — The global JNI cancel flag can spuriously cancel a *fresh* generation after an engine switch (track K)
`jni.cpp`: one process-global `std::atomic<bool> g_cancel_requested`. `ProviderSwapper.swapTo` (`LexiForgeApp.kt:53–57`) closes the retired provider asynchronously on `Dispatchers.IO`, unordered against the next turn; `generationMutex` is per provider instance, and the "single provider instance" comment is false across a swap. Race: new generation clears the flag, begins polling → retired close's `store(true)` lands after → new generation aborts with `GGUF_CANCELLED` → user-visible error on a turn never cancelled. Self-heals on retry (Major, not blocker). Fix shape (SW-P1): generation epoch / per-engine flag, or close-before-swap (awaited), or a dedicated `cancelGeneration` entry so close and cancel stop sharing one flag.

### SW-K2 — Turn-cancel still cannot stop native generation; the book's dedicated abort entry point was never built (track K)
Zero `cancelGeneration` / `nativeAbort` / `abortGeneration` hits in `jni.cpp` or `LocalGgufLlmProvider.kt`. `nativeClose` is the flag's only setter, called only on engine switch/terminate. `stopAll()` only cancels the coroutine job; a cancelled coroutine cannot interrupt the blocking JNI call — generation runs to its 30 s deadline holding `g_mutex`, and only post-call `ensureActive()` discards the stale result. Consequence: the user-visible "cancel" gesture does not stop generation; the next turn queues behind up to 30 s of unwanted decode; BG-M2's unblock is hollow (the only stop destroys the engine, and LA-m5 means reload pays full cold prefill). Fix shape (SW-P1): add the book's `cancelGeneration` JNI entry (flag-set only, no `release_engine`), wire `stopAll()` → provider cancel → `cancelGeneration`, keep `nativeClose` for lifecycle only. Until then M4 stays open and BG-P1 must not be sequenced as if the stop flag were a pause.

### SW-K3 — #54's column-fingerprint gate turns any future ETL schema addition into a startup failure; nothing pins the fingerprint to `schema.sql` (track K)
`LexiconRepository.kt:67–90` (`REQUIRED_COLUMNS`): exact equality (`actualColumns == expectedColumns`) — an *extra* column fails validation like a missing one. Sets match `etl/schema.sql` today (verified), but zero `REQUIRED_COLUMNS` hits in `android/app/src/test/` — no test asserts the fingerprint matches `schema.sql`, no CI step compares them. Trigger already on the books: OE-P7's blocking-key column. If it lands without a same-PR fingerprint bump, every newly built lexicon fails install and the bundled seed fails `installBundledSeed` → splash failure. Fix shape (SW-P3): JVM/pytest gate asserting `REQUIRED_COLUMNS` equals the columns parsed from `etl/schema.sql` (or generate one from the other) + checklist line on OE-P7/KG-P13; consider subset check (`expected ⊆ actual`).

### SW-L1 — #54's visual-assets guard test is red in the prescribed venv: PIL imported before the archival gate (track L)
`etl/generate_visual_assets.py:14` does `from PIL import Image` at module top; the archival early-return lives at `:122–129`. Pillow is absent from the prescribed venv (`~/workspace/.venv-lexiforge-pytest`) and listed only in `requirements-dev.txt`, not `requirements.txt`. Result: `pytest etl` fails on main at e3191d8 (**50 passed, 1 failed**), and the failure is an import error, so the guard assertion ("the generator must never overwrite shipped assets by default", `test_visual_assets_guard.py:27–29`) never runs. A red suite on main trains everyone to ignore ETL failures. Fix (SW-P4): lazy-import PIL inside `write_giving()`'s only user (`:106–121`), or move the import below the gate; pin the venv build to `requirements-dev.txt`.

### SW-L2 — `push_model.py` reports a GGUF push "done" with zero verification (track L)
`etl/push_model.py:8–46`: only local validation is a suffix check (`:18`); after `adb push` + `run-as cp` it only prints `ls -l` output (`:38–39`) — never parses/compares size, never hashes either side, never runs any on-device check — then prints `done` unconditionally. A truncated push over a flaky USB/adb link lands silently, discovered only at model-load time. This is the exact failure mode `push_lexicon.py` was hardened against at m24. Also `:24`/`:36`: `--name` interpolated unsanitised into `/data/local/tmp/{name}` and `files/models/{name}` (path escape, local-operator impact only). Fix (SW-P5): mirror `push_lexicon.py` — local size + SHA-256, parse on-device `ls -l` size and compare, `sha256sum` the installed file, verify GGUF magic locally, sanitise `--name` to a basename.

### SW-L3 — Missing `wordfreq` silently turns the release slim cut arbitrary, exit 0 (track L)
`etl/build_lexicon.py:853–858`: on `ImportError`, `freq_fn = lambda w: 999999` with a single stderr warning, build succeeds exit 0. `apply_mobile_slim()` (`:739–775`) keeps the top 80,000 words `ORDER BY freq_rank ASC` with **all ranks tied** — an arbitrary (rowid-order) cut, not a frequency cut; only the six `MOBILE_SLIM_KEEP_WORDS` survive guaranteed. The slim DB is the shipped release asset, so a build from a `wordfreq`-less environment ships a silently wrong lexicon. Verified live: `wordfreq` is NOT installed in the prescribed pytest venv. No ETL test covers it; nothing gates on `word_count` or rank distribution. Fix (SW-P4): fail the build when `wordfreq` is absent (or require explicit `--allow-no-wordfreq`), plus an acceptance gate on `word_count` / rank distribution in `finalize_db` or `report()`.

## 5. NEW Minors (Pass 2)

### From track J (SW-j1–j11 — #54's own sharp edges)
- **SW-j1** — JNI cancel flag clear-race at generation start (`jni.cpp:202` clears while holding `g_mutex`; a close's `store(true)` before the close acquires the mutex is erased) + `ensure_engine` model load never polls the flag. Fix: clear at end of generation, or poll inside load.
- **SW-j2** — Reverse-search fallback still swallows DB errors as "word not found" (`DossierViewModel.kt:245–252` → `:268`); same misdiagnosis #54 closed for the primary lookup, one branch down. Reachable via the live A7 `invalidate()` race.
- **SW-j3** — Rhymes and ontology still silently empty on DB error (`DossierViewModel.kt:274–281`, `error = null`).
- **SW-j4** — Concurrent `downloadAsync` calls confuse the shared lexicon download state (`LexiconDownloadManager.kt:120–134`); no in-flight guard/dedup; two starts reachable (Settings over splash). Fix: return the existing `Job` or key state per download id. (Track A NEW-2 is the same issue — folded here.)
- **SW-j5** — App-scoped lexicon download now uncancellable: both callers discard the returned `Job`, no cancel button/API (contrast `ModelDownloadManager.cancel()`).
- **SW-j6** — Keystore `deleteAlias` swallows its own failures silently (bare `runCatching`, no log); the self-heal is then a no-op and the user stays in the dead end #54 claims to heal.
- **SW-j7** — Lyric save preserves a phantom trailing/empty line (`StudioViewModel.kt:240–247` maps `text.lines()` unfiltered; `""` → `[""]`).
- **SW-j8** — `onTerminate` provider close races `appScope.cancel()` (`LexiForgeApp.kt:206–208`); close may never run. Negligible in practice (`onTerminate` never runs on production Android).
- **SW-j9** — `runBlocking` pin bridge is cancellation-opaque and main-thread-hostile (`FastPathRouter.kt:240`). No deadlock today (IO caller, Room executor) — verified. Fix: make `tryHandle` suspend. (Track A NEW-3 is the same issue — folded here.)
- **SW-j10** — Model-download state transiently clobbered by unrelated actions (`ModelDownloadManager.kt:67–73` free-space `Failed`, `:189–201` delete → `Idle` while a download is in flight). Self-heals on next publish; flickering wrong state only.
- **SW-j11** — Column fingerprint exact set equality is a forward-compat landmine (`LexiconRepository.kt:170`); ETL column addition bricks installs until an app update ships. Fix: subset check (`expected ⊆ actual`) or version the fingerprint.

### From track K (SW-k1–k5 — interactions)
- **SW-k1** — Quarantine-on-any-open-failure destroys a 138–323 MB downloaded lexicon with no user signal and no restore path (`LexiconRepository.kt:494–510`); no `integrity_check` before condemning the file; zero references to `lexicon.db.bad` elsewhere. (Companion to SW-J1; same fix, SW-P2.)
- **SW-k2** — #54 added new TQ-M1-class guards with no killing test (`REQUIRED_COLUMNS`, `STARTER_SEED_MAX_WORDS` / `isStarterSeedWordCount`, zero test hits). Fold into TQ-P2.
- **SW-k3** — GGUF SHA verification does a second full-file re-read (`ModelDownloadManager.kt:132–134` → `DownloadIntegrity.kt:20–33`), violating the LA audit's recorded streaming-hash constraint ("do not add a second full-file re-read pass on a 2.1 GB file"). Fix: hash incrementally during the write loop. Fold into LA-P2/MM-P2.
- **SW-k4** — No ASan/UBSan coverage for the JNI lib (JUCE Pack 9 sanitizer shape never filed). `CMakeLists.txt` zero sanitizer flags, no sanitizer CI leg. Do not build before SE-P2/GD-P1; laptop/CI spec (SW-P12).
- **SW-k5** — SE-P8 pinning vs OE-P8 redirect policy: HF `/resolve` 302s to the Xet CDN (`us.aws.cdn.hf.co`, verified live). SE-P8 must pin post-redirect hosts, not just catalog URL hosts. **Ordering: OE-P8 before SE-P8.** MB-P2's redirect tests must cover the HF → CDN hop.

### From track L (SW-l1–l14 — ETL + surfaces)
- **SW-l1** — `.gz` release artifacts written non-atomically in place (`fetch_and_build_full.py:76–78` `gzip_db`; `slim_from_full.py` same shape). DP-M1 family.
- **SW-l2** — `push_lexicon.py` leaves a world-readable staged copy behind (`/data/local/tmp`).
- **SW-l3** — `ingest_kaikki` drops data silently and aborts without line context (silent drops + undocumented 8-sense cap + no line numbers on JSONL errors).
- **SW-l4** — `backfill_syllable_text` swallows pyphen failures per word, silently.
- **SW-l5** — `ingest_cmudict` opens with `errors="ignore"`.
- **SW-l6** — `train_qlora.py --check-env` exits 0 with missing deps; no seed; hardcoded bf16.
- **SW-l7** — `generate_audio_assets.py` writes `.ogg` targets in place, no post-write validation.
- **SW-l8** — `--force-legacy-procedural` regeneration is non-atomic and unconfirmed.
- **SW-l9** — Settings mode chips coupled to unapplied text drafts.
- **SW-l10** — Deleting the seed node leaves a seedless map; the next pin is a mis-typed centre node.
- **SW-l11** — Studio errors render in muted grey, indistinguishable from info text.
- **SW-l12** — Failed node drags leave the UI and DB diverged.
- **SW-l13** — `WordChips` silently caps lists at 24 with no "and N more".
- **SW-l14** — `requirements.txt` has only `>=` floors: no pins, no lockfile.

### From track A (SW-a1)
- **SW-a1** — `parseGenerated`'s `GGUF_[A-Z_]+` regex over-matches (`LocalGgufLlmProvider.kt:275`): any exact-match all-caps `GGUF_…` model reply throws instead of being spoken. Match the three real sentinels explicitly (`GGUF_CANCELLED`, `GGUF_DEADLINE`, `GGUF_DECODE_FAILED`).

## 6. Decoder sweep (track K §5–§8)

All 20+ books' Pack 10 decoders read. Exactly **3 rows changed status because of PR #54** (Local AI abort row absent→partial; Local AI crash-safe-download row absent→partial with SHA now present; KG row 1 dedup half), **1 row closed** (Android Security SHA row, GGUF half), **1 finding withdrawn** (M22). No decoder row is newly live as an unfiled defect beyond SW-K1–K3/SW-k1–k5. Unaudited books (sensors, geo, mesh, MCP-servers, CV/OCR, Flutter, Docker, federal, FFmpeg, HTML, React, transit, Windows, JUCE, TCS, TS-node, Godot) are overwhelmingly inapplicable; the only surviving template item is the JUCE ASan shape (SW-k4). Python-API book has no decoder table (gallery + prompts capstone only); its templates dispositioned in track K §8 with nothing new. Both decoders must still be kept (perf/MCP 15-row + bridges 22-row; dropped RRF + JSON Schema enum rows survive only in the 15-row decoder and are both live).

## 7. Plan-ordering conflicts (track K §3 — 12 listed)

The twelve, condensed (full text in track K §3): (1) LA-P1 queues behind the PF-1 (#37) rebase, which now has 4 conflicting files, not 2; (2) TQ-P14 queues behind PF-1 too; (3) BG-P1's prerequisite inverted by SW-K2 — needs LA-P5 or `cancelGeneration` before its shed action is designed; (4) MB-P8/P9/P10/P11/P12 queue behind MC-1 (#36) merging; (5) MM-P3 queues behind PR #23 landing; (6) AU-P10–P12 queue behind PR #23; (7) OE-P1 merges into KG-P13 (same schema-v3 migration) and rebuilds change the released asset SHA (OE-D5); (8) SE-P8 before OE-P8 inverts the dependency (SW-k5) — OE-P8 first; (9) LC-P5 sequences after GC-P1 (trigger fix) and LC-P9 (pyphen election); (10) DP-P9 sequences after DP-P8's probe; (11) SQ-P2/SQ-P6 after PF-2's harness; (12) PB-P3 after PB-P1, PB-P7 after PF-1 #37 merges. Decision contradictions still open (track K §4): 2x vs 1.5x free-space (MM-D1 vs LA-D7 — recommend `max(2x, sizeMb + 250)`, GGUF-scoped only) and detector-vs-fixed-2 for LA-P1 (BG-D3 — both tracks recommend the cpufreq detector with fallback 2).

## 8. Ranked plans (standing sets + new SW plans)

**Standing plan sets, still open (full definitions in their audit reports):** P1–P15 (Kotlin), Q1–Q8, S1–S13, R1–R9, PF-2–PF-9, MC-2–MC-9, GD-P1–P6, AU-P1–P12, KG-P1–P18, GX-P1–P10, SQ-P1–P10, GC-P1–P12, TQ-P1–P14, SE-P1–P11 (SE-P1 closed by #54), LA-P1–P9 (LA-P2 SHA half done), DP-P1–P15, PB-P1–P13, OE-P1–P11, OV-P1–P3, BG-P1–P6, MB-P1–P14, MM-P1–P12, LC-P1–P12. Suggested first builds (unchanged from prior audits unless noted): LA-P1 (after PF-1 rebase), SQ-P1, KG-P1, LC-P7 → LC-P1, MB-P1+P2+P3, MM-P1+P4+P5, DP-P1, GC-P1+P2+P4, TQ-P1+TQ-P10, SE-P2+P3+P4, PB-P1, OE-P1+P5 (OE-D5-gated rebuild), BG-P4+P6.

**New SW plans (this sweep):**
- **SW-P1 — Proper JNI cancel (SW-K1, SW-K2, SW-j1).** Dedicated `cancelGeneration` JNI entry (flag-set only, no `release_engine`); generation epoch or per-engine flag; wire `stopAll()` → provider cancel → `cancelGeneration`; clear flag at end of generation; poll flag in `ensure_engine` load. Unblocks BG-P1's shed action. Do first among SW plans — it repairs the M4 story #54 left half-told.
- **SW-P2 — Quarantine honesty (SW-J1, SW-k1).** Surface the quarantine event with a re-download action; retry-once / transient-vs-corruption distinction before condemning; `integrity_check` before quarantine; delete/age out `lexicon.db.bad` or surface it in Settings.
- **SW-P3 — Fingerprint forward-compat (SW-K3, SW-j11, SW-k2).** Subset check (`expected ⊆ actual`) or versioned fingerprint; JVM/pytest gate asserting `REQUIRED_COLUMNS` equals `etl/schema.sql` columns; checklist line on OE-P7/KG-P13.
- **SW-P4 — ETL environment honesty (SW-L1, SW-L3, SW-l1, SW-l6, SW-l14).** Lazy PIL import; fail build on missing `wordfreq` (or explicit `--allow-no-wordfreq`); rank-distribution acceptance gate; atomic `.gz` writes; `--check-env` fails closed; pin `requirements.txt` (folds LC-P11 / DP-P5).
- **SW-P5 — Model sideload verification (SW-L2, LC-m10).** Mirror `push_lexicon.py`: local size + SHA-256, on-device size/`sha256sum` compare, GGUF magic check, sanitise `--name`.
- **SW-P6 — Download control (SW-j4, SW-j5, BG-m5).** In-flight dedup (return existing `Job`); Cancel affordance in Settings/splash; key state per download.
- **SW-P7 — Dossier error surfacing (SW-j2, SW-j3).** Keep reverse-search/ rhymes/ontology exceptions; surface "couldn't be read" / non-fatal notes instead of empty sections.
- **SW-P8 — Streaming GGUF hash (SW-k3).** `MessageDigest.update` per chunk during the write loop; keep post-write check only as fallback. Fold into LA-P2/MM-P2.
- **SW-P9 — Small silent-failure batch (SW-j6, SW-j7, SW-j9, SW-j10, SW-j8, SW-a1).** Log `deleteAlias` failures; drop trailing empty lyric lines; make `tryHandle` suspend; scope model-download terminal states to their own call; `onTerminate` close ordering; explicit sentinel match.
- **SW-P10 — ETL silent-drop batch (SW-l3, SW-l4, SW-l5, SW-l7, SW-l8).** Count/log drops with line context; no silent `except Exception` / `errors="ignore"`; post-write validation; atomic force-regeneration with confirmation.
- **SW-P11 — Studio/UI silent-failure batch (SW-l9–l13).** Mode-chip/draft decoupling; seedless-map guard; error styling distinct from info; drag-failure rollback; `WordChips` "and N more".
- **SW-P12 — ASan/UBSan gate for the JNI lib (SW-k4).** Laptop/CI spec; after SE-P2/GD-P1.
- **SW-P13 — Redirect/pinning order (SW-k5).** OE-P8 allow-list before SE-P8 pins; MB-P2 tests cover HF → CDN hop.

**Suggested SW order:** SW-P4 (red test on main + silent wrong release asset — first) → SW-P1 → SW-P3 → SW-P2 → SW-P6 → SW-P5 → SW-P7 → SW-P9 → SW-P8 → SW-P10 → SW-P11 → SW-P13 → SW-P12.

## 9. Needs Glenn's decisions (flag once, then wait)

**New:** SW-D1 — `cancelGeneration` shape (dedicated abort entry vs epoch flag vs close-before-swap)? Gates SW-P1. SW-D2 — quarantine policy (notice + re-download vs silent seed fallback)? Gates SW-P2. SW-D3 — fingerprint subset vs versioned (subset weakens the renamed-column catch)? Gates SW-P3. OE-M3 severity — downgrade Major → Minor (track H recommends; GGUF leg now fails closed)? **Standing, still unanswered:** LC-D1 (PRO tier disposition — keep research-only / drop / swap / seek commercial license; the single most consequential decision in this audit program; gates LC-P2); LC-D2 (pyphen election); D3 (gate order); D5 (CC-BY-SA attribution + share-alike boundary — needs qualified review); D8 (AboutLibraries order + toolchain bumps); D10 (SBOM-per-release order); SE-T2 D7 (commission a fresh SE-T2 track or explicitly defer); PR #23 rebase (proceed or leave alone); #36/#37 merges; M23 first-run prompt; m27 Room Option A vs B; M19 FTS5 external-content (recommend no); P13 Hilt / P15 ForegroundService; Q5 SHA-vs-tag; orb renderer (Filament/Lottie/neither — recommend neither); release signing; branch-protection scope; backup/export intent (X-M1); GGUF release-on-background (R2); KG D1 sqlite-vec+RRF; SQL D1/D2/D3; Git/CI-CD D1–D7; QA D1–D8; Local AI LA-D1–D10; Doc Publishing DP-D1–D6; Play Billing PB-D1–D4; OSINT OE-D1–D9; OV-D1–D4; BG-D1–D3; MB-D1–D2; MM-D1–D9.

## 10. Fix sweep (Pass 3) — COMPLETE for the SW plans + rebases + LA-P1

All PRs below are DRAFT, OPEN, CI-green on their heads, MERGEABLE/CLEAN (verified live by the coordinator 6 Dec 2026, 03:39 UTC: 35 open PRs, all drafts, all MERGEABLE/CLEAN; remote main still `e3191d8`). Nothing merged — Glenn is sole merge authority. Every PR is based on `e3191d8`; several touch the same files, so merge order matters (see notes).

| PR | Plan | Head | CI run | Fixes |
|---|---|---|---|---|
| #57 | SW-P4 | `b7345e3` | 47560985276 green | SW-L1 (PIL lazy import), SW-L3 (wordfreq fail-closed + rank gate), SW-l1 (atomic .gz), SW-l6 (check-env fails closed + seed), SW-l14 (pinned requirements). ETL pytest 60 passed. Judgement call flagged in PR: `words.freq_rank` default 999999 → 80000. |
| #58 | SW-P1 | `c5d2abe` | 47563798664 green | SW-K1 (keyed cancel flag), SW-K2 (`cancelGeneration` JNI entry + `stopAll()` wiring), SW-j1 (clear-at-end + load poll). Caveat in PR: native C++ not compile-verified here or by CI — needs an assemble/device run. Known limitation: native engine still process-global. |
| #59 | SW-P3 | `770e53f` | 47566594990 green | SW-K3/SW-j11 (subset fingerprint check), SW-k2 (killing tests + `schema.sql` gate). Implements subset; SW-D3 (subset vs versioned) is Glenn's call. |
| #60 | SW-P2 | `527e794` | 47573554774 green | SW-J1/SW-k1 (quarantine notice + re-download, retry-once, `quick_check` probe, `.bad` cleanup on reinstall). |
| #61 | SW-P5 | `65b3c66` | 47574625302 green | SW-L2/LC-m10 (push_model verification mirroring push_lexicon). |
| #62 | SW-P6 | `34fe9ca` | 47585787979 green | SW-j4 (download dedup), SW-j5/BG-m5 (Cancel affordance). First attempt BLOCKED by a transient execution-risk flag on `git worktree add`; retried from the pristine pre-created worktree with no flag. |
| #63 | SW-P7+SW-P9 | `8ce4c56` | 47591314211 green | SW-j2/SW-j3 (dossier error surfacing), SW-j6 (deleteAlias logging/propagation), SW-j7 (lyric trailing lines), SW-j8 (onTerminate ordering), SW-j9 (suspend tryHandle), SW-j10 (state scoping), SW-a1 (explicit sentinels — six, not three). |
| #64 | SW-P8 | `d95494a` | 47594083681 green | SW-k3 (streaming GGUF SHA-256; zero post-write re-reads). Lexicon path untouched (follow-up). |
| #65 | SW-P10 | `c952d1f` | 47595762017 green | SW-l3/SW-l4/SW-l5/SW-l7/SW-l8 (ETL drop counting, line numbers, atomic writes). |
| #66 | SW-P11 | `4cb534b` | 47600382373 green | SW-l9 (draft preservation), SW-l10 (seed promotion), SW-l11 (error styling), SW-l12 (drag rollback), SW-l13 (`+N more` chips). |
| #67 | LA-P1 | `8a24b65` | 47602164946 green | LA-M1/BG-M1 (cpufreq detector, fallback 2, DEFAULT_N_THREADS 4→2, test-lock rewritten). Device leg (`llama-bench -t 2` vs `-t 4`) is Glenn-side. |
| #37 | PF-1 rebase | `79e5414` | 47577173217 green | Rebased onto e3191d8 (was CONFLICTING, 4 files). 1 conflicted commit, 2 files resolved preserving both sides (#54's exception semantics kept over PF-1's `runCatching` swallow). Still DRAFT. |
| #23 | PR-O rebase | `07c010b` | 47583522019 green | Rebased onto e3191d8 via 7c0f41d (frozen rebase base); 5 conflicts resolved, both sides kept. First-ever CI run was RED (3 test failures); fixed test-side in a follow-up commit (180L → scaled gaps; session-id staleness; unstubbed `isSpeaking`). Still DRAFT. |

**Findings closed by Pass 3 (pending Glenn's merge):** SW-L1, SW-L2, SW-L3, SW-K1, SW-K2, SW-K3, SW-J1, SW-j1–j11, SW-k1, SW-k2 (killing tests in #59), SW-k3, SW-l1, SW-l3–l5, SW-l7–l13, SW-a1, LA-M1/BG-M1. **Not closed by Pass 3:** SW-k4 (ASan — laptop spec), SW-k5 (ordering — OE-P8 before SE-P8), SW-l2 (world-readable staged copy — not built; fold into DP-P1 / laptop spec). SW-l6 fixed as part of SW-P4. **Merge-order note:** #59/#60/#62/#63/#67 touch overlapping files (`LexiconRepository.kt`, `DossierViewModel.kt`, `LocalGgufLlmProvider.kt`, `LexiForgeApp.kt`, `SettingsSheet.kt`, `SplashOverlay.kt`); merge in numerical order and resolve the small overlaps at merge time, or rebase the later ones after each merge. #36 (MC-1) untouched, still CLEAN at ea0d255. **New drafts observed from other threads during the sweep (not this sweep's work):** handbook PRs #55 (Flutter Play Billing) and #56 (Offline Backup/Restore); heads moved on #42, #50, #53.

## 11. Claims ledger

- **Verified (this sweep):** head `e3191d8` (local clone, clean tree); delta `20a91db..e3191d8` exactly one merge (PR #54, `f7ae7fa`, 32 files, +976/−108); GGUF SHA pins verified live against HF by tracks F, G, H, I, J, K (0.5B `74a4da8c…`, 1.5B `6a1a2eb6…`, 3B `626b4a66…`); Qwen license fields re-verified live (3B `other` / `qwen-research`, 0.5B/1.5B `apache-2.0`); seed asset 68 words / 74 senses / 68 phonetics, schema_version 2, `quick_check`/`integrity_check` ok (track L, read-only); release assets v0.2.0-alpha match pins byte-for-byte (track L); ETL pytest 50 passed / 1 failed in the prescribed venv (track L); `@Test` count 273 in 32 files (tracks A, C, grep); main NOT branch-protected (404 re-verified, tracks C and F); 22 open draft PRs (track F); #36 CLEAN ea0d255 / #37 CONFLICTING 14f4f93 (track D, live `gh api`); phonetics counts re-run 129,958 / 115,941 / 10,045 (track H, exact match).
- **Verified from prior audits (cited, not re-derived):** all findings in audits #2–#23 as listed in the track files' status tables.
- **Inferred:** transient-I/O quarantine false positives (SW-J1/SW-k1); SW-K1 race reachability (window genuinely reachable, self-heals on retry); `org.json` main-source resolution against `android.jar`; same-length GGUF content change under mutable `resolve/main/` URL (now caught by SHA gate).
- **Unverifiable-from-repo:** all device behaviour (TTS availability, Keystore invalidation, JNI timing, splash rendering); pin correctness vs upstream HF files without a download (fails closed if wrong); transitive Gradle closure and resolved PyPI versions; per-file GGUF SHA-256s beyond the three pins; `wn` license; whether the bundled SQLite `.so` in a *built* APK is the same 3.50.1 verified in the AAR; exact Noto font versions.
- **Environment notes:** no gradle / NDK / device on this VM (all claims are code/CI-evidence, read-only local runs, or live API reads); no `git fetch` / `git pull` / `git clone` run during Pass 1–2 (head taken as given, confirmed by `git ls-remote`); PR #23 worktree and PF-1/MC-1 branches untouched during Pass 1–2; no code modified, nothing pushed, no PRs opened during Pass 1–2; read-only `gh api` GETs only, no polling. Rate-limit caveat from audit #19 carries (code-search 403s in LC-T2/LC-T3; two SPDX hits still unlocated, most plausibly in handbook PR #50 branch docs).
- **Corrections to prior audits recorded in this sweep:** M22 WITHDRAWN (audit #1 — `installSplashScreen()` already present at 269d193); MC-M7 "no timeout" overstated (30 s native deadline pre-existed); audit #10 GX-m1 cited `styles.xml`, which never existed (windowBackground is `themes.xml:3`); qa-m10's quoted log string was wrong even at 269d193; qa-m4 misdescribes `pinWord`; audit #20 G7 stale (jni.cpp now has `atomic|cancel`); the 269d193...20a91db delta is 31 files (re-confirmed; LC-T1's 33-path count is merge-commit file-list counting, no finding depends on it).

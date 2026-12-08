# X-m16: Move startup persona I/O off Main — Robolectric-safe approach spec

**Status: SPEC ONLY — decision-grade. Glenn's call on the approach. Do NOT build the fix from this spec without that call.**
**Base: live main `32e05a1e` (verified 8 Dec 2026).**
**Note: the Turn-4 brief cited Turn-3 main `13974274`; live main has since moved by three Dependabot merges (#214 core-splashscreen 1.0.1→1.2.0, #217 documentfile 1.0.1→1.1.0, coroutines 1.9.0→1.11.0 — `libs.versions.toml` only). All source citations below were re-checked against the live main and are unaffected.**
**Turn 4, Worker 4. Supersedes the reverted attempt in PR #198 (do NOT merge #198's behavioral commits `9d00702`, `0f28e0a`, `63448e0`, `7ca1ebb`; do NOT touch #198's branch).**

## 0. The problem, restated

X-m16 (C2-B07): `PersonaMemoryStore` construction does disk I/O on the Main thread during startup.
On live main, `LexiForgeApp.initApp()` first touches the `personaStore` lazy at
`android/app/src/main/java/com/sovereign/lexiforge/LexiForgeApp.kt:380` (`LexiconToolRegistry`)
and `:389` (`FastPathRouter`), which constructs `PersonaMemoryStore(this)` on Main
(`LexiForgeApp.kt:148`: `val personaStore: PersonaMemoryStore by lazy { PersonaMemoryStore(this) }`).
The constructor's `init` (`android/app/src/main/java/com/sovereign/lexiforge/ai/PersonaMemoryStore.kt:28-37`)
creates the `persona/` directory, reads three Markdown files (`soul.md`, `intent.md`, `memory.md`),
and may rewrite them (normalize + atomic replace). In debug this runs inside the `onCreate`
StrictMode allowlist (`LexiForgeApp.kt`, `PerfTrace.section("LexiForge.startup.onCreate")`);
in release it is plain Main-thread file I/O. The audit finding is real; the fix must move that I/O
off Main **without breaking Robolectric**.

The settings half of X-m16 is already closed and must NOT be re-attempted: live `AiSettings`
(post-#187, T1-10) is DataStore-backed and every call bridges with `runBlocking(Dispatchers.IO)`
(`android/app/src/main/java/com/sovereign/lexiforge/ai/AiSettings.kt:127` `snapshot()`,
`:136` `update()`). Its disk I/O was never on Main. The deferred settings load tried in v1 of #198
was doubly wrong (stale pre-#187 local copy + unnecessary) and is out of scope here.

## 1. Root cause of the #198 failure — VERIFIED

### 1.1 The mechanism: a file race, not a Robolectric incompatibility

The deferred pattern (final behavioral shape: commit `7ca1ebb`) did two things:

1. In `onCreate`, launch persona construction on a background thread:
   `personaStoreDeferred = appScope.async { PersonaMemoryStore(this@LexiForgeApp) }`
   (`appScope` is `Dispatchers.IO`, `LexiForgeApp.kt`).
2. Change the lazy to wait for it: `val personaStore by lazy { runBlocking { personaStoreDeferred.await() } }`.

That construction runs **concurrently** with the rest of `initApp()` on Main. And `initApp()`
runs a deleter that targets exactly the files the construction creates:

- `LexiconDownloadManager.sweepStaleTempFiles(filesDir)` is called early in `initApp()`
  (`LexiForgeApp.kt:313`), **before** the first `personaStore` touch at `:380`.
- The sweep deletes every `*.tmp` file inside `filesDir/persona/`:
  `android/app/src/main/java/com/sovereign/lexiforge/data/lexicon/LexiconDownloadManager.kt:169-171`
  ```kotlin
  File(filesDir, "persona").listFiles()
      ?.filter { it.isFile && it.name.endsWith(".tmp", ignoreCase = true) }
      ?.forEach { if (it.delete()) removed++ }
  ```
- `PersonaMemoryStore.atomicWrite` (`PersonaMemoryStore.kt:103-113`) writes through a temp file
  in the same directory: `FileOutputStream(temporary)` (`:107`, temporary = `<name>.tmp`),
  `it.fd.sync()` (`:109`), then
  `Files.move(temporary.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)` (`:113`).
- The constructor calls `atomicWrite` for **every file that is missing or unnormalized**
  (`PersonaMemoryStore.kt:34`: `if (!file.exists() || text != normalized) atomicWrite(kind, normalized)`).

The race, step by step:

1. `onCreate` launches the IO-thread construction; Main continues into `initApp()`.
2. The IO thread creates `persona/soul.md.tmp` (fresh sandbox → all three files missing →
   all three go through `atomicWrite`) and sits in `fd.sync()` — a real fsync, slow
   enough to be a wide window.
3. Main reaches the sweep and deletes `persona/*.tmp` — including the live `soul.md.tmp`.
4. The IO thread's `Files.move` finds its source gone and throws
   `java.nio.file.NoSuchFileException` (Unix `rename(2)` ENOENT → `UnixException` —
   the CI top frame is exactly `UnixException.java:92`).
5. The exception propagates out of the `async`, the lazy's `runBlocking { deferred.await() }`
   rethrows it inside `initApp`, `onCreate` throws, Robolectric fails to create the
   Application, and **every test in the class that touches the Application fails with that
   same exception**.

### 1.2 Evidence (all verified live 8 Dec 2026)

- **v2 log (persona-only, base green `4166070`), run `48060849651` attempt 2, job `147464400286`:**
  `931 tests completed, 48 failed, 1 skipped`. All 48 failures are
  `java.nio.file.NoSuchFileException at UnixException.java:92` — no other signature.
  Failing classes, all `RuntimeEnvironment.getApplication()` consumers:
  `StudioDaoJvmTest` 16, `AiSettingsTest` 11, `OfflineCacheDatabaseTest` 6,
  `DownloadDatabaseTest` 6, `StudioDeterminismTest` 4, `BackgroundThemeSettingsTest` 4,
  `StudioRoomJvmSpikeTest` 1. Every failure is a whole test failing at Application creation,
  not at its own assertions.
- **The control that proves the mechanism:** `PersonaMemoryStoreTest` passes in the same runs.
  It constructs the store directly against a JUnit `TemporaryFolder`
  (`PersonaMemoryStore(directory())`) — no Application, no `onCreate`, no sweep.
  The store itself is fine on any thread; only the concurrent sweep breaks it.
- **v1 log (persona + settings, run `48050058303`):** 20 `NoSuchFileException` in the
  downloaded attempt, with **partial-class** failures (`StudioDaoJvmTest` 9 of 16).
  Partial failures + run-to-run variance (23 / 20 / 52 / 48 across the three behavioral
  runs) are the signature of a scheduling race, not a deterministic incompatibility:
  per test method the outcome depends on thread timing — (a) IO finishes all three
  writes before Main sweeps → pass; (b) IO has not created any `.tmp` yet when Main
  sweeps → sweep is a no-op, construction proceeds after it → pass; (c) IO is
  mid-construction (a `.tmp` exists) when Main sweeps → `Files.move` throws → fail.
- **Revert experiment (PR #198 body, verified):** comment-only head `b870be80`, run
  `48064436682` — only the known 1-test cancel-race flake and 6 Maven-fetch flakes.
  No Room cluster. 3/3 behavioral runs fail, 0/2 reverted runs fail. The cluster
  follows the behavioral change.
- **Why the non-deferred path never hits it (live main, verified):** on main the order
  in `initApp()` is strictly sequential on one thread — sweep (`LexiForgeApp.kt:313`)
  runs **before** the first `personaStore` touch (`:380`). The sweep's `persona/*.tmp`
  deletion is even correct in that order (it cleans stale temp files from a crashed
  run before the store starts). The deferred pattern is what made the two overlap.
- **The sweep is the only persona deleter in the startup path (verified):**
  `LexiconRepository` deletes only its own files (`lexicon.db.bad`, `lexicon.db.tmp` —
  `LexiconDownloadManager`-adjacent paths, never `persona/`); `SharedGgufStore` has no
  file deletes at all; Room touches only `studio.db`. No other `initApp` step deletes
  under `filesDir/persona/`.

### 1.3 Why it fires ~always under Robolectric and rarely on a device

Under Robolectric every test method gets a fresh Application and a fresh `filesDir`, so
**every** test's first persona construction writes all three files (all missing) — the
vulnerable window opens on every test. On a real device the files persist after first
launch, and `init` only writes when a file is missing or unnormalized
(`PersonaMemoryStore.kt:34`), so later launches do no `.tmp` write at all. **The race
exists on a real device too** — first launch after install / Clear Data has the same
window (async construction vs. sweep inside one `onCreate`) — it is just unlikely to
land inside the fsync window once, versus ~always across 48 fresh-sandbox tests.
Any fix must remove the race itself, not merely survive Robolectric; the device leg
in §3 checks the first-launch case.

### 1.4 What this rules out

- **Not** a Robolectric `Files.move` / `ATOMIC_MOVE` incompatibility: the same move runs
  fine on Main in every green run, and `PersonaMemoryStoreTest` exercises it directly.
- **Not** a DataStore first-read problem in v2: v2 deferred persona only, and the settings
  load was untouched — yet v2 failed with the same signature and the same classes.
  (v1's settings deferral is unproven as a separate cause and is moot: the load is
  already IO-bridged, §0.)
- **Not** a `Dispatchers.IO` + `runBlocking` deadlock/hang: the failure is an exception,
  not a hang, and the identical async+await shape already ships green for `deviceSpec`
  (`LexiForgeApp.kt:137`, `:231` — P9 precedent).

## 2. Options

| | A — Lazy-after-startup holder | B — Remove the race, re-apply the deferred pattern **(recommended)** | C — Measure and close |
|---|---|---|---|
| **Mechanism** | `personaStore` stops being constructed in `initApp` at all. A holder owns the store: reads before load return in-memory defaults; the real load runs on `Dispatchers.IO` after startup (first LLM turn / first Settings read that needs persona), and writes before load queue or block (Glenn's call). Consumers (`LexiconToolRegistry`, `FastPathRouter`, both LLM providers, `AiOrchestrator`) take the holder instead of the store. | Two changes, both small: (1) delete the `persona/*.tmp` half of `sweepStaleTempFiles` (`LexiconDownloadManager.kt:169-171` — keep the three `lexicon.db.*` deletes); (2) re-apply the `7ca1ebb` shape in `LexiForgeApp.kt` (`personaStoreDeferred = appScope.async { PersonaMemoryStore(...) }` in `onCreate`, lazy `runBlocking { deferred.await() }`). | No behavior change. Add a debug-only timing log around the persona construction in `initApp` (PerfTrace slice or `Log.d`), measure it on a Moto G cold start, and close X-m16 with the measurement if the cost is negligible. |
| **Exact files to touch** | `LexiForgeApp.kt` (holder wiring, remove eager touch); `PersonaMemoryStore.kt` (in-memory/default mode + loaded state); `LexiconToolRegistry.kt`, `FastPathRouter.kt`, `OpenAiCompatibleLlmProvider.kt`, `LocalGgufLlmProvider.kt`, `AiOrchestrator.kt` (accept holder); new tests for holder semantics. | `LexiconDownloadManager.kt` (delete lines 169-171 only); `LexiForgeApp.kt` (re-apply deferred construction + lazy await); no other files. | `LexiForgeApp.kt` (timing log only); this spec (record the measurement). |
| **Why it is Robolectric-safe (or what it must survive)** | Safest of the three: **no background thread runs at startup at all** — `onCreate` does zero persona I/O. Tests that never touch persona never pay for it; tests that need it load it explicitly. Nothing in the test sandbox can race a thread that does not exist yet. Must still survive: a test that triggers a first turn / Settings read must see a deterministic load (explicit `awaitLoad()` in the test setup, or the holder loads synchronously on first access under Robolectric — to be specified at build time). | Safe because the race is gone, not because Robolectric is avoided. With the sweep's `persona/*.tmp` deletion removed, there is **no concurrent deleter left** in the startup path (§1.2). A stale `.tmp` from a crashed run is harmless: the next `atomicWrite` reuses the same path and `FileOutputStream` truncates it, and the store's own `finally { temporary.delete() }` (`PersonaMemoryStore.kt`, `atomicWrite`) cleans up after its own writes. The P9 `deviceSpec` precedent (same async+await shape, green in every run) shows the pattern itself is Robolectric-safe once the deleter is gone. Residual risk is only "unknown quirk #2" — which is why §3 makes CI the falsifier, not an assumption. | Trivially safe: no behavior change, no new thread, no new file access. |
| **Risks / what could still break** | Biggest refactor of the three; every persona consumer changes its seam. New semantics need Glenn's product call: what do reads return before load (defaults?), and do writes before load queue, block, or drop? First-turn latency: if the first turn blocks on the load, the wall-clock win evaporates; if it serves defaults, the first turn's persona context is empty (behavior change). Most code review surface; most chance of a subtle regression in tool/fast-path paths. | If CI still shows `NoSuchFileException`, B is falsified — stop and re-diagnose, do NOT iterate blindly on the same pattern (the next suspects would be a second deleter or a DataStore/Room interaction, both currently unproven). Main still **blocks** on the await in `initApp` (tools/fastPath need the store), so B does not shorten wall-clock startup — it makes the I/O StrictMode-clean and overlapped with Room/voice init, exactly like `deviceSpec`. If Glenn wants real wall-clock savings, that is A, not B. | Does not move the I/O off Main, so the audit finding stays open in spirit. Payoff is likely small: three tiny files, and `onCreate` I/O is already allowlisted in debug. Only defensible if the measurement shows the cost is negligible AND Glenn accepts that as the closure. |
| **Verification** | CI: both jobs green on head (`etl-tests` + `android-unit-tests`, `.github/workflows/ci.yml`), `MERGEABLE/CLEAN`, 0 `NoSuchFileException`; new unit tests for holder semantics (defaults-before-load, queued writes, load-then-read). Device leg (Moto G): cold start, first turn with persona context present, Settings persona edit round-trip; record in `docs/device-results/`. | CI: both jobs green on head, `MERGEABLE/CLEAN`, **0 `NoSuchFileException` in `android-unit-tests`** — that single number is the falsifier. One re-run allowed for the two known flakes only (`ModelDownloadManagerTest` cancel race, `AiSettingsTest` Maven-fetch); a second red run with the same signature means B is dead — stop. Device leg (Moto G): fresh install cold start + Clear Data cold start (the first-launch race window), confirm no crash, `files/persona/{soul,intent,memory}.md` seeded, first turn works; record in `docs/device-results/`. | CI green (docs-only + log line). Device leg: cold-start timing log showing persona init duration; if it exceeds ~5 ms, C is not closable on measurement alone — escalate to B or A. |

## 3. Recommendation

**Option B.** Reasons:

1. **It fixes the proven cause, not a symptom.** The root cause is a concrete race
   between two named code sites (§1.1); B removes one side of it. A and C both leave
   the sweep deleting `persona/*.tmp` in place — a latent first-launch device crash
   waiting for any future concurrent persona writer, not just this fix.
2. **Smallest diff, falsifiable in one CI run.** Two files, one deletion + one re-application
   of already-written code (`7ca1ebb` is on record as the shape). If the `android-unit-tests`
   job goes green with 0 `NoSuchFileException`, B is proven; if the same signature returns,
   B is dead and the next step is re-diagnosis, not another blind iteration.
3. **It matches the shipped precedent.** The P9 `deviceSpec` async+await pattern is the
   same shape and is green in every run; B extends it to the persona store once the
   deleter that broke it is gone.
4. **No product semantics change.** No defaults-before-load question, no consumer seam
   changes, no first-turn behavior change — nothing for Glenn to decide beyond the
   approach itself.

If B's CI still fails with `NoSuchFileException`, the fallback is A (with the
defaults-before-load semantics as a separate Glenn decision), or C if Glenn accepts
the measurement. Do NOT re-attempt the deferred pattern without the sweep change —
that is exactly the #198 failure, reproduced 3/3.

## 4. What NOT to do (carried from #198)

- Do NOT re-attempt the deferred pattern with the sweep untouched.
- Do NOT defer the `AiSettings` / DataStore first read — already IO-bridged (§0).
- Do NOT touch PR #198's branch or its behavioral commits; this spec is a new branch
  from live main. #198 stays open as the investigation record (or is closed unmerged
  on Glenn's call — not this spec's decision).
- Do NOT weaken or delete the `NoSuchFileException`-failing tests, and do NOT move the
  sweep to after the persona touch as a "fix" — that only re-orders the race; the
  deletion is what removes it.

## 5. Claims

- **Verified:** the sweep deletes `persona/*.tmp` (`LexiconDownloadManager.kt:169-171`);
  `atomicWrite` creates `<name>.tmp` then `Files.move(ATOMIC_MOVE)` (`PersonaMemoryStore.kt:103-113`);
  the deferred diff (`7ca1ebb`); the non-deferred order on main (sweep `:313` before first
  touch `:380`); v2 CI log run `48060849651` attempt 2 — 931 tests, 48 failed, all
  `NoSuchFileException at UnixException.java:92`, failing classes all
  `RuntimeEnvironment.getApplication()` consumers, `PersonaMemoryStoreTest` passing;
  v1 log run `48050058303` — 20 `NoSuchFileException`, partial-class failures;
  `AiSettings.load()` bridges `runBlocking(Dispatchers.IO)` (`AiSettings.kt:127,136`);
  no other persona deleter in the startup path (`LexiconRepository`, `SharedGgufStore` checked);
  CI has exactly two jobs, `etl-tests` + `android-unit-tests` (`.github/workflows/ci.yml`).
- **Assumed:** Robolectric gives each test method a fresh Application + fresh `filesDir`
  (consistent with the per-test failure pattern and the Turn-3 #187 record's "the test's
  Application is discarded"; not re-proven here). The `fd.sync()` window is what makes
  the race near-deterministic rather than rare (timing inference from the 48/48 and
  23/20/52/48 counts, not a measured trace).
- **Untested:** no option has been built or run — this spec is unimplemented; Option B's
  claim ("no second mechanism exists") is falsifiable only by its CI run; the device
  first-launch race has never been observed on hardware, only inferred from the code.

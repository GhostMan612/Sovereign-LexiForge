# JVM test-shuffle spec (S12) — Sovereign-LexiForge

**Date:** 8 Dec 2026 (Turn 2, T2-4). **Base:** main `06cd7b06` (re-verified live).
**Status:** SPEC ONLY — no code. **Decision:** Glenn's (route pick, below).
**Source:** laptop reconciliation spec §10.2 (S12 doc); W4 S12 row; TQ-m9 (C2 row);
`docs/qa/quarantine-process.md` §"Shuffled order (S12)".

## 1. What is already done (do not rebuild)

| Half | State on main `06cd7b06` | Evidence |
|---|---|---|
| S12 quarantine process | **Merged** | PR #142, "S12: quarantine process, ETL shuffle gate, Studio clock/random injection"; `docs/qa/quarantine-process.md` + `docs/qa/quarantine-log.md` on main |
| ETL shuffle gate | **Merged and verified** | `pytest-randomly==5.1.0` pinned in `etl/requirements-dev.txt` (S12 comment); shuffles the ETL suite on every CI run. Local verification recorded in the quarantine doc (7 Dec 2026): 187 ETL tests pass at seeds 1, 2, and 3, and unshuffled — the ETL suite is order-independent as of this writing |
| Clock / Random injection | **Merged** | PR #142: `StudioDao.pinWord` takes `random: Random = Random.Default`; `ensureMap` / `setBpm` / `pinWord` / `replaceLyrics` take `clock: Clock = Clock.systemUTC()`; `StudioDeterminismTest` replays exact coordinates and timestamps |
| M4 cancel-test determinism | **Already deterministic** | Recorded in the quarantine doc; `OpenAiCompatibleLlmProviderTest` M4 test uses a `MockWebServer` `Dispatcher` + `CountDownLatch`, no poll loop (hardened PR #71, TQ-M17) |

**Still open — this spec:** the **JVM shuffle proof only**. There is no shuffled JVM
run anywhere in CI.

## 2. The gap, verified live

- **JUnit 4.13.2** (`android/gradle/libs.versions.toml:28`;
  `junit = { group = "junit", name = "junit", version.ref = "junit" }`).
  JUnit 4's `MethodSorters` offers only `JVM` / `NAME_ASCENDING` / `DEFAULT` —
  **there is no random method sorter**. This is stated in
  `docs/qa/quarantine-process.md` §"Shuffled order (S12)": "A shuffled JVM run needs
  either a CI workflow step (Glenn-applies — the token 403s on workflow files) or a
  JUnit 5 migration; that is spec'd, not built here."
- **CI runs the JVM suite exactly once, unshuffled.** `.github/workflows/ci.yml`,
  job `android-unit-tests`: `./gradlew :app:testDebugUnitTest` (single invocation,
  no seed, no second run). An order-dependent JVM test therefore goes green on every
  run while silently depending on execution order.
- **No shuffle config exists.** Code search for `MethodSorter` repo-wide hits only
  `docs/qa/quarantine-process.md` (the statement above); there is no sorter, runner,
  or Gradle shuffle configuration in `android/`.
- **TQ-m9 (C2 row, still open)** records the same gap from the audit side: "no
  test-ordering/shuffle proof; Pack 9 `--randomly-seed=last` unusable as printed."
  The ETL half of that complaint is now fixed by `pytest-randomly`; the JVM half has
  no equivalent, and the Pack 9 `--randomly-seed=last` shape has no JVM analogue to
  print — this spec is what supplies it.
- **Adjacent, out of scope:** `ModelDownloadManagerTest` still uses `Thread.sleep`
  in JVM tests (recorded in the quarantine doc as the next determinism item). It is
  a determinism fix, not a shuffle fix; do not fold it into the shuffle PR.

## 3. Route A — Workflow step + seedable sorter (recommended first)

**Shape:** a CI workflow step that runs the JVM suite in a random order, with the
seed recorded in the run log so any failure is reproducible.

Because JUnit 4 has no random sorter, a workflow step **alone** cannot randomise
method order — it needs one small test-code companion (no production-code change):

1. **Seedable sorter (test code only, VM-buildable):** a `SeededMethodSorter`
   (extends `org.junit.runners.MethodSorters`-compatible `MethodSorter`) that
   shuffles methods with a seed read from a system property
   (e.g. `lexiforge.shuffle.seed`), plus the wiring that applies it to the suite
   (a suite-level runner or a Gradle `test { systemProperty ... }` entry — the
   builder picks the least-invasive wiring and records it in the PR).
   Default (no property set) = current behaviour, so local runs are unaffected.
2. **Workflow step (Glenn-applies — the token 403s on `.github/workflows/*`):**
   a second `android-unit-tests` invocation (or a second job) that runs
   `./gradlew :app:testDebugUnitTest -Dlexiforge.shuffle.seed=<seed>` with the seed
   derived from the CI run (e.g. the GitHub run number / attempt), **echoing the
   seed into the log before the run**. The unshuffled run stays as the first gate;
   the shuffled run is the second gate. Both must be green.
3. **Seed discipline:** the seed is printed by CI on every run; a failure is
   reproduced locally with the same seed (`-Dlexiforge.shuffle.seed=N`); the
   quarantine process (`docs/qa/quarantine-process.md`) governs what happens next —
   a failure that reproduces only under a shuffled order is a demonstrated flake
   and is quarantined with the seed in the log row, not silently re-run away.

**Costs / risks:** small test-code addition (one sorter class + wiring); the
workflow half needs Glenn's browser or a workflow-scoped token; two JVM runs
roughly doubles the `android-unit-tests` wall time (measure it on the first PR —
if it is slow, the shuffled run can move to a nightly schedule, but only with
Glenn's agreement, since a nightly shuffle stops gating PRs).

**What it proves:** that the JVM suite is order-independent *for the seed that
ran*. It does not prove order-independence for all seeds — that is inherent to
sampling, and is why the seed changes every run.

## 4. Route B — JUnit 5 migration

**Shape:** migrate the JVM test suite to JUnit 5 (Jupiter) and use its built-in
random ordering.

1. **Dependencies:** replace `libs.junit` (4.13.2) with `junit-jupiter` (+ the
   Vintage engine so existing JUnit 4 tests keep running unconverted during the
   migration, if the builder chooses a staged migration — otherwise convert all
   test files in one PR).
2. **Ordering:** `@TestMethodOrder(MethodOrderer.Random)` at suite/class level, or
   the equivalent `junit.jupiter.execution.order.random.seed` configuration property;
   seed from the CI run and log it, same discipline as Route A §3.
3. **Compatibility checks the migration PR must clear:** Robolectric
   (`testImplementation(libs.robolectric)` — JUnit 4 native; JUnit 5 support is
   version-gated, verify the pinned Robolectric version runs Jupiter tests before
   converting); Turbine / MockK / MockWebServer / `kotlinx-coroutines-test`
   (all Jupiter-compatible in current versions — verify pins, do not assume);
   the `testOptions.unitTests` Robolectric classpath block in
   `app/build.gradle.kts:111-114` (unchanged in shape, re-verified after migration).
4. **Scope control:** the migration is a test-framework change, not a test rewrite.
   No test's assertions change; any test that only passes under JUnit 4 is a bug
   found by the migration, not a reason to keep JUnit 4.

**Costs / risks:** the largest-scope option — touches the version catalog, the
Gradle test config, and (staged or not) every test file's imports; Robolectric is
the known risk (its JUnit 5 path is newer than its JUnit 4 path); a big-bang
conversion is a large diff to review. **Do not start Route B on a "maybe"** — it
is justified only by evidence from Route A (see §5).

## 5. Recommendation (not a decision)

**Route A first.** It is the smallest change that closes the actual gap (a
shuffled JVM run in CI), it needs no framework migration, and its test-code half
is VM-buildable now (only the workflow half is Glenn-applies). **Route B only if
Route A proves flaky-ordering value** — i.e. one of:

- shuffled runs repeatedly catch order-dependent tests (the shuffle is earning
  its keep and the per-seed sampling of Route A is the bottleneck), or
- the seedable-sorter wiring proves more fragile than the migration (e.g. the
  sorter cannot be applied suite-wide without per-class annotations, and the
  annotation churn approaches migration churn anyway), or
- a separate, independent reason to adopt JUnit 5 appears (parameterised-test
  ergonomics, parallel execution, etc. — none is on record today).

**The route decision is Glenn's.** This spec records the recommendation; the PR
that builds Route A must not present the route as decided, and must not start
Route B.

## 6. Acceptance criteria

1. CI runs the JVM suite twice per PR head: once unshuffled (current gate,
   unchanged) and once shuffled with a seed that changes every run.
2. The seed is printed in the CI log before the shuffled run, and the exact
   command to reproduce a failing order locally is documented in this spec's
   companion PR (or in `docs/qa/quarantine-process.md`, if the builder prefers
   one home for shuffle procedure).
3. A deliberately order-dependent test goes **red under shuffle and green
   unshuffled** (negative control — see §7), proving the gate can catch what it
   claims to catch.
4. The existing suite passes shuffled at ≥3 distinct seeds (mirroring the ETL
   verification: seeds 1, 2, 3 + unshuffled) before the PR merges; any failure
   found is fixed or quarantined per `docs/qa/quarantine-process.md`, not deleted
   silently.
5. No production code changes. No test's assertions change (Route A). Local runs
   without the seed property behave exactly as today.
6. Route B (if ever built) additionally clears: full suite green under Jupiter +
   Vintage (or fully converted), Robolectric legs green, and the same 3-seed
   shuffled verification.

## 7. Verification — how to prove ordering-flakiness is caught

1. **Negative control (required before merge):** write a temporary test that
   passes only when it runs after a specific other test (shared mutable static
   state, e.g. a companion-object flag set by test A and asserted by test B).
   Run the suite shuffled with the control present: it **must go red**. Remove
   the control, run again: green. The control test is deleted before merge (it
   is a probe, not a fixture) and the two runs are cited in the PR body by run
   id / seed. Without this control, a green shuffled run proves nothing — it
   could mean the suite is order-independent, or that the shuffle is not
   shuffling.
2. **Seed sampling:** the PR runs the shuffled suite at ≥3 distinct seeds
   (suggest 1, 2, 3, matching the ETL verification) plus the unshuffled run, and
   records the seeds + outcomes in the PR body.
3. **Ongoing proof:** every CI run logs its seed; any future order-dependent
   failure is reproducible from the logged seed and lands in
   `docs/qa/quarantine-log.md` with the seed, per the quarantine process. If a
   year of shuffled runs catches nothing, that is evidence the suite is
   order-independent — not evidence the shuffle is broken (the negative control
   already proved it works).
4. **What does NOT count as verification:** a single green shuffled run; a green
   run whose seed was not logged; re-running until green.

## 8. Out of scope / not decided here

- The route pick (Glenn's call).
- Whether the shuffled run gates every PR or runs nightly (Glenn's call if the
  wall-time cost forces the question; default is every PR).
- `ModelDownloadManagerTest` `Thread.sleep` removal (next determinism item, a
  separate PR).
- Any JUnit 5 migration work (Route B, gated on §5).
- The 14-day quarantine SLA is a proposal in the quarantine doc, not a rule Glenn
  set — this spec does not change it.

## 9. Sources

- Laptop reconciliation spec §10.2 (S12 doc): "JUnit 4 has no random
  `MethodSorters`; needs a workflow step or JUnit 5 migration (S12 doc)."
- W4 S12 row: process half merged in PR #142, shuffle proof still open.
- TQ-m9 (C2 row, still open in the C2 bulk backlog): no test-ordering/shuffle proof.
- `docs/qa/quarantine-process.md` §"Shuffled order (S12)" (read live on main
  `06cd7b06`).
- `android/gradle/libs.versions.toml:28` (JUnit 4.13.2), `.github/workflows/ci.yml`
  (`android-unit-tests` job, single unshuffled invocation), `etl/requirements-dev.txt`
  (`pytest-randomly==5.1.0`) — all read live on main `06cd7b06`.

## 10. B13 status (8 Dec 2026, C2-B12/B13 — the test-code half, landed)

**What landed (C2-B13):**

- `SeededOrderRunner` (`android/app/src/test/.../qa/SeededOrderRunner.kt`):
  a `BlockJUnit4ClassRunner` subclass overriding `computeTestMethods()`
  (protected — verified against junit-team/junit4 r4.13.2 source). No seed
  = the base order, untouched; `lexiforge.shuffle.seed` set = the methods
  shuffled with `kotlin.random.Random(seed)`, deterministic per seed.
  `TestClass.getAnnotatedMethods()` sorts with its own comparator before
  the override sees the list, so the no-seed path is bit-for-bit the
  current behaviour regardless of reflection order.
- `SeededOrderRunnerTest`: no-seed order == plain `BlockJUnit4ClassRunner`
  order; same seed == same order (a permutation of the base); seeds 1..6
  produce more than one order; a non-numeric seed is ignored like no seed.
- Plumbing: `app/build.gradle.kts` forwards `LEXIFORGE_SHUFFLE_SEED`
  into the `Test` tasks as `lexiforge.shuffle.seed` (empty = unset).
  `UnitTestOptions` has no `systemProperty` API, so this lives on the
  Gradle `Test` task, not in `testOptions`.

**What did NOT land — and why:**

- **No class is wired to the runner.** JUnit 4 has no suite-wide runner
  hook: the only application is per-class `@RunWith`, i.e. annotation
  churn across ~40 test classes, and the Robolectric classes already
  carry their own runner, so one annotation cannot cover the suite. That
  is exactly the §5 Route B trigger ("the sorter cannot be applied
  suite-wide without per-class annotations") — the wiring question is
  Glenn's route call, not something to settle by annotating half the
  suite in this PR.
- **No shuffle proof is claimed.** The negative control (§7.1) and the
  3-seed suite runs (§6.4) need a Gradle run with the seed set; this VM
  has no Android SDK/Gradle, and CI runs the suite once, unshuffled,
  until the workflow step (Glenn-applies, §3.2) sets
  `LEXIFORGE_SHUFFLE_SEED` per run. TQ-m9 stays OPEN until those runs
  exist. A green CI run on this PR proves the runner compiles and its
  own unit test passes — nothing about the suite's order-independence.
- **ETL half: closed.** `pytest-randomly==5.1.0` is in
  `etl/requirements-dev.txt` (PR #142); the `--randomly-seed=last`
  shape from Pack 9 works as printed on the ETL side. Only the JVM half
  is open.

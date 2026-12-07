# Quarantine process

A test that fails intermittently — passes on a re-run with no code
change — is a **flake**. A flake left in the suite trains everyone to
ignore red CI, so it gets quarantined: skipped in CI, tracked, and
fixed or deleted inside a deadline. This doc is the process (S12,
audit #5 §S12).

## When to quarantine

Quarantine a test only when it is a demonstrated flake:

- it failed, then passed on a re-run of the same head with no code
  change; or
- it fails only under a shuffled order (`--randomly-seed=N` reproduces
  it) or only on a specific runner (emulator / a CI worker), with the
  failure recorded in [quarantine-log.md](quarantine-log.md).

Do **not** quarantine a test that fails deterministically, or a test
whose failure you have not reproduced. A deterministic failure is a
bug — fix it, or say so in the PR.

## How to quarantine

- **JVM (JUnit 4):** `@Ignore("QUARANTINE: <symptom> — <issue>")` on
  the test. There is no quarantine annotation in JUnit 4; the
  `QUARANTINE:` prefix in the `@Ignore` reason is the marker, and it
  must name the tracking issue.
- **ETL (pytest):** `@pytest.mark.skip(reason="QUARANTINE: <symptom> — <issue>")`.
- Open (or reuse) a GitHub issue with the `quarantine` label: the
  symptom, the failing run / seed / log excerpt, and a link to the
  quarantined test. The issue number goes in the skip reason.
- Add a row to [quarantine-log.md](quarantine-log.md) the same day the
  test is quarantined.

A quarantined test stays skipped in CI. It must not be re-enabled by
deleting the marker without the fix that makes it pass.

## Owner, SLA, rerun cap

- **Owner:** the author of the PR that quarantined the test (or the
  area owner if the author is unavailable). The owner is named in the
  log row.
- **SLA (proposal, not a rule Glenn set):** 14 days from quarantine.
  Inside 14 days the test is fixed and re-enabled, or deleted with the
  reason recorded in the log and the issue closed. A quarantine that
  outlives 14 days is escalated, not silently renewed.
- **Rerun cap:** at most **3 re-runs** of a single CI invocation to
  confirm a flake. If it still fails after 3 re-runs it is not a flake
  — it is a failure, and it blocks the PR. Every re-run is logged in
  the flake record (run id, attempt, outcome).

## Record of flakes

[quarantine-log.md](quarantine-log.md) is the ledger: every flake,
whether quarantined or not, gets a row (date, test, symptom, run /
seed, reruns, owner, status). A flake that passed on re-run without
being quarantined is still recorded — the log is how the next
identical failure is recognised as the same flake instead of a new
mystery.

## Shuffled order (S12)

- **ETL:** `pytest-randomly` (pinned in
  `etl/requirements-dev.txt`) shuffles the suite on every CI run.
  Reproduce a failing order with `--randomly-seed=N`; disable for one
  run with `-p no:randomly`. Local verification (7 Dec 2026): 187 ETL
  tests pass at seeds 1, 2, and 3, and unshuffled — the suite is
  order-independent as of this writing.
- **JVM:** JUnit 4 has no random test-order sorter (`MethodSorters`
  offers only `JVM` / `NAME_ASCENDING` / `DEFAULT`), so there is no
  JVM shuffle in this PR. A shuffled JVM run needs either a CI
  workflow step (Glenn-applies — the token 403s on workflow files) or
  a JUnit 5 migration; that is spec'd, not built here.

## What this PR did not do

- **M4 cancel test** (audit #5 §S12 item 2): already deterministic —
  verified, not re-done. `OpenAiCompatibleLlmProviderTest`'s M4 test
  drives a `MockWebServer` `Dispatcher` with a `CountDownLatch` gate
  and `CompletableDeferred` callbacks, no poll loop, no real-time
  wait, and pins a single `CancellationException` (hardened in PR
  #71, TQ-M17).
- **Clock / Random injection** (item 4): done in this PR —
  `StudioDao.pinWord` takes `random: Random = Random.Default` and
  `ensureMap` / `setBpm` / `pinWord` / `replaceLyrics` take
  `clock: Clock = Clock.systemUTC()`; `StudioDeterminismTest` replays
  exact coordinates and timestamps. Production call sites are
  unchanged (defaults).
- **Remaining real-time wait:** `ModelDownloadManagerTest` still uses
  `Thread.sleep` in JVM tests. That is the next determinism item; it
  is out of this PR's scope and is listed here so it is not lost.

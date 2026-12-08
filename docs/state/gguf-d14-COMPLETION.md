# D14 missing-model scan + 2× free-space gate — COMPLETION

## Outcome
- **PR #159 MERGED** (squash merge commit `42a6aff3a1012434556237caad959f872ca7f55f`,
  merged 2026-12-07T23:11:33Z; main verified live at `42a6aff3`, parent `708d2f90`).
- Branch `gguf/d14-missing-model-scan` auto-deleted by GitHub on merge
  (explicit delete 422'd "Reference does not exist"; GET confirms 404 — prune satisfied).
- PR: 5 files, +296/−29, head `eecaef0b32a02b71a33be25dd9db39fdfa2faed4`.

## What was built (SPEC.md D14, Glenn's call 7 Dec 2026 ~16:50 CST)
- **D14 diff** — new pure module `ai/MissingModelScan.kt`: diffs the catalog
  (`GgufTier`) against the shared-folder inventory (folder listing +
  `models.json`, via `SharedGgufStore.scan()`). Missing = absent, or present
  with wrong size/hash. A file whose hash is unknown is NOT missing on hash
  grounds — size is the check, loader verifies SHA-256 before first load
  (D4/D8). Fit info from the spec §6 math (reused `ModelSuggester`).
- **Models screen** — Settings → Shared Model Folder: the missing list is
  shown alongside the suggestion with fit info per model (expected RAM,
  size, fits-this-device) and a Download button per model (D6 flow, never
  auto-download). The suggester's recommendation is highlighted (gold)
  when it is missing.
- **D6 free-space gate (SPEC §7)** — `requiredFreeMbFor` is now 2× the
  model size (LITE 982 / BALANCED 2,234 / PRO 4,210 MB). Supersedes the
  LA-M3 `max(1.5x, sizeMb + 250)` rule (741 / 1,676 / 3,158 MB): the shared
  path holds a full temp copy AND a full shared copy at install time.
  One rule for both download paths; the gate message already names the
  space needed and available — unchanged. 2× is a spec value (Glenn can
  change it; not changed in a PR).
- **Tests** — new `ai/MissingModelScanTest.kt` (12 pure JVM tests); the
  LA-M3 table test updated to the 2× table and the boundary test to 982 MB.

## CI
- Run 47940746396 on head `eecaef0b`, attempt 1: etl-tests success,
  android-unit-tests FAILURE — 678 tests, 29 failed, 1 skipped. All 29
  were `StudioDaoJvmTest` setup failures (`AssertionError` at
  `MavenArtifactFetcher.java:129`, caused by `IOException` at
  `HttpURLConnection.java:2059`) — the KNOWN transient Robolectric
  Maven-fetch infra flake (same signature as PR #147 attempt 1).
  Zero failures in `MissingModelScanTest` or `ModelDownloadManagerTest`.
- Attempt 2 (re-ran failed jobs, no code change): **both jobs success**.
- Merge: PR marked ready, squash-merged with `--match-head-commit`
  pinned to `eecaef0b` (note: `gh pr merge` has no `--expected-head-sha`
  flag — the correct flag is `--match-head-commit`; the first merge
  attempt failed cleanly on the unknown flag and merged nothing).

## Untested device legs (specced in the PR body for Glenn's Moto G)
- Models-screen rendering of the missing list; on-device free-space
  reading. Pure diff, fit math, and gate math are JVM-tested; the SAF
  scan feeding the diff is the same `scan()` covered by the hardened path.

## Work products
- `~/workspace/lexiforge-gguf-d14/` (push script, payloads, CI failure log,
  this note). Blobs verified against `git hash-object` at push time.

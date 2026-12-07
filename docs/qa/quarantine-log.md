# Quarantine log

Every flake gets a row here, whether it was quarantined or not — the
log is how the next identical failure is recognised as the same flake
instead of a new mystery. See
[quarantine-process.md](quarantine-process.md) for the process.

| Date | Test | Symptom | Run / seed | Reruns | Owner | Status |
|---|---|---|---|---|---|---|
| 2026-12-06 | `StudioDaoJvmTest` (23 tests) | `MavenArtifactFetcher.java:129` + `HttpURLConnection` IOException — Robolectric could not fetch artifacts, not a test failure | CI run 47738316340, attempt 1 (PR #139 PF-5) | 1 (failed jobs re-run, attempt 2: both jobs success, no code change) | B1b | Recorded, not quarantined — infrastructure flake, not a test defect |

No test is currently quarantined.

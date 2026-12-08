# Device-result log (TQ-P10 + QVV-P1)

Every hardware smoke run gets one JSON file per run, under `docs/qa/runs/`.
This is the repo's answer to book QA-M15 (device-result format; = TQ-M18 /
audit-#5 QA-M15) in the Testing & QA Masterbook v1.2, and the ledger S9
reads from.

## Shape — one file per run (Phase 3 override of v1.2 D15)

The v1.2 book names a single accumulating file,
`docs/qa/device_results.json`, and the v1.2 delta audit's coordinator decision
(D15) adopted that path as printed. Phase 3 Wave 1 **overrides the shape
only**: one JSON file per QA run, at the closeout D15 per-run path

```
docs/qa/runs/<date>_<sha>.json
```

- `<date>` is the UTC date of the run, `YYYY-MM-DD`.
- `<sha>` is the 7-character short SHA of the git commit under test
  (the full 40-character SHA goes in the `git_sha` field inside the file).

Rationale: two PRs appending to one JSON array conflict; one file per run
never conflicts and matches the repo's existing one-file-per-run practice
under `docs/benchmarks/`. The book's field list is adopted verbatim (below);
only the storage shape differs. Dissent from the v1.2 audit (QVV-T2
recommended one-file-per-run; the coordinator adopted the book path) is
recorded here and resolved in favour of one-file-per-run by this override.
If a second concurrent runner ever appears, revisit — the shape is a
workspace decision, not book text.

## Fields — the book's 8, in the book's order, then workspace extensions

Required, in this order (v1.2 book QA-M15 verbatim):

| # | Field | Type | Notes |
|---|-------|------|-------|
| 1 | `timestamp_utc` | string, ISO 8601 UTC | When the run happened. |
| 2 | `suite_name` | string | What ran (e.g. `"hardware-smoke"`, `"pre-tag-4-point-gate"`). |
| 3 | `device_model` | string | e.g. `"Moto G 2025"`, `"BLU B160V"`. |
| 4 | `android_api` | integer | e.g. `35`. |
| 5 | `git_sha` | string, full 40-char SHA | The commit under test. |
| 6 | `cold_start_ms` | integer or `null` | `null` when unmeasured — never faked. |
| 7 | `peak_rss_mb` | number or `null` | `null` when unmeasured — never faked. |
| 8 | `status` | enum | `pass` \| `fail` \| `flaky` \| `quarantined` (see below). |

Workspace extension fields (required for PR-merge runs, after the 8 above):

| Field | Type | Notes |
|-------|------|-------|
| `pr` | integer | PR number the run covers. |
| `build` | object | `{ "variant": "debug", "apk_sha256": "<hex>", "version_name": "0.1.0-alpha" }` |
| `checks` | array of `{ "name": "<leg>", "result": "pass\|fail" }` | Named legs run, one entry per leg. |
| `operator` | string | Who ran it. |

### `status` enum (workspace decision — the book states no enum)

`pass | fail | flaky | quarantined`, adopted from the v1.2 notes (D15).
Gloss (QVV-C6): `quarantined` records a test's disposition, not a run
outcome — a `quarantined` status means "the run's failure is a
known-quarantined test, not a fresh failure". A `flaky` run is fixed or
quarantined within 24 h (book QA-M15: "Fix or quarantine flakes within
24 h" — the 24 h number is book-cited for flakes only; the general rule
stays D13).

### Honest absence

`cold_start_ms` / `peak_rss_mb` are `0` or `null` when unmeasured — never
faked. An unrun leg is recorded as absent (no entry), not as a pass. A run
that was attempted and failed is an explicit `"status": "fail"` entry.

## Cadence — which runs get recorded (QVV-m1)

v1.2 dropped v1.1's "Record *every hardware smoke run*" phrasing, so the
cadence is a workspace rule stated here: **record every hardware smoke run**
— every device run performed for a PR merge decision, and every pre-tag
release smoke run. A merged PR after this log lands has a device-result
file or an explicit "not run" entry (in the PR, not faked into the log).

## Two-device runs — one object per device

One JSON object has one `device_model`. A run on two devices is two files
(same date, same SHA, one per device) — the book specifies neither a list
nor a split; this is the workspace rule.

## Coverage measurement (TQ-M15)

Unmeasured. No Kover or JaCoCo is wired in the Android build
(`android/app/build.gradle.kts` and `android/gradle/libs.versions.toml`
carry neither) and no coverage baseline exists anywhere in the repo.
The intended shape is the PF-7 ratchet (`docs/benchmarks/ratchet.md`):
measure first, floor at measured, raise per PR — the coverage half is
tracked as S11/TQ-P9, not in the ratchet doc itself. Wiring Kover is a
build-file change, not a docs change; this note records the gap so a
reader does not mistake the ratchet doc's benchmark floors for coverage.

## Backfill rule — no retroactive claims

No backfilled entries. The first JSON entry is the next real device run
after this log lands. PRs #10 / #26 (and #46 / #54) stay recorded as
"unrecorded; claim rests on CI + JVM only" unless Glenn re-runs them.

## Existing prose records — cross-linked, not migrated

The six existing `docs/benchmarks/*.md` records stay where they are (no
migration, no rewrite). They carry most of the log's fields in prose:

- `docs/benchmarks/moto_gguf_prefix.md` (Moto G `ZT4222BMWN`, 1 Dec)
- `docs/benchmarks/flow_phase1_devices.md` (Moto + BLU `7040016025040287`, 2–3 Dec)
- `docs/benchmarks/persona_device_verification.md` (branch `feat/mind-body-soul-persona`, base `d228096`, 3 Dec — PR #6)
- `docs/benchmarks/accordion_root_sync_devices.md` (base `ae61e60`, 4 Dec — PR #7)
- `docs/benchmarks/visual_asset_pack_devices.md`
- `docs/benchmarks/lexicon_queries.md` (desktop timings, 2 Dec — not a device run)

## Example

```json
{
  "timestamp_utc": "2026-12-06T20:00:00Z",
  "suite_name": "hardware-smoke",
  "device_model": "Moto G 2025",
  "android_api": 35,
  "git_sha": "af315c40d4e8b67559ee5dcdae01bea26b90d8d7",
  "cold_start_ms": null,
  "peak_rss_mb": null,
  "status": "pass",
  "pr": 78,
  "build": {
    "variant": "debug",
    "apk_sha256": "<sha256 of the APK>",
    "version_name": "0.1.0-alpha"
  },
  "checks": [
    { "name": "cold-start", "result": "pass" },
    { "name": "deep-link --es word vigilant", "result": "pass" },
    { "name": "logcat FATAL grep", "result": "pass" },
    { "name": "screencap", "result": "pass" }
  ],
  "operator": "Glenn"
}
```

File name for that example: `docs/qa/runs/2026-12-06_af315c4.json`.

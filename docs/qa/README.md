# Device-result log

One JSON file per QA run, under `docs/qa/runs/`. This log is the device
leg's answer to audit #5 QA-M15 / book QA-M15 (testing-QA v1.2): device
evidence is the only leg that can catch the defects the JVM suite
structurally cannot (rotation-aborts-download, state loss, wrong-SQL
passing mocks), and until this log existed there was nowhere standard for
a device run to land.

## Shape (per-run files — overrides the book's single-file shape)

The book (v1.2) names `docs/qa/device_results.json`, one accumulating
file. This repo uses **one file per run** instead — closeout decision D15
(per-run path), because two PRs appending to one JSON array conflict on
every merge, while one-file-per-run matches the repo's existing practice
under `docs/benchmarks/` and never conflicts. Field content is the book's
verbatim: the 8 fields below, in the book's order.

- Filename: `docs/qa/runs/<date>_<sha>.json`
  - `<date>`: UTC date of the run, `YYYY-MM-DD`.
  - `<sha>`: short SHA of the tested head.
- One file per run, one JSON object per file. A **two-device run** produces
  **one file per device** (one object has one `device_model`): append
  `_<device>` to the filename, e.g.
  `2026-12-06_abc1234_moto-g-2025.json` /
  `2026-12-06_abc1234_blu-b160v.json`.
- Known devices: Moto G 2025 (`ZT4222BMWN`), BLU B160V
  (`7040016025040287`).

## Fields (book order, v1.2 verbatim)

| # | Field | Type | Notes |
|---|-------|------|-------|
| 1 | `timestamp_utc` | string | ISO 8601 UTC, e.g. `2026-12-06T14:00:00Z` |
| 2 | `suite_name` | string | Named leg, e.g. `device-smoke-4pt` |
| 3 | `device_model` | string | e.g. `Moto G 2025` |
| 4 | `android_api` | integer | e.g. `35` |
| 5 | `git_sha` | string | Full SHA of the tested head |
| 6 | `cold_start_ms` | integer or `null` | `null` when unmeasured — never faked |
| 7 | `peak_rss_mb` | number or `null` | `null` when unmeasured — never faked |
| 8 | `status` | string | `pass` \| `fail` \| `flaky` \| `quarantined` |

Format example (not a record — do not copy as one):

```json
{
  "timestamp_utc": "2026-12-06T14:00:00Z",
  "suite_name": "device-smoke-4pt",
  "device_model": "Moto G 2025",
  "android_api": 35,
  "git_sha": "<full-sha-of-tested-head>",
  "cold_start_ms": null,
  "peak_rss_mb": null,
  "status": "pass"
}
```

## Rules

- **Append-only.** Never edit a recorded run file. A corrected entry is a
  new file — same base name plus `-r2`, `-r3`, … — and the original stays.
- **Honest absence.** `cold_start_ms` / `peak_rss_mb` are `null` when
  unmeasured — never faked, never `0`-filled to look measured. A run that
  was attempted and failed is recorded with `"status": "fail"`; a leg that
  was never run is recorded as absent, not as a pass.
- **Cadence — every hardware smoke run is recorded.** v1.2 dropped v1.1's
  "record every hardware smoke run" wording, so this log states the rule
  explicitly as a workspace rule: every hardware smoke run gets a file,
  pass or fail.
- **No backfill, no retroactive claims.** The first JSON entry is the next
  real device run after this log lands. Pre-log merges stay "unrecorded;
  claim rests on CI + JVM only" unless Glenn re-runs them — including PRs
  #10 (M2/M3 post-fix re-run), #26 (M4 concurrent-generation run), #46,
  and #54.
- **Existing prose records are cross-linked, not migrated.** The six
  records under `docs/benchmarks/` already carry most of these fields and
  stay where they are:
  - `accordion_root_sync_devices.md`, `flow_phase1_devices.md`,
    `moto_gguf_prefix.md`, `persona_device_verification.md`,
    `visual_asset_pack_devices.md` (device runs)
  - `lexicon_queries.md` (desktop ETL capture — not a device run, not
    applicable to this format)

## Sources

- Testing-QA 10-pack audit: TQ-M18, plan TQ-P10 (log + PR-template
  checkbox; backfill rule).
- Testing-QA v1.2 delta audit: QVV-P1 (creation half — this log; the
  8-field format, the enum, the append-only / honest-absence /
  one-object-per-device rules), D15 (per-run file shape, overriding the
  book's single accumulating file).
- Audit #5 QA-M15 (cited, not re-derived).

# `docs/qa/runs/` — one JSON file per QA run

One file per device run: `docs/qa/runs/<date>_<sha>.json` (UTC date +
short SHA of the tested head). Two-device runs produce one file per device
(`_<device>` suffix). See `../README.md` for the 8-field format, the
`pass | fail | flaky | quarantined` enum, and the append-only,
honest-absence, cadence, and no-backfill rules.

The first JSON entry is the next real device run after the log lands —
nothing here is backfilled.

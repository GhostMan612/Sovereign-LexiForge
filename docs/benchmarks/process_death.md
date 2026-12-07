# Process-Death Record (R4, closes X-M9; folds into S9)

Leg written down in `docs/05_DEVICE_QA_AND_RUNBOOK.md` ("Process-Death Leg —
`am kill` + Rotation"). This file is the record: one row per run, device, build
variant. **Do not invent a result** — record what the device actually does.

## Status: NOT YET RUN

No device run has been recorded. The first run is Glenn-side (Moto G
`ZT4222BMWN`, package `com.sovereign.lexiforge`).

## Runs

| Date | Device | Build | `am kill`: same word? | `am kill`: same tab? | Orb state on return | Pronoun ("this word") resolves to | Rotation: same tab? | Rotation: orb open? | Rotation: splash re-shown? | Pass / fail |
|------|--------|-------|------------------------|----------------------|---------------------|-----------------------------------|---------------------|---------------------|----------------------------|-------------|
| — | — | — | not run | not run | not run | not run | not run | not run | not run | NOT RUN |

## Expected behaviour

- **Pre-P4:** `am kill` returns to the Word of the Day, not the word that was
  open; rotation resets to the Dossier tab and re-shows the splash. That is
  the known-broken baseline — record it as such, it is not a surprise.
- **Post-P4 (P4 done only when this leg passes):** same word, same tab, orb
  state as left; no splash re-show on rotation; pronoun resolution recovers
  to the user's word, not WOTD.

# Smoke-gate checklist (S9)

The four-point hardware smoke gate, run by Glenn on the Moto G (serial
`ZT4222BMWN`, package `com.sovereign.lexiforge`) — or the BLU B160V where
noted — after any PR that touches device-observable behaviour. The scripted
half is `tools/smoke.sh`; this checklist is the operator half. **Rotation
is first**: it is the leg with two known open defects (K3 download-abort,
K4 state loss) and one merged-but-unverified fix (PR #19 auto-fit), and the
leg with zero coverage in any form before S9 (T4-M4).

Run the script first, then work this list. Record every result in
[`docs/benchmarks/device_results.md`](../benchmarks/device_results.md) (one
row per PR) and, for the `am kill` / rotation legs, in
[`docs/benchmarks/process_death.md`](../benchmarks/process_death.md).
**Do not invent a result** — "not run" is a real entry; a recorded failure
is worth more than an assumed pass.

## 0. Scripted half — `tools/smoke.sh`

```sh
# From the repo root, after building the debug APK:
cd android && ./gradlew :app:assembleDebug && cd ..
tools/smoke.sh android/app/build/outputs/apk/debug/app-debug.apk
# Already installed and you only want the legs: SKIP_INSTALL=1 tools/smoke.sh <apk>
# BLU instead of Moto G: SERIAL=7040016025040287 tools/smoke.sh <apk>
```

The script runs four legs and fails loudly on any FATAL: (1) cold start
(force-stop → install → `am start -W` with `--es word vigilant`, TTFD
readiness poll, 60 s deadline), (2) rotation (no FATAL, same PID, no
splash re-show), (3) `am kill` relaunch (R4), (4) background return (same
PID, no FATAL). What only eyes can confirm is printed as an OPERATOR
checkpoint — the script never claims a visual result it did not observe.

## 1. Rotation (first — do this leg before the others)

Automated part: script leg 2 (rotate to landscape and back via
`settings put system user_rotation`, auto-rotate restored on exit).

Operator checks, after the script rotates and restores:

- [ ] Same tab as before the rotation (Dossier / Mind Map / Settings /
      whichever was open — not reset to Dossier).
- [ ] Same word in the dossier (not the Word of the Day).
- [ ] Orb open/closed state as left; Settings sheet open/closed as left.
- [ ] Splash does **not** re-show.

Code footing (verified at main `70c994e`): chrome state is
`rememberSaveable` (`MainActivity.kt:216-223`), so rotation *should*
preserve it — P4 landed in code. If any item above fails, P4 is not done
on device: record the failure, do not explain it away. Full manual
steps (including the Settings-open variant) are in the runbook,
[`05_DEVICE_QA_AND_RUNBOOK.md`](../05_DEVICE_QA_AND_RUNBOOK.md)
("Process-Death Leg — `am kill` + Rotation").

## 2. Cold start

Automated part: script leg 1. Operator checks:

- [ ] First frame arrives; `am start -W` `TotalTime` and the `TTFD:` log
      line (`LexiForgeStartup`) are recorded in the ledger — first-run
      (asset copy + `quick_check`) recorded separately from warm start.
      There is no TTFD budget yet; the first measured number is the floor
      a future budget ratchets from.
- [ ] No FATAL / `AndroidRuntime` / `UnsatisfiedLinkError` /
      `SQLiteException` in logcat after launch.

## 3. Offline (airplane mode — manual, never scripted)

Do **not** script airplane-mode toggling: it would cut the phone's
connectivity from a script. Manual leg:

- [ ] Airplane mode on → launch → dossier loads from the local lexicon,
      splash gate works offline, default path makes no network call.
- [ ] First-run corner: with no bundled asset present, the splash
      Download path needs network — note whether it fails cleanly.
- [ ] Airplane mode off again before the next leg.

## 4. Background return + `am kill` (R4)

Automated part: script legs 3 and 4. Operator checks (record in
`benchmarks/process_death.md`, one row per run):

- [ ] `am kill` relaunch: same word? same tab? orb state as left?
      Pronoun ("this word") resolves to the user's word or to WOTD?
- [ ] Background return (Home, wait, relaunch): same word/tab, process
      alive, no FATAL.

Code footing (verified at main `70c994e`): `DossierViewModel.init`
restores the saved word from `SavedStateHandle` *before* the
`loadWordOfTheDay()` call (`DossierViewModel.kt:125-127`), and chrome
state is `rememberSaveable` — so the post-P4 expectation is same word,
same tab. The pre-P4 WOTD fallback is the known-broken baseline, recorded
in `process_death.md` as history; a WOTD fallback on a current build is a
failure, not the baseline. P4 is not done until this leg passes on device.
Full manual steps are in the runbook ("Process-Death Leg").

## Recording a run

- Ledger: `docs/benchmarks/device_results.md` — one row per merged PR
  that touches device-observable behaviour (PR, head SHA, device(s),
  checks run, pass/fail, logcat/screenshot links). A row with no linked
  record is marked "no record in repo".
- Per-run JSON: `docs/qa/runs/<date>_<sha>.json` (TQ-P10 shape:
  `pass|fail|flaky|quarantined`) — one file per run.
- PR bodies for device-touching PRs carry a "Device checks" section with
  pass/fail per leg, or an explicit "no device check — JVM/CI only" line.

## Not covered by this gate

- Emulator leg (T4 R3): sequenced after P2 — workflow edit needs Glenn's
  browser. Record observed minutes-per-run before anyone proposes making
  it required (2,000 min/month cap).
- AU-P2 audio measurement legs (STT/TTS/metronome/RSS): manual legs in
  the runbook, not in `smoke.sh`.
- Release-variant gate (S8/P2): the release job and signing config are
  still open; `smoke.sh` tests the debug APK until P2 lands.

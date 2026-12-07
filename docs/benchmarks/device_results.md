# Device results ledger (S9)

One row per merged PR that touches device-observable behaviour: PR, head
SHA, device(s), checks run, pass/fail, logcat/screenshot links. **No row
claims a result without a linked record** — "no record in repo" means
exactly that; Glenn may have run checks whose results live only in chat.
Do not invent results.

Method (audit #5, track-q4 §1.3, verified 5 Dec 2026): searched the repo
for device evidence per PR — `docs/benchmarks/*.md`, CHANGELOG.md, and
`git log`. The #1–#31 table below is transcribed from that audit; the
post-audit section extends it with what landed since, verified the same
way (commits touching `docs/benchmarks/` since 5 Dec 2026).

Devices on record: Moto G 2025, serial `ZT4222BMWN`, Android 16 (SDK 36),
`arm64-v8a`; BLU B160V, serial `7040016025040287`, Android 14. The BLU has
no usable on-device GGUF model (seed lexicon + `dummy-test.gguf` only), so
every ONBOARD_GGUF device check is effectively Moto-only.

## Merged PRs #1–#31 (audit #5, 5 Dec 2026)

| PR | Subject (squash commit) | Device record in repo? |
|---|---|---|
| #1 | Smart Voice Orb + Syllables (`c53140a`) | **NO.** CHANGELOG.md:22 states it explicitly: "No device verification yet (Glenn-side)." |
| #2 | Deterministic case/POS dedup (`bdb3b38`) | **No record.** Pure query logic; no device doc. |
| #3 | Startup UX polish + full 933k lexicon tier (`55cdf5e`) | **No record.** |
| #4 | STT error-11 recovery + orb chip wrap + Dossier read-aloud (`ded9baf`) | **No record for the merged PR.** Adjacent pre-merge evidence only (Dec-1 BLU check, CHANGELOG.md:30). |
| #5 | Flow Engine Phase 1 (`d228096`) | **YES.** [`flow_phase1_devices.md`](flow_phase1_devices.md) (Dec 2–3): Moto + BLU checks, metronome/spit-flow, screenshots `flow_chopper_moto/blu.png`. |
| #6 | Mind, Body & Soul persona (`ae61e60`) | **YES.** [`persona_device_verification.md`](persona_device_verification.md) (2026-12-03): Moto + BLU, on-device turns, screenshots. |
| #7 | Accordion Mind Map + Root Map sync (`581c27a`) | **YES.** [`accordion_root_sync_devices.md`](accordion_root_sync_devices.md) (2026-12-04): Moto + BLU check tables, cold-start dossier/roots, drag, screenshots. |
| #8 | Voice-output JVM tests, M16/m48 (`39e2826`) | **No record.** JVM tests only; the `soundItOut(emptyList())` device leg (logcat `Log.w`) was never recorded. |
| #9 | StudioViewModel Flow/metronome tests, M17 (`d7cbae9`) | **No record.** JVM tests only. |
| #10 | Orb grounding guard + speak dedup, M1/M2/M3 (`259e6e4`) | **No record — and the gap is load-bearing.** Wave-2 specs §7.1 required the M2/M3 device check **before** PR-BC merged and a repeat after; neither run is recorded anywhere in the repo. |
| #11 | Docs reconciliation, M19/M20 (`43982d3`) | N/A — docs-only. |
| #12 | Syllable repair + null-syl guard, m20/m21 (`4de994f`) | **No record.** ETL + one-line Kotlin; no device confirmation that `lookup_word` no longer emits "null syl" on-device. |
| #13 | GGUF tier switch applies, M5/m14 (`88b9048`) | **No record.** The fix is specifically about behaviour without restart — a device-only observable — with no recorded run. |
| #14 | Dossier reverse-search fallback, M7 (`3ec1b66`) | **No record.** |
| #15 | `pie_roots` validation + FTS/coverage checks, M10/m26 (`62a674f`) | **No record.** Validation-gate behaviour on-device (e.g. a corrupt download being rejected) unrecorded. |
| #16 | Splash failure path, M6/m12/m39 (`b588be2`) | **No record.** The Download/dismiss-to-Settings path can only be exercised on-device (needs a failing lexicon) — no recorded run. |
| #17 | Root Map active-word sync, M8/m16/m51 (`f434c9b`) | **No record.** |
| #18 | Compose perf, M12/M13/m40/m41/m46 (`d35c313`) | **No record.** Perf claims have no device measurement; P12 instrumentation does not exist. |
| #19 | Root Map auto-fit + orb overlay scroll, M14/m45 (`8046f75`) | **No record.** Deep-chain pan/zoom + long-reply scroll are device-only observables. |
| #20 | Bundled-asset validation + schema versioning, M11 (`7c37ffc`) | **No record.** |
| #21 | Dead-code deletion, m1–m8/m10 (`16fc9ba`) | **No record** (deletion-only; lowest device relevance in the wave). Note: main **was** broken at this head (`16fc9ba` — `installedModels()` missing, compile fails) and was fixed by forward-fix PR #25, never a revert. |
| #22 | Asset Pack 13, visual assets + theme (`7c0f41d`) | **No record.** Theme/font rendering on-device unrecorded. |
| #23 | Audio lifecycle minors, PR-O | **Merged 6 Dec 2026 as `1aaee61`. No record.** Still-open draft at audit time; its device checks (wave-2 §7.4–7.6) are still pending. |
| #24 | Kotlin handbooks docs | **Merged 6 Dec 2026. N/A — docs-only.** Still-open draft at audit time. |
| #25 | Restore `installedModels()`, m2 fix (`1f23eed`) | **No record.** Forward-fix for the broken main at `16fc9ba`; no recorded device run confirming the splash path compiles/loads on-device after the fix. |
| #26 | M4 cancellable/serialised generation, Kotlin side (`a9154ed`) | **No record — and the gap is load-bearing.** Wave-2 §7.5 (concurrent generation: stall, not crash; Home stops TTS) has no recorded run on either device. |
| #27 | M9 fast-path intents (`998d41c`) | **No record.** |
| #28 | M22 SplashScreen API (`0f39935`) | **No record.** Splash handoff behaviour on-device unrecorded. |
| #29 | m9 corrupt-mode notice (`f353a23`) | **No record.** Notice wording/appearance is device-only. |
| #30 | m22 DELETE-mode journal decision docs (`616f0d0`) | N/A — docs-only. |
| #31 | m24 journal-mode assert + push validation (`269d193`) | **No record.** `push_lexicon.py` validation is script-side (verified in code); no recorded on-device push run using it. |

**Summary of #1–#31:** recorded device results exist for **3 of 31 merged
PRs** (#5, #6, #7 — all pre-wave-1, all with `docs/benchmarks/*` files
dated Dec 2–4). **No record in repo for 24 merged PRs** (#1–#4, #8–#10,
#12–#22, #25–#29, #31), of which #10 and #26 are load-bearing (their
fixes cannot be confirmed without the device runs the wave-2 spec
explicitly required). Docs-only PRs (#11, #30, #24) are N/A.

## Merged PRs after the audit (#32–#140)

Verified the same way (commits touching `docs/benchmarks/` since
5 Dec 2026, plus the per-PR record search): exactly **one** post-audit
merged PR has a recorded device result.

| PR | Subject | Device record in repo? |
|---|---|---|
| #45 | feat: complete visual assets and stabilize HTTP cancellation checks | **YES.** [`visual_asset_pack_devices.md`](visual_asset_pack_devices.md) (2026-12-05, commit `c7c3104`): Moto + BLU visual checks (adaptive icon, splash, parchment theme, font-license viewer, parchment preference read back after force-stop), APK SHA-256 `6ca0e812…`, 8 screenshots. |
| #32–#44, #46–#140 (all other merged PRs in the range) | — | **No record in repo as of this ledger.** The `docs/benchmarks/` touches since 5 Dec were procedure/runbook updates, not per-PR device results: PF-5 baseline-profile runbook (#139), S5 lexicon-queries doc fix (#136), PF-7 ratchet doc (#131), AU-P2 audio measurement pack (#127), R4 process-death record template — **NOT YET RUN** (#115), PF-2 cache-size runbook (#94), LA-P1 caveat note on the GGUF prefix benchmark (#67, no re-measurement). |

## Going forward (S9 gate)

- Run `tools/smoke.sh` + [`docs/qa/smoke-gate-checklist.md`](../qa/smoke-gate-checklist.md)
  for every PR that touches device-observable behaviour; add one row here
  per PR (PR, head SHA, device(s), checks run, pass/fail, logcat/screenshot
  links).
- Per-run JSON goes in `docs/qa/runs/<date>_<sha>.json` (TQ-P10 shape:
  `pass|fail|flaky|quarantined`).
- The `am kill` / rotation legs have their own record file:
  [`process_death.md`](process_death.md) — first run still **NOT YET RUN**
  as of this ledger; P4 is not done until that leg passes on device.
- PR bodies for device-touching PRs carry a "Device checks" section with
  pass/fail per leg, or an explicit "no device check — JVM/CI only" line.

# REPO_STATE — Sovereign-LexiForge (snapshot 6 Dec 2026)

Offline Android etymology app (Kotlin, GGUF local-AI engine, ETL-built
lexicon). Snapshot taken 6 Dec 2026 from live GitHub state.

## Head
- **Main:** `e3191d8` — "Merge pull request #54 from
  GhostMan612/fix/pre-release-hardening" (5 Dec 2026).
  PR #54: "fix(hardening): close pre-release silent-failure traps"
  (32 files, +976/-108).
- **Default branch:** `main`.

## Open pull requests: 33 — all DRAFT, none merged
All 33 open PRs are drafts. Zero open code PRs are ready to merge
without Glenn's call; Glenn is the sole merge authority.

### Handbook 10-packs (docs-only drafts)
| PR | Handbook |
|----|----------|
| #24 | Kotlin Android (4-pack → 10-Pack Masterbook) |
| #32 | Android Graphics 10-Pack + Git / CI-CD 10-Pack |
| #33 | QA master handbook |
| #34 | Performance Profiling 10-Pack |
| #35 | MCP Servers & Agent Orchestration 10-Pack |
| #38 | Android Gradle KTS / NDK / 16 KB 10-Pack |
| #39 | Android Audio / Oboe / Whisper 10-Pack |
| #40 | Offline KG / sqlite-vec / ETL 10-Pack |
| #41 | SQL / SQLite 10-Pack |
| #42 | Testing / QA 10-Pack (v1.2 Patched) |
| #43 | Android Security Hardening 10-Pack |
| #44 | Local AI 10-Pack |
| #47 | Play Billing & Store Release 10-Pack |
| #48 | OSINT / Entity / GEDCOM 10-Pack (v1.1 Patched) |
| #49 | Offline Document Publishing 10-Pack |
| #50 | OSS Licensing / Compliance / SBOM 10-Pack (v1.1 Patched) |
| #51 | Multimedia / MediaStore / FFmpeg / Whisper 10-Pack |
| #52 | MCP Tool Bridges / Multiagent 10-Pack |
| #53 | Android Background / Sensors / Thermal 10-Pack (v1.1 Patched) |
| #55 | Flutter Play Billing / RTDN / Integrity / PAD 10-Pack (v1.1 Patched) |
| #56 | Offline Backup / Restore / Encrypted Portability 10-Pack |

### Code / fix drafts (from the deep sweep and audits)
| PR | Work |
|----|------|
| #23 | Audio lifecycle minors (focus pause/resume, ducking, STT + pacing) |
| #36 | MC-1: ToolSpec schema hardening + schema-validation suite |
| #37 | PF-1: trace slices + `<profileable>` + Perfetto runbook |
| #57 | SW-P4: ETL environment honesty |
| #58 | SW-K1/K2: keyed generation cancel (JNI) |
| #59 | SW-P3: lexicon fingerprint forward-compat |
| #60 | SW-J1: quarantine honesty |
| #61 | SW-L2: verify GGUF model sideload end-to-end |
| #62 | SW-j4/j5: dedup in-flight lexicon downloads + Cancel |
| #63 | SW-P7 + SW-P9: dossier error surfacing + small silent-failure batch |
| #64 | SW-k3/P8: stream GGUF SHA-256 during write loop |
| #65 | SW-l3–l8: count and report silent ETL drops |
| #66 | SW-P11: studio silent-failure batch |
| #67 | LA-P1: `n_threads` = performance cores via cpufreq detector |

## Open issues: 0
No open issues at snapshot time.

## Key open decisions (from the audit program, NOT RECONCILED)
- **Masterbook closeout (6 Dec 2026)** — see
  `docs/decisions/masterbook-closeout-2026-12-06.md`. Repo-relevant:
  Flutter D1/C9 (C9 parked until the D1 monetize product call),
  QA D15 (one JSON file per QA run at
  `docs/qa/runs/<date>_<sha>.json`; status
  `pass | fail | flaky | quarantined`), Federal D11 short-load note.
- **Audits #4–#14 NOT RECONCILED**, no green light. Headlines:
  K1 16 KB alignment at risk (NDK r27; Play blocks API 35+ updates
  from 1 Feb 2027); SE-M1 native-code hardening; X-M1 uninstall
  destroys all user data, no export/backup; QA-M12 main not
  branch-protected; SQ-M1 `ROW_NUMBER()` unsafe on minSdk 26
  (SQLite 3.18, window functions need 3.25).
- **Audit #15 (Local AI 10-pack lens)** NOT RECONCILED — 0 blockers,
  5 majors / 12 minors. LA-M1 `n_threads=4` vs Dimensity 6300's
  2 performance cores (fix drafted as PR #67); LA-M2 no Range resume
  by design; LA-M3 free-space rule weaker than 1.5x.
- **Audit #16 (Offline Document Publishing lens)** NOT RECONCILED —
  0 blockers, 4 majors / 10 minors. DP-M1 release `.gz` written
  before verification, non-atomically; DP-M2 build writes directly
  to the final `.db` path; no `integrity_check` gate, no SHA-256
  manifest on the ETL output.
- **Audits #29/#30 (delta audits, 6 Dec 2026)** — placed in this
  snapshot as `docs/testing-qa-v12-delta-audit-2026-12-06.md` (#29)
  and `docs/flutter-play-billing-v11-delta-audit-2026-12-06.md` (#30).
- **SE-P1 closed by PR #54** — GGUF downloads now have SHA-256
  verification (ModelCatalog per-tier `expectedSha256`, enforced in
  ModelDownloadManager before the atomic move).
- **PR #36 (MC-1) and #37 (PF-1)** are CI-green and MERGEABLE — merge
  is Glenn's call.
- **PR #23 (O audio lifecycle)** rebase blocked by execution-risk
  flag; needs Glenn's go-ahead.

## Live catches (open, not attempted in this snapshot)
- The deep sweep's branches and work are off-limits to this snapshot;
  the running deep sweep was not disturbed.
- Local clone main stays at `20a91db`; remote main is `e3191d8`.
  No fetch/pull was run for this snapshot (no-fetch method).

## Snapshot
- **Date:** 6 Dec 2026
- **Placed by:** PR "docs(knowledge-base): closeout decisions + repo
  state snapshot (2026-12-06)", branch
  `docs/knowledge-base-2026-12-06`, off `origin/main` (`e3191d8`).

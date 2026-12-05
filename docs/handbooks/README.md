# QA Master Handbook (Dec 2026)

Reference set handed over by Glenn, 4 Dec 2026. Keep in repo so any agent working the app or its tests can read the same source.

- `qa_master_handbook_5_wxwl.pdf` — Testing & QA master set, all 4 packs (test pyramid/unit/doubles, integration/contract/DB/API, E2E/Compose UI/ADB/CI gates, capstone)

Fit: K2 (CI never builds a minified release) → Pack 3 lintVitalRelease; K4/K5/K7 StateFlow gaps → Pack 2 Turbine; M16 soundItOut → Pack 1 Fake + observable outputs. Note: QA Pack 3 §4 YAML pins actions by tag (@v4), contradicting the Git/CI-CD notes' Pack 3 rule (full 40-char SHA pins) — resolved in favor of SHA pins. --cov-fail-under=80 is aspirational, not a drop-in — ratchet, don't impose. Template C and the YAML starter write .github/workflows/ci.yml — blocked from this VM (token scope), draft-from-here / Glenn-applies-it.

Working notes (tuned to this repo): `~/workspace/research_notes/qa-master-handbook-notes.md` on Phoenix's side.

Note: the Kotlin Android handbook set lives on sibling branch `docs/handbooks-kotlin-android-2026-12-04` (PR #24) and the Graphics + Git/CI-CD sets on `docs/handbooks-android-gfx-git-cicd-2026-12-04` (PR #32) — if any land together, the README.md files need a one-line merge.

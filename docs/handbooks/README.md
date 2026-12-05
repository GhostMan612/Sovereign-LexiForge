# Android Graphics + Git/CI-CD Master Handbooks (Dec 2026)

Reference sets handed over by Glenn, 4 Dec 2026. Keep in repo so any agent working the app or its CI can read the same source.

- `android_gfx_master_handbook_1_x5sh.pdf` — Android Graphics & Motion master set, all 4 packs (Filament PBR, Lottie/DotLottie, Compose Canvas + AGSL, capstone)
- `git_cicd_master_handbook_2_xwvx.pdf` — Git/CI-CD master set, all 4 packs (Git rescue + gh CLI, Actions core/matrix/caching, security/OIDC/releases, capstone)

Fit: Pack 3 of the graphics set is this repo's core (Mind Map canvas, Voice Orb glow, Flow Engine waveform/meters); Packs 1–2 are orb alternatives (Filament 3D orb, Lottie orb). The CI/CD set is the pack that fills the gap the Docker notes left open — it covers Actions, but note the workflow-scope limit: every template writes .github/workflows/*, which this VM's token cannot touch, so workflow changes are draft-from-here / Glenn-applies-it.

Working notes (tuned to this repo): `~/workspace/research_notes/android-gfx-master-handbook-notes.md` and `~/workspace/research_notes/git-cicd-master-handbook-notes.md` on Phoenix's side.

Note: the Kotlin Android handbook set lives on sibling branch `docs/handbooks-kotlin-android-2026-12-04` (PR #24) — if both land, the two README.md files need a one-line merge.

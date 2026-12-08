# State handoff — Sovereign-LexiForge (docs/state/)

VM-side state passed to the remote repo so a laptop agent can `git pull`
and know where everything stands, without re-deriving it from the workspace.
Placed 7 Dec 2026 ~18:50 CST as a single draft PR (do not merge) under the
fleet state handoff (Glenn, 7 Dec ~18:18 CST). Base: main `37f9cd65`.

## How to use this directory
1. `REPO_STATE.md` — the refreshed repo state (head, pins, open PRs, decisions, backlog). Start here.
2. `laptop-reconciliation-spec-2026-12-05.md` — §10 addendum: device legs, laptop-only builds, workflow applies, Glenn's decisions, next-wave backlog.
3. `adversarial-deep-audit-2026-12-05.md` — the deep sweep verdict (0 blockers, 7 majors, 30 minors) and track summary.
4. `sweep-2026-12-07.md` — the 7 Dec full-repo sweep (0 BLOCKER / 1 MAJOR / 5 MINOR). STALE — see below.
5. `rea-pass-2-2026-12-07.md` + `rea-top10-first-pass-2026-12-07.md` — REA pass 2 (top 12 deep, decomp ledger) and pass 1 (top 10 + first pass on the top 3).
6. `gguf-hardened-COMPLETION.md`, `gguf-d14-COMPLETION.md`, `gguf-scan-in-place-closed.md` — the GGUF hardened path (PR #158), D14 (PR #159), and the closed scan-in-place decision.
7. `ci-workflow.patch` — the M18 CI-workflow patch, still unapplied (Glenn's browser / workflow-scoped token).

## Contents (source, size, SHA-256)
| File in docs/state/ | Source in the workspace | Size | SHA-256 |
|---|---|---|---|
| `REPO_STATE.md` | (refreshed for this handoff — see its header) | 8,741 | `795322b9afd45afe8c74ab3408be5e16a4bcfccebc305002ecbd586b625e2c92` |
| `laptop-reconciliation-spec-2026-12-05.md` | `sovereign-lexiforge-docs/audit-2026-12-04/laptop-reconciliation-spec-2026-12-05.md` | 24,430 | `0d025faec82cb32b8e85b8033b3601f52bcfac293477b8edf201b1cc38e26a47` |
| `adversarial-deep-audit-2026-12-05.md` | `sovereign-lexiforge-docs/audit-2026-12-04/adversarial-deep-audit-2026-12-05.md` | 38,984 | `b2221fbe5f881db908b332631fbf7ef23e0494aacaf0e14877072beb78427cce` |
| `sweep-2026-12-07.md` | `sweeps/2026-12-07/Sovereign-LexiForge.md` | 17,015 | `a5a3bd28ab80bb32709395a2fc4c0312f7b0c9b515ca5470a00da890177e2247` |
| `rea-pass-2-2026-12-07.md` | `sovereign-lexiforge-docs/rea-pass-2-2026-12-07.md` | 132,556 | `8853a6bca62de714e7d55a293126463dc8f366b7934483fc6509dbabd97a5ae0` |
| `rea-top10-first-pass-2026-12-07.md` | `sovereign-lexiforge-docs/rea/rea-top10-first-pass-2026-12-07.md` | 26,996 | `f7abdbd3116abd83c55c8b51ee9fbf4b23c448658030643ae81154dc18889979` |
| `gguf-hardened-COMPLETION.md` | `lexiforge-gguf-hardened/COMPLETION.md` | 3,254 | `fba55efde00a2e90a3f9627bf623ea7cc78274ab2c9ce6d18c2f72db66b81851` |
| `gguf-d14-COMPLETION.md` | `lexiforge-gguf-d14/COMPLETION.md` | 3,214 | `e721d08018b1eb53f798606451ea8813470046983dfa81a71bf843b361adecc1` |
| `gguf-scan-in-place-closed.md` | `lexiforge-gguf-hardened/scan-in-place-closed.md` | 937 | `38b30072955621f4548e8aad77b31107a8062491c837fcacbfed0fff98b0321a` |
| `ci-workflow.patch` | `sovereign-lexiforge-docs/audit-2026-12-04/ci-workflow.patch` | 3,791 | `47f7cfe2bdc8424c229718f74701206b2fdc09646c15ac73b6d8e1f1b8b3196e` |

Files placed byte-identical to their workspace sources, except `REPO_STATE.md`
(refreshed to live main `83246c76`) and this `README.md` (written for the
handoff). No overlay files exist for this repo; none were authored.

## Staleness (read before acting)
- **Sweep:** `sweep-2026-12-07.md` audited main `0a57ee49`. That is 5 merges
  behind the handoff base `37f9cd65` (#158 GGUF hardened, #159 D14, #145
  Compose handbook, #161 REA W3, #160 REA W5). Its findings LX-1..LX-6 need re-checking against current
  main before acting on them. Note: `0a57ee49` IS the reconciliation-complete
  main — the staleness is the three merges since, not a pre-reconciliation
  audit. LX-5's drift note predates the Compose merge (#145): the Compose
  book is now on main, so its "still in-flight" framing is stale. LX-2
  (Python API book missing) is still open.
- **W4 re-verification queue:** not placed (192 KB; evidence on main `b567d13`).
  Workspace path: `~/workspace/lexiforge-p3/recon-2026-12-06/w4-reverification/REVERIFICATION-QUEUE.md`.
  Re-read against current main before acting.
- **REPO_STATE:** refreshed to `37f9cd65` at handoff time. If main moves after
  this PR (the REA auto-copy is in flight — PRs #162/#163), re-verify the head
  before trusting it.
- **Open PRs at handoff time:** #100 (LV-P1, D3), #162 (search Q4, CI red),
  #163 (REA W4, CI red). #162/#163 may merge or change under the standing
  auto-merge order while this handoff sits as a draft.

## What was left out (and why)
- **The audit corpus:** the audit dir holds 137 top-level `.md` files (140
  top-level files; 333 files recursively across 19 dirs). Only 2 are placed
  here (the deep audit + the laptop spec), because they consolidate the
  verdicts. Left out: the ~30 individual audit reports (#2–#30 and deltas)
  and the ~90 `track-*.md` deep-sweep working notes. They stay in the
  workspace at `~/workspace/sovereign-lexiforge-docs/audit-2026-12-04/`.
- **Scratch dirs and build artefacts:** `.lc1/`, `.lv1-scratch/`,
  `.scratch-*/`, `bv1-scratch/`, `flv1/` (incl. book PDFs), `lv3/`,
  `mm3-scratch/`, `scratch-*/`, `build/` — working scratch, code excerpts,
  PDFs, and a database copy. Not handoff-grade.
- **REA working notes:** `lexiforge-rea/` candidate notes and `pass2/`
  (notes, tree dumps, the Obsidian/WordWeb behavioural specs). The two REA
  reports placed here are the consolidated record. The behavioural specs
  stay in the workspace — they derive from decompiled binaries, and no
  decompiled content goes near the repo.
- **Clean rooms:** `~/workspace/rea-cleanrooms/lexiforge/` (Obsidian +
  WordWeb decompilation output) is never placed, never committed, never
  pasted anywhere. Only the behavioural specs and the decomp ledger in the
  REA pass-2 report cross into the repo.
- **The W4 queue:** see Staleness above (192 KB, stale evidence).
- **Overlay files:** none exist for this repo; none were authored in this PR.

## Audit-file count reconciliation
- 137 = top-level `.md` files in `sovereign-lexiforge-docs/audit-2026-12-04/`
  (the inventory's count).
- 140 = top-level files total (137 `.md` + `ci-workflow.patch` +
  `.lc1-tree.txt` + `fl56-extract.txt`).
- 333 = files recursively (140 top-level + 193 in 18 subdirectories).
- 224 = files in the fleet inventory for LexiForge
  (`inventory-2026-12-07-tagger-lexiforge-indiosint/lexiforge.tsv`).

## No decompiled content
The two REA reports placed here were checked before placement: zero
triple-backtick code fences in either; the only `jadx`/`smali` mentions are
in the pass-2 decomp ledger (§2), which names the tools, the APK hashes,
and the clean-room paths — no decompiled source. No clean-room file is
placed. No overlay files exist.

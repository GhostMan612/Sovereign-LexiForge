# Audit-program operating rules (MB-P7)

**Status: process documentation, not a decision.** This page records how
the Sovereign-LexiForge audit series already runs, so parallel tracks and
build workers share one operating picture. It describes existing practice;
it does not invent new process. No Glenn call is needed for this page.

Source: `mcp-tool-bridges-multiagent-10pack-audit-2026-12-04.md` §7
(MB-P7, T3-P4) and the Pack 5/6 blueprints as fitted to this repo in that
report's §6. The applicable blueprint is **C — Spec-Driven Multi-Agent
Loop**: scoped track briefs, read-only tracks, severity-ranked
file:line findings, disk handoffs. Blueprints A (local stdio Tool Server)
and B (Hardened Local Studio Bridge) are N/A here — there is no MCP
server, no bridge, no listener, no HTTP surface in this repo — and
Blueprint D (Sandboxed Subprocess & Replay CI) applies split: the
`shell=False` half is present in the ETL, the killpg half was absent
until MB-P3, the path-confinement half is MC-m11's, and the replay half
is MB-P12's.

## 1. One git job per clone

A track that needs git history works in its own clone (or worktree). Two
tracks never share a working tree: a checkout, fetch, or reset in one
track must not be able to move the ground under another track's feet.
This is why parallel read-only audit tracks are safe to run side by
side — each reads its own copy of the tree.

## 2. Worktree isolation for parallel tracks

Parallel tracks run in isolated worktrees/clones, never in the main
checkout. A track that must not disturb the main line (or another track)
does its reading — and any scratch writing — in its own worktree. The
main checkout stays clean for build workers.

## 3. Disk handoffs + primary-file verification

Tracks hand off on disk, not in chat memory: findings live in a written
report file, and the coordinator (or the next track) verifies against the
primary file — the cited source at the cited line — rather than trusting
a summary. A claim is **verified** only when it was read in code at the
cited line or measured read-only on the shipped asset; anything else is
labelled **inferred** or **unverifiable-from-repo** in the report's
claims ledger. A track's own scratch (probes, measurements, fixture
copies) is kept under the audit directory so the next reader can re-run
it.

## 4. Self-contained spawn prompts

A spawned track (or build worker) gets everything it needs in its brief:
the repo and head SHA, the exact scope (plan IDs, files), the rules that
bind it (merge rule, no-workflow-files, no local git where the API route
is mandated), and where to read the plan definitions. Nothing essential
lives only in the spawning conversation. The brief is the contract; the
transcript is reference material, not proof.

## 5. Retry budget: 2 (Glenn's rule)

A failed operation is re-attempted at most **twice** — Glenn's rule, set
in the Pathfinder RSI pilot (#21 §11.11) and adopted here. It wins over
the book's Pack 7 table (max 3–5 tries) wherever the two disagree. The
same budget governs the hop loop's tool calls (MB-P1: a retryable failure
is executed at most twice per turn; a non-retryable failure once).
"Retry" here means an automatic re-attempt of the same operation, not a
new attempt after new evidence or a human decision — those start a fresh
budget. A budget that is spent is recorded with its evidence and the
work moves on; it is not silently extended.

## 6. Adjacent standing rules (not new — recorded here so a new worker finds them in one place)

- **Read-only tracks do not build.** An audit track reads, measures, and
  files findings; it opens no PRs and modifies no code. Building is a
  separate, explicitly briefed step.
- **Severity-ranked, file:line findings.** Every finding carries a
  severity, the exact file and line it was verified at, and the evidence
  (code read, measurement, or prior-audit citation). "Cited, not
  re-derived" is marked as such — a prior audit's finding is not
  re-counted as a new one.
- **Merge rule (standing mandate, 6 Dec 2026 ~10:29 CST).** Merge only
  after CI is verified green on the PR head **and** the PR is
  MERGEABLE/CLEAN; mark drafts ready for review first; squash-merge;
  confirm the merge succeeded, *then* prune the branch as a separate
  step (never chained). Red stays open.
- **Decision-grade choices are specced, never settled in a PR body.**
  Where Glenn's call is needed, the worker writes a spec (options +
  recommendation) as a docs file and merges it as a docs PR under the
  same rule; the decision itself is Glenn's.
- **Do not re-create removed tracks.** The 1 Dec deep-audit v2
  build/hygiene/security track and audit #14 SE-T2 are not to be
  re-created or re-run inside this program; a fresh track is Glenn's
  decision.

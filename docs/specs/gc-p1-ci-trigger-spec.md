# GC-P1 — M7 twin: delete `pull_request: branches: [main]` from ci.yml (SPEC-ONLY)

- **Plan:** GC-P1 (audit #12, GC-M7 / Z3-P1). **Decision:** D4.
- **Status:** SPEC-ONLY — the fix is a one-line edit to
  `.github/workflows/ci.yml`, and this VM's token cannot push workflow
  files (403, verified 30 Nov 2026). Glenn applies it from his browser or
  laptop. Do not attempt an API push of this file.
- **Base verified:** `main` at `af315c4` (6 Dec 2026). The trigger lines are
  unchanged from the audit head (`269d193`).

## The change

Delete line 7 of `.github/workflows/ci.yml`:

```yaml
on:                                    # ci.yml:3
  push:                                #   :4
    branches: [main]                   #   :5
  pull_request:                        #   :6
    branches: [main]                   #   :7  <- DELETE THIS LINE
```

Exact patch: `gc-p1-ci-trigger.patch` in this directory. It applies to
`main` at `af315c4`, i.e. BEFORE the M18 patch lands (see sequencing).

## Why

A PR whose base is anything other than `main` gets **no CI at all** — no
ETL tests, no unit tests, no checks to gate on. The merge rule (green on
the PR head + MERGEABLE/CLEAN) cannot be satisfied for such a PR because
there is no head run to be green. The failure mode is silent (no CI, no
error, just no checks) and it bites exactly on stacked / non-main-base
PRs, the class of PR the wave loops produce when a branch is cut from
another branch. This is the LexiForge twin of the Tagger's M7, fixed there
by deleting the same line in both Tagger workflows
(`~/workspace/tagger-prs/audit-fixes/m7-workflow.patch`).

## Sequencing vs M18

The M18 patch (`ci-workflow.patch`: adds `schedule:` +
`workflow_dispatch:` and the `android-build` / `asset-pin-check` jobs)
has a first hunk whose context **includes** the
`pull_request: branches: [main]` lines. Two orders work, one session:

- **Preferred: land M18 first, then the twin.** After M18 lands, delete
  the line by hand in the same Glenn apply session — the `.patch` in this
  directory will no longer apply cleanly (its context after the deleted
  line becomes `schedule:`, not a blank line + `permissions:`).
- **Or: apply this patch first, then regenerate M18's first hunk**
  against the post-fix file before applying M18.

Do not land both unsequenced: whichever lands second needs its hunk
regenerated. One Glenn apply session can carry M18 + GD-P2 + GD-P4 +
this twin.

## Acceptance

Open a test PR with a non-main base (or retarget an existing draft) and
confirm CI runs; `gh pr checks` green on the head.

## Decisions

D4 (apply the Tagger M7 patch + the LexiForge twin) is Glenn's call; this
spec does not settle it. The twin itself is a one-line deletion with no
behaviour change for main-base PRs.

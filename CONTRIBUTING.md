# Contributing & Developer Setup

## Local Toolchain Requirements

- **Android Tooling** (installed under `C:\android` on primary dev host):
  - JDK 17+ (or Android Studio Ladybug+ bundled JBR)
  - Android SDK (`compileSdk 35`, `build-tools`, `platform-tools` / `adb`)
  - Android NDK 27 + CMake 3.22 (required for `android/app/src/main/cpp/` `llama.cpp` JNI build)
- **Python 3.11+**: For `etl/` scripts and `pytest`.

Create `android/local.properties` (gitignored):
```properties
sdk.dir=C:\android\sdk
# NDK version is pinned in android/app/build.gradle.kts (ndkVersion = "27.0.12077973")
```

## Mandatory Verification Gates

Every change must pass both test suites and compile a clean `arm64-v8a` debug APK before committing:

```bash
# 1. Python ETL & Schema Tests (33 tests)
python -m pytest etl -q

# 2. Android JVM Unit Tests (154 active tests, 1 gated cloud test; 155 @Test annotations total) & Debug APK Build
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

## Multi-Device ADB Rule

Always target a specific device serial (`adb -s <SERIAL>`) when multiple phones are connected so sibling test devices are untouched:
```bash
adb devices -l
adb -s ZT4222BMWN install -r android/app/build/outputs/apk/debug/app-debug.apk
```

## Git Hygiene

- Primary branch is `main`.
- Never commit full `.db`, `.db.gz`, `.gguf`, `.onnx`, or raw `.jsonl` corpora (the 196 KB seed `android/app/src/main/assets/lexicon.db` is the sole intentional exception in `.gitignore`).
- Keep CMake `.cxx/` build intermediates gitignored.

## Reconciliation Loop Procedure (GC-P4)

This section is the repo's copy of the merge-loop rules. It amends audit #4
plan Q7; do not write a second competing loop doc elsewhere.

### Draft-PR lifecycle (the only sanctioned sequence)

1. Open the fix as a **draft** PR.
2. Mark it ready for review before any merge attempt — draft PRs cannot be
   merged via the API:
   ```bash
   gh pr ready <number>
   ```
3. Merge **only** when CI is verified green on the PR head **and** the PR is
   MERGEABLE/CLEAN. Never merge on "no run yet" (CI events can lag); red
   stays open. Squash-merge:
   ```bash
   gh pr merge <number> --squash
   ```
4. Verify the merge commit landed on `main` **before** touching the branch:
   ```bash
   gh pr view <number> --json state,mergedAt,mergeCommit
   ```
5. Only then, as a **separate step**, delete the head branch:
   ```bash
   gh pr branch --delete <number>
   ```
   or `git push origin --delete <branch>`.

### FORBIDDEN: the chained delete

The Git & CI/CD Master Handbook Pack 8 §1 prints this one-liner:

```bash
gh pr ready && gh pr merge --squash --delete-branch
```

**Do not paste it into any loop script, prompt, or runbook.** The `&&`
guards only on the merge command's exit code, not on the merge commit being
present and correct on `main`. If the merge succeeds but local state is
wrong (wrong branch, stale ref, wrong remote), the delete still fires.
This is exactly the failure mode of the 4 Dec 2026 PR #23 incident: a
failed draft-PR merge followed by a chained delete removed PR #23's head
branch and auto-closed the PR; the branch had to be restored from
`pull/23/head`. GitHub-side auto-delete of head branches (a repo setting)
is a different mechanism — it fires only after a successful merge, so it
cannot reproduce PR #23 — but whether it is on or off is Glenn's call in
the ruleset settings pass; the CLI chain stays forbidden either way.

### Glenn's Rules 9–12 (standing mandate, 6 Dec 2026)

As recorded in audit #12 (GC-P4), the loop rules are:

- **Rule 9 — token scope.** The token on this VM cannot push edits to
  `.github/workflows/*`; workflow changes are drafted here and applied by
  Glenn from his browser/laptop.
- **Rule 10 — draft PRs must be marked ready.** Draft PRs cannot be merged
  via the API; mark ready first (step 2 above).
- **Rule 11 — never chain a branch delete after a merge.** Confirm the
  merge commit on `main` first, then prune as a separate step (steps 4–5
  above). This is the PR #23 rule.
- **Rule 12 — 2,000 min/month GitHub Actions cap.** Keep CI minutes-aware:
  no minutes-tripling matrices, no gratuitous re-runs; main CI is
  informational only, PR-head green is the gate.

### Undo: check the merge shape first

History already contains both merge shapes. Merges #1–#7 are true
two-parent merge commits; every merge after #7 is a single-parent squash
commit. Before reverting PR #N, check which shape it was:

- Squash commit: `git revert <sha>`.
- Merge commit (PRs #1–#7): undo needs `git revert -m 1 <sha>` — which
  then blocks re-merging the branch unless the revert is itself reverted —
  or one revert per commit on the merged branch (PR #1 carries 8 commits
  on its second parent, so it cannot be reverted as one).

`git revert` is the only sanctioned undo for pushed `main`. Never
force-push `main`. `--force-with-lease` is for rebased PR branches only.

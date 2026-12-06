# Graphics + CI/CD specs — Q4, Q5, Q6 (Phase 3 Wave 1, GX + Q)

- **Source:** audit #4 (`graphics-cicd-audit-2026-12-04.md`, plans Q4–Q6) and
  track `track-g3-cicd-workflows.md` (§D1–D3 draft YAML), as reconciled in
  audit #10 (`graphics-10pack-audit-2026-12-04.md`, GX-P1–GX-P10).
- **Status: SPEC-ONLY.** All three plans touch `.github/workflows/*` (or
  add `.github/dependabot.yml`). The VM token lacks workflow scope
  (verified 30 Nov 2026 — 403 on workflow files), so none of these can be
  pushed from this VM. **Glenn applies from his browser/laptop**, or a
  workflow-scope token is used. Do not build these as code PRs from the VM.
- **Base state at spec time (main `ed1d3e7`, 6 Dec 2026):** `ci.yml` has
  exactly two jobs (`etl-tests`, `android-unit-tests`); the M18 patch
  (assembleDebug + lintDebug + schedule + `workflow_dispatch` + asset-pin
  check) has **not** landed yet. Q4 stacks on M18 — apply M18 first, then
  Q4, in one Glenn apply session if possible.

## Q4 — Workflow-shape hardening (G3-1, G3-2, g3-1, g3-2; G4-B folded in)

**Scope:** `.github/workflows/ci.yml` only. Apply the M18 patch first (it is
the base this plan stacks on), then:

1. **`concurrency` block** (G3-1 — stale runs pile up on every rebased head):
   ```yaml
   concurrency:
     group: ${{ github.workflow }}-${{ github.ref }}
     cancel-in-progress: true
   ```
   Caveat: keyed on `${{ github.ref }}`, rapid wave merges keep cancelling
   in-flight main runs — consistent with "main CI is informational only"
   (each merge already cancels the previous main run within ~30 s). Do not
   use `cancel-in-progress` on the asset-pin-check schedule job's group.
2. **`paths:` filters** (G3-2 — docs-only pushes trigger full Android
   builds) on both `push` and `pull_request` triggers, covering
   `android/**`, `etl/**`, `.github/workflows/ci.yml`,
   `android/gradle/wrapper/gradle-wrapper.properties`,
   `android/gradle.properties`, `android/settings.gradle.kts`,
   `android/build.gradle.kts`, `android/app/build.gradle.kts`. Scheduled
   runs ignore path filters, so the weekly asset-pin check keeps running.
3. **Step summary one-liners** (g3-2 — no test counts on the run page), one
   per job after each test step, e.g. pytest count and the Gradle result
   count into `$GITHUB_STEP_SUMMARY`. Exact Gradle count extraction is
   toolchain-dependent — verify on the first green run, do not hard-code a
   parsing assumption.
4. **Lint-report upload** (g3-1 — next artifact defaults to 90 days) in the
   M18 `android-build` job: `actions/upload-artifact` with
   `retention-days: 7` and `if: always()`, so a red lint run still uploads
   its report. The `upload-artifact` SHA must be **re-resolved live at
   apply time** — the draft's SHA was a placeholder and must not be pasted
   as-is. The `retention-days: 7` and `if: always()` are the load-bearing
   parts.
5. **Follow-up (g3-3/g4-3, prospective):** extract
   `.github/actions/setup-android-toolchain/action.yml` once the log-upload
   tail exists and a third copy of the toolchain steps appears (P2's
   release job). Per-job runtime setup stays (Python vs JDK/Android differ
   too much to share). Not a standalone PR.

**Acceptance:** a docs-only PR triggers **no** CI run; a re-pushed PR head
cancels the superseded run (visible as `cancelled`); the run page shows
pytest / Gradle test counts; a red lint run still uploads its report with
7-day retention.

**Verification:** hosted CI green on the PR head; manual check — open a
docs-only PR and confirm no run starts; push twice to a code PR in quick
succession and confirm the first run cancels. Queue-wait improvement is
inferred, not measurable from one PR — do not claim a minutes figure from
this PR alone.

**Ordering:** land before or with the M18 patch (same file, same apply
route). Do not fold P2's release job into this PR.

## Q5 — SHA-pin all third-party actions + Dependabot (G3-3)

**Glenn decision required before building. Do not build this PR until he
picks — do not silently pick one inside a PR.**

### The decision

| Option | What it means | Cost |
|---|---|---|
| **A. SHA pins (handbook-compliant)** | Every `uses:` line is a full 40-char SHA with a `# vN` comment keeping the tag readable; Dependabot (`.github/dependabot.yml`, weekly, `github-actions` ecosystem) opens bump PRs | Glenn maintains every Dependabot bump via his browser/token — each bump is a workflow-file edit this VM cannot land |
| **B. Stay on major-version tags** | Keep `actions/checkout@v4`, `setup-python@v5`, `setup-java@v4`, `android-actions/setup-android@v3`, `gradle/actions/setup-gradle@v4` | Convenient; accepts tag-move risk (a tag like `@v3` can be silently moved — Pack 3 §3.3; the handbook contradicts itself here, Pack 2's starter pins by tag, and this audit follows Pack 3) |

**Recommendation: A (SHA pins + Dependabot).** The repo already pins
everything else it can (NDK, CMake, SDK packages, Room) and the release
pipeline's integrity story depends on the workflow doing exactly what was
reviewed. The maintenance cost is real but small — Actions bumps are
infrequent and Dependabot opens the PR; Glenn only has to merge it. If he
picks B, record the choice here and close Q5 as decided-against, with the
tag-move risk accepted explicitly.

### If A is picked — apply-time checklist

- Re-verify the four resolved SHAs against current tags **at apply time**
  (resolved live 4 Dec 2026; the handbook is undated and its pins are
  undated snapshots):
  - `actions/checkout@v4` → `11d5960a326750d5838078e36cf38b85af677262`
  - `actions/setup-python@v5` → `a26af69be951a213d495a4c3e4e4022e16d87065`
  - `actions/setup-java@v4` → `cf277c60eb25467037889841efdb72551f06f6c3`
  - `android-actions/setup-android@v3` → `9fc6c4e9069bf8d3d10b2204b1fb8f6ef7065407`
- Resolve the fifth: `gradle/actions/setup-gradle@v4` SHA was
  **unresolved** (tag-ref lookup 404'd 4 Dec 2026). Do not guess it;
  resolve from the tag page or let Dependabot supply it. Its line keeps
  `@v4` until resolved, flagged inline — the PR must say so explicitly,
  not silently leave it.
- Add `.github/dependabot.yml` (new file — also Glenn-applied):
  ```yaml
  version: 2
  updates:
    - package-ecosystem: "github-actions"
      directory: "/"
      schedule:
        interval: "weekly"
  ```
- The same four SHAs apply to the draft `release.yml` in Q6 below.

**Acceptance:** every `uses:` line is a 40-char SHA with a `# vN` comment
(except the gradle one if still unresolved — then the PR says so);
Dependabot opens its first Actions bump PR; CI green on the pin PR head.

## Q6 — `release.yml` with pre-publish smoke check (G3-4/G4-4, g4-6)

**Sequenced after Kotlin-audit P2 (minified-release job). Do not create
until P2 exists** — an automated release must ship the minified build, not
a debug APK. Shipping a debug asset from an automated release would be
worse than the current manual process.

**Scope:** new `.github/workflows/release.yml` (Glenn's browser).

**Work:**
- `on: { push: { tags: ["v*.*.*"] } }` (tight SemVer form — a stray `v2`
  tag must not trigger a release), `permissions: { contents: write }`
  (required and deliberate).
- Build the P2 minified release (`./gradlew :app:assembleRelease`) plus
  signing config shape from k14; copy assets into `dist/`.
- `sha256sum * > SHA256SUMS.txt` in `dist/`.
- **Pre-publish smoke check gating `gh release create`** (Template 2):
  local `sha256sum -c` + lexicon-asset pin check + `PRAGMA quick_check` +
  word-count match — the exact manual v0.2.0 steps — so a bad build can
  never publish. A deliberately broken asset must fail the smoke step and
  publish nothing.
- `gh release create "${GITHUB_REF_NAME}" dist/* --generate-notes`.
- The draft YAML (track-g3 §D2) pins the same four SHAs as Q5 and flags the
  unresolved gradle SHA identically; re-verify all pins at apply time.

### Glenn decisions (needed before/with the build)

1. **Signing** — confirm data-only releases need no signing; record the
   real secret name + `signingConfig` only when an APK release is planned.
   Never paste the handbook's `secrets.KEYSTORE` placeholder literally;
   the keystore itself stays Glenn-side.
2. **Version from tag?** — whether `versionName`/`versionCode` should be
   derived from the tag (see g4-5: `versionName` is `0.1.0-alpha` while
   the release tag is `v0.2.0-alpha`; cosmetic today, since no code reads
   `versionName` for the lexicon path, but the next APK built from main
   would report 0.1.0-alpha).

**Acceptance:** pushing a `v*.*.*` tag builds the minified release,
generates `SHA256SUMS.txt`, passes the pre-publish smoke check, and
publishes via `gh release create --generate-notes`. A deliberately broken
asset fails the smoke step and publishes nothing.

**Verification:** hosted CI green on a throwaway `v0.0.0-test` tag first;
delete the release + tag after verifying — do not test on a real version
tag. Confirm the published release's asset re-downloads byte-identical
with a matching SHA (the same check that verified v0.2.0-alpha by hand).
Future tags then follow tag-after-green automatically (g4-6: do not move
existing tags; `v0.2.0-alpha` sits on a pre-merge commit and stays there).

## Out of scope (explicitly not proposed here)

- **Minified-release job / R8 smoke / `mapping.txt`** — Kotlin-audit P2
  (K2, k10, k14). P2 extends the M18 patch; Q4 leaves the slot open.
- **Reusable workflow (`workflow_call`) across Glenn's six repos** —
  design decision for Glenn (which repo owns the shared workflow?); needs
  a cross-repo call design, not a drive-by.
- **OIDC / protected environments** — inert (no cloud deploy, no deploy
  job). Nothing to propose.
- **Composite action for the Android toolchain setup** — Q4 follow-up
  (g3-3/g4-3), not a standalone PR.

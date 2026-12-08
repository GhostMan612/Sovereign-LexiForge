# Pre-tag device-smoke step + release workflow (TQ-m5 / QA-M17)

**Date:** 8 Dec 2026 (Turn 3, C2-B13). **Base:** main `e35128bb`.
**Status:** SPEC ONLY — no workflow file, no device run.

## What is already done (do not rebuild)

| Half | State on main `e35128bb` | Evidence |
|---|---|---|
| `versionName` | **Closed** | `android/app/build.gradle.kts`: `versionName = "0.2.0-alpha"` (S8 fold — matches the `v0.2.0-alpha` data releases, `docs/releases/v0.2.0-alpha.md`). The "versionName still 0.1.0-alpha vs tag v0.2.0-alpha" half of the row is stale. |
| CI | **Green** | `android-unit-tests` + `etl-tests` on every PR head. |

## The gap

- No `release.yml`, no tag-triggered workflow: `.github/workflows/`
  holds only `ci.yml`.
- No pre-tag device-smoke step anywhere: nothing requires the release
  build to have been launched on a device before a tag is cut.

## The smoke step (device-gated — Moto G, Glenn-side)

Before any `vX.Y.Z-*` tag is cut, on the Moto G with the release build
(minified, the build the tag ships):

1. Cold launch — splash gate clears, first paint shows the Dossier tab.
2. Dossier: search a word, open its dossier, open the root map, return.
3. Voice orb: open, one listen turn, dismiss; confirm the
   "Reconnecting…" state is reachable only on error-11 retry (TQ-m1).
4. Mind Map: open, pan/zoom/drag one node (PF-M10 slices exist).
5. Background the app, confirm the meminfo log line
   (`adb logcat -s LexiForgeMemory`) and no crash on return.
6. Offline: airplane mode, dossier + rhyme still answer from the local
   lexicon.

A failure at any step blocks the tag; the fix lands as a PR and the
smoke re-runs. Record the device + build + result in
`docs/releases/<tag>.md` next to the tag (the `v0.2.0-alpha.md` shape).

## The workflow (Glenn-applies — workflow file, not built here)

`.github/workflows/release.yml` (this VM's token 403s on workflow
files). Proposed shape, for Glenn to approve:

```yaml
name: release
on:
  push:
    tags: ["v*"]
jobs:
  smoke-gate:
    # The tag is cut only after the Moto G smoke above passes; this job
    # records the gate — it cannot run the smoke itself (no device in CI).
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - run: test -f docs/releases/${GITHUB_REF_NAME}.md
      # The release-notes file for the tag must exist and must record the
      # Moto G smoke result (device, build, pass/fail per step above).
  build-release:
    needs: smoke-gate
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      # assembleRelease + upload the APK/AAB as the release artifact.
```

Sequenced after GD-P2 + Q6 per the row — the release job must not
ship a build the smoke step has not seen.

## Out of scope / not decided here

- Whether the tag itself is cut from the laptop or from CI (Glenn's call).
- Any Play release track (internal/closed/open) — no Play decision exists.
- The E2E leg (QA-M14, `docs/qa/device-e2e-leg.md`) is the automated
  half of the smoke checklist; this spec is the manual pre-tag gate
  around it, not a replacement.

## Sources

- W4 TQ-m5 row (C2 bulk backlog); live re-check 8 Dec 2026:
  no `release.yml` on main `e35128bb`; `versionName` 0.2.0-alpha.
- `docs/benchmarks/ratchet.md` (PF-M10 / PF-m7 device procedures).

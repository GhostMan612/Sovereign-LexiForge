# LV-P1 — License & SBOM gate template, staged for Glenn to apply

**Status: staged, not landed.** This file holds the complete, copy-ready
Pack 9 gate workflow (D11 as amended, LV-D1). It is a docs file because
`.github/workflows/*` cannot be pushed from this VM — the token 403s on
workflow files. Glenn applies it from his browser/laptop as
`.github/workflows/license-audit.yml`.

**Do not land before:** LC-P1 (inventory — landed, PR #88's successor
work), LC-P9 (`pyphen` election — LC-D2, Glenn's call; an unelected
tri-license reads UNKNOWN and fails this gate on first run), GC-P1 (CI
trigger fix — until GC-M7 is fixed the gate silently misses non-main-base
PRs), and Glenn's **D3** adoption-order call + **D11-amended** shape call.
LV-P1 feeds LC-P5; it does not replace it.

## The workflow (copy-ready)

```yaml
# .github/workflows/license-audit.yml
# D11 as amended (audit #26 §5): SHAs resolved live 2026-12-06 and
# independently re-verified via gh api. Re-check releases/latest for
# sbom-action and trivy-action at apply time — if a newer release exists,
# resolve its SHA the same way (gh api repos/<owner>/<repo>/commits/<tag>)
# and use that instead. Never paste a tag or a guessed SHA.
name: License & SBOM audit

on:
  pull_request:

permissions:
  contents: read

jobs:
  license-audit:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout
        uses: actions/checkout@11bd71901bbe5b1630ceea73d27597364c9af683 # v4.2.2, 2024-10-23
      - name: Generate CycloneDX 1.7 SBOM
        uses: anchore/sbom-action@dfcb83b97731532d72be422cbc51ee64adb6fd56 # v0.24.4, 2026-11-23
        with:
          format: cyclonedx-json
          output-file: sbom.cdx.json
          artifact-name: sbom.cdx.json
      - name: Fail-closed license policy check
        uses: aquasecurity/trivy-action@ed142fd0673e97e23eac54620cfb913e5ce36c25 # v0.36.0, 2026-04-22
        with:
          scan-type: sbom
          scan-ref: sbom.cdx.json
          scanners: license
          exit-code: "1"
          # NO `severity:` line here. LC-C7: license findings ARE severity-
          # graded by category (notice -> LOW, reciprocal -> MEDIUM,
          # restricted -> HIGH), but UNKNOWN / NOASSERTION findings carry no
          # HIGH/CRITICAL severity, so a severity filter drops exactly the
          # tier the book claims the gate blocks. Gate on the license list
          # itself instead.
```

What was amended vs the v1.1 book text, and why:

- **PR-only trigger, no branch filter.** The book's `on: [pull_request,
  push]` runs the gate after the merge too, where it can block nothing;
  fail-closed means PR-time (Golden Rule 9). No `branches: [main]` under
  `pull_request:` — GC-M7 is still live (`ci.yml`'s trigger filter), and a
  gate copied with that filter silently misses non-main-base PRs.
- **Job-level `permissions: contents: read`.** The repo's `ci.yml`
  already declares top-level `contents: read`; this job does not widen
  it. Escalation, documented not pre-emptive: sbom-action's README asks
  `contents: write` for artifact uploads. If the first run 403s on the
  upload, escalate this job to `contents: write` (one-line change, README
  citation in the PR body). Do not grant write before the run proves it
  is needed. `actions: read` is not needed for the PR-gate form (no
  release attach); it becomes required only if/when LC-P8 attaches the
  SBOM to releases.
- **Step names restored** (LV-m3 — v1.1 dropped the names v1.0 had).
- **`severity:` dropped** (LC-C7, see the inline comment).
- **No separate `actions/upload-artifact` step.** sbom-action uploads the
  artifact itself by default (`upload-artifact: true`). If a reason to
  keep a separate step is found at apply time, use
  `actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9`
  (v7.0.2, 2026-10-07).
- **No JDK/Android setup.** A pure Syft + Trivy gate over a checked-out
  tree needs no toolchain.

## Policy the gate enforces (Pack 9 tiers, strict form)

- **Auto-Allow:** MIT / BSD / Apache-2.0 / CC0 / OFL-1.1.
- **Review Required:** MPL / LGPL / EPL / CC-BY-4.0 — note OEWN's CC-BY
  4.0 and the Qwen Research License both land here or stricter.
- **Hard Block:** GPL-* / AGPL-* / SSPL-* / CC-BY-NC* / NOASSERTION /
  UNKNOWN.

**LexiForge adopts the strict form with NO seeded waivers file (LV-P2
one-line statement).** LexiForge is MIT-licensed and needs no carve-out
for its own gate — the Tagger GPL-3.0 carve-out (D4/D12) is Tagger-side
only. The one waiver LexiForge is likely to need on first landing is a
*Review Required* entry (e.g. the imageio-ffmpeg LGPL build-host binary,
LC-m12 — and only if the gate's scope includes the ETL venv at all; if
the gate scans the Android SBOM only, no waiver is needed on day one).
That is a normal first-run outcome, not a carve-out.

## Open verification items (confirm before landing — do not guess)

1. **`scan-type: sbom` on trivy-action is unverified.** The LC-T3
   corrected sketch uses `scan-type: sbom` + `scan-ref: sbom.cdx.json`,
   but the trivy-action README documents `scan-type` only as e.g.
   `image` / `fs` and does not list `sbom` as a value. Confirm against
   the trivy-action README / trivy.dev docs at apply time. If the action
   cannot scan an SBOM file, implement the license step as a CLI step
   (`trivy sbom --scanners license --format json sbom.cdx.json`, then a
   small script that fails on any license in {GPL-*, AGPL-*, SSPL-*,
   CC-BY-NC*, NOASSERTION, UNKNOWN} or not in the allow-list).
2. **UNKNOWN / NOASSERTION surfacing.** Confirm that UNKNOWN/NOASSERTION
   license findings surface in `trivy sbom` JSON output (or a dry run)
   before landing — this track verified the severity mapping against
   secondary sources (Trivy 0.74.0 exercise, trivy.dev docs), not by
   running Trivy.
3. **CC-BY-NC severity mapping is unverified** (LC-C7 (b)) — whether
   Trivy grades it `restricted` (HIGH) or lower. Irrelevant to the gate
   as staged (no severity filter), but record the answer when found.
4. **Test deps scoped separately** so `org.json` (test-only, LC-m2,
   Public Domain) does not fail the build.
5. **The gate fails on scan error too** (exit code 2 ≠ pass) — verify on
   first run by breaking the SBOM path deliberately, or accept the
   action's `exit-code: "1"` semantics as documented.

## Acceptance (LV-P1 / LC-P5)

- The workflow file contains zero placeholders, zero tags, zero branch
  pins (all four SHAs above are real, resolved 2026-12-06).
- A PR introducing a GPL/AGPL/CC-BY-NC/UNKNOWN dep fails CI; a PR
  introducing an allowed dep passes; the gate fails on scan error too.
- First run surfaces the ETL side and any undeclared transitive dep,
  with a `.license-waivers.json` expected on first landing (normal, not
  a failure).

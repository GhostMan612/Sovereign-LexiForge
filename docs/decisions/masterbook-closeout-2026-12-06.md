# Masterbook buildout — closeout decisions (Glenn, 6 Dec 2026)

60 sets across all 13 repos. Zero book-sized Matrix gaps left. Buildout closed.

> **Repo-relevant calls for Sovereign-LexiForge, flagged first:**
> - **Flutter D1/C9 — PRIMARY.** C9 stays parked until the D1 product call —
>   which Flutter apps, if any, to monetize. This repo is a Flutter-adjacent
>   Android app with a Play Billing handbook (PR #55); no monetization
>   decision has been made. Nothing in the billing work proceeds past
>   docs until D1 is called.
> - **QA D15 — PRIMARY.** One JSON file per QA run:
>   `docs/qa/runs/<date>_<sha>.json`. Status enum:
>   `pass | fail | flaky | quarantined`. This overrides the audit's
>   "single accumulating file is fine" recommendation — Glenn chose
>   one-file-per-run (avoids git merge conflicts across PR branches).
>   Applies to this repo's QA runs from here on; the Testing/QA 10-Pack
>   Masterbook (PR #42, v1.2 Patched) is the lens.
> - **Federal D11 — short-load note.** The v1.1 table row IS the spec:
>   5% compounded annually to Mar 24, 1986, then DOI general rate.
>   Implement the two-phase function fresh in code, with tests pinned to
>   both Federal Register notices (76 FR 43699; 78 FR 11160). This is a
>   Federal-repo implementation call; recorded here because the closeout
>   set is shared across all 13 repos — no LexiForge code work follows
>   from it.

## The six calls, in full

### QA D15
Adopt the v1.2 M15 fields verbatim. One JSON file per run:
`docs/qa/runs/<date>_<sha>.json` (avoids git merge conflicts across PR
branches). Status enum: `pass | fail | flaky | quarantined`.

### Geo D14
Pin the glyph builder to an exact version in `package.json` (never bare
`npx`). Build Latin + extended ranges 0-255 through 768-1023 for one
compact fontstack (Noto Sans Regular/Bold). Extend the Pack 9 §4 CI check
to fail if `assets/glyphs/` contains only `.keep` stubs.

### TS MCP D12
Pin floor = `@modelcontextprotocol/server@^2.4.0` AND
`@modelcontextprotocol/node`. Flag the v1.1 `toNodeHandler` import line
as do-not-paste.

### Godot D11
Adopt the v1.1 in-frustum warmup wording. Require an active 3D camera
frustum; skip on pure-2D `gl_compatibility` loading screens.

### Federal D11
The v1.1 table row IS the spec — 5% compounded annually to Mar 24, 1986,
then DOI general rate. Implement the two-phase function fresh in code,
with tests pinned to both Federal Register notices (76 FR 43699;
78 FR 11160).

### Flutter D1/C9
C9 stays parked until the D1 product call — which Flutter apps, if any,
to monetize.

## Notes
- QA D15 overrides the audit's "single accumulating file is fine"
  recommendation — Glenn chose one-file-per-run.
- Pivot queued after closeout (not yet authorized as builds): merging
  PRs and fixing the live code catches — Pathfinder/Vault DNS-rebinding
  403, API 31+ `data_extraction_rules.xml`, IndiOSINT's inbound drop.
- Glenn leads code builds from here. Nothing in this closeout merges
  or authorizes code work; Glenn is the sole merge authority.

## Source
- Authority: `masterbook-closeout-decisions-2026-12-06.md` (Glenn's six
  calls, 6 Dec 2026).
- Placed in this repo as PR: docs(knowledge-base): closeout decisions +
  repo state snapshot (2026-12-06).

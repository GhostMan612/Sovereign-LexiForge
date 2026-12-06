# OSS Licensing, Commercial Compliance & SBOM Governance Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `oss_licensing_compliance_sbom_complete_masterbook_v1_1.pdf` — Open-Source Licensing, Commercial Compliance & SBOM Governance — Complete 10-Pack Masterbook (v1.1 Patched), all 10 packs, 12 pp. Packs: 1 License Taxonomy; 2 Copyleft & Linking; 3 AI Model & Weight Terms; 4 Media, Fonts & Maps; 5 Android Attribution; 6 Polyglot Auditing; 7 SBOM Standards (2026); 8 Dual-License & NOTICE; 9 CI License & SBOM Gates; 10 Gallery, Decoder & Index (4 blueprints, 22-row decoder, 4 agent prompts, 10 Golden Rules).

Fit here: STRONG. llama.cpp is fetched at configure time (FetchContent, `android/app/src/main/cpp/CMakeLists.txt:11-27`, GIT_TAG v1.0.0-b12359-b1b770d) and its MIT LICENSE lives only in the build dir, not the repo — no NOTICE, no THIRD_PARTY_LICENSES. The lexicon data is CC-BY-SA-derived (Kaikki Wiktionary + CMUdict + Open English WordNet) with no attribution surface in the app or the ETL. Zero SHA-256 checks on GGUF downloads (SE-M2) — also the ML-BOM gap: no per-model SHA-256 manifest for downloaded weights. Root LICENSE is MIT.

Corrections: C1 — Pack 6 mislabels JUCE/Tracktion as AGPLv3; both are GPLv3/commercial dual (AGPL would trigger network-use disclosure; GPLv3 does not). C2 — Pack 9's CI workflow as printed violates Glenn's SHA-pin decision (`@v0` + `@master` pins) AND is a fragment (starts at `jobs:`, no `on:`/checkout/setup) — do not copy verbatim; re-pin to SHAs (checkout verified v4.2.2 SHA 11bd7190…). C3 — Pack 9's `scanners: "license"` + `severity: "HIGH,CRITICAL"` combination is suspect (license findings carry no severity). C4 — AboutLibraries 15.3.0 VERIFIED current (13 Oct 2026) but the book never states its toolchain floor (AGP 9 / Kotlin 2.4 / compileSdk 37; LexiForge is Kotlin 2.0.21, compileSdk 35). C13 — zero license/SBOM CI gates in ANY repo; no repo emits an SBOM on release. C18 — "CISA 2026 elements" is unsourced framing (CISA's SBOM guidance is 2021). C19 — Pack 2's IPC boundary does not dispose of Atlas #16 (the copied .proto schema files are the whole issue).

Decisions for Glenn: D1 Atlas #16 disposition (still needs qualified licensing review; the book adds Pack 2's shape but no new facts); D2 root LICENSE for IndiOSINT/TCS/Vision/Atlas; D3 Pack 9 gate adoption order + SHA re-pinning (token-blocked, draft-from-here); D5 LexiForge CC-BY-SA lexicon attribution + ML-BOM (model-card manifest per Pack 3 + SHA-256 for GGUF downloads, folds into SE-M2/K3); D8 AboutLibraries 15.3.0 adoption order + toolchain bumps; D10 SBOM-per-release (CycloneDX 1.7 + SHA256SUMS.txt) — Atlas #10 release job is the natural first.

Working notes (tuned to this repo): `~/workspace/research_notes/oss-licensing-compliance-sbom-master-handbook-notes.md` on Phoenix's side.

## v1.1 (5 Dec 2026) — Patched

Exactly 4 change sites, all in Packs 6 and 9; Packs 1–5, 7, 8, 10 are text-identical (all 22 decoder rows, 4 prompts, 10 Golden Rules unchanged). No new content beyond the corrections.

- **C1 FIXED** — Pack 6 table + dual-license callout now read GPLv3, not AGPLv3, for JUCE/Tracktion ("GPLv3 (not AGPLv3—no SaaS network-use trigger)").
- **C2 PARTIALLY FIXED** — Pack 9's CI workflow now has `on: [pull_request, push]` and all three actions at `@<40-char-commit-sha>` placeholders with "(never @v4/@v0/@master!)" warnings. A placeholder is still not a pin — real SHAs must be resolved before the gate lands; still missing `name:`, `permissions:`, step names. Do not copy verbatim.
- **C5 PARTIALLY FIXED** — Pack 9's hard-block tier now reads "Fails PR (exempt own GPL-3.0 on GPLv3-by-design repos)" with an allowlist comment, but only as a parenthetical — no worked policy, no allowlist snippet; Pack 10's decoder row and Golden Rule 9 still read as unconditional "block GPL-*".
- **Still wrong:** C3 (`severity: "HIGH,CRITICAL"` retained verbatim next to `scanners: "license"`), C17 (Pack 8 Free+Pro muddled wording), C18 ("CISA 2026" unsourced framing), C6/C19 (Pack 2 clean-room text unchanged — Atlas #16 caution still needs attaching). All other v1 findings stand as filed.

New decisions: D11 (lens must resolve real 40-char SHAs + add `permissions:`/`name:` before the Pack 9 gate lands; never paste the placeholders), D12 (Tagger carve-out mechanism must be designed and reconciled with Pack 10's unconditional rows). Lens recommendation: DELTA track, not a full re-audit.

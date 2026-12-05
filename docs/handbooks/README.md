# OSINT / Entity / GEDCOM Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `osint_entity_gedcom_complete_masterbook_5_2v44.pdf` — OSINT / Entity / GEDCOM Complete 10-Pack Masterbook, all 10 packs, 12 pp (1 pp per pack + 3 pp for Pack 10, which sits first in file order). Packs: 1 Polite Collection & SSRF; 2 Open Infra OSINT (RDAP, CT, Wayback); 3 Public Records & Normalization (NFKC, E.164, date bounds); 4 Entity Resolution (blocking, Jaro-Winkler, 3-tier bands); 5 Phonetics & CMUdict ARPAbet; 6 GEDCOM 5.5.1 & 7.0; 7 Provenance & Custody (claim-vs-fact, Admiralty A1–F6); 8 Link Graphs & Timelines (cycle-safe recursive CTE); 9 Privacy, Redaction & Golden ER CI Gates; 10 Gallery/Decoder/Index (4 blueprints, 22-row decoder, 3 prompt templates, Top 8 Golden Rules).

Fit here: Pack 5 (CMUdict/ARPAbet = the shipped phonetics table — the ETL ingests CMUdict, etl/build_lexicon.py:4,638,845; the phonetics table carries arpabet/rhyme_key_tail/etc.; etl/test_parse_arpabet.py exists — Pack 5's rhyme_tail IS the shape of the shipped table; VERIFIED CORRECT) + Pack 8 (the cycle-safe recursive CTE is the direct hit for LexiForge's findRootCousins, PF-M15, LexiconRepository.kt:749, no visited guard, no LIMIT) + Pack 3 (NFKC adjacent).

Working notes (tuned to this repo): `~/workspace/research_notes/osint-entity-gedcom-master-handbook-notes.md` (514 lines) on Phoenix's side.

## v1.1 (5 Dec 2026) — patched edition, replaces the v1 PDF above

- `osint_entity_resolution_gedcom_complete_masterbook_v1_1_7_z4yp.pdf` — OSINT Engineering, Entity Resolution & GEDCOM / Phonetics — Complete 10-Pack Masterbook (v1.1 Patched), 12 pp. Only Pack 4, Pack 6, and Pack 10's index/decoder changed; Packs 1, 2, 3, 5, 7, 8, 9 and all three prompt templates are text-identical to v1 (verified by full-text diff). Title/Subject/Author metadata now present (v1 had none).

C1 FIXED — Pack 4 now prescribes a hard-veto must-match gate on authoritative IDs (allotment/roll/patent #) BEFORE scoring: conflicting unique IDs return `HARD_VETO_NON_MATCH` — "Never treat unique IDs as a weighted scored field!" The two-Moseses case (Moses Al. 1331 vs Moses Al. 4357) is now protected by the book's own procedure, not just by the Rosetta guard in code (`RosettaAllotmentResolver.kt:152-156`). Caveats: the veto fires only when BOTH records carry an ID; enrollment numbers are not named; the weighted scoring formula was REMOVED (thresholds only now — any ER engine built from v1.1 needs its weights chosen, not copied).

C2 PARTIALLY FIXED — Pack 6's GEDCOM example is now multi-parent by construction: a list of (fam_xref, pedi) links per INDI, never a single parent column, PEDI birth/adopted/foster/sealing, "NEVER overwrite single father_id!" — matching how IndiOSINT's importer now stores PEDI (raw per-(indi,fam) map, `RecordImporter.kt:935,993-998`, role-mapped at `:1071+`). NOT fixed: the book still assumes an exporter exists (IndiOSINT has none — zero `exportGedcom`/`writeGedcom` hits) and still assumes unknown tags are preserved on import (they are dropped, counted in `skippedTags`); it shows TWO FAMCs, not the three-FAM-with-distinct-PEDI export shape for Glenn's triple-father contract (still a decision, D2); the book's PEDI set is not Glenn's role set (BIOLOGICAL/LEGAL/SOCIAL).

Still wrong in v1.1 (unchanged from v1): C3 sources still wrong (RDAP/CT/Wayback; no FamilySearch, BLM GLO, NARA, M595 — the records-OSINT pack still does not exist); C4 `normalize_name` bug unchanged ("José" → "jos" — do not paste verbatim); C5 ABT dates still collapse to ZERO_SEGMENT; C6 surname forms still split; C7 Pack 8 CTE still the direct hit for LexiForge's `findRootCousins` (PF-M15 — now `LexiconRepository.kt:812`, was `:749`; still depth-capped at 10, still no visited-path guard, still no LIMIT); C8 Admiralty vs ProvenanceGate unchanged; C9 100-year living filter still does not exist.

NEW correction from this re-verification — C23: the Termux-escape claim is STALE, do not carry it forward. `TermuxBridgeLauncher.isTermuxAvailable()` is hardcoded `false`; main commit 2575092 documents the escape was truly removed. The audit lens must drop the Termux-escape finding and re-verify any other Dec 2 finding against current main before re-filing.

Working notes (updated for v1.1): `~/workspace/research_notes/osint-entity-gedcom-master-handbook-notes.md` on Phoenix's side.

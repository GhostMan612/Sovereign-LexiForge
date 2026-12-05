# OSINT / Entity / GEDCOM Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `osint_entity_gedcom_complete_masterbook_5_2v44.pdf` — OSINT / Entity / GEDCOM Complete 10-Pack Masterbook, all 10 packs, 12 pp (1 pp per pack + 3 pp for Pack 10, which sits first in file order). Packs: 1 Polite Collection & SSRF; 2 Open Infra OSINT (RDAP, CT, Wayback); 3 Public Records & Normalization (NFKC, E.164, date bounds); 4 Entity Resolution (blocking, Jaro-Winkler, 3-tier bands); 5 Phonetics & CMUdict ARPAbet; 6 GEDCOM 5.5.1 & 7.0; 7 Provenance & Custody (claim-vs-fact, Admiralty A1–F6); 8 Link Graphs & Timelines (cycle-safe recursive CTE); 9 Privacy, Redaction & Golden ER CI Gates; 10 Gallery/Decoder/Index (4 blueprints, 22-row decoder, 3 prompt templates, Top 8 Golden Rules).

Fit here: Pack 5 (CMUdict/ARPAbet = the shipped phonetics table — the ETL ingests CMUdict, etl/build_lexicon.py:4,638,845; the phonetics table carries arpabet/rhyme_key_tail/etc.; etl/test_parse_arpabet.py exists — Pack 5's rhyme_tail IS the shape of the shipped table; VERIFIED CORRECT) + Pack 8 (the cycle-safe recursive CTE is the direct hit for LexiForge's findRootCousins, PF-M15, LexiconRepository.kt:749, no visited guard, no LIMIT) + Pack 3 (NFKC adjacent).

Working notes (tuned to this repo): `~/workspace/research_notes/osint-entity-gedcom-master-handbook-notes.md` (514 lines) on Phoenix's side.

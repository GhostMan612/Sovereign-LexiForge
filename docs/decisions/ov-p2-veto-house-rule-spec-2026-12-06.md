# OV-P2 — Carry the hard-veto + its gaps into OE-P7's deferred design (SPEC-ONLY)

- **Status:** SPEC-ONLY, decision-gated. No code in this file's PR. No LexiForge
  code is built from this spec until OV-D2 is decided and OE-P7's own gates
  are met.
- **Source:** Audit #23 (OSINT / Entity / GEDCOM 10-Pack v1.1 re-audit, 4 Dec
  2026), §8 OV-P2, §1 (C1), §4 (OV-m1), §9 (OV-D2). Book: OSINT / Entity /
  GEDCOM 10-Pack Master Handbook v1.1 Patched, Pack 4.
- **Date:** 6 Dec 2026 (Phase 3, Wave 1).

## 1. Why this spec exists

The v1.1 book FIXED the C1 gap book-side: Pack 4 now prescribes a hard-veto
must-match gate on authoritative IDs, verbatim:

```python
# 2. MUST-MATCH HARD VETO before scoring: conflicting unique IDs NEVER auto-merge!
#    if a.allotment_or_roll_id and b.allotment_or_roll_id and
#        a.allotment_or_roll_id != b.allotment_or_roll_id:
#        return "HARD_VETO_NON_MATCH" # Never treat unique IDs as a weighted scored field!
```

But as printed the gate is **one-directional** (OV-m1) and has three holes
(C1 caveats (a)–(c)). Any house rule or engine that copies the book verbatim
inherits all four. This spec states the corrected rule that OE-P7's design
must carry — it is the only place the correction is written down as a build
input.

**LexiForge impact: nil.** LexiForge has no entity-resolution surface (zero
`jaro` / `metaphone` / `gedcom` hits; no auto-merge anywhere — audit #23 §1).
This spec matters to the IndiOSINT side (house rule D1 / build D7) and to any
future OE-P7 ER-lite work in LexiForge. Nothing here is LexiForge code.

## 2. The three-state house rule (normative)

The veto as printed fires only on *conflict*. The house rule must state all
three ID states before it is adopted:

| ID state | Rule | Rationale |
|---|---|---|
| **Conflict** — both records carry an authoritative ID and they differ | `HARD_VETO_NON_MATCH` — never auto-merge | The book's rule, verbatim. A conflicting unique ID is never a weighted scored field. |
| **Agreement** — both records carry the *same* authoritative ID | At minimum `HUMAN_REVIEW` — never silent auto-merge on ID alone, never silent reject on name score alone | The book gives no rule for this case (OV-m1). Two records with the same allotment/roll/patent number but dissimilar names/dates (a typo'd name on a genuine same-person record, or a clerical ID re-use across two people) fall through to scoring, where the same thresholds can *reject* a true match (name similarity below 0.72 → `NON_MATCH` despite an identical authoritative ID) or merge on name similarity alone without the ID ever counting as positive evidence. |
| **Missing** — either record carries no authoritative ID | `HUMAN_REVIEW` | C1 caveat (a): the veto's guard is a conjunction on both IDs present. A record with a missing allotment number sails past the veto and scores its way in. The book gives no missing-ID handling (no "missing ID → HUMAN_REVIEW" rule, no completeness requirement). This hole is closed by policy, not by the book. |

Notes:

- "Authoritative ID" means allotment / roll / patent number. **Enrollment
  numbers must be named explicitly** in the house rule (C1 caveat (b)) — the
  book's veto is stated for "allotment/roll/patent #" only (zero `enrol` hits
  in the whole v1.1 text) — or explicitly excluded with a reason. Do not
  silently extend the veto to enrollment numbers, and do not silently leave
  them out.
- The book's own comment — "Never treat unique IDs as a weighted scored
  field!" — forbids the natural fix (scoring the ID) without supplying an
  alternative. The three-state rule above *is* the alternative: the ID is a
  gate with a stated positive half, not a score.
- The weighted scoring formula is GONE from v1.1 (v1 `:285` carried
  `0.5 * jaro_winkler + 0.3 * exact_year + 0.2 * jaccard`; zero `0.5` hits in
  v1.1). **Weights must be chosen and tuned on the golden fixture** (notes
  D11), not copied — the book no longer prescribes any. Thresholds are
  unchanged and are now the only numbers (≥0.88 AUTO / 0.72–0.87 REVIEW /
  <0.72 NO); the "Always keep a middle 'Human Review' band" sentence was
  also removed with the formula (present v1 `:277`, absent v1.1) — the band
  survives only inside the threshold line.

## 3. OE-P7 design requirements

When OE-P7 (Pack 4 ER-lite: blocking-key column + golden-pair fixture) is
ever built — and only then — its design doc must contain:

1. The three-state rule from §2, stated verbatim, before any code.
2. A weight-selection method: weights chosen and tuned on the golden
   fixture, with the tuning procedure recorded (notes D11). No weights
   copied from the book (there are none to copy).
3. The enrollment-number decision (named in the rule, or excluded with a
   reason).
4. Golden-fixture pinned cases: a **same-ID / dissimilar-name pair** and a
   **missing-ID pair** (the two cases the book leaves unhandled).
5. **No auto-merge band: REVIEW-only until precision is measured**
   (OE-P7's existing constraint, unchanged).

## 4. Acceptance

- OE-P7's design doc contains the three-state rule and a weight-selection
  method.
- The golden fixture includes a same-ID/dissimilar-name pair and a
  missing-ID pair as pinned cases.
- Enrollment numbers are named or explicitly excluded with a reason.

## 5. Sequencing and gates

- After OE-P6 and after TQ-M12's golden-set work (OE-P7's existing gates).
- Do not build before the fixture exists (H-OE-T2-3).
- Folds into OE-P7; **no separate build, no standalone PR**.
- Decision: **OV-D2** (adopt the hard-veto as a house rule — IndiOSINT-side;
  LexiForge needs no decision, it has no ER surface).

## 6. What would change this spec

- OV-P3 re-verifying the veto's code side on current IndiOSINT main
  (`RosettaAllotmentResolver.kt:152-160`, `AllotmentNumberModels.kt:14-16`)
  — if the clone read contradicts the reported citations, this spec's
  IndiOSINT half is re-filed from the verified code.
- A v1.2 book that states the positive/missing-ID halves: fold its wording
  in here and re-check the three states still hold.

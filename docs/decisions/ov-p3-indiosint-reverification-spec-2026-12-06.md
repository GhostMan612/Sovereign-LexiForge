# OV-P3 — IndiOSINT-lens follow-up: re-verify C12 / C13 / C23 + the veto's code side on current main (SPEC-ONLY)

- **Status:** SPEC-ONLY, IndiOSINT-side. No code in this file's PR. This is a
  work list for the IndiOSINT audit lens, not a LexiForge build.
- **Source:** Audit #23 (OSINT / Entity / GEDCOM 10-Pack v1.1 re-audit, 4 Dec
  2026), §8 OV-P3, §1–§4, §9 (OV-D1, OV-D2).
- **Date:** 6 Dec 2026 (Phase 3, Wave 1).

## 1. Why this spec exists

Audit #23's IndiOSINT-side claims are **reported-by-notes, unverifiable from
the LexiForge workspace**: there is no IndiOSINT clone under
`~/workspace/repos/` on this VM, so no IndiOSINT code citation in audit #23
was re-verified from a clone. The notes cite code; the Federal notes correct
the notes; this spec is the list of what the IndiOSINT lens must re-verify
against current IndiOSINT main before any of C1 / C2 / C12 / C13 / C23 /
OV-M1 is cited as code-verified.

**LexiForge impact: none.** LexiForge has zero ER / GEDCOM / Termux surface
(verified three ways in audit #23 §4.1). No LexiForge work exists in this
spec.

## 2. Items to re-verify (each at a stated commit on current IndiOSINT main)

### 2.1 The veto's code side (C1 / OV-P2 input)

- `RosettaAllotmentResolver.kt:152-160` — the 1331/4357 guard.
- `AllotmentNumberModels.kt:14-16` — the 1331 dual identity.
- Question to answer: does the shipped guard match the book's v1.1
  hard-veto shape (conflict → veto), and does it handle the agreement and
  missing-ID states (OV-P2 §2), or does it inherit the book's
  one-directional gap?

### 2.2 The GEDCOM halves (C2)

- `RecordImporter.kt` PEDI lines and `skippedTags` (`:937,1008,1017` as
  reported) — does the importer still drop unknown `_TAG` subtrees, and
  does it preserve multi-FAMC links with distinct PEDI?
- The three-fathers contract (BIOLOGICAL / LEGAL / SOCIAL): is there a
  three-FAM-with-distinct-PEDI export shape (notes D2), and is there a
  PEDI↔role mapping table (book PEDI = birth/adopted/foster/sealing;
  Glenn's roles = BIOLOGICAL/LEGAL/SOCIAL)?

### 2.3 C12 — the Dec 2 re-audit `promote()` finding

- `VerifiedLandChainViewModel.kt:244-258` — is the ≤5% GIS-acreage gate
  now in place (reported: the acreage half of the finding is stale)?
- `VerifiedLandChainViewModel.kt:271-272` — do `authority = null,
  issueDate = null` remain, and does the NARA link stay optional by
  design?

### 2.4 C13 — the Dec 2 KYC-gate claim

- `DocumentAttachmentValidator.kt` — is it a magic-byte allow-list + 2 MiB
  cap + SHA-256 receipt (reported: the "deny-list passing any file over
  128 bytes" claim does not match current code)?

### 2.5 C23 / OV-M1 — the Termux split (the load-bearing item)

Audit #23 struck C23 as written ("Termux escape still live-called") but
**split, not deleted** it. Both directions must be verified separately:

| Direction | Mechanism | Reported status |
|---|---|---|
| Outbound: app → Termux shell launch (`TermuxBridgeLauncher.launch()`) | `isTermuxAvailable()` hardcoded `false`; `launch()` returns `REFUSED` in all builds; main commit 2575092 "docs(rosetta): Termux bridge is no longer an escape (#42)"; `FieldBridgeStatus.kt:60-61` | **STRUCK (closed)** |
| Inbound: Termux → app file-drop (`LocalTermuxIngester`) | `SovereignNodeService` boots the ingester via `launchFieldReturnLegPipeline` (`:4846`); polls plaintext JSON drops in `<external>/sovereign_mantle/mesh/outbox/to_android/`; seals them into the ledger | **SURVIVES as OV-M1** |

Verify, in the clone:

1. The launcher refusal (outbound closed) at the cited lines.
2. The `launchFieldReturnLegPipeline :4846` watch/poll/seal path.
3. The drop directory and its writability (outside the app's private
   storage — any app/process with external-storage write access can
   plant content there).
4. **Lane-by-lane session gating:** graph events session-gated, but
   custody / parcel / blueprint lanes session-independent (reported,
   Federal notes C13) — confirm or correct, lane by lane.
5. The All-Files skip: the pipeline runs only when All-Files access is
   granted; confirm the skip condition.
6. The `guide_pack_seed.json` quote in situ: "That transient window is
   the one part of the current design that still resembles what caused
   the teardown."
7. The Federal-book check: the Federal **book** text itself says nothing
   about Termux (`grep -c -i termux` = 0 on the raw extraction) — the
   two-direction split lives in the Federal **ingest notes**, not the
   book. Confirm the notes passage (Federal notes C13, lines 408–410)
   is quoted accurately.

**Why OV-M1 is Major (reported characterisation):** an unauthenticated
write path into a sealed, append-only ledger is a trust-boundary violation
by construction. Severity is filed on the strength of that
characterisation; the existence and live-called status are reported, not
verified — if a clone read contradicts C13, downgrade or strike OV-M1
accordingly.

## 3. Acceptance

- Each citation in §2 either **re-confirmed at a stated commit** or
  **struck**, with the corrected line numbers recorded.
- C12 / C13 / C23 closed out one way or the other.
- OV-M1 **confirmed, downgraded, or struck** on clone evidence.
- The veto's three-state house rule (OV-P2) **adopted or explicitly
  deferred** as D1/D7.

## 4. Sequencing and gates

- Whenever the IndiOSINT lens next runs.
- **Blocked on access to an IndiOSINT clone** — none exists on this VM.
  Do not attempt this verification from the LexiForge workspace; the
  citations above are reported, not verified, until a clone read lands.
- Decisions: **OV-D1** (Termux return leg: seal the ingester's
  plaintext-drop window, or accept it as the spider fleet's return leg —
  adopts Federal notes D8 verbatim; note the partial session gate when
  deciding: Option B accepts the custody/parcel/blueprint asymmetry,
  Option A should cover all four lanes, not just graph events; Glenn may
  prefer to wait for this OV-P3 read before deciding, or decide on the
  reported evidence) and **OV-D2** (veto house rule — see OV-P2).
- No LexiForge angle to either decision.

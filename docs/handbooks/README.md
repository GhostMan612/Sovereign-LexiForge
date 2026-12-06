# Handbooks

## Flutter Play Billing, RTDN Integrity & Play Asset Delivery — Complete 10-Pack Masterbook

- **Set:** #56 (Wave 4, book 1 of 5) — first book in the program written for Flutter billing.
- **File:** `flutter_play_billing_rtdn_integrity_pad_complete_masterbook_v1_1.pdf` (1,271,477 bytes, 12 pp, A4)
- **Pins:** `in_app_purchase: ^3.3.1`, `com.google.android.play:integrity:1.6.0`, `com.google.android.play:asset-delivery-ktx:2.3.0`
- **Notes:** `~/workspace/research_notes/flutter-play-billing-rtdn-integrity-pad-master-handbook-notes.md`

Closes the #1 gap from the 5 Dec matrix gap analysis (Flutter billing path — the
Play Billing book #42 was Kotlin-native throughout) plus the Play backend
RTDN/Integrity and Play Asset Delivery gaps.

### Fit — LexiForge (strongest fit)

LexiForge has **no billing surface at all** (zero `billing-ktx` / Integrity / PAD
hits in `android/`) — the book is a build spec, not a fix list. The PAD ceiling is
the headline, and it is decided by LexiForge's own tier numbers
(`GgufTier`, `ModelCatalog.kt`): **LITE 491 MB, BALANCED 1,117 MB, PRO 2,105 MB**.

- **LITE fits** a single on-demand pack (< 512 MB cap).
- **BALANCED needs a 3-way split** into ≤ 512 MB packs (or stays on HTTP).
- **PRO exceeds the 2 GB all-packs total cap** — PAD cannot carry PRO at all, split or not.
- The slim lexicon (138 MB) and full lexicon (323 MB) fit install-time / fast-follow.

**Prompt 4 is the downloader target:** migrate a model to PAD — but it is true only
for the two smallest payloads; the book never gives the reader the ceiling that
decides this (C1). Prompt 1 (Flutter Play Billing + offline entitlement repository,
HMAC-signed `CachedEntitlement`, 14-day offline grace) is the billing work order;
Prompt 2 (idempotent RTDN backend) and Prompt 3 (Play Integrity 1.6.0 server gate)
have no backend to run on yet — same constraint as book #42's Packs 4–5.

### Decisions (D1–D5 in the notes)

- **D4 — LexiForge PAD: which payloads?** Slim lexicon → install-time/fast-follow;
  LITE → on-demand; BALANCED → split 3×512 MB or stay on HTTP; PRO → stays on
  HTTP. Or defer PAD until the downloader hardening (SE-P1 / LA-P2) lands.
- **D5** — Tagger Whisper: migrate to PAD or keep the HTTP downloader?
- Billing Library floor is 8 (Billing 7 cutoff passed 31 Aug 2026; the extension
  window to 1 Nov 2026 has also passed).

## v1.1 (6 Dec 2026) — Patched

Patch revision: the book's tier and ceiling numbers are now stated in-book, and the
Billing floor is restated for the next deadline. Pins re-verified live 6 Dec 2026 —
`in_app_purchase` 3.3.1, Play Integrity 1.6.0, `asset-delivery-ktx` 2.3.0 are all
still the latest. **Lens: DELTA track, not a full re-audit.**

- **D11 — LexiForge tier table (now the book's own table):** LITE → one on-demand
  pack; BALANCED → 3× ≤512 MB split (or stays on HTTP); PRO → external downloader
  (PAD cannot carry it at any split). The 1 GB install-time combined cap is
  restored in the book (C14) — slim lexicon (138 MB) + full lexicon (323 MB) fit
  install-time / fast-follow under it.
- **C13/D12 — Billing 9.1.0 floor:** the book now states the next floor — Billing
  Library 9.1.0, deadline 31 Aug 2028. LexiForge already clears it (no billing
  surface at all yet; any future billing work targets 9.1.0+ from the start).
- **C1 PARTIALLY FIXED — PAD ceilings now printed:** the 512 MB per-pack ceiling
  and the 2 GB all-packs total are stated in-book; the tier table above is the
  book's own. Still partial: the book does not work the BALANCED 3-way split
  through to a concrete pack layout.
- **C3 PARTIALLY FIXED — filename corrected:** the Pack 8 example now prints
  `ggml-base.en.bin` (the actual filename). Still partial: the example still
  merges two apps' payloads into one pack (141 MB Whisper is Tagger's, 137 MB
  lexicon is LexiForge's) — read the numbers per app, not per pack.
- **C2 STILL WRONG:** the Billing floor is still never stated as a version
  requirement in the body text (the 9.1.0 floor above comes from the v1.1
  changelog, not from a Pack section) — attach the floor to every Pack 1
  citation.
- **C9 STILL WRONG:** the Pack 6 state machine still omits PENDING and
  PENDING_PURCHASE_CANCELED (the latter must map to OFF).

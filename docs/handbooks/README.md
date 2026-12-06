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

**Live PAD limits** (Play Console Help, re-verified live 6 Dec 2026 —
https://support.google.com/googleplay/android-developer/answer/9859372):
**1.5 GB per pack; 4 GB install-time cumulative; 30 GB on-demand/fast-follow
cumulative; max 100 packs; 34 GB total compressed download size.** Sizes below
are in MB (decimal) as printed by `ModelCatalog.kt`; GGUF files are
near-incompressible, so raw ≈ compressed for the GGUF rows. Verdicts are
unit-robust (BALANCED fits one pack on either MB/MiB reading; PRO exceeds the
per-pack ceiling on either reading).

| Payload | Size (from code) | Live-limits verdict |
|---|---|---|
| LITE GGUF | 491,400,032 B (`ModelCatalog.kt:19`) | **One on-demand pack** (1,008.6 MB headroom) |
| BALANCED GGUF | 1,117,320,736 B (`ModelCatalog.kt:29`) | **One on-demand pack** (382.7 MB headroom) — **no split** |
| PRO GGUF | 2,104,932,768 B (`ModelCatalog.kt:39`) | **2-pack split** (~1,052.5 MB each); fits 30 GB cumulative — **PAD can carry PRO, split** |
| Slim lexicon `.gz` | 137,961,983 B (`LexiconDownloadManager.kt:101`) | One pack, install-time / fast-follow / on-demand |
| Full lexicon `.gz` | 322,615,004 B (`LexiconDownloadManager.kt:108`) | One pack, install-time / fast-follow / on-demand |
| Slim + full `.gz` | 460,576,987 B | **Fits install-time total (460.6 < 4,000 MB)** |

Plain language: LITE → one on-demand pack; BALANCED → one on-demand pack
(no split); PRO → 2-pack split on-demand, or stays on HTTP (split-cost
decision = audit #24 FL-D1, open); slim + full lexicon → install-time or
fast-follow under the 4 GB install-time cumulative.

> **Superseded book figures — do not use as the binding constraint.** The
> v1.1 book prints the 2020 PAD-guide ceilings (512 MB per pack, 2 GB
> all-packs total) and the v1.0 book printed a 1 GB install-time combined
> cap. No live Google page states 512 MB today, and the live install-time
> cumulative is 4 GB, not 1 GB. Whether the 512 MB / 2 GB figures still
> hold at the AAB/bundletool layer is an unverified hypothesis (audit #30
> §3): the live PAD guide no longer displays a "Download size limits"
> section, and Unity 6000's current docs generate single 1.5 GB packs
> validated against the Play Console limits alone. The table above uses
> the live Play Console numbers as binding.

**Prompt 4 is the downloader target:** migrate a model to PAD — under the
live limits in the table above it holds for all three tiers (LITE and
BALANCED each fit one on-demand pack; PRO needs a 2-pack split, or stays
on HTTP per FL-D1). The book itself still prints only the superseded 2020
ceilings (C1), so the live ceiling that decides this lives in this README,
not in the book. Prompt 1 (Flutter Play Billing + offline entitlement repository,
HMAC-signed `CachedEntitlement`, 14-day offline grace) is the billing work order;
Prompt 2 (idempotent RTDN backend) and Prompt 3 (Play Integrity 1.6.0 server gate)
have no backend to run on yet — same constraint as book #42's Packs 4–5.

### Decisions (D1–D5 in the notes)

- **D4 — LexiForge PAD: which payloads?** Slim lexicon → install-time/fast-follow;
  LITE → on-demand (one pack); BALANCED → on-demand (one pack, no split);
  PRO → 2-pack split on-demand or stays on HTTP. Or defer PAD until the
  downloader hardening (SE-P1 / LA-P2) lands.
- **D5** — Tagger Whisper: migrate to PAD or keep the HTTP downloader?
- Billing Library floor is 9.1.0 (deadline 31 Aug 2028; the 9.1.0 floor is
  stated here in the README/changelog, not in the book body — see C13/D12
  below). LexiForge already clears it (no billing surface at all yet; any
  future billing work targets 9.1.0+ from the start).

## v1.1 (6 Dec 2026) — Patched

Patch revision: the book's tier and ceiling numbers are now stated in-book, and the
Billing floor is restated for the next deadline. Pins re-verified live 6 Dec 2026 —
`in_app_purchase` 3.3.1, Play Integrity 1.6.0, `asset-delivery-ktx` 2.3.0 are all
still the latest. **Lens: DELTA track, not a full re-audit.**

- **D11 — LexiForge tier table (corrected under live limits, audit #30
  §5 — NOT the book's own table):** LITE → one on-demand pack; BALANCED →
  one on-demand pack (no split); PRO → 2-pack split on-demand (or stays on
  HTTP — split-cost decision = audit #24 FL-D1, open); slim + full lexicon
  (460.6 MB) → install-time / fast-follow under the **live 4 GB**
  install-time cumulative. The book never names LITE/BALANCED/PRO and
  prints none of the 491/1,117/2,105 MB figures — the table is this
  README's, built from `ModelCatalog.kt` under the live Play Console
  limits (1.5 GB/pack, 4 GB install-time, 30 GB on-demand/fast-follow,
  100 packs, 34 GB total). The v1.0 book's 1 GB install-time combined cap
  was dropped in v1.1 (C14) and is superseded by the live 4 GB figure —
  it is recorded here only as the superseded v1.0 figure, never as the
  current limit, and nothing in the book "restores" it.
- **C13/D12 — Billing 9.1.0 floor:** the next floor — Billing Library
  9.1.0, deadline 31 Aug 2028 — is stated here in the README/changelog,
  not in the book body (the book prints no 9.1.0 floor). LexiForge already
  clears it (no billing surface at all yet; any future billing work
  targets 9.1.0+ from the start).
- **C1 PARTIALLY FIXED — PAD ceilings now printed, but stale as the
  binding constraint:** the book prints the 2020 PAD-guide ceilings
  (512 MB per-pack, 2 GB all-packs total); the live Play Console limits
  (1.5 GB/pack, 4 GB install-time, 30 GB on-demand/fast-follow, 100
  packs, 34 GB total) are the binding constraint and are carried in the
  corrected table above. Until a v1.2 book prints the live numbers, this
  README is the only place the correct numbers live.
- **C3 PARTIALLY FIXED — filename corrected:** the Pack 8 example now prints
  `ggml-base.en.bin` (the actual filename). Still partial: the example still
  merges two apps' payloads into one pack (141 MB Whisper is Tagger's, 137 MB
  lexicon is LexiForge's) — read the numbers per app, not per pack.
- **C2 STILL WRONG:** the Billing floor is still never stated as a version
  requirement in the body text (the 9.1.0 floor above comes from the v1.1
  changelog, not from a Pack section) — attach the floor to every Pack 1
  citation.
- **C9 STILL WRONG in the book — and the seeded fix must NOT be copied
  literally:** the Pack 6 state machine still omits PENDING and
  PENDING_PURCHASE_CANCELED. The correct spec is the full 9-state
  `subscriptionsv2` map (audit #24 §4) with a fail-closed default:
  `PENDING` → OFF; `PENDING_PURCHASE_CANCELED` → resolve via
  `subscriptionsv2.get` on the `linkedPurchaseToken` first — if a linked
  token is present, the verdict comes from the linked subscription (a
  linked-token-ACTIVE upgrader stays ON); only a no-linked-token
  pending-cancel is unconditionally OFF; `UNSPECIFIED` → OFF. A blanket
  OFF on `PENDING_PURCHASE_CANCELED` wrongly revokes paying upgraders
  (audit #24 FL-M5). Test shape: 11 fixtures (9 states +
  linked-token-ACTIVE → ON via old token + no-linked-token → OFF).
  Spec-only until FL-D2 picks a monetization shape; folds into standing
  FL-P5 — do not open a second plan.

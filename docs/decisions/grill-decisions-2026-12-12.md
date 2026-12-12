# Grill Decisions — 12 Dec 2026 (Glenn, recorded by Phoenix)

Fifteen decisions taken in a single grilling session after the
post-Turn-5 work-orders completed (main `320177c`). Each entry:
decision, rationale in one line, and the concrete follow-up it
unblocks. REPO_STATE §"What remains" is updated in the same change.

## Catalog & licensing

1. **LC-D1 — PRO tier shelved, catalog kept.** Qwen2.5-3B (Qwen Research
   License, non-commercial) stays in `ModelCatalog` with its verified
   pins but is never offered/downloadable in-app (`offered = false`,
   excluded from tier selection lists and suggestions). LITE/BALANCED
   (Apache-2.0) are the offered tiers. Reversal is a one-flag change
   after qualified license review.
2. **GGUF catalog is canonical; spec §1 loses.** The Qwen2.5 tier set
   (0.5B/1.5B/3B-shelved) stands; the Qwen3.5-0.8B/LFM3-1.7B line in
   REPO_STATE's GGUF note was the stale side (no blueprint text carries
   it). No catalog swap.
3. **D3 / LV-P1 (#100) — mandatory at first release.** The license/SBOM
   gate template may land advisory (non-blocking); it becomes blocking
   when the first release is tagged. #100 stays draft until that point.
4. **D5 CC-BY-SA — assume share-alike binds the derived lexicon.**
   Ship the DB under CC BY-SA with attribution; no proprietary
   relicensing of Kaikki/Wiktionary-derived data. Compatible with the
   free+donations model (decision 7); no counsel review commissioned.

## Engine & downloads

5. **R2/PF-M11 — release the GGUF engine on stop.** `onStop` releases
   the native engine (frees ~1–2 GB heap on 4 GB devices); next turn
   reloads lazily. First-turn-after-return reload cost accepted.
6. **Lexicon callTimeout — keep none.** Documented rationale stands
   (323 MB+ downloads on slow links; stall watchdog + resumable `.part`
   bound the risk).
7. **Model callTimeout — add it, with device verification.** One-line
   generous cap on the model download client plus a Moto leg proving
   `DownloadRetryPolicy` stall accounting still behaves.
8. **BG-D1 — keep the WorkManager/UIDT resumable engine.** The
   DownloadManager migration is rejected post-hardening (#235/#236,
   device-verified); PB/UDT evaluation is superseded.
9. **BG-P6 durable half — verify reboot-survival on Moto.** Start a
   download, reboot mid-transfer, confirm reattach + completion.

## Toolchain & release

10. **Signing (D2) — GitHub Secrets + Play upload keystore.** CI signs
    release builds from encrypted secrets; local builds take signing
    props from the environment; no key material in the repo.
11. **PB-P2 release gate — adopt the spec'd gate.** `release.yml`:
    minified assemble + 16 KB check + lint + tests + device smoke
    (per `docs/decisions/pb-p2-release-yml-spec.md`). Debug APK
    already passes the 16 KB gate in CI; minified release is the new
    surface.
12. **AGP 9.x/Gradle 9.6 (#212 deferred) — next spare cycle.** Dedicated
    major-upgrade WO (AGP 9.5.3 + Gradle 9.6 + Kotlin/KSP cascade),
    not a Dependabot bump. Gradle 8.9 is already CI-flagged stale.
13. **JVM shuffle (S12) — Route A.** CI shuffle step with seedable
    ordering in `android-unit-tests`.

## Data & security

14. **KG D1 sqlite-vec — adopt, scoped as a spike first.** Spike:
    link `vec0.so`, 16 KB-proof it, tiny embedding bake-off, RRF
    prototype over a sample. Full adoption (933k-word embeddings +
    `embedding_model`/`dims` db_meta lock) gated on spike results.
15. **SE-M3 SQLCipher — design key custody first, defer the build.**
    Keystore-wrapped key + export/recovery semantics documented before
    any encryption lands; plaintext app-private storage meanwhile.
    **KG-M8 size cap — 1.2 GB expanded (full).** Today's full is
    869 MB; breaching 1.2 GB in a future rebuild forces a data-cut
    review. **SE-T2 D7 — explicitly deferred and closed.** No fresh
    track commissioned; recorded here so the decision stops recurring.

## Monetization & process

16. **D11 — free + donations/contributions.** No Play Billing surface
    (PB-P9/PB-P10 stay gated/deferred); no subscription backend.
17. **Device legs — one Moto session per leg-group, WO-driven.**
    Remaining: GGUF D1–D9, AU-P2, BG-P1 shedding, BG-P3, S9
    smoke/am-kill, BG-P6 reboot leg (decision 9), plus baseline-profile
    generation + connected macrobenchmark run.
    Evidence under `docs/qa/runs/` per the D15 ledger shape.

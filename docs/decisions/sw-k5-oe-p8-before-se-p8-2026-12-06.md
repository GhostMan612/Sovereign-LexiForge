# SW-k5 sequencing record: OE-P8 before SE-P8 (deep audit §8 / SW-P13)

Status: **sequencing constraint recorded — no code. OE-P8 is unscoped.**

## The ordering

SE-P8 (pinning) must not be built until OE-P8 (redirect policy) is scoped
and landed: Hugging Face `/resolve` 302-redirects to the Xet CDN, so any
pinning decision that assumes a stable URL is designed against the wrong
URL until the redirect policy is settled. Order: **OE-P8 first, SE-P8
second.** This is a sequencing constraint, not a code fix, and no SE-P8
code exists to change.

## Current state (verified 6 Dec 2026)

- OE-P8: **unscoped** — no PR and no branch in
  `GhostMan612/Sovereign-LexiForge` (searched PRs and branches). Nothing
  may start SE-P8 until OE-P8 is scoped.
- MB-P2 (#106, merged 6 Dec 2026) recorded MockWebServer redirect-behaviour
  evidence: a generic cross-host 302 is followed by the production default
  client and carries no credentials
  (`LexiconDownloadManagerTest`, "MB-P2 cross-host redirect is followed and
  carries no credentials"). That evidence does **not** model the HF → Xet
  hop specifically — no `Range` header across the redirect, no HF `/resolve`
  URL shape — so it does not satisfy the "MB-P2's redirect tests must cover
  the HF → CDN hop" requirement in the queue. Covering the HF → CDN hop is
  OE-P8's acceptance item, not SE-P8's and not a follow-up to MB-P2 alone.

## What unblocks SE-P8

1. OE-P8 scoped (redirect policy for the HF `/resolve` → Xet CDN hop,
   including the `Range`-across-redirect behaviour and the credential rule
   MB-P2 already evidences generically).
2. OE-P8 landed (or Glenn records the redirect policy as settled by the
   MB-P2 evidence plus a written policy — his call, not this record's).
3. Only then SE-P8 pinning is designed against the settled URL shape.

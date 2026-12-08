# GGUF hardened status quo — completion note

Date: 7 Dec 2026 ~22:35 CST. Repo: GhostMan612/Sovereign-LexiForge.

## Result: MERGED

- **PR #158** — "gguf: hardened status quo — convergence hint, rename-resilient resolve, grant recovery, index hardening, deletion guard (D9–D13)"
- Merge commit (squash): `708d2f903fd4e5e96f3b00ed527ccad1ba7a6452` (parent `0a57ee49`)
- Main is now `708d2f90` (verified live).
- Branch `gguf/hardened-status-quo`: auto-deleted by GitHub on merge (explicit delete 422'd "Reference does not exist"; GET confirms 404).

## Commits in the PR

1. `5a8ada63171c445019dafb9c67e1f9a0f5373b6d` — the build (D9–D13 + item 6).
2. `88133dc8082f913b75b77f1be3a368db9e1586be` — compile fix (ScannedFile nesting, local-function order).

## CI

- Run 47934248010 on head 5a8ada63: etl-tests SUCCESS, android-unit-tests FAILURE (2 compile errors: `ScannedFile` unresolved — companion-nested class needs the Companion qualifier; SettingsSheet local functions called before declaration).
- Run 47935090868 on fixup head 88133dc8: etl-tests SUCCESS, android-unit-tests SUCCESS. PR MERGEABLE/CLEAN. Marked ready, squash-merged with expectedHeadSha pinned.

## What was built (design §3 items 1–4 + 6, + item 5 guard)

- D9 convergence hint (`EXTRA_INITIAL_URI` = Documents/.Sovereign_GGUFs).
- D10 rename-resilient resolution (stored folder document ID, ID-first + name fallback).
- D11 grant-recovery on startup (LexiForgeApp.initApp + Settings refreshShared).
- D12 models.json single-writer convention + rescan-rebuild ("Rebuild index"); scan() no longer writes the index.
- D13 deletion guard, lease/refcount (Glenn, 7 Dec ~16:13 CST): lease on model open only; live lease blocks deletion with a prompt naming file + leasing package; 30-day stale rule (spec value, unchanged); only-copy confirmation; missing/corrupt leases array = no guard, never a load failure.
- Item 6 onboarding copy names Documents/.Sovereign_GGUFs (Settings + download error).

## Files changed (6)

- `ai/SharedGgufStore.kt` (+~230), `ai/SharedModelIndex.kt` (+~180), `ai/ModelDownloadManager.kt` (+1/−1), `ui/settings/SettingsSheet.kt`, `LexiForgeApp.kt` (+6), `ai/SharedGgufStoreHardenedTest.kt` (new, 19 pure JVM tests).

## Untested (device legs, in the PR body for Glenn's Moto G)

T1 exact EXTRA_INITIAL_URI string + not-yet-created-folder picker behaviour; T2 grant survival after app data-clear; T7 rename behaviour + document-ID fix; a real cross-app lease is only observable on device (two Sovereign apps sharing the folder). No device verification claimed.

## Flag for the parent (not a blocker for this merge)

Mid-task, the alignment synthesis updated with a note that immediately after the decision-3 call Glenn proposed a scan-in-place GGUF picker (scan local storage, use files where they are, no copy into a shared folder) as an alternative to the shared folder, with both designs live until he chooses and "no further GGUF builds or merges should diverge on either path". I merged per the standing rule as instructed; if Glenn wants the shared-folder path held pending that choice, this merge is the one to revisit. The D13 guard is additive to the shared-folder design and does not itself block a scan-in-place decision.

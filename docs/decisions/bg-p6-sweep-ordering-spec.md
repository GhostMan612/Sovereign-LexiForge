# BG-P6 durable half — startup sweep vs. post-reboot install (device finding + fix design)

**Status:** SPEC (12 Dec 2026). Device evidence from the BG-P6 reboot leg on BLU
B160V (`7040016025040287`), current main `f37e9c2`. No code in this document.

## Finding (verified on device)

Reboot mid-download of the FULL lexicon, current main:

1. Before reboot the transport had completed: `files/lexicon.db.gz.download`
   held exactly the pinned 361,238,273 bytes, and decompression was in progress
   (`files/lexicon.db.download` growing, 676 MB at reboot time). The download
   row is durable in `databases/downloads.db`.
2. After reboot, on first app launch, `LexiForgeApp.onCreate` runs
   `LexiconDownloadManager.sweepStaleTempFiles(filesDir)`, which unconditionally
   deletes `lexicon.db.gz.download`, `lexicon.db.download`, and `lexicon.db.tmp`.
3. The reattach pass then finds the COMPLETED row, but its destination file is
   gone. The lexicon reattach install returns early
   (`if (!destination.exists()) return@runCatching`) and never calls
   `controller.deleteRecord` for the row. The UI shows "Downloading Full… 0%"
   while nothing progresses; the installed lexicon remains the previous Slim
   (175,679 words) after 10+ minutes.

This is the device confirmation of two audit residuals in combination:
the COMPLETED-row orphan across process death (audit finding 8b) and the
sweep's inability to distinguish a crashed run's temp from a
completed-transport file awaiting install. The `.part` resume file is not
swept, but by the time transport commits, `.part` has been renamed to the
destination name -- so the sweep destroys the only copy of the verified bytes.

## Fix design (for the implementation WO)

**Principle: the sweep may only delete files no live row references.**

1. In `LexiForgeApp.onCreate`, move the sweep from the early position into the
   managers' reattach sequence, or make it take a `keep: Set<String>` of file
   names referenced by non-terminal rows (QUEUED/RUNNING/PAUSED/COMPLETED,
   read once from `downloads.db` off the main thread inside the existing
   `reattachPending()` coroutine of `LexiconDownloadManager`, before the sweep
   call). Rows are durable, so this check is cheap and correct across process
   death.
2. Keep deleting `lexicon.db.tmp` unconditionally (bundled-seed temp; never a
   resume artifact).
3. Make the lexicon reattach install path **always resolve the row**: when the
   destination is missing and the row is COMPLETED, treat it as installed or
   fail the row with a clear message, then `deleteRecord` -- never leave a
   COMPLETED orphan that keeps the UI in a fake "Downloading" state.
4. Optional hardening: re-verify the copied gz against the pinned SHA before
   install on the reattach path (the engine already verified at commit; a
   second check is cheap relative to the 323 MB decode and protects against
   partial writes).

## Acceptance tests

- JVM: sweep with a keep-set retains named files and deletes unnamed ones;
  reattach with a COMPLETED row whose destination is missing ends in a
  terminal state (installed-or-Failed) with the row deleted, not an orphan.
- Device (BLU or Moto): start FULL download, reboot when the gz destination is
  complete (poll for its exact pinned size), relaunch: the download either
  resumes from `.part` or installs from the surviving destination, and the
  installed lexicon reaches 933,629 words. Re-run this leg script; it is the
  acceptance evidence.

## Implementation (12 Dec 2026)

Built as `fix/bg-p6-sweep-ordering`:

- The sweep is keep-set-scoped: `sweepStaleTempFiles(filesDir, keep)` never
  deletes a file a durable row references (QUEUED/RUNNING/PAUSED/COMPLETED);
  `lexicon.db.tmp` is always swept. It runs inside
  `LexiconDownloadManager.reattachPending`, after reading `downloads.db` on
  the IO coroutine; the manager's unconditional init deletes are gone. The
  synchronous app-startup sweep now only removes the bundled-seed temp.
- `reattachPending` resolves COMPLETED rows explicitly (they are not part of
  `reattachAll`'s live set): install when the destination exists, delete the
  row when it is gone, fail the row with a surfaced error when the install
  fails. The install re-checks the destination under the download lock.

Device acceptance (BLU B160V `7040016025040287`, 12 Dec): Full download
started, rebooted with the compressed destination at exactly 361,238,273
bytes and the gunzip in progress (18.6 MB). After reboot + unlock, the `.gz`
had survived the sweep, reattach installed it, and a fresh app start showed
`words: 933629` in Settings. The stuck "Downloading 0%" state did not recur,
the row was deleted, and logcat had no crashes.

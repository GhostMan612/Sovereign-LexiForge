// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// Q5 (REA auto-copy): the stuck-download watchdog from QuickDic
// (github.com/rdoeffinger/Dictionary @ 0f83729, Apache-2.0 —
// DictionaryManagerActivity.checkStuckDownload, posted 2 s after enqueue,
// removes a download still PAUSED/PENDING and shows a no-network error).
// LexiForge adaptation — the shape, not the timing or the remedy:
//  - QuickDic's 2 s grace fits the system DownloadManager, which starts a
//    download immediately. LexiForge's runners are the UIDT job and
//    WorkManager, both asynchronous and constraint-gated, so a download
//    can legitimately sit QUEUED for seconds-to-minutes before a runner
//    materialises. The grace is therefore 60 s before a nudge and 10 min
//    before giving up — judgment calls, documented here, not from the
//    source.
//  - QuickDic REMOVES the stuck download. LexiForge does not delete
//    resume state on a hunch: past the grace the row is RESCHEDULED
//    (nudged — the scheduler may simply never have fired for it), and
//    only past the give-up, with still no runner anywhere, is it FAILED
//    with a clear error, so the UI surfaces it instead of spinning
//    forever and the user can retry from the kept `.part`.
//  - "No runner anywhere" is the real scheduler's `hasRunner`: an
//    in-process runner, a pending UIDT job, or unfinished WorkManager
//    work all count. A row waiting on a WorkManager network constraint
//    therefore reads as running, not stuck.
// This object is pure (no DAO, no scheduler, no clock): the controller's
// `sweepStuck` applies it. No Room schema change — the decision uses
// `createdAt` + status + `hasRunner` alone.

package com.sovereign.lexiforge.ai.download

object StuckDownloadWatchdog {
    /** A scheduled runner has this long to materialise before the row is nudged. */
    const val GRACE_MS = 60_000L

    /** Past this with no runner anywhere, the row is failed instead of nudged. */
    const val GIVE_UP_MS = 10 * 60_000L

    /** Surfaced when a row is failed as stuck. */
    const val STUCK_ERROR = "Download stuck: queued but never started"

    sealed interface Action {
        /** Not stuck (or not a QUEUED row): leave it alone. */
        data object Ok : Action

        /** QUEUED past the grace with no runner: schedule it again. */
        data object Reschedule : Action

        /** QUEUED past the give-up with no runner: fail it so it surfaces. */
        data object Fail : Action
    }

    /**
     * Decides what to do with one row. Fires ONLY for a QUEUED row with no
     * runner anywhere after the grace period — a young row, a row with a
     * runner, and any non-QUEUED row are all [Action.Ok].
     */
    fun check(row: DownloadRecord, nowMs: Long, hasRunner: Boolean): Action {
        if (row.status != DownloadStatus.QUEUED) return Action.Ok
        if (hasRunner) return Action.Ok
        val ageMs = nowMs - row.createdAt
        return when {
            ageMs < GRACE_MS -> Action.Ok
            ageMs < GIVE_UP_MS -> Action.Reschedule
            else -> Action.Fail
        }
    }
}

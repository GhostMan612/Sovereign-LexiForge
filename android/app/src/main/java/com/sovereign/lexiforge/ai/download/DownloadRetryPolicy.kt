// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): the retry/stall/416/ETag decisions from PocketPal AI's
// download package (github.com/a-ghorbani/pocketpal-ai @ f83a909, MIT License,
// Copyright (c) 2024 Asghar Ghorbani) — DownloadEngine.kt — extracted into a
// pure, dependency-free policy module so every decision is JVM-unit-testable
// without Robolectric, Room, or OkHttp. The engine calls these; it does not
// re-decide them inline.

package com.sovereign.lexiforge.ai.download

/**
 * Pure decisions for the resumable-download retry loop (P4).
 * All constants are PocketPal's, kept so the behaviour matches the proven
 * source: exponential backoff 2 s → 30 s, stall give-up after 120 s with no
 * bytes, at most 5 stalled runs.
 */
object DownloadRetryPolicy {
    const val INITIAL_BACKOFF_MS = 2_000L
    const val MAX_BACKOFF_MS = 30_000L
    const val GIVE_UP_AFTER_MS = 120_000L
    const val MAX_STALLED_RUNS = 5

    const val STALLED_ERROR = "Download stalled: no data received"
    const val REMOTE_CHANGED_ERROR = "Remote file changed during download"
    const val SIZE_MISMATCH_ERROR = "Downloaded file size does not match the expected size"
    const val NOT_MODEL_ERROR = "Downloaded data is not the model"

    /** 408 / 429 / 5xx: transient — back off and retry in the same run. */
    fun isTransient(code: Int): Boolean = code == 408 || code == 429 || code in 500..599

    /** Other 4xx: fatal — the request itself is wrong, retrying cannot help. */
    fun isFatalClientError(code: Int): Boolean = code in 400..499 && !isTransient(code)

    /** Exponential backoff, capped. `attempt` counts transient failures so far (0-based). */
    fun backoffMs(attempt: Int): Long {
        var backoff = INITIAL_BACKOFF_MS
        repeat(attempt.coerceAtLeast(0)) { backoff = minOf(backoff * 2, MAX_BACKOFF_MS) }
        return backoff
    }

    /** True when no byte has arrived for at least [GIVE_UP_AFTER_MS]. */
    fun shouldGiveUp(lastByteAtMs: Long, nowMs: Long): Boolean =
        nowMs - lastByteAtMs >= GIVE_UP_AFTER_MS

    /** 416 (Range Not Satisfiable) outcome. Complete only when the resume offset already equals the total. */
    sealed interface RangeUnsatisfiable {
        data object Complete : RangeUnsatisfiable
        data object RestartFromZero : RangeUnsatisfiable
    }

    fun decide416(offset: Long, totalBytes: Long, headerTotal: Long?): RangeUnsatisfiable {
        if (offset <= 0L) return RangeUnsatisfiable.RestartFromZero
        val complete = if (totalBytes > 0L) offset == totalBytes else headerTotal == offset
        return if (complete) RangeUnsatisfiable.Complete else RangeUnsatisfiable.RestartFromZero
    }

    /** Strong ETags only: a weak (`W/`) ETag must never seed If-Range — the server may serve a different representation. */
    fun strongEtag(header: String?): String? = header?.takeUnless { it.startsWith("W/") }

    /** Validate a 206 `Content-Range: bytes <start>-<end>/<total>` against the resume offset and the pinned total. Absent header is lenient (Content-Length + SHA-256 still protect); an unparseable or mismatched header fails. */
    fun validateContentRange(header: String?, resumeFrom: Long, totalBytes: Long) {
        if (header == null) return
        val match = CONTENT_RANGE.find(header.trim())
            ?: throw IllegalArgumentException("Unparseable Content-Range: $header")
        val (start, _, total) = match.destructured
        require(start.toLong() == resumeFrom) {
            "Content-Range start $start does not match resume offset $resumeFrom"
        }
        if (total != "*") {
            require(totalBytes <= 0L || total.toLong() == totalBytes) {
                "Content-Range total $total does not match expected $totalBytes bytes"
            }
        }
    }

    /** Parse the total out of a 416 `Content-Range` header, or null. */
    fun unsatisfiedRangeTotal(header: String?): Long? =
        UNSATISFIED_RANGE.find(header.orEmpty())?.groupValues?.get(1)?.toLongOrNull()

    /** Parse a 206 `Content-Range` into (start, total), or null when unparseable. */
    fun parseContentRange(header: String?): Pair<Long, Long>? {
        val match = CONTENT_RANGE.find(header.orEmpty()) ?: return null
        val (start, _, total) = match.destructured
        return start.toLong() to (total.toLongOrNull() ?: 0L)
    }

    private val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""")
    private val UNSATISFIED_RANGE = Regex("""bytes \*/(\d+)""")
}

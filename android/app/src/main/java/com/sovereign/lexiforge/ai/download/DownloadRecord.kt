// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): adapted from PocketPal AI's download package
// (github.com/a-ghorbani/pocketpal-ai @ f83a909, MIT License,
// Copyright (c) 2024 Asghar Ghorbani) — DownloadEntity.kt / DownloadDao.kt.
// Adaptations for LexiForge (see ResumableDownloadEngine.kt for the full list):
// - `kind` / `label` / `ownerKey` / `expectedSha256`: the row knows which manager
//   owns it (MODEL vs LEXICON) and which tier, so reattach-on-launch and the
//   post-commit install can dispatch without a second lookup — and so the engine
//   can verify the SHA-256 itself (PocketPal has no hash field; LexiForge's D4
//   SHA-256 discipline is kept, not dropped to match the source).
// - The Room table is `downloads` in a separate `downloads.db` (not the Studio DB).

package com.sovereign.lexiforge.ai.download

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Persistent download row. The single source of truth for a download's state — it survives process death, which is what makes reattach-on-launch and background continuation possible. */
@Entity(tableName = "downloads")
data class DownloadRecord(
    @PrimaryKey
    val id: String,
    val url: String,
    val destination: String,
    /** MODEL (GGUF) or LEXICON (.db.gz) — decides the post-commit install step. */
    val kind: String,
    /** Display label, e.g. "LITE" or "Slim Lexicon". */
    val label: String,
    /** Owner key within the kind, e.g. the GgufTier / LexiconTier name — used to rebuild the install step on reattach. */
    val ownerKey: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val status: DownloadStatus,
    val priority: Int,
    val networkType: DownloadNetworkType,
    val createdAt: Long,
    val error: String? = null,
    val authToken: String? = null,
    val etag: String? = null,
    /** Expected SHA-256 (hex) of the finished file, when the catalog pins one. The engine verifies it before commit — PocketPal has no such field. */
    val expectedSha256: String? = null,
    val stalledRuns: Int = 0,
    val failureUnreported: Boolean = false,
) {
    companion object {
        const val KIND_MODEL = "model"
        const val KIND_LEXICON = "lexicon"
    }
}

enum class DownloadStatus {
    QUEUED, RUNNING, PAUSED, COMPLETED, FAILED, CANCELLED
}

enum class DownloadNetworkType {
    ANY, WIFI
}

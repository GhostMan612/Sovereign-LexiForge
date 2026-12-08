// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): adapted from PocketPal AI's download package
// (github.com/a-ghorbani/pocketpal-ai @ f83a909, MIT License,
// Copyright (c) 2024 Asghar Ghorbani) — DownloadDao.kt, adapted verbatim in
// structure (the CAS queries are the point: every status change is a
// compare-and-swap against the expected prior states, so a superseded runner
// can never clobber a newer row). LexiForge additions: deleteDownload (rows are
// removed after a successful install, so reattach never re-installs) and
// byKind (reattach is per-manager).

package com.sovereign.lexiforge.ai.download

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadRecordDao {
    @Query("SELECT * FROM downloads")
    fun getAllDownloads(): Flow<List<DownloadRecord>>

    @Query("SELECT * FROM downloads WHERE id = :downloadId")
    suspend fun getDownload(downloadId: String): DownloadRecord?

    @Query("SELECT * FROM downloads WHERE id = :downloadId")
    fun observe(downloadId: String): Flow<DownloadRecord?>

    @Query("SELECT * FROM downloads WHERE destination = :destination ORDER BY createdAt DESC")
    suspend fun byDestination(destination: String): List<DownloadRecord>

    @Query("SELECT * FROM downloads WHERE kind = :kind ORDER BY createdAt DESC")
    suspend fun byKind(kind: String): List<DownloadRecord>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDownload(download: DownloadRecord)

    @Update
    suspend fun updateDownload(download: DownloadRecord)

    @Delete
    suspend fun deleteDownload(download: DownloadRecord)

    @Query("UPDATE downloads SET status = :to, error = :error, failureUnreported = (:to = 'FAILED') WHERE id = :downloadId AND status IN (:from)")
    suspend fun casStatus(downloadId: String, from: List<String>, to: DownloadStatus, error: String? = null): Int

    @Query("UPDATE downloads SET status = 'QUEUED', stalledRuns = 0, error = NULL, failureUnreported = 0 WHERE id = :downloadId AND status IN (:from)")
    suspend fun requeue(downloadId: String, from: List<String>): Int

    @Query("UPDATE downloads SET failureUnreported = 0 WHERE id = :downloadId")
    suspend fun markFailureReported(downloadId: String)

    @Query("UPDATE downloads SET authToken = :authToken WHERE id = :downloadId")
    suspend fun setAuthToken(downloadId: String, authToken: String?)

    @Query("UPDATE downloads SET url = :url, etag = NULL, totalBytes = 0, downloadedBytes = 0 WHERE id = :downloadId")
    suspend fun resetResource(downloadId: String, url: String)

    @Query("UPDATE downloads SET downloadedBytes = :bytes, totalBytes = :totalBytes, stalledRuns = 0 WHERE id = :downloadId AND status = 'RUNNING'")
    suspend fun writeProgress(downloadId: String, bytes: Long, totalBytes: Long): Int

    @Query("UPDATE downloads SET etag = :etag, totalBytes = :totalBytes, downloadedBytes = :downloadedBytes WHERE id = :downloadId AND status = 'RUNNING'")
    suspend fun writeValidators(downloadId: String, etag: String?, totalBytes: Long, downloadedBytes: Long): Int

    @Query("UPDATE downloads SET status = 'FAILED', error = :error, downloadedBytes = :downloadedBytes, stalledRuns = COALESCE(:stalledRuns, stalledRuns), failureUnreported = 1 WHERE id = :downloadId AND status = 'RUNNING'")
    suspend fun fail(downloadId: String, error: String, downloadedBytes: Long, stalledRuns: Int? = null): Int

    @Query("UPDATE downloads SET stalledRuns = :stalledRuns, status = :to, error = :error, failureUnreported = (:to = 'FAILED') WHERE id = :downloadId AND status = 'RUNNING'")
    suspend fun endTransientRun(downloadId: String, stalledRuns: Int, to: DownloadStatus, error: String? = null): Int
}

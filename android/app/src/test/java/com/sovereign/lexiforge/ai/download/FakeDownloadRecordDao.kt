// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): in-memory fake of [DownloadRecordDao] for the JVM
// engine/controller tests — no Room, no Robolectric. It mirrors the real
// DAO's SQL semantics exactly (CAS only touches rows in the expected prior
// states and returns the affected-row count; writeProgress/writeValidators/
// fail/endTransientRun only touch RUNNING rows), so a test that passes
// against this fake is testing the engine's logic, not a loose stub.

package com.sovereign.lexiforge.ai.download

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

open class FakeDownloadRecordDao : DownloadRecordDao {
    private val lock = Mutex()
    private val rows = MutableStateFlow<Map<String, DownloadRecord>>(emptyMap())

    private fun current(): Map<String, DownloadRecord> = rows.value

    private fun emit(next: Map<String, DownloadRecord>) {
        rows.value = next
    }

    override fun getAllDownloads(): Flow<List<DownloadRecord>> =
        rows.map { it.values.sortedByDescending { row -> row.createdAt } }

    override suspend fun getDownload(downloadId: String): DownloadRecord? =
        lock.withLock { current()[downloadId] }

    override fun observe(downloadId: String): Flow<DownloadRecord?> =
        rows.map { it[downloadId] }

    override suspend fun byDestination(destination: String): List<DownloadRecord> =
        lock.withLock {
            current().values.filter { it.destination == destination }
                .sortedByDescending { it.createdAt }
        }

    override suspend fun byKind(kind: String): List<DownloadRecord> =
        lock.withLock {
            current().values.filter { it.kind == kind }
                .sortedByDescending { it.createdAt }
        }

    override suspend fun insertDownload(download: DownloadRecord) {
        lock.withLock { emit(current() + (download.id to download)) }
    }

    override suspend fun updateDownload(download: DownloadRecord) {
        lock.withLock {
            if (current().containsKey(download.id)) emit(current() + (download.id to download))
        }
    }

    override suspend fun deleteDownload(download: DownloadRecord) {
        lock.withLock { emit(current() - download.id) }
    }

    override suspend fun casStatus(
        downloadId: String,
        from: List<String>,
        to: DownloadStatus,
        error: String?,
    ): Int = lock.withLock {
        val row = current()[downloadId] ?: return@withLock 0
        if (row.status.name !in from) return@withLock 0
        emit(
            current() + (downloadId to row.copy(
                status = to,
                error = error,
                failureUnreported = to == DownloadStatus.FAILED,
            )),
        )
        1
    }

    override suspend fun requeue(downloadId: String, from: List<String>): Int = lock.withLock {
        val row = current()[downloadId] ?: return@withLock 0
        if (row.status.name !in from) return@withLock 0
        emit(
            current() + (downloadId to row.copy(
                status = DownloadStatus.QUEUED,
                stalledRuns = 0,
                error = null,
                failureUnreported = false,
            )),
        )
        1
    }

    override suspend fun markFailureReported(downloadId: String) {
        lock.withLock {
            val row = current()[downloadId] ?: return@withLock
            emit(current() + (downloadId to row.copy(failureUnreported = false)))
        }
    }

    override suspend fun setAuthToken(downloadId: String, authToken: String?) {
        lock.withLock {
            val row = current()[downloadId] ?: return@withLock
            emit(current() + (downloadId to row.copy(authToken = authToken)))
        }
    }

    override suspend fun resetResource(downloadId: String, url: String) {
        lock.withLock {
            val row = current()[downloadId] ?: return@withLock
            emit(
                current() + (downloadId to row.copy(
                    url = url,
                    etag = null,
                    totalBytes = 0,
                    downloadedBytes = 0,
                )),
            )
        }
    }

    override suspend fun writeProgress(downloadId: String, bytes: Long, totalBytes: Long): Int =
        lock.withLock {
            val row = current()[downloadId] ?: return@withLock 0
            if (row.status != DownloadStatus.RUNNING) return@withLock 0
            emit(
                current() + (downloadId to row.copy(
                    downloadedBytes = bytes,
                    totalBytes = totalBytes,
                    stalledRuns = 0,
                )),
            )
            1
        }

    override suspend fun writeValidators(
        downloadId: String,
        etag: String?,
        totalBytes: Long,
        downloadedBytes: Long,
    ): Int = lock.withLock {
        val row = current()[downloadId] ?: return@withLock 0
        if (row.status != DownloadStatus.RUNNING) return@withLock 0
        emit(
            current() + (downloadId to row.copy(
                etag = etag,
                totalBytes = totalBytes,
                downloadedBytes = downloadedBytes,
            )),
        )
        1
    }

    override suspend fun fail(
        downloadId: String,
        error: String,
        downloadedBytes: Long,
        stalledRuns: Int?,
    ): Int = lock.withLock {
        val row = current()[downloadId] ?: return@withLock 0
        if (row.status != DownloadStatus.RUNNING) return@withLock 0
        emit(
            current() + (downloadId to row.copy(
                status = DownloadStatus.FAILED,
                error = error,
                downloadedBytes = downloadedBytes,
                stalledRuns = stalledRuns ?: row.stalledRuns,
                failureUnreported = true,
            )),
        )
        1
    }

    override suspend fun endTransientRun(
        downloadId: String,
        stalledRuns: Int,
        to: DownloadStatus,
        error: String?,
    ): Int = lock.withLock {
        val row = current()[downloadId] ?: return@withLock 0
        if (row.status != DownloadStatus.RUNNING) return@withLock 0
        emit(
            current() + (downloadId to row.copy(
                stalledRuns = stalledRuns,
                status = to,
                error = error,
                failureUnreported = to == DownloadStatus.FAILED,
            )),
        )
        1
    }
}

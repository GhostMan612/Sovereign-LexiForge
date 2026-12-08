// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai.download

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * P4 (REA auto-copy): the real Room SQL round-trip for the download DAO —
 * the fake (FakeDownloadRecordDao) mirrors these semantics, so this test is
 * the check that the mirror is faithful. Robolectric + in-memory Room, the
 * same shape as StudioDaoJvmTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadDatabaseTest {

    private lateinit var db: DownloadDatabase
    private lateinit var dao: DownloadRecordDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            DownloadDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = db.downloadRecordDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun row(
        id: String = "dl-1",
        status: DownloadStatus = DownloadStatus.QUEUED,
    ) = DownloadRecord(
        id = id,
        url = "https://example.com/file.bin",
        destination = "/tmp/file.bin",
        kind = DownloadRecord.KIND_MODEL,
        label = "TEST",
        ownerKey = "LITE",
        totalBytes = 256L,
        downloadedBytes = 0L,
        status = status,
        priority = 0,
        networkType = DownloadNetworkType.ANY,
        createdAt = 1L,
        expectedSha256 = "abc",
    )

    @Test
    fun `insert and get round-trip`() = runBlocking {
        dao.insertDownload(row())
        val got = dao.getDownload("dl-1")
        assertEquals("https://example.com/file.bin", got?.url)
        assertEquals(DownloadStatus.QUEUED, got?.status)
        assertEquals("abc", got?.expectedSha256)
    }

    @Test
    fun `casStatus only moves rows in the expected prior states`() = runBlocking {
        dao.insertDownload(row())
        assertEquals(1, dao.casStatus("dl-1", listOf("QUEUED"), DownloadStatus.RUNNING))
        assertEquals(DownloadStatus.RUNNING, dao.getDownload("dl-1")!!.status)
        // Already RUNNING: a second QUEUED->RUNNING CAS touches nothing.
        assertEquals(0, dao.casStatus("dl-1", listOf("QUEUED"), DownloadStatus.PAUSED))
        assertEquals(DownloadStatus.RUNNING, dao.getDownload("dl-1")!!.status)
    }

    @Test
    fun `casStatus to FAILED marks the failure unreported`() = runBlocking {
        dao.insertDownload(row(status = DownloadStatus.RUNNING))
        assertEquals(1, dao.casStatus("dl-1", listOf("RUNNING"), DownloadStatus.FAILED, "boom"))
        val got = dao.getDownload("dl-1")!!
        assertEquals("boom", got.error)
        assertTrue(got.failureUnreported)
        dao.markFailureReported("dl-1")
        assertEquals(false, dao.getDownload("dl-1")!!.failureUnreported)
    }

    @Test
    fun `requeue resets the failure state`() = runBlocking {
        dao.insertDownload(row(status = DownloadStatus.FAILED))
        // A FAILED row inserted directly has failureUnreported=false; fail()
        // is the path that sets it — covered below. Requeue still resets.
        assertEquals(1, dao.requeue("dl-1", listOf("FAILED")))
        val got = dao.getDownload("dl-1")!!
        assertEquals(DownloadStatus.QUEUED, got.status)
        assertEquals(0, got.stalledRuns)
        assertNull(got.error)
    }

    @Test
    fun `writeProgress only touches RUNNING rows`() = runBlocking {
        dao.insertDownload(row(status = DownloadStatus.QUEUED))
        assertEquals(0, dao.writeProgress("dl-1", 10L, 256L))
        dao.casStatus("dl-1", listOf("QUEUED"), DownloadStatus.RUNNING)
        assertEquals(1, dao.writeProgress("dl-1", 10L, 256L))
        assertEquals(10L, dao.getDownload("dl-1")!!.downloadedBytes)
    }

    @Test
    fun `fail only touches RUNNING rows and marks unreported`() = runBlocking {
        dao.insertDownload(row(status = DownloadStatus.QUEUED))
        assertEquals(0, dao.fail("dl-1", "boom", 0L))
        dao.casStatus("dl-1", listOf("QUEUED"), DownloadStatus.RUNNING)
        assertEquals(1, dao.fail("dl-1", "boom", 42L))
        val got = dao.getDownload("dl-1")!!
        assertEquals(DownloadStatus.FAILED, got.status)
        assertEquals("boom", got.error)
        assertEquals(42L, got.downloadedBytes)
        assertTrue(got.failureUnreported)
    }

    @Test
    fun `byDestination and byKind filter`() = runBlocking {
        dao.insertDownload(row("a", DownloadStatus.QUEUED))
        dao.insertDownload(
            row("b", DownloadStatus.COMPLETED).copy(destination = "/tmp/other.bin"),
        )
        assertEquals(listOf("a"), dao.byDestination("/tmp/file.bin").map { it.id })
        assertEquals(2, dao.byKind(DownloadRecord.KIND_MODEL).size)
        assertEquals(0, dao.byKind(DownloadRecord.KIND_LEXICON).size)
    }

    @Test
    fun `delete removes the row`() = runBlocking {
        dao.insertDownload(row())
        dao.deleteDownload(dao.getDownload("dl-1")!!)
        assertNull(dao.getDownload("dl-1"))
    }
}

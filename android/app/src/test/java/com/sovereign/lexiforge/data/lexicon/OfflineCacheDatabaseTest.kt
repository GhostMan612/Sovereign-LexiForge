// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon

import androidx.room.Room
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * W2 (REA auto-copy — Wikipedia refcounted offline blobs, Apache-2.0):
 * the real Room SQL round-trip for the offline-object DAO — refcount
 * add/drop, orphan deletion, per-word byte totals, the Commons-thumb
 * fallback, and the unique (url, lang) upsert. Robolectric + in-memory
 * Room, the same shape as DownloadDatabaseTest / StudioDaoJvmTest.
 */
@Config(sdk = [34])
@RunWith(RobolectricTestRunner::class)
class OfflineCacheDatabaseTest {

    @get:Rule val temporary = TemporaryFolder()

    private lateinit var db: OfflineCacheDatabase
    private lateinit var dao: OfflineObjectDao
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            OfflineCacheDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = db.offlineObjectDao()
        cacheDir = temporary.newFolder("offline_files")
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** Writes a .0/.1 pair and returns the base path (no suffix). */
    private fun writePair(name: String, content: ByteArray): String {
        val base = File(cacheDir, name)
        File(base.absolutePath + ".0").writeText("metadata for $name")
        File(base.absolutePath + ".1").writeBytes(content)
        return base.absolutePath
    }

    private val url = "https://example.com/audio/cordial.mp3"

    @Test
    fun `insert and get round-trip`() = runBlocking {
        dao.insertOfflineObject(OfflineObject(url = url, lang = "en", path = "/tmp/x", status = 0))
        val got = dao.getOfflineObject(url, "en")
        assertEquals(url, got?.url)
        assertEquals("en", got?.lang)
        assertEquals("/tmp/x", got?.path)
        assertTrue(got?.usedBy.isNullOrEmpty())
    }

    @Test
    fun `addObject links the word and re-adding is idempotent`() = runBlocking {
        val path = writePair("a", ByteArray(10))
        dao.addObject(url, "en", path, 7L)
        dao.addObject(url, "en", path, 7L)
        val rows = dao.getFromUsedById(7L)
        assertEquals(1, rows.size)
        assertEquals(listOf(7L), rows.single().usedBy)
    }

    @Test
    fun `addObject shares one row across two words`() = runBlocking {
        val path = writePair("a", ByteArray(10))
        dao.addObject(url, "en", path, 7L)
        dao.addObject(url, "en", path, 8L)
        val rows = dao.getFromUsedById(7L)
        assertEquals(1, rows.size)
        assertEquals(setOf(7L, 8L), rows.single().usedBy.toSet())
        // The second word sees the same row.
        assertEquals(1, dao.getFromUsedById(8L).size)
    }

    @Test
    fun `deleteObjectsForWordId keeps shared files until the last user drops`() = runBlocking {
        val path = writePair("a", ByteArray(10))
        dao.addObject(url, "en", path, 7L)
        dao.addObject(url, "en", path, 8L)

        dao.deleteObjectsForWordId(listOf(7L))
        assertEquals(listOf(8L), dao.getOfflineObject(url, "en")!!.usedBy)
        assertTrue(File("$path.0").exists())
        assertTrue(File("$path.1").exists())

        dao.deleteObjectsForWordId(listOf(8L))
        assertNull(dao.getOfflineObject(url, "en"))
        assertFalse(File("$path.0").exists())
        assertFalse(File("$path.1").exists())
    }

    @Test
    fun `getTotalBytesForWordId sums content files`() = runBlocking {
        val pathA = writePair("a", ByteArray(10))
        val pathB = writePair("b", ByteArray(25))
        dao.addObject(url, "en", pathA, 7L)
        dao.addObject("https://example.com/audio/fragile.mp3", "en", pathB, 7L)
        // Word 8 shares only the first object.
        dao.addObject(url, "en", pathA, 8L)

        assertEquals(35L, dao.getTotalBytesForWordId(7L))
        assertEquals(10L, dao.getTotalBytesForWordId(8L))
        assertEquals(0L, dao.getTotalBytesForWordId(9L))
    }

    @Test
    fun `findObject falls back to another Commons resolution`() = runBlocking {
        val cachedUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Foo.jpg/320px-Foo.jpg"
        val path = writePair("thumb", ByteArray(10))
        dao.addObject(cachedUrl, "", path, 7L)

        val otherUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Foo.jpg/640px-Foo.jpg"
        assertEquals(cachedUrl, dao.findObject(otherUrl, "")?.url)
        // An unrelated Commons file does not match.
        val unrelated = "https://upload.wikimedia.org/wikipedia/commons/thumb/c/cd/Bar.jpg/640px-Bar.jpg"
        assertNull(dao.findObject(unrelated, ""))
    }

    @Test
    fun `findObject returns null for an unknown URL`() = runBlocking {
        assertNull(dao.findObject("https://example.com/nope.mp3", "en"))
    }

    @Test
    fun `unique url-lang replaces instead of duplicating`() = runBlocking {
        dao.insertOfflineObject(OfflineObject(url = url, lang = "en", path = "/tmp/first", status = 0))
        dao.insertOfflineObject(OfflineObject(url = url, lang = "en", path = "/tmp/second", status = 0))
        assertEquals("/tmp/second", dao.getOfflineObject(url, "en")?.path)
        assertEquals(1, dao.searchForOfflineObjects("cordial").size)
    }
}

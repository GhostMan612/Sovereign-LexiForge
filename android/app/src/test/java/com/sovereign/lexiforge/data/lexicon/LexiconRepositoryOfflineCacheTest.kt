// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import android.content.Context
import com.sovereign.lexiforge.ai.HttpClients
import com.sovereign.lexiforge.ai.OfflineCacheInterceptor
import io.mockk.every
import io.mockk.mockk
import java.io.File
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * W2 (REA auto-copy — Wikipedia refcounted offline blobs, Apache-2.0):
 * the Repository's offline-cache seam — per-word byte totals, orphan
 * deletion through the DAO, the Room store linking a saved asset to
 * its word, and the file-store fallback when Room cannot open. The
 * lexicon DB itself is never touched here, so the repo is built with
 * the internal constructor and a hand-written fake DAO (the DAO's
 * @Transaction defaults give findObject/addObject/
 * deleteObjectsForWordId their real semantics over the fake's rows).
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryOfflineCacheTest {

    @get:Rule val temporary = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var filesDir: File
    private lateinit var cacheDir: File

    /** In-memory fake of [OfflineObjectDao]'s abstract queries. */
    private class FakeOfflineObjectDao : OfflineObjectDao {
        val rows = mutableMapOf<String, OfflineObject>()
        private var nextId = 1

        private fun key(url: String, lang: String) = "$lang\u0000$url"

        override suspend fun insertOfflineObject(obj: OfflineObject) {
            // REPLACE on the unique (url, lang): drop any existing row.
            rows.entries.removeIf { it.value.url == obj.url && it.value.lang == obj.lang }
            val row = obj.copy(id = if (obj.id == 0) nextId++ else obj.id)
            rows[key(obj.url, obj.lang)] = row
        }

        override suspend fun updateOfflineObject(obj: OfflineObject) {
            rows[key(obj.url, obj.lang)] = obj
        }

        override suspend fun getOfflineObject(url: String, lang: String) =
            rows[key(url, lang)]

        override suspend fun getOfflineObject(url: String) =
            rows.values.firstOrNull { it.url == url }

        override suspend fun searchForOfflineObject(urlFragment: String) =
            rows.values.firstOrNull { it.url.contains("/$urlFragment/") }

        override suspend fun searchForOfflineObjects(urlFragment: String) =
            rows.values.filter { it.url.contains(urlFragment) }

        override suspend fun getFromUsedById(id: Long) =
            rows.values.filter { it.usedBy.contains(id) }

        override suspend fun deleteOfflineObject(obj: OfflineObject) {
            rows.entries.removeIf { it.value.url == obj.url && it.value.lang == obj.lang }
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        filesDir = temporary.newFolder()
        cacheDir = File(filesDir, OfflineCacheInterceptor.OFFLINE_PATH)
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun contextWithFilesDir(dir: File): Context {
        // Local first: an unqualified `filesDir` inside the apply block
        // would resolve to the mock Context's own property (see W1).
        val context = mockk<Context>().apply {
            every { this@apply.filesDir } returns dir
        }
        return context
    }

    private fun repoWithDao(dao: OfflineObjectDao) = LexiconRepository(
        contextWithFilesDir(filesDir),
        { mockk<LexiconDatabase>(relaxed = true) },
    ).also { it.offlineObjectDao = dao }

    private fun writePair(name: String, content: ByteArray): String {
        cacheDir.mkdirs()
        val base = File(cacheDir, name)
        File(base.absolutePath + ".0").writeText("metadata for $name")
        File(base.absolutePath + ".1").writeBytes(content)
        return base.absolutePath
    }

    @Test
    fun `offlineBytesForWord sums the DAO totals`() {
        val dao = FakeOfflineObjectDao()
        val pathA = writePair("a", ByteArray(10))
        val pathB = writePair("b", ByteArray(25))
        val repo = repoWithDao(dao)
        kotlinx.coroutines.runBlocking {
            dao.addObject("https://example.com/a.mp3", "en", pathA, 7L)
            dao.addObject("https://example.com/b.mp3", "en", pathB, 7L)
        }
        assertEquals(35L, repo.offlineBytesForWord(WordId(7)))
        assertEquals(0L, repo.offlineBytesForWord(WordId(8)))
    }

    @Test
    fun `dropOfflineAssetsForWord deletes orphans only`() {
        val dao = FakeOfflineObjectDao()
        val path = writePair("a", ByteArray(10))
        val repo = repoWithDao(dao)
        kotlinx.coroutines.runBlocking {
            dao.addObject("https://example.com/a.mp3", "en", path, 7L)
            dao.addObject("https://example.com/a.mp3", "en", path, 8L)
        }
        repo.dropOfflineAssetsForWord(WordId(7))
        assertEquals(listOf(8L), dao.rows.values.single().usedBy)
        assertTrue(File("$path.1").exists())

        repo.dropOfflineAssetsForWord(WordId(8))
        assertTrue(dao.rows.isEmpty())
        assertFalse(File("$path.0").exists())
        assertFalse(File("$path.1").exists())
    }

    @Test
    fun `fetchDossierAsset through the Room store links the word`() {
        val dao = FakeOfflineObjectDao()
        val repo = repoWithDao(dao)
        val client = HttpClients.cachedAssets(
            RoomOfflineCacheStore(
                dao = dao,
                cacheDir = cacheDir,
                wordIdForTitle = { lemma -> if (lemma == "cordial") 7L else null },
            ),
        )
        val url = server.url("/audio/cordial.mp3").toString()
        server.enqueue(MockResponse().setBody("audio-bytes").addHeader("Content-Type", "audio/mpeg"))
        val bytes = repo.fetchDossierAsset(
            url, lang = "en", title = "cordial", saveOffline = true, client = client,
        )
        assertArrayEquals("audio-bytes".toByteArray(Charsets.UTF_8), bytes)

        val row = dao.rows.values.single()
        assertEquals(url, row.url)
        assertEquals(listOf(7L), row.usedBy)
        assertEquals(11L, repo.offlineBytesForWord(WordId(7)))
        assertEquals(0L, repo.offlineBytesForWord(WordId(8)))
    }

    @Test
    fun `offlineBytesForWord returns 0 when Room cannot open`() {
        // No DAO injected and a mocked Context: the lazy Room build fails
        // and the Repository degrades instead of throwing.
        val repo = LexiconRepository(
            contextWithFilesDir(filesDir),
            { mockk<LexiconDatabase>(relaxed = true) },
        )
        assertEquals(0L, repo.offlineBytesForWord(WordId(1)))
        // Dropping is a no-op on the same path, never a throw.
        repo.dropOfflineAssetsForWord(WordId(1))
    }

    @Test
    fun `fetchDossierAsset degrades to the file store when Room cannot open`() {
        val repo = LexiconRepository(
            contextWithFilesDir(filesDir),
            { mockk<LexiconDatabase>(relaxed = true) },
        )
        val url = server.url("/audio/cordial.mp3").toString()
        server.enqueue(MockResponse().setBody("audio-bytes").addHeader("Content-Type", "audio/mpeg"))
        // No client injected: the lazy default client builds on the file
        // store because the Room build fails on the mocked Context.
        val first = repo.fetchDossierAsset(url, lang = "en", title = "cordial", saveOffline = true)
        assertArrayEquals("audio-bytes".toByteArray(Charsets.UTF_8), first)

        server.shutdown()
        val second = repo.fetchDossierAsset(url, lang = "en", title = "cordial", saveOffline = true)
        assertArrayEquals("audio-bytes".toByteArray(Charsets.UTF_8), second)
    }
}

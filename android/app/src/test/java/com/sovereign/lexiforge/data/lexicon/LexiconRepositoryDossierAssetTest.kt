// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import android.content.Context
import com.sovereign.lexiforge.ai.FileOfflineCacheStore
import com.sovereign.lexiforge.ai.HttpClients
import com.sovereign.lexiforge.ai.OfflineCacheInterceptor
import io.mockk.every
import io.mockk.mockk
import java.io.File
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * W1 (REA auto-copy — Wikipedia offline cache, Apache-2.0): the
 * Repository's dossier-asset seam — [LexiconRepository.fetchDossierAsset]
 * fetches through the offline-cache client, serves from cache when the
 * network fails, and never throws for a missing asset. The lexicon DB
 * itself is never touched here, so the repo is built with the plain
 * public constructor and a stubbed [Context].
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryDossierAssetTest {

    @get:Rule val temporary = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var filesDir: File
    private lateinit var repo: LexiconRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        // Local first: an unqualified `filesDir` inside the apply block
        // below would resolve to the mock Context's own `filesDir`
        // property (receiver members shadow the test-class field) and
        // evaluate an unstubbed mock call — MockKException. The local
        // takes precedence over the receiver, so it is the safe spelling.
        val dir = temporary.newFolder()
        filesDir = dir
        val context = mockk<Context>().apply {
            every { this@apply.filesDir } returns dir
        }
        repo = LexiconRepository(context)
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun cachedClient() = HttpClients.cachedAssets(
        FileOfflineCacheStore(File(filesDir, OfflineCacheInterceptor.OFFLINE_PATH)),
    )

    @Test
    fun `saved asset is served from cache after the server goes away`() {
        val url = server.url("/audio/cordial.mp3").toString()
        server.enqueue(MockResponse().setBody("audio-bytes").addHeader("Content-Type", "audio/mpeg"))
        val first = repo.fetchDossierAsset(
            url, lang = "en", title = "cordial", saveOffline = true, client = cachedClient(),
        )
        assertArrayEquals("audio-bytes".toByteArray(Charsets.UTF_8), first)

        server.shutdown()
        val second = repo.fetchDossierAsset(
            url, lang = "en", title = "cordial", saveOffline = true, client = cachedClient(),
        )
        assertArrayEquals("audio-bytes".toByteArray(Charsets.UTF_8), second)
    }

    @Test
    fun `unsaved asset returns null once offline`() {
        val url = server.url("/audio/fragile.mp3").toString()
        server.enqueue(MockResponse().setBody("audio-bytes").addHeader("Content-Type", "audio/mpeg"))
        val first = repo.fetchDossierAsset(
            url, lang = "en", saveOffline = false, client = cachedClient(),
        )
        assertArrayEquals("audio-bytes".toByteArray(Charsets.UTF_8), first)

        server.shutdown()
        assertNull(
            repo.fetchDossierAsset(url, lang = "en", saveOffline = false, client = cachedClient()),
        )
    }

    @Test
    fun `http error returns null instead of throwing`() {
        val url = server.url("/audio/missing.mp3").toString()
        server.enqueue(MockResponse().setResponseCode(404).setBody("not found"))
        assertNull(
            repo.fetchDossierAsset(url, lang = "en", saveOffline = true, client = cachedClient()),
        )
    }

    @Test
    fun `unreachable host returns null instead of throwing`() {
        assertNull(
            repo.fetchDossierAsset(
                "http://127.0.0.1:1/asset.mp3",
                lang = "en",
                saveOffline = true,
                client = cachedClient(),
            ),
        )
    }
}

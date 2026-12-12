// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * W1 (REA auto-copy — Wikipedia offline cache, Apache-2.0): the
 * interceptor tee-writes cacheable responses and serves them back
 * offline, with the SHA-256 re-verified first. Pure JVM (MockWebServer
 * + a temp dir): no Robolectric, no Android.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class OfflineCacheInterceptorTest {

    @get:Rule val temporary = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var cacheDir: File
    private lateinit var store: FileOfflineCacheStore
    private lateinit var client: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        cacheDir = temporary.newFolder("offline_files")
        store = FileOfflineCacheStore(cacheDir)
        client = OkHttpClient.Builder()
            .addInterceptor(OfflineCacheInterceptor(store))
            .build()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun request(url: String, save: Boolean = true, lang: String? = "en"): Request {
        val builder = Request.Builder().url(url).get()
        if (save) {
            builder.header(
                OfflineCacheInterceptor.SAVE_HEADER,
                OfflineCacheInterceptor.SAVE_HEADER_SAVE,
            )
        }
        if (lang != null) builder.header(OfflineCacheInterceptor.LANG_HEADER, lang)
        return builder.build()
    }

    private fun fetch(url: String, save: Boolean = true, lang: String? = "en"): String? {
        client.newCall(request(url, save, lang)).execute().use { response ->
            if (!response.isSuccessful) return null
            return response.body?.string()
        }
    }

    private fun sha256Hex(text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    @Test
    fun `cacheable response is tee-written and served offline with the save header re-attached`() {
        val url = server.url("/asset.txt").toString()
        server.enqueue(
            MockResponse().setBody("hello dossier").addHeader("Content-Type", "text/plain"),
        )
        assertEquals("hello dossier", fetch(url))

        // The .0/.1 pair exists, and the stored SHA-256 matches the body.
        val contents = cacheDir.listFiles()?.filter { it.name.endsWith(".1") }.orEmpty()
        assertEquals(1, contents.size)
        val metadata = cacheDir.listFiles()?.single { it.name.endsWith(".0") }
        assertNotNull(metadata)
        val metadataText = metadata!!.readText()
        assertTrue(metadataText.contains(sha256Hex("hello dossier")))
        assertTrue(metadataText.startsWith(url + "\n"))

        server.shutdown()
        client.newCall(request(url)).execute().use { response ->
            assertTrue(response.isSuccessful)
            assertEquals(
                OfflineCacheInterceptor.SAVE_HEADER_SAVE,
                response.header(OfflineCacheInterceptor.SAVE_HEADER),
            )
            assertEquals("hello dossier", response.body?.string())
        }
    }

    @Test
    fun `response without the save header is not cached`() {
        val url = server.url("/plain.txt").toString()
        server.enqueue(MockResponse().setBody("plain").addHeader("Content-Type", "text/plain"))
        assertEquals("plain", fetch(url, save = false))
        assertTrue(cacheDir.listFiles().isNullOrEmpty())

        server.shutdown()
        assertThrows(IOException::class.java) { fetch(url, save = false) }
    }

    @Test
    fun `error response is not cached`() {
        val url = server.url("/missing.txt").toString()
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        assertNull(fetch(url))
        assertTrue(cacheDir.listFiles().isNullOrEmpty())
    }

    @Test
    fun `corrupt cached content fails closed instead of serving bad bytes`() {
        val url = server.url("/asset.txt").toString()
        server.enqueue(
            MockResponse().setBody("good bytes").addHeader("Content-Type", "text/plain"),
        )
        assertEquals("good bytes", fetch(url))

        // Corrupt the cached content after the fact.
        val contents = cacheDir.listFiles()!!.single { it.name.endsWith(".1") }
        contents.writeBytes("tampered".toByteArray(Charsets.UTF_8))

        server.shutdown()
        assertThrows(IOException::class.java) { fetch(url) }
        // The corrupt entry is deleted, not left behind to fail again.
        assertTrue(cacheDir.listFiles().isNullOrEmpty())
    }

    @Test
    fun `commons thumbnail falls back to another cached resolution`() {
        val cachedUrl = server.url("/commons/thumb/a/ab/Foo.jpg/320px-Foo.jpg").toString()
        server.enqueue(
            MockResponse().setBody("fake-jpeg-bytes").addHeader("Content-Type", "image/jpeg"),
        )
        assertEquals("fake-jpeg-bytes", fetch(cachedUrl))

        server.shutdown()
        // Same image, different resolution, no language header — the
        // Commons-thumb filename fallback serves the cached 320px bytes.
        val otherUrl = cachedUrl.replace("320px-Foo.jpg", "640px-Foo.jpg")
        client.newCall(request(otherUrl, lang = null)).execute().use { response ->
            assertTrue(response.isSuccessful)
            assertEquals("fake-jpeg-bytes", response.body?.string())
        }
    }

    @Test
    fun `offline request with nothing cached rethrows the network error`() {
        val url = server.url("/never-cached.txt").toString()
        server.shutdown()
        assertThrows(IOException::class.java) { fetch(url) }
    }

    @Test
    fun `naming hashes images by URL alone and other content by lang and URL`() {
        val imageEn = OfflineCacheNaming.fileName("https://example.com/a.jpg", "en", "image/jpeg")
        val imageFr = OfflineCacheNaming.fileName("https://example.com/a.jpg", "fr", "image/jpeg")
        assertEquals(imageEn, imageFr)
        val textEn = OfflineCacheNaming.fileName("https://example.com/a.txt", "en", "text/plain")
        val textFr = OfflineCacheNaming.fileName("https://example.com/a.txt", "fr", "text/plain")
        assertTrue(textEn != textFr)
        assertEquals(64, textEn.length)
    }
}

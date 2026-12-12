// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import java.io.File
import java.io.FileInputStream
import java.net.InetAddress
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.CertificatePinner
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * T1-1 (LX-1 / SE-m1) + T1-8 (OE-m9): the shared client's TLS posture,
 * certificate pinning, and User-Agent.
 *
 * The pinning test trusts the fixture's self-signed cert at the TLS
 * layer (via [TlsFixture]) so the handshake reaches the pin check —
 * and the pin check is what fails, proving the pins are enforced
 * rather than the failure coming from an untrusted CA. The fixture
 * presents a cert for a *pinned* hostname (huggingface.co) and the
 * client resolves that hostname to loopback, so the request really
 * goes through the shared client's pinner: a `localhost` fixture
 * would never exercise the pinner, because OkHttp only enforces pins
 * for hostnames that have pins configured and is a no-op for every
 * other host. The User-Agent tests run the same fixture with pins
 * disabled ([CertificatePinner.DEFAULT]) because a fixture cert can
 * never match the production pins; what they assert is the
 * interceptor that lives on [HttpClients.shared].
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class HttpClientsTest {

    @get:Rule
    val temporary = TemporaryFolder()

    @Test fun `shared requires MODERN_TLS`() {
        assertTrue(HttpClients.shared.connectionSpecs.contains(ConnectionSpec.MODERN_TLS))
    }

    @Test fun `derived clients inherit the shared pinner`() {
        // The HF download path (all three tiers) runs through model(),
        // the cloud path through cloud(), the lexicon path through
        // lexicon() — all must carry the same pins as shared.
        assertSame(HttpClients.shared.certificatePinner, HttpClients.cloud().certificatePinner)
        assertSame(HttpClients.shared.certificatePinner, HttpClients.lexicon().certificatePinner)
        assertSame(HttpClients.shared.certificatePinner, HttpClients.model().certificatePinner)
    }

    @Test fun `model client carries the 30 minute call backstop, lexicon stays uncapped`() {
        // Grill decision 12 Dec: model downloads get a generous callTimeout
        // far above the engine's 120s stall give-up; the lexicon client's
        // documented no-callTimeout rationale stands.
        assertEquals(1_800_000L, HttpClients.model().callTimeoutMillis.toLong())
        assertEquals(0, HttpClients.lexicon().callTimeoutMillis)
    }

    @Test fun `certificate pinning fails closed on a mismatched cert`() {
        // The fixture cert is issued for huggingface.co (a pinned
        // host) but its SPKI matches none of the production pins, so
        // the shared client's pinner must reject the handshake. The
        // client resolves huggingface.co to loopback — no real network
        // is touched — and hostname verification passes because the
        // fixture cert carries a SAN for huggingface.co.
        val tls = TlsFixture(temporary.newFolder("tls-keystore"), hostname = "huggingface.co")
        tls.server.use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            server.start()
            val client = HttpClients.shared.newBuilder()
                .sslSocketFactory(tls.sslSocketFactory, tls.trustManager)
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> =
                        if (hostname == "huggingface.co") {
                            listOf(InetAddress.getByName("127.0.0.1"))
                        } else {
                            Dns.SYSTEM.lookup(hostname)
                        }
                })
                .build()
            val url = server.url("/").newBuilder().host("huggingface.co").build()
            val failure = assertThrows(SSLPeerUnverifiedException::class.java) {
                client.newCall(Request.Builder().url(url).build())
                    .execute().close()
            }
            assertTrue(failure.message?.contains("pinning") == true)
        }
    }

    @Test fun `shared sends the Sovereign-LexiForge-ETL User-Agent`() {
        val tls = TlsFixture(temporary.newFolder("tls-keystore"))
        tls.server.use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            server.start()
            val client = unpinnedClient(tls)
            client.newCall(Request.Builder().url(server.url("/")).build())
                .execute().close()
            assertEquals(
                HttpClients.USER_AGENT,
                server.takeRequest().getHeader("User-Agent"),
            )
        }
    }

    @Test fun `a per-request User-Agent is preserved over the shared default`() {
        // The download engine sets its own token per request
        // (ResumableDownloadEngine.DEFAULT_USER_AGENT); the shared
        // interceptor must not clobber it.
        val tls = TlsFixture(temporary.newFolder("tls-keystore"))
        tls.server.use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            server.start()
            val client = unpinnedClient(tls)
            val request = Request.Builder().url(server.url("/"))
                .header("User-Agent", "LexiForge (com.sovereign.lexiforge)")
                .build()
            client.newCall(request).execute().close()
            assertEquals(
                "LexiForge (com.sovereign.lexiforge)",
                server.takeRequest().getHeader("User-Agent"),
            )
        }
    }

    /**
     * [HttpClients.shared] derived for a fixture server: fixture trust,
     * pins disabled (a fixture cert can never match the production
     * pins). The User-Agent interceptor is inherited from shared, which
     * is what these tests assert.
     */
    private fun unpinnedClient(tls: TlsFixture): OkHttpClient =
        HttpClients.shared.newBuilder()
            .sslSocketFactory(tls.sslSocketFactory, tls.trustManager)
            .certificatePinner(CertificatePinner.DEFAULT)
            .build()

    /**
     * An https MockWebServer backed by a fresh keytool-generated
     * self-signed certificate for [hostname] (default localhost), plus
     * the socket factory and trust manager that trust it. Copied from
     * OpenAiCompatibleLlmProviderTest (MB-P2): no key material is
     * committed — the keystore is generated per test run in a
     * TemporaryFolder and deleted with it. keytool ships with every JDK
     * (including the CI Temurin build) and is located via `java.home`,
     * falling back to PATH.
     */
    private class TlsFixture(keystoreDir: File, hostname: String = "localhost") {
        val server = MockWebServer()
        val sslSocketFactory: SSLSocketFactory
        val trustManager: X509TrustManager

        init {
            val keystoreFile = File(keystoreDir, "test.p12")
            val password = "lexiforge-test".toCharArray()
            val keytool = File(System.getProperty("java.home"), "bin/keytool")
                .takeIf { it.exists() }?.absolutePath ?: "keytool"
            val process = ProcessBuilder(
                keytool,
                "-genkeypair", "-alias", hostname, "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "1", "-keystore", keystoreFile.absolutePath, "-storetype", "PKCS12",
                "-storepass", "lexiforge-test", "-keypass", "lexiforge-test",
                "-dname", "CN=$hostname", "-ext", "SAN=dns:$hostname,ip:127.0.0.1",
                "-noprompt",
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            assertEquals("keytool must generate the test keystore: $output", 0, process.waitFor())
            val keystore = KeyStore.getInstance("PKCS12").apply {
                FileInputStream(keystoreFile).use { load(it, password) }
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
                .apply { init(keystore, password) }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                .apply { init(keystore) }
            trustManager = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(kmf.keyManagers, tmf.trustManagers, null)
            }
            sslSocketFactory = sslContext.socketFactory
            server.useHttps(sslSocketFactory, false)
        }
    }
}

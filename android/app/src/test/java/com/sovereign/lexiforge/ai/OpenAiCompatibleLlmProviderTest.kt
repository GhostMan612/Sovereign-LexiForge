// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class OpenAiCompatibleLlmProviderTest {
    @get:Rule val temporary = TemporaryFolder()

    // SE-m11: grounded lexicon content travels as its own user-role message
    // (data, not instructions) — the system message carries instructions +
    // Soul only, and the request is the final user message.
    @Test fun `optional cloud uses the same saved Soul and dynamic context without copying files`() {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        store.saveFile(PersonaFile.SOUL, "A concise lyric etymologist")
        store.saveFile(PersonaFile.INTENT, "A dark chorus")
        store.appendMemory("I prefer Greek roots")
        val context = JSONObject().put("creative_context", store.contextSlice("Greek", "night", 97, "2-1-4-2")).toString()
        val provider = OpenAiCompatibleLlmProvider(personaStore = store)
        val body = JSONObject(provider.buildRequestBody("Compose a hook", context, emptyList()))
        val messages = body.getJSONArray("messages")
        val system = messages.getJSONObject(0).getString("content")
        assertTrue(system.contains("Soul:\nA concise lyric etymologist"))
        assertFalse(system.contains("dark chorus"))
        assertFalse(system.contains("Greek roots"))
        assertFalse(system.contains("bpm=97"))
        val grounded = messages.getJSONObject(1).getString("content")
        assertTrue(grounded.contains("Grounded tool context"))
        assertTrue(grounded.contains("dark chorus"))
        assertTrue(grounded.contains("Greek roots"))
        assertTrue(grounded.contains("bpm=97"))
        assertEquals("Compose a hook", messages.getJSONObject(2).getString("content"))
        assertFalse(body.has("tools"))
    }

    @Test fun `empty tool context sends no grounded-context message`() {
        val provider = OpenAiCompatibleLlmProvider()
        val body = JSONObject(provider.buildRequestBody("Compose a hook", "{}", emptyList()))
        val messages = body.getJSONArray("messages")
        assertEquals(2, messages.length())
        assertEquals("Compose a hook", messages.getJSONObject(1).getString("content"))
    }

    private companion object {
        const val CHAT_RESPONSE = """{"choices":[{"message":{"content":"A short grounded reply.","tool_calls":[{"function":{"name":"lookup_word","arguments":"{\"lemma\":\"rain\"}"}}]}}]}"""
    }

    @Test fun `M4 enqueue rewrite still parses a chat completion`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(CHAT_RESPONSE))
            server.start()
            val provider = OpenAiCompatibleLlmProvider(baseUrl = server.url("/v1").toString())
            val response = provider.complete(
                "Compose a hook",
                "{}",
                listOf(ToolSpec("lookup_word", "Look up a word", """{"type":"object","properties":{"lemma":{"type":"string"}}}""")),
            )
            assertEquals("A short grounded reply.", response.content)
            assertEquals(1, response.toolCalls.size)
            assertEquals("lookup_word", response.toolCalls[0].name)
            assertEquals("rain", response.toolCalls[0].args["lemma"])
        }
    }

    // LA-m10: the cloud path previously sent no output cap. The live
    // request must carry max_tokens == 192, the documented inference
    // default (docs/02_ONBOARD_AI_AND_VOICE.md §1) and the on-device
    // LocalGgufLlmProvider.DEFAULT_MAX_TOKENS.
    @Test fun `cloud request caps output at max_tokens 192`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(CHAT_RESPONSE))
            server.start()
            val provider = OpenAiCompatibleLlmProvider(baseUrl = server.url("/v1").toString())
            val response = provider.complete("Compose a hook", "{}", emptyList())
            assertEquals("A short grounded reply.", response.content)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/v1/chat/completions", request.path)
            val body = JSONObject(request.body.readUtf8())
            assertEquals(192, body.getInt("max_tokens"))
        }
    }

    @Test fun `M4 cancelling the turn cancels the in-flight HTTP call`() = runBlocking {
        MockWebServer().use { server ->
            val requestReceived = CompletableDeferred<RecordedRequest>()
            val releaseResponse = CountDownLatch(1)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requestReceived.complete(request)
                    // Keep headers and body unsent until assertions finish, without
                    // racing a fixed delay. Always release this gate in finally so
                    // MockWebServer can shut down even when an assertion fails.
                    releaseResponse.await()
                    return MockResponse().setBody(CHAT_RESPONSE)
                }
            }
            server.start()
            val callStarted = CompletableDeferred<Call>()
            val callCanceled = CompletableDeferred<Call>()
            val callFailed = CompletableDeferred<Call>()
            val client = OkHttpClient.Builder()
                .eventListener(object : EventListener() {
                    override fun callStart(call: Call) {
                        callStarted.complete(call)
                    }

                    override fun canceled(call: Call) {
                        callCanceled.complete(call)
                    }

                    override fun callFailed(call: Call, ioe: IOException) {
                        callFailed.complete(call)
                    }
                })
                .build()
            val provider = OpenAiCompatibleLlmProvider(
                baseUrl = server.url("/v1").toString(),
                client = client,
            )
            val deferred = async { provider.complete("Compose a hook", "{}", emptyList()) }
            try {
                val call = withTimeout(10_000) { callStarted.await() }
                val request = withTimeout(10_000) { requestReceived.await() }
                assertEquals("POST", request.method)
                assertEquals("/v1/chat/completions", request.path)
                assertTrue("turn must still be awaiting the response", deferred.isActive)
                assertFalse("HTTP call must not already be canceled", call.isCanceled())
                assertFalse("HTTP call must not already have failed", callFailed.isCompleted)

                deferred.cancel()
                // Socket-close IOException wording varies by platform. Instead
                // require cancellation and failure of the very same OkHttp Call.
                withTimeout(10_000) {
                    assertSame(call, callCanceled.await())
                    assertTrue("coroutine cancellation must cancel the HTTP call", call.isCanceled())
                    assertSame(call, callFailed.await())
                    deferred.join()
                }
                assertTrue(deferred.isCancelled)
                try {
                    deferred.await()
                    fail("expected the cancelled turn to abort")
                } catch (e: CancellationException) {
                    // Expected: the caller sees cancellation.
                }
            } finally {
                deferred.cancel()
                client.dispatcher.cancelAll()
                releaseResponse.countDown()
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    // R1: every non-2xx path has a typed result — no raw `LLM HTTP …` dump.
    // suspend: complete() is suspend, so the block must be too. The
    // trailing throw is typing only: JUnit's fail() returns Unit (not
    // Nothing), so without it the function would type as Any.
    private suspend fun failureOf(block: suspend () -> LlmResponse): LlmFailureException {
        try {
            block()
        } catch (e: LlmFailureException) {
            return e
        }
        fail("expected LlmFailureException")
        throw AssertionError("expected LlmFailureException")
    }

    @Test fun `401 maps to HttpError with a key message and the Settings action`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"invalid key"}"""))
            server.start()
            val provider = OpenAiCompatibleLlmProvider(baseUrl = server.url("/v1").toString())
            val failure = failureOf { provider.complete("hi", "{}", emptyList()) }.failure
            assertTrue(failure is NetResult.HttpError)
            assertEquals(401, (failure as NetResult.HttpError).code)
            assertTrue(failure.opensSettings)
            assertTrue(failure.userMessage.contains("Settings"))
            assertFalse(failure.userMessage.contains("LLM HTTP"))
        }
    }

    @Test fun `429 and 503 map to HttpError with a busy message`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setBody("slow down"))
            server.enqueue(MockResponse().setResponseCode(503).setBody("unavailable"))
            server.start()
            val provider = OpenAiCompatibleLlmProvider(baseUrl = server.url("/v1").toString())
            assertEquals(429, (failureOf { provider.complete("hi", "{}", emptyList()) }.failure as NetResult.HttpError).code)
            val second = failureOf { provider.complete("hi", "{}", emptyList()) }.failure
            assertEquals(503, (second as NetResult.HttpError).code)
            assertTrue(second.userMessage.contains("busy"))
        }
    }

    @Test fun `malformed JSON body maps to Malformed, never an uncaught JSONException`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("this is not json"))
            server.start()
            val provider = OpenAiCompatibleLlmProvider(baseUrl = server.url("/v1").toString())
            val failure = failureOf { provider.complete("hi", "{}", emptyList()) }.failure
            assertTrue("expected Malformed, got $failure", failure is NetResult.Malformed)
            assertTrue(failure.userMessage.contains("unexpected reply"))
        }
    }

    @Test fun `200 with no choices and with empty choices both map to Malformed`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"id":"x"}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[]}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{}]}"""))
            server.start()
            val provider = OpenAiCompatibleLlmProvider(baseUrl = server.url("/v1").toString())
            repeat(3) {
                val failure = failureOf { provider.complete("hi", "{}", emptyList()) }.failure
                assertTrue("expected Malformed, got $failure", failure is NetResult.Malformed)
            }
        }
    }

    @Test fun `unreachable server maps to Offline`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val url = server.url("/v1").toString()
        server.shutdown()
        val provider = OpenAiCompatibleLlmProvider(baseUrl = url)
        val failure = failureOf { provider.complete("hi", "{}", emptyList()) }.failure
        assertTrue("expected Offline, got $failure", failure is NetResult.Offline)
        assertTrue(failure.userMessage.contains("offline"))
    }

    @Test fun `each invocation sends a fresh Idempotency-Key`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(CHAT_RESPONSE))
            server.enqueue(MockResponse().setBody(CHAT_RESPONSE))
            server.start()
            val provider = OpenAiCompatibleLlmProvider(baseUrl = server.url("/v1").toString())
            provider.complete("hi", "{}", emptyList())
            provider.complete("hi", "{}", emptyList())
            val first = server.takeRequest().getHeader("Idempotency-Key")
            val second = server.takeRequest().getHeader("Idempotency-Key")
            assertNotNull(first)
            assertNotNull(second)
            assertNotEquals(first, second)
        }
    }

    @Test fun `derived clients share the shared pool`() {
        assertSame(HttpClients.shared.connectionPool, HttpClients.cloud().connectionPool)
        assertSame(HttpClients.shared.connectionPool, HttpClients.lexicon().connectionPool)
        assertSame(HttpClients.shared.connectionPool, HttpClients.model().connectionPool)
    }
    // -- MB-P2: MockWebServer redirect-behaviour evidence for OE-M3 -------
    //
    // OE-m11 FIXED the behaviour these tests first recorded: the
    // production cloud client no longer follows redirects
    // (HttpClients.cloud sets followRedirects(false) and
    // followSslRedirects(false)), so a redirect surfaces as HttpError
    // and the redirect target is never contacted. The tests below pin
    // the fail-closed behaviour; if OkHttp ever changes, they fail
    // loudly instead of silently re-documenting a stale assumption.

    @Test fun `MB-P2 cross-host redirect is not followed (OE-m11)`() = runBlocking {
        MockWebServer().use { origin ->
            MockWebServer().use { target ->
                target.enqueue(MockResponse().setBody(CHAT_RESPONSE))
                target.start()
                origin.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        MockResponse().setResponseCode(302)
                            .addHeader("Location", target.url("/v1/chat/completions").toString())
                }
                origin.start()
                // Production default client (no client override): the
                // behaviour observed here is the shipped client's.
                // OE-m11: redirects are no longer followed — the 302
                // surfaces as HttpError and the target is never hit.
                val provider = OpenAiCompatibleLlmProvider(
                    baseUrl = origin.url("/v1").toString(),
                    apiKey = "test-key-123",
                )
                val failure = failureOf { provider.complete("Compose a hook", "{}", emptyList()) }.failure
                assertTrue(failure is NetResult.HttpError)
                assertEquals(302, (failure as NetResult.HttpError).code)
                // (a) the cross-host redirect was NOT followed.
                assertEquals(1, origin.requestCount)
                assertEquals(0, target.requestCount)
                // The origin still saw the Bearer key — the key is never
                // the thing at risk here; the prompt body would have
                // ridden along to a URL the user never chose.
                assertEquals(
                    "Bearer test-key-123",
                    origin.takeRequest().getHeader("Authorization"),
                )
            }
        }
    }

    @Test fun `MB-P2 https to http downgrade is not followed (OE-m11)`() = runBlocking {
        MockWebServer().use { plain ->
            plain.enqueue(MockResponse().setBody(CHAT_RESPONSE))
            plain.start()
            val tls = TlsFixture(temporary.newFolder("tls-keystore"))
            tls.server.use { https ->
                https.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        MockResponse().setResponseCode(302)
                            .addHeader("Location", plain.url("/v1/chat/completions").toString())
                }
                https.start()
                // Test-only TLS trust for the self-signed fixture cert.
                // The client mirrors the production LLM client's timeouts
                // exactly (30/120/120/180 s) AND its redirect policy
                // (OE-m11: no redirect following); only the trust store
                // differs.
                val provider = OpenAiCompatibleLlmProvider(
                    baseUrl = https.url("/v1").toString(),
                    apiKey = "test-key-123",
                    client = tls.trustingClient(),
                )
                val failure = failureOf { provider.complete("Compose a hook", "{}", emptyList()) }.failure
                assertTrue(failure is NetResult.HttpError)
                assertEquals(302, (failure as NetResult.HttpError).code)
                // (b) the https -> http downgrade was NOT followed.
                assertEquals(1, https.requestCount)
                assertEquals(0, plain.requestCount)
                assertEquals(
                    "Bearer test-key-123",
                    https.takeRequest().getHeader("Authorization"),
                )
            }
        }
    }

    /**
     * MB-P2: an https MockWebServer backed by a fresh keytool-generated
     * self-signed localhost certificate, plus an OkHttpClient builder
     * that trusts it. No key material is committed: the keystore is
     * generated per test run in a TemporaryFolder and deleted with it.
     * keytool ships with every JDK (including the CI Temurin build) and
     * is located via `java.home`, falling back to PATH.
     */
    private class TlsFixture(keystoreDir: File) {
        val server = MockWebServer()
        private val sslContext: SSLContext
        private val trustManager: X509TrustManager

        init {
            val keystoreFile = File(keystoreDir, "test.p12")
            val password = "lexiforge-test".toCharArray()
            val keytool = File(System.getProperty("java.home"), "bin/keytool")
                .takeIf { it.exists() }?.absolutePath ?: "keytool"
            val process = ProcessBuilder(
                keytool,
                "-genkeypair", "-alias", "localhost", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "1", "-keystore", keystoreFile.absolutePath, "-storetype", "PKCS12",
                "-storepass", "lexiforge-test", "-keypass", "lexiforge-test",
                "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1",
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
            sslContext = SSLContext.getInstance("TLS").apply {
                init(kmf.keyManagers, tmf.trustManagers, null)
            }
            server.useHttps(sslContext.socketFactory, false)
        }

        /** Production LLM timeouts (30/120/120/180 s) + fixture trust. */
        fun trustingClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            // OE-m11: mirrors the production cloud client's redirect
            // policy (no redirect following).
            .followRedirects(false)
            .followSslRedirects(false)
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .build()
    }

    // S6: the generic non-2xx branch — 500 is neither the key error
    // (401) nor the busy pair (429/503), so the message names the code
    // and offers no Settings action.
    @Test fun `500 maps to HttpError with the generic message and no Settings action`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
            server.start()
            val provider = OpenAiCompatibleLlmProvider(baseUrl = server.url("/v1").toString())
            val failure = failureOf { provider.complete("hi", "{}", emptyList()) }.failure
            assertTrue(failure is NetResult.HttpError)
            assertEquals(500, (failure as NetResult.HttpError).code)
            assertTrue(failure.userMessage.contains("HTTP 500"))
            assertFalse(failure.opensSettings)
        }
    }

    // S6: MB-P2 pins a single cross-host hop; this pins a CHAIN — origin
    // 302 -> middle 302 -> target 200 — and that the chain is NOT
    // followed at all (OE-m11): the first 302 surfaces as HttpError and
    // neither the middle nor the target is ever contacted.
    @Test fun `two-hop redirect chain is not followed (OE-m11)`() = runBlocking {
        MockWebServer().use { origin ->
            MockWebServer().use { middle ->
                MockWebServer().use { target ->
                    target.enqueue(MockResponse().setBody(CHAT_RESPONSE))
                    target.start()
                    middle.dispatcher = object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest): MockResponse =
                            MockResponse().setResponseCode(302)
                                .addHeader("Location", target.url("/v1/chat/completions").toString())
                    }
                    middle.start()
                    origin.dispatcher = object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest): MockResponse =
                            MockResponse().setResponseCode(302)
                                .addHeader("Location", middle.url("/v1/chat/completions").toString())
                    }
                    origin.start()
                    val provider = OpenAiCompatibleLlmProvider(
                        baseUrl = origin.url("/v1").toString(),
                        apiKey = "test-key-123",
                    )
                    val failure = failureOf { provider.complete("Compose a hook", "{}", emptyList()) }.failure
                    assertTrue(failure is NetResult.HttpError)
                    assertEquals(302, (failure as NetResult.HttpError).code)
                    assertEquals(1, origin.requestCount)
                    assertEquals(0, middle.requestCount)
                    assertEquals(0, target.requestCount)
                    assertEquals(
                        "Bearer test-key-123",
                        origin.takeRequest().getHeader("Authorization"),
                    )
                }
            }
        }
    }

    // C2-B14 (MB-M1): a tool_calls entry that cannot be used is recorded,
    // not silently dropped — and a non-object entry no longer throws out
    // of the parse. The good call still executes; the three bad ones are
    // named in malformedToolCalls for the orchestrator to surface.
    @Test fun `a malformed tool_calls entry is recorded instead of dropped`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"choices":[{"message":{"content":"","tool_calls":[
                    {"function":{"name":"lookup_word","arguments":"{\"lemma\":\"rain\"}"}},
                    {"function":{}},
                    {"id":"not-a-function-call"},
                    {"function":{"name":"get_ontology","arguments":"{bad json"}}
                ]}}]}""",
            ))
            server.start()
            val provider = OpenAiCompatibleLlmProvider(baseUrl = server.url("/v1").toString())
            val response = provider.complete("Compose a hook", "{}", emptyList())
            assertEquals(1, response.toolCalls.size)
            assertEquals("lookup_word", response.toolCalls[0].name)
            assertEquals("rain", response.toolCalls[0].args["lemma"])
            assertEquals(3, response.malformedToolCalls.size)
            assertTrue(response.malformedToolCalls.any { it.contains("missing tool name") })
            assertTrue(response.malformedToolCalls.any { it.contains("missing function object") })
            assertTrue(response.malformedToolCalls.any { it.contains("get_ontology") && it.contains("unparseable") })
        }
    }
}

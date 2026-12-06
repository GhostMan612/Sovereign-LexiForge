// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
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

class OpenAiCompatibleLlmProviderTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `optional cloud uses the same saved Soul and dynamic context without copying files`() {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        store.saveFile(PersonaFile.SOUL, "A concise lyric etymologist")
        store.saveFile(PersonaFile.INTENT, "A dark chorus")
        store.appendMemory("I prefer Greek roots")
        val context = JSONObject().put("creative_context", store.contextSlice("Greek", "night", 97, "2-1-4-2")).toString()
        val provider = OpenAiCompatibleLlmProvider(personaStore = store)
        val body = JSONObject(provider.buildRequestBody("Compose a hook", context, emptyList()))
        val system = body.getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(system.contains("Soul:\nA concise lyric etymologist"))
        assertTrue(system.contains("dark chorus"))
        assertTrue(system.contains("Greek roots"))
        assertTrue(system.contains("bpm=97"))
        assertEquals("Compose a hook", body.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertFalse(body.has("tools"))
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
}

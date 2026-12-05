package com.sovereign.lexiforge.ai

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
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
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    // Delay the HEADERS too, not just the body: MockWebServer sends
                    // headers immediately, so without this the response can resume
                    // the coroutine before the test thread cancels it, and the
                    // cancel then races (or never fires) instead of deterministically
                    // cancelling the in-flight call.
                    // Keep both delays at 2 s: long enough for the test thread to
                    // observe the request and cancel (it polls every 25 ms), but
                    // short enough that the dispatcher's sleeping thread exits
                    // well inside MockWebServer shutdown's 5 s awaitTermination
                    // window — a 30 s delay made shutdown() throw IOException
                    // ("Gave up waiting for executor to terminate") at `use` exit.
                    MockResponse().setHeadersDelay(2, TimeUnit.SECONDS).setBodyDelay(2, TimeUnit.SECONDS).setBody(CHAT_RESPONSE)
            }
            server.start()
            val cancelled = CompletableDeferred<IOException>()
            val client = OkHttpClient.Builder()
                .eventListener(object : EventListener() {
                    override fun callFailed(call: Call, ioe: IOException) {
                        cancelled.complete(ioe)
                    }
                })
                .build()
            try {
                val provider = OpenAiCompatibleLlmProvider(
                    baseUrl = server.url("/v1").toString(),
                    client = client,
                )
                val deferred = async { provider.complete("Compose a hook", "{}", emptyList()) }
                withTimeout(10_000) { while (server.requestCount == 0) delay(25) }
                deferred.cancel()
                val failure = withTimeout(10_000) { cancelled.await() }
                assertTrue(failure.message?.contains("Canceled", ignoreCase = true) == true)
                try {
                    deferred.await()
                    fail("expected the cancelled turn to abort")
                } catch (e: CancellationException) {
                    // Expected: the caller sees cancellation.
                } catch (e: IOException) {
                    // Also acceptable: OkHttp's onFailure can win the race against
                    // the coroutine cancellation delivery, so the caller may see
                    // the bare "Canceled" IOException instead of
                    // CancellationException. Either way the in-flight call was
                    // aborted — proven by the callFailed assertion above — and the
                    // turn terminated promptly instead of hanging on the 30 s body.
                    assertTrue(e.message?.contains("Canceled", ignoreCase = true) == true)
                }
            } finally {
                client.dispatcher.executorService.shutdown()
            }
        }
    }
}

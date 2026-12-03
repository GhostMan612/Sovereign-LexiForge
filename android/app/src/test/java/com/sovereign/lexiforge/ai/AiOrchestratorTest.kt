package com.sovereign.lexiforge.ai

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import org.json.JSONObject

class AiOrchestratorTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `every model hop gets fresh Intent memory and live flow inside the shared budget`() = runTest {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        store.saveFile(PersonaFile.INTENT, "A dark Greek hook")
        store.appendMemory("I like chopper flow")
        var telemetry = PersonaTelemetry(97, "2-1-4-2")
        val aware = AiOrchestrator(router, tools, llm, contextBudgetChars = 1000, personaStore = store, liveSession = { telemetry })
        every { router.tryHandle(any(), any()) } returns null
        val captured = mutableListOf<String>()
        val call = ToolCall("remember_preference", mapOf("fact" to "I love Greek roots"))
        coEvery { llm.complete(any(), capture(captured), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)), LlmResponse(content = "A grounded hook."),
        )
        coEvery { tools.execute(call) } answers {
            store.appendMemory(call.args.getValue("fact"))
            telemetry = PersonaTelemetry(123, "3-3-3-3")
            "memory_saved"
        }
        aware.handleUserUtterance("Compose a hook", "night")
        val first = JSONObject(captured[0]).getString("creative_context")
        val second = JSONObject(captured[1]).getString("creative_context")
        assertTrue(first.contains("activeWord=night"))
        assertTrue(first.contains("bpm=97"))
        assertTrue(first.contains("flowPattern=2-1-4-2"))
        assertTrue(first.contains("dark Greek hook"))
        assertTrue(second.contains("bpm=123"))
        assertTrue(second.contains("flowPattern=3-3-3-3"))
        assertTrue(second.contains("I love Greek roots"))
        assertTrue(captured.all { it.length <= 1000 })
    }

    @Test fun `escaped tool arguments results and persona always produce bounded valid JSON`() {
        val pathological = JSONObject()
            .put("creative_context", "\\\"\n".repeat(400))
            .put("step1", JSONObject().put("args", JSONObject().put("word", "密".repeat(3000))).put("result", "\u0001".repeat(2000)))
        for (limit in listOf(2, 10, 100, 480, 1000)) {
            val fitted = ToolContextBudget.fitJson(pathological.toString(), limit)
            assertTrue(fitted.length <= limit)
            JSONObject(fitted)
        }
    }
    @Test fun `offline setup is explicitly actionable`() = runTest {
        val result = StubOfflineLlmProvider().complete("write a poem", "{}", emptyList())
        assertTrue(result.requiresModelSetup)
        assertTrue(result.content.contains("Settings"))
        assertTrue(result.content.contains("recommended GGUF"))
    }
    private val router = mockk<FastPathRouter>()
    private val tools = mockk<LexiconToolRegistry>()
    private val llm = mockk<LlmProvider>()
    private val orchestrator = AiOrchestrator(router, tools, llm)

    @Before
    fun setUp() {
        every { tools.toolSpecs() } returns emptyList()
        every { router.detectPrefetch(any(), any()) } returns null
    }

    @Test
    fun `fast path bypasses the language model`() = runTest {
        every { router.tryHandle(any()) } returns AssistantTurn("fast answer")
        val result = orchestrator.handleUserUtterance("define heart")
        assertEquals("fast answer", result.spokenReply)
        coVerify(exactly = 0) { llm.complete(any(), any(), any()) }
    }

    @Test
    fun `tool results are fed back before the final answer`() = runTest {
        every { router.tryHandle(any()) } returns null
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(content = "'heart' comes from Old English."),
        )
        coEvery { tools.execute(call) } returns "heart (noun, 1 syl): organ"

        val result = orchestrator.handleUserUtterance("where does heart come from")
        assertEquals("'heart' comes from Old English.", result.spokenReply)
        assertEquals(listOf("heart"), result.suggestedWords)
        assertTrue(result.toolEvents.any { it.contains("heart (noun") })
        coVerify(exactly = 2) { llm.complete(any(), any(), any()) }
    }

    @Test
    fun `loop is bounded to max hops`() = runTest {
        every { router.tryHandle(any()) } returns null
        val call = ToolCall("find_rhymes", mapOf("word" to "night"))
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(toolCalls = listOf(call))
        coEvery { tools.execute(any()) } returns "light"

        val result = orchestrator.handleUserUtterance("give me rhymes")
        assertEquals("", result.spokenReply)
        assertEquals(4, result.toolEvents.size)
        coVerify(exactly = 5) { llm.complete(any(), any(), any()) }
    }

    @Test
    fun `refusal prose triggers a deterministic tool answer, never a spoken refusal`() = runTest {
        every { router.tryHandle(any()) } returns null
        val call = ToolCall("find_rhymes", mapOf("word" to "melancholy"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "holly,molly,jolly"
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "I'm sorry, but I don't have the ability to look up rhymes.",
        )

        val result = orchestrator.handleUserUtterance("What rhymes would go with melancholy?")
        assertEquals("Top rhymes for melancholy: holly, molly, jolly.", result.spokenReply)
        assertEquals(listOf("holly", "molly", "jolly"), result.suggestedWords)
        assertTrue(result.toolEvents.any { it.startsWith("find_rhymes") })
        coVerify(exactly = 1) { llm.complete(any(), any(), any()) }
    }

    @Test
    fun `rag-lite prefetch grounds hop zero before the model answers`() = runTest {
        every { router.tryHandle(any()) } returns null
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "heart (noun, 1 syl): organ"
        val capturedContext = mutableListOf<String>()
        coEvery { llm.complete(any(), capture(capturedContext), any()) } returns
            LlmResponse(content = "'heart' is an organ.")

        val result = orchestrator.handleUserUtterance("tell me about heart")
        assertEquals("'heart' is an organ.", result.spokenReply)
        assertTrue(capturedContext.first().contains("heart (noun"))
        assertEquals(1, result.toolEvents.size)
    }

    @Test
    fun `tool context is trimmed to the LITE budget`() = runTest {
        every { router.tryHandle(any()) } returns null
        val lite = AiOrchestrator(router, tools, llm, contextBudgetChars = ToolContextBudget.LITE_CONTEXT_BUDGET_CHARS)
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        val capturedContext = mutableListOf<String>()
        coEvery { llm.complete(any(), capture(capturedContext), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(content = "done"),
        )
        coEvery { tools.execute(any()) } returns "x".repeat(3000)

        val result = lite.handleUserUtterance("where does heart come from")
        assertEquals("done", result.spokenReply)
        assertEquals("{}", capturedContext.first())
        assertTrue(capturedContext[1].length <= ToolContextBudget.LITE_CONTEXT_BUDGET_CHARS)
    }
}

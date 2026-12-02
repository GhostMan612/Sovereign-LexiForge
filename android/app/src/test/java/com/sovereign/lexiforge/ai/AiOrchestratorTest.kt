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

class AiOrchestratorTest {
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

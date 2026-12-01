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
}

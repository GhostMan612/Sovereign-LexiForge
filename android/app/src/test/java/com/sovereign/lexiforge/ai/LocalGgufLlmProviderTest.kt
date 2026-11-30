package com.sovereign.lexiforge.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalGgufLlmProviderTest {

    private val tools = listOf(
        ToolSpec("find_rhymes", "Find rhymes", """{"type":"object","properties":{"word":{"type":"string"}}}"""),
        ToolSpec("trace_etymology", "Trace roots", """{"type":"object","properties":{"word":{"type":"string"}}}"""),
    )

    @Test
    fun `chatml prompt carries compact tool schemas and grounded context`() {
        val prompt = LocalGgufLlmProvider.buildChatmlPrompt(
            prompt = "rhymes for melancholy",
            toolContextJson = """{"step1":{"tool":"lookup_word"}}""",
            tools = tools,
        )
        assertTrue(prompt.startsWith("<|im_start|>system\n"))
        assertTrue(prompt.contains("<|im_start|>user\nrhymes for melancholy<|im_end|>"))
        assertTrue(prompt.endsWith("<|im_start|>assistant\n"))
        assertTrue(prompt.contains(""""name":"find_rhymes""""))
        assertTrue(prompt.contains(""""name":"trace_etymology""""))
        assertTrue(prompt.contains("\"step1\":{\"tool\":\"lookup_word\"}"))
        assertTrue(prompt.contains("<tool_call>"))
    }

    @Test
    fun `tool call blocks are parsed out of the spoken reply`() {
        val raw = """
            The root reaches back to Greek.
            <tool_call>{"name":"find_rhymes","arguments":{"word":"melancholy"}}</tool_call>
            <tool_call>{"name":"trace_etymology","arguments":{"word":"melancholy"}}</tool_call>
        """.trimIndent()

        val response = LocalGgufLlmProvider.parseGenerated(raw)
        assertEquals(2, response.toolCalls.size)
        assertEquals("find_rhymes", response.toolCalls[0].name)
        assertEquals("melancholy", response.toolCalls[0].args["word"])
        assertEquals("trace_etymology", response.toolCalls[1].name)
        assertEquals("The root reaches back to Greek.", response.content)
        assertTrue(!response.content.contains("<tool_call>"))
    }

    @Test
    fun `plain reply yields no tool calls`() {
        val response = LocalGgufLlmProvider.parseGenerated("A short answer without tools.")
        assertTrue(response.toolCalls.isEmpty())
        assertEquals("A short answer without tools.", response.content)
    }
}

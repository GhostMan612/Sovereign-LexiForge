package com.sovereign.lexiforge.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalGgufLlmProviderTest {
    @Test(expected = OnDeviceAiException::class)
    fun `native failures are errors not speakable content`() {
        LocalGgufLlmProvider.parseGenerated("GGUF_LOAD_FAILED")
    }

    private val tools = listOf(
        ToolSpec("lookup_word", "Look up a word", """{"type":"object","properties":{"lemma":{"type":"string"}},"required":["lemma"]}"""),
        ToolSpec("find_rhymes", "Find rhymes", """{"type":"object","properties":{"word":{"type":"string"},"syllables":{"type":"integer"}},"required":["word"]}"""),
        ToolSpec("trace_etymology", "Trace roots", """{"type":"object","properties":{"word":{"type":"string"}},"required":["word"]}"""),
    )

    @Test
    fun `system prefix is static and uses compact tool signatures`() {
        val prefix = LocalGgufLlmProvider.buildSystemPrefix(tools)
        assertTrue(prefix.startsWith("<|im_start|>system\n"))
        assertTrue(prefix.endsWith("<|im_end|>\n"))
        // Compact signatures, not full JSON Schema blocks
        assertTrue(prefix.contains("lookup_word(lemma)"))
        assertTrue(prefix.contains("find_rhymes(word, syllables?)"))
        assertTrue(prefix.contains("trace_etymology(word)"))
        assertFalse(prefix.contains("\"type\":\"object\""))
        assertFalse(prefix.contains("\"properties\""))
        // Format rule is present
        assertTrue(prefix.contains("""<tool_call>{"name":"...","args":{...}}</tool_call>"""))
        assertFalse(prefix.contains("Tool context:"))
        assertFalse(prefix.contains("<|im_start|>user"))
    }

    @Test
    fun `turn suffix is dynamic and carries prompt + context`() {
        val suffix = LocalGgufLlmProvider.buildTurnSuffix("rhymes for melancholy", """{"step1":{"tool":"lookup_word"}}""")
        assertTrue(suffix.startsWith("<|im_start|>user\n"))
        assertTrue(suffix.contains("rhymes for melancholy"))
        assertTrue(suffix.contains("""{"step1":{"tool":"lookup_word"}}"""))
        assertTrue(suffix.endsWith("<|im_end|>\n<|im_start|>assistant\n"))
        assertFalse(suffix.contains("<|im_start|>system"))
    }

    @Test
    fun `turn suffix handles blank context`() {
        val suffix = LocalGgufLlmProvider.buildTurnSuffix("define vigilant", "")
        assertTrue(suffix.contains("define vigilant"))
        assertTrue(suffix.contains("{}"))
    }

    @Test
    fun `system prefix is identical across calls for the same tools`() {
        val p1 = LocalGgufLlmProvider.buildSystemPrefix(tools)
        val p2 = LocalGgufLlmProvider.buildSystemPrefix(tools.reversed().map {
            it.copy(description = "Changed cloud description", parametersJson = "{}")
        })
        assertEquals(p1, p2)
    }

    @Test
    fun `all ten signatures fit in the compact static block`() {
        val signatures = listOf(
            "lookup_word(lemma)",
            "find_rhymes(word, syllables?)",
            "get_ontology(word, relation)",
            "trace_etymology(word)",
            "get_etymology(word)",
            "find_root_cousins(word)",
            "reverse_search(keywords)",
            "pin_to_mindmap(word, branch_type?)",
            "speak_word(word, mode?)",
            "open_word(word, target?)",
        )
        val prefix = LocalGgufLlmProvider.buildSystemPrefix(signatures.map {
            ToolSpec(it.substringBefore('('), "Verbose cloud description", """{"properties":{}}""")
        })
        signatures.forEach { assertTrue(prefix, prefix.lines().contains(it)) }
        assertTrue(prefix.length < 800)
        assertFalse(prefix.contains("Verbose cloud description"))
    }

    @Test
    fun `no tools final answer has a distinct prefix and advertises no tools`() {
        val prefix = LocalGgufLlmProvider.buildSystemPrefix(emptyList())
        assertTrue(prefix.contains("No tools available."))
        assertFalse(prefix.contains("<tool_call>"))
        assertFalse(prefix.contains("lookup_word("))
        assertFalse(prefix == LocalGgufLlmProvider.buildSystemPrefix(tools))
    }

    @Test
    fun `different requests and tool results change only the suffix`() {
        val prefix = LocalGgufLlmProvider.buildSystemPrefix(tools)
        val first = LocalGgufLlmProvider.buildTurnSuffix("first request", "{}")
        val second = LocalGgufLlmProvider.buildTurnSuffix("second request", """{"result":"grounded"}""")
        assertFalse(first == second)
        assertFalse(prefix.contains("first request"))
        assertFalse(prefix.contains("grounded"))
        assertEquals(prefix, LocalGgufLlmProvider.buildSystemPrefix(tools))
        assertEquals(
            "<|im_start|>user\nfirst request\nTool context: {}<|im_end|>\n<|im_start|>assistant\n",
            first,
        )
    }

    @Test
    fun `compact args key is parsed with numeric and nested values`() {
        val response = LocalGgufLlmProvider.parseGenerated(
            """<tool_call>{"name":"find_rhymes","args":{"word":"rain","syllables":2,"extra":{"mode":"tail"}}}</tool_call>""",
        )
        assertEquals("rain", response.toolCalls.single().args["word"])
        assertEquals("2", response.toolCalls.single().args["syllables"])
        assertEquals("""{"mode":"tail"}""", response.toolCalls.single().args["extra"])
        assertEquals("", response.content)
    }

    @Test
    fun `compact args takes precedence over legacy arguments`() {
        val response = LocalGgufLlmProvider.parseGenerated(
            """<tool_call>{"name":"lookup_word","args":{"lemma":"rain"},"arguments":{"lemma":"stale"}}</tool_call>""",
        )
        assertEquals("rain", response.toolCalls.single().args["lemma"])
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
        assertEquals("melancholy", response.toolCalls[1].args["word"])
        assertEquals("The root reaches back to Greek.", response.content)
        assertTrue(!response.content.contains("<tool_call>"))
    }

    @Test
    fun `plain reply yields no tool calls`() {
        val response = LocalGgufLlmProvider.parseGenerated("A short answer without tools.")
        assertTrue(response.toolCalls.isEmpty())
        assertEquals("A short answer without tools.", response.content)
    }

    private val liteFile = GgufTier.LITE.fileName to 491_400_032L
    private val balancedFile = GgufTier.BALANCED.fileName to 1_117_320_736L
    private val proFile = GgufTier.PRO.fileName to 2_104_932_768L

    @Test
    fun `selected model wins when installed and fits device RAM`() {
        val selected = LocalGgufLlmProvider.selectModelFile(
            listOf(liteFile, balancedFile), GgufTier.BALANCED.fileName, GgufTier.BALANCED,
        )
        assertEquals(GgufTier.BALANCED.fileName, selected)
    }

    @Test
    fun `missing selection falls back to the largest installed tier that fits RAM`() {
        val selected = LocalGgufLlmProvider.selectModelFile(
            listOf(liteFile, balancedFile, proFile), null, GgufTier.BALANCED,
        )
        assertEquals(GgufTier.BALANCED.fileName, selected)
    }

    @Test
    fun `selected model that exceeds device RAM falls back to the largest compatible tier`() {
        val selected = LocalGgufLlmProvider.selectModelFile(
            listOf(liteFile, proFile), GgufTier.PRO.fileName, GgufTier.LITE,
        )
        assertEquals(GgufTier.LITE.fileName, selected)
    }

    @Test
    fun `no compatible tier loads the smallest installed file rather than nothing`() {
        val selected = LocalGgufLlmProvider.selectModelFile(
            listOf(balancedFile, proFile), null, GgufTier.LITE,
        )
        assertEquals(GgufTier.BALANCED.fileName, selected)
    }

    @Test
    fun `no installed models selects nothing`() {
        assertEquals(null, LocalGgufLlmProvider.selectModelFile(emptyList(), null, GgufTier.PRO))
    }

    @Test
    fun `unknown filenames are classed by size`() {
        val fineTune = "lexiforge-lora-1.5b.gguf" to 1_200_000_000L
        assertEquals(
            "lexiforge-lora-1.5b.gguf",
            LocalGgufLlmProvider.selectModelFile(listOf(liteFile, fineTune), null, GgufTier.BALANCED),
        )
        assertEquals(
            GgufTier.LITE.fileName,
            LocalGgufLlmProvider.selectModelFile(listOf(liteFile, fineTune), null, GgufTier.LITE),
        )
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LocalGgufLlmProviderTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `legacy model trust gate refuses unknown and mismatched files`() {
        val dir = temporary.newFolder("legacy_trust")
        val file = File(dir, "tier.gguf").apply { writeBytes(ByteArray(64) { it.toByte() }) }
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
        assertTrue(
            LocalGgufLlmProvider.evaluateLegacyTrust(file, sha)
                is LocalGgufLlmProvider.LegacyTrust.Verified,
        )
        assertTrue(
            LocalGgufLlmProvider.evaluateLegacyTrust(file, "00".repeat(32))
                is LocalGgufLlmProvider.LegacyTrust.Mismatch,
        )
        // No catalog pin: never trusted (the shared folder is where Settings
        // can confirm an unknown hash).
        assertTrue(
            LocalGgufLlmProvider.evaluateLegacyTrust(file, null)
                is LocalGgufLlmProvider.LegacyTrust.RefusedUnknown,
        )
        assertTrue(
            LocalGgufLlmProvider.evaluateLegacyTrust(File(dir, "missing.gguf"), sha)
                is LocalGgufLlmProvider.LegacyTrust.Unreadable,
        )
    }

    @Test fun `saved Soul is in system prefix but Intent and Memory only alter context`() {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        store.saveFile(PersonaFile.SOUL, "You are a terse, curious Greek-root wordsmith.")
        val prefix = LocalGgufLlmProvider.buildSystemPrefix(tools, store.soulPromptSlice())
        assertTrue(prefix.contains("Soul:\nYou are a terse, curious Greek-root wordsmith."))
        store.saveFile(PersonaFile.INTENT, "A dark chorus")
        store.appendMemory("I favor chopper flow")
        assertEquals(prefix, LocalGgufLlmProvider.buildSystemPrefix(tools, store.soulPromptSlice()))
        assertFalse(prefix.contains("dark chorus"))
        assertFalse(prefix.contains("chopper flow"))
        store.saveFile(PersonaFile.SOUL, "A new persona")
        assertFalse(prefix == LocalGgufLlmProvider.buildSystemPrefix(tools, store.soulPromptSlice()))
    }

    @Test fun `combined prompt reserves LITE output tokens with exact injected token counting`() {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        store.saveFile(PersonaFile.INTENT, "Greek darkness " + "mood ".repeat(400))
        repeat(30) { store.appendMemory("Dark Greek roots preference $it") }
        val creative = store.contextSlice("dark Greek", "night", 97, "2-1-4-2")
        val context = JSONObject().put("creative_context", creative)
            .put("step1", JSONObject().put("result", "密🙂\\\"\n".repeat(1000))).toString()
        var counts = 0
        // A deliberately dense fake tokenizer; production uses the actual loaded model via JNI.
        val counter: (String, String) -> Int = { prefix, suffix ->
            counts++
            prefix.toByteArray(Charsets.UTF_8).size / 3 + suffix.toByteArray(Charsets.UTF_8).size
        }
        val prepared = LocalGgufLlmProvider.buildBudgetedPrompt(
            "Compose a dark Greek chorus " + "密🙂".repeat(2000), context, tools, store.soulPromptSlice(), 1024,
            countTokens = counter,
        )
        assertTrue(counts > 1)
        assertTrue(prepared.shortened)
        assertEquals(counter(prepared.systemPrefix, prepared.turnSuffix), prepared.inputTokens)
        assertTrue(prepared.inputTokens + LocalGgufLlmProvider.DEFAULT_MAX_TOKENS + 16 <= 1024)
        assertTrue(prepared.systemPrefix.contains("Soul:"))
        JSONObject(prepared.turnSuffix.substringAfter("Tool context: ").substringBefore("\nRequest: "))
    }

    // C2-B19 (LA-m3): past 75% of the context window the tool context
    // compacts — oldest grounded steps out first — before the request or
    // the soul is touched. The newest step and the request survive; the
    // prompt lands at or under 75% instead of growing to the hard limit
    // and the native hard error past it.
    @Test fun `prompt past 75 percent compacts oldest steps first`() {
        val context = JSONObject().apply {
            put("creative_context", "bpm=97 flowPattern=2-1-4-2")
            repeat(8) { i ->
                put(
                    "step${i + 1}",
                    JSONObject().put("tool", "lookup_word")
                        .put("args", JSONObject().put("lemma", "word${i + 1}"))
                        .put("result", "grounded result ${i + 1} " + "x".repeat(400)),
                )
            }
        }.toString()
        val counter: (String, String) -> Int = { prefix, suffix ->
            prefix.toByteArray(Charsets.UTF_8).size / 3 + suffix.toByteArray(Charsets.UTF_8).size
        }
        val prepared = LocalGgufLlmProvider.buildBudgetedPrompt(
            "Compose a hook", context, tools, "", 1024, countTokens = counter,
        )
        assertTrue(prepared.compacted)
        assertTrue(prepared.inputTokens <= (1024 * 0.75).toInt())
        assertTrue(prepared.turnSuffix.contains("Compose a hook"))
        assertTrue(prepared.turnSuffix.contains("\"step8\""))
        assertFalse(prepared.turnSuffix.contains("\"step1\""))
        JSONObject(prepared.turnSuffix.substringAfter("Tool context: ").substringBefore("\nRequest: "))
    }

    @Test fun `budget pressure from turn data never changes the static Soul prefix`() {
        val soul = "Soul:\n" + "密".repeat(310)
        val counter: (String, String) -> Int = { p, s ->
            p.fold(0) { total, char -> total + if (char.code > 127) 4 else 1 } / 2 + s.toByteArray().size / 2
        }
        val short = LocalGgufLlmProvider.buildBudgetedPrompt("A hook", "{}", tools, soul, 1024, countTokens = counter)
        val long = LocalGgufLlmProvider.buildBudgetedPrompt(
            "密".repeat(4000), JSONObject().put("result", "密".repeat(4000)).toString(),
            tools, soul, 1024, countTokens = counter,
        )
        assertEquals(short.systemPrefix, long.systemPrefix)
        assertTrue(long.inputTokens < 1024 - LocalGgufLlmProvider.DEFAULT_MAX_TOKENS)
    }

    @Test fun `memory tool has a compact native signature`() {
        val prefix = LocalGgufLlmProvider.buildSystemPrefix(listOf(ToolSpec("remember_preference", "Learn", "{}")))
        assertTrue(prefix.contains("remember_preference(fact)"))
        assertFalse(prefix.contains("lookup_word("))
    }
    @Test(expected = OnDeviceAiException::class)
    fun `native failures are errors not speakable content`() {
        LocalGgufLlmProvider.parseGenerated("GGUF_LOAD_FAILED")
    }

    // SW-a1: the old GGUF_[A-Z_]+ regex over-matched; only the real native
    // sentinels throw, a GGUF-looking model reply is spoken.
    @Test fun `an exact-match GGUF-looking model reply is spoken, not treated as a native failure`() {
        val response = LocalGgufLlmProvider.parseGenerated("GGUF_SOMETHING_ELSE")
        assertEquals("GGUF_SOMETHING_ELSE", response.content)
        assertTrue(response.toolCalls.isEmpty())
    }

    @Test fun `all real native sentinels are still errors`() {
        for (sentinel in listOf(
            "GGUF_LOAD_FAILED",
            "GGUF_INVALID_CONFIG",
            "GGUF_TOKENIZE_FAILED",
            "GGUF_CANCELLED",
            "GGUF_DEADLINE",
            "GGUF_DECODE_FAILED",
        )) {
            assertThrows(OnDeviceAiException::class.java) {
                LocalGgufLlmProvider.parseGenerated(sentinel)
            }
        }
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
    fun `all eleven signatures fit in the compact static block`() {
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
            "remember_preference(fact)",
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
            "<|im_start|>user\nTool context: {}\nRequest: first request<|im_end|>\n<|im_start|>assistant\n",
            first,
        )
    }

    @Test fun `unchanged context leads the suffix for cross-request KV reuse while live changes diverge`() {
        val context = """{"creative_context":"bpm=92 flow=2-1-4-2"}"""
        val first = LocalGgufLlmProvider.buildTurnSuffix("Compose a hook", context)
        val second = LocalGgufLlmProvider.buildTurnSuffix("Offer an image", context)
        val header = "<|im_start|>user\nTool context: $context\nRequest: "
        assertTrue(first.startsWith(header))
        assertTrue(second.startsWith(header))
        val changed = LocalGgufLlmProvider.buildTurnSuffix("Offer an image", context.replace("bpm=92", "bpm=97"))
        assertFalse(changed.startsWith(header))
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

    // M4: the JNI engine is unavailable on the JVM, so complete() itself
    // cannot run here. These tests exercise the serialisation mechanism
    // complete() uses — withGenerationLock — directly.
    private fun mockContext(folderName: String = "files"): Context =
        mockk<Context>().apply { every { this@apply.filesDir } returns temporary.newFolder(folderName) }

    @Test fun `R2 releaseEngine is a safe no-op without native and keeps the provider usable`() = runTest {
        val provider = LocalGgufLlmProvider(mockContext("files_release"))
        // JVM: nativeAvailable is false, so release must return immediately
        // without touching generation state — the provider stays usable and
        // the next turn (which reloads natively on device) is unaffected.
        provider.releaseEngine()
        assertEquals(LocalGgufLlmProvider.NO_GENERATION_KEY, provider.inFlightGenerationKey())

        // With a generation in flight, release must not clear its key: the
        // generation still owns its identity until endGeneration runs. On
        // the JVM the native cancel/close are no-ops, so the key survives.
        provider.withGenerationLock {
            val key = provider.beginGeneration()
            provider.releaseEngine()
            assertEquals(key, provider.inFlightGenerationKey())
            provider.endGeneration(key)
        }
        assertEquals(LocalGgufLlmProvider.NO_GENERATION_KEY, provider.inFlightGenerationKey())
    }

    @Test fun `M4 generations through the lock never overlap`() = runTest {
        val provider = LocalGgufLlmProvider(mockContext())
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        suspend fun guarded() = provider.withGenerationLock {
            val now = inFlight.incrementAndGet()
            maxInFlight.updateAndGet { max -> maxOf(max, now) }
            delay(100)
            inFlight.decrementAndGet()
        }
        val first = async { guarded() }
        val second = async { guarded() }
        first.await()
        second.await()
        assertEquals(1, maxInFlight.get())
    }

    @Test fun `M4 a turn cancelled while queued never generates and the lock stays usable`() = runTest {
        val provider = LocalGgufLlmProvider(mockContext())
        val entered = AtomicInteger(0)
        val release = CompletableDeferred<Unit>()
        val holder = launch {
            provider.withGenerationLock {
                entered.incrementAndGet()
                release.await()
            }
        }
        testScheduler.advanceUntilIdle()
        assertEquals(1, entered.get())

        var waiterRan = false
        val waiter = launch {
            provider.withGenerationLock { waiterRan = true }
        }
        testScheduler.advanceUntilIdle()
        assertFalse(waiterRan)
        waiter.cancel()
        waiter.join()
        assertTrue(waiter.isCancelled)
        assertFalse(waiterRan)

        release.complete(Unit)
        holder.join()
        var afterRan = false
        provider.withGenerationLock { afterRan = true }
        assertTrue(afterRan)
    }

    // SW-K1: generation keys are the native cancel flag's identity — a key
    // names one (provider instance, generation sequence) pair, is nonzero,
    // and is never reused, so a cancel naming a key can only ever match
    // the generation it was issued for.
    @Test fun `SW-K1 generation keys are unique per provider and per generation`() {
        val first = LocalGgufLlmProvider.generationKey(1, 1)
        val second = LocalGgufLlmProvider.generationKey(1, 2)
        val otherProvider = LocalGgufLlmProvider.generationKey(2, 1)
        assertTrue(first != LocalGgufLlmProvider.NO_GENERATION_KEY)
        assertTrue(first != second)
        assertTrue(first != otherProvider)
        assertTrue(second != otherProvider)
    }

    @Test fun `SW-K1 two provider instances allocate distinct in-flight keys`() {
        val one = LocalGgufLlmProvider(mockContext("files-one"))
        val two = LocalGgufLlmProvider(mockContext("files-two"))
        val keyOne = one.beginGeneration()
        val keyTwo = two.beginGeneration()
        assertTrue(keyOne != LocalGgufLlmProvider.NO_GENERATION_KEY)
        assertTrue(keyTwo != LocalGgufLlmProvider.NO_GENERATION_KEY)
        assertTrue(keyOne != keyTwo)
        assertEquals(keyOne, one.inFlightGenerationKey())
        assertEquals(keyTwo, two.inFlightGenerationKey())
        one.endGeneration(keyOne)
        two.endGeneration(keyTwo)
        assertEquals(LocalGgufLlmProvider.NO_GENERATION_KEY, one.inFlightGenerationKey())
        assertEquals(LocalGgufLlmProvider.NO_GENERATION_KEY, two.inFlightGenerationKey())
    }

    @Test fun `SW-K1 ending a superseded generation does not clear the newer key`() {
        val provider = LocalGgufLlmProvider(mockContext())
        val first = provider.beginGeneration()
        val second = provider.beginGeneration()
        assertTrue(first != second)
        provider.endGeneration(first)
        assertEquals(second, provider.inFlightGenerationKey())
        provider.endGeneration(second)
        assertEquals(LocalGgufLlmProvider.NO_GENERATION_KEY, provider.inFlightGenerationKey())
    }

    @Test fun `SW-K2 cancelGeneration is a safe no-op on the JVM and leaves the lock usable`() = runTest {
        val provider = LocalGgufLlmProvider(mockContext())
        provider.cancelGeneration()
        provider.cancelGeneration()
        provider.close()
        var ran = false
        provider.withGenerationLock { ran = true }
        assertTrue(ran)
    }

    @Test fun `SW-K2 cancelGeneration names only the in-flight generation`() {
        val provider = LocalGgufLlmProvider(mockContext())
        provider.cancelGeneration()
        assertEquals(LocalGgufLlmProvider.NO_GENERATION_KEY, provider.inFlightGenerationKey())
        val key = provider.beginGeneration()
        assertEquals(key, provider.inFlightGenerationKey())
        // Cancelling while in flight does not clear the key: the generation
        // itself clears it when it ends (endGeneration), so a second cancel
        // still names the same generation.
        provider.cancelGeneration()
        assertEquals(key, provider.inFlightGenerationKey())
        provider.endGeneration(key)
        assertEquals(LocalGgufLlmProvider.NO_GENERATION_KEY, provider.inFlightGenerationKey())
    }

    // C2-B14 (MB-M1): a tool_call block that cannot be parsed, or has no
    // name, is recorded — not silently dropped — so the orchestrator can
    // show the model its error next hop.
    @Test
    fun `parseGenerated records an unparseable tool call instead of dropping it`() {
        val response = LocalGgufLlmProvider.parseGenerated(
            """<tool_call>{"name":"lookup_word","args":{"lemma":"rain"}}</tool_call> <tool_call>{"name":"lookup_word","args":{"lemma":}}</tool_call>""",
        )
        assertEquals(1, response.toolCalls.size)
        assertEquals("lookup_word", response.toolCalls.single().name)
        assertEquals(1, response.malformedToolCalls.size)
        assertTrue(response.malformedToolCalls.single().contains("unparseable"))
        assertEquals("", response.content)
    }

    @Test
    fun `parseGenerated records a tool call with no name`() {
        val response = LocalGgufLlmProvider.parseGenerated(
            """<tool_call>{"args":{"lemma":"rain"}}</tool_call>""",
        )
        assertTrue(response.toolCalls.isEmpty())
        assertEquals(1, response.malformedToolCalls.size)
        assertTrue(response.malformedToolCalls.single().contains("missing tool name"))
    }

    // C2-B14 (MB-M2): the hardened schemas reach the on-device provider —
    // a parsed call whose name is unknown or whose args fail the schema
    // is not executed; it joins the malformed list.
    @Test
    fun `validateParsedCalls rejects unknown tools and schema violations`() {
        val parsed = LlmResponse(
            toolCalls = listOf(
                ToolCall("lookup_word", mapOf("lemma" to "rain")),
                ToolCall("no_such_tool", mapOf("word" to "rain")),
                ToolCall("find_rhymes", mapOf("word" to "rain", "syllables" to "abc")),
                ToolCall("get_ontology", mapOf("word" to "rain", "relation" to "NOPE")),
            ),
        )
        val specs = listOf(
            ToolSpec("lookup_word", "Look up", """{"type":"object","properties":{"lemma":{"type":"string"}},"required":["lemma"]}"""),
            ToolSpec("find_rhymes", "Rhymes", """{"type":"object","properties":{"word":{"type":"string"},"syllables":{"type":"integer"}},"required":["word"]}"""),
            ToolSpec("get_ontology", "Neighbours", """{"type":"object","properties":{"word":{"type":"string"},"relation":{"type":"string","enum":["SYN","ANT"]}},"required":["word","relation"]}"""),
        )
        val validated = LocalGgufLlmProvider.validateParsedCalls(parsed, specs)
        assertEquals(listOf("lookup_word"), validated.toolCalls.map { it.name })
        assertEquals(3, validated.malformedToolCalls.size)
        assertTrue(validated.malformedToolCalls.any { it.contains("no_such_tool") && it.contains("unknown tool") })
        assertTrue(validated.malformedToolCalls.any { it.contains("syllables") })
        assertTrue(validated.malformedToolCalls.any { it.contains("relation") })
    }

    @Test
    fun `validateParsedCalls keeps a schema-valid call and preserves parse-level malformations`() {
        val parsed = LlmResponse(
            toolCalls = listOf(ToolCall("find_rhymes", mapOf("word" to "rain", "syllables" to "2"))),
            malformedToolCalls = listOf("tool call #2: unparseable JSON"),
        )
        val specs = listOf(
            ToolSpec("find_rhymes", "Rhymes", """{"type":"object","properties":{"word":{"type":"string"},"syllables":{"type":"integer","minimum":1,"maximum":12}},"required":["word"]}"""),
        )
        val validated = LocalGgufLlmProvider.validateParsedCalls(parsed, specs)
        assertEquals(1, validated.toolCalls.size)
        assertEquals(listOf("tool call #2: unparseable JSON"), validated.malformedToolCalls)
    }
}

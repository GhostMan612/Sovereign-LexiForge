// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import org.json.JSONObject

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class AiOrchestratorTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `every model hop gets fresh Intent memory and live flow inside the shared budget`() = runTest {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        store.saveFile(PersonaFile.INTENT, "A dark Greek hook")
        store.appendMemory("I like chopper flow")
        var telemetry = PersonaTelemetry(97, "2-1-4-2")
        val aware = AiOrchestrator(router, tools, llm, contextBudgetChars = 1000, personaStore = store, liveSession = { telemetry })
        coEvery { router.tryHandle(any(), any()) } returns null
        val captured = mutableListOf<String>()
        val call = ToolCall("remember_preference", mapOf("fact" to "I love Greek roots"))
        coEvery { llm.complete(any(), capture(captured), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)), LlmResponse(content = "A grounded hook."),
        )
        coEvery { tools.execute(call) } answers {
            store.appendMemory(call.args.getValue("fact"))
            telemetry = PersonaTelemetry(123, "3-3-3-3")
            "ok: memory_saved"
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

    @Test fun `SW-K2 cancelGeneration forwards to the active provider`() {
        every { llm.cancelGeneration() } just runs
        orchestrator.cancelGeneration()
        verify(exactly = 1) { llm.cancelGeneration() }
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
        coEvery { router.tryHandle(any()) } returns AssistantTurn("fast answer")
        val result = orchestrator.handleUserUtterance("define heart")
        assertEquals("fast answer", result.spokenReply)
        coVerify(exactly = 0) { llm.complete(any(), any(), any()) }
    }

    @Test
    fun `tool results are fed back before the final answer`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(content = "'heart' comes from Old English."),
        )
        coEvery { tools.execute(call) } returns "ok: heart (noun, 1 syl): organ"

        val result = orchestrator.handleUserUtterance("where does heart come from")
        assertEquals("'heart' comes from Old English.", result.spokenReply)
        assertEquals(listOf("heart"), result.suggestedWords)
        assertTrue(result.toolEvents.any { it.contains("heart (noun") })
        coVerify(exactly = 2) { llm.complete(any(), any(), any()) }
    }

    @Test
    fun `loop is bounded to max hops`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("find_rhymes", mapOf("word" to "night"))
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(toolCalls = listOf(call))
        coEvery { tools.execute(any()) } returns "ok: light"

        val result = orchestrator.handleUserUtterance("give me rhymes")
        assertEquals("", result.spokenReply)
        assertEquals(4, result.toolEvents.size)
        coVerify(exactly = 5) { llm.complete(any(), any(), any()) }
    }

    @Test
    fun `refusal prose triggers a deterministic tool answer, never a spoken refusal`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("find_rhymes", mapOf("word" to "melancholy"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "ok: holly,molly,jolly"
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
    fun `guard answers not-found honestly when the prefetched tool returns an error envelope`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("lookup_word", mapOf("lemma" to "zebra"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns
            "error: lookup_word:not_found — 'zebra' is not in the local lexicon. " +
            "Fix: check the spelling or try a different word."
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "I'm sorry, but I don't have the ability to look up words.",
        )

        val result = orchestrator.handleUserUtterance("What does zebra mean?")
        assertEquals("I couldn't find zebra in your local lexicon.", result.spokenReply)
        assertEquals(listOf("zebra"), result.suggestedWords)
    }

    // MC-9 (MC-m17): a tool error envelope reaches the model as its code
    // only — the message + fix hint never enter the LLM-bound context,
    // while the user-facing tool event keeps the full envelope.
    @Test
    fun `tool error envelopes reach the model as code only`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("lookup_word", mapOf("lemma" to "zebra"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns
            "error: lookup_word:not_found — 'zebra' is not in the local lexicon. " +
            "Fix: check the spelling or try a different word."
        val capturedContext = mutableListOf<String>()
        coEvery { llm.complete(any(), capture(capturedContext), any()) } returns LlmResponse(
            content = "I'm sorry, but I don't have the ability to look up words.",
        )

        val result = orchestrator.handleUserUtterance("What does zebra mean?")
        assertEquals("I couldn't find zebra in your local lexicon.", result.spokenReply)
        assertTrue(capturedContext.first().contains("error: lookup_word:not_found"))
        assertFalse(capturedContext.first().contains("not in the local lexicon"))
        assertFalse(capturedContext.first().contains("check the spelling"))
        assertTrue(result.toolEvents.any { it.contains("not in the local lexicon") })
    }

    @Test
    fun `rag-lite prefetch grounds hop zero and the guard speaks the grounded answer`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "ok: heart (noun, 1 syl): organ"
        val capturedContext = mutableListOf<String>()
        coEvery { llm.complete(any(), capture(capturedContext), any()) } returns
            LlmResponse(content = "'heart' is an organ.")

        val result = orchestrator.handleUserUtterance("tell me about heart")
        // M1: the guard runs even though prefetch already filled the history,
        // so the deterministic grounded answer is spoken, not the LLM prose.
        assertEquals("heart (noun, 1 syl): organ", result.spokenReply)
        assertTrue(capturedContext.first().contains("heart (noun"))
        assertEquals(1, result.toolEvents.size)
    }

    // MC-3: a tier-labelled find_rhymes result ("lemma (TIER)") still
    // yields a bare-lemma spoken reply and bare-lemma chips — a chip must
    // be a tappable word and TTS reads the reply aloud.
    @Test
    fun `tier-labelled rhymes yield bare-lemma reply and chips`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("find_rhymes", mapOf("word" to "melancholy"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "ok: holly (PERFECT),molly (TAIL),jolly (SLANT)"
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "I'm sorry, but I don't have the ability to look up rhymes.",
        )

        val result = orchestrator.handleUserUtterance("What rhymes would go with melancholy?")
        assertEquals("Top rhymes for melancholy: holly, molly, jolly.", result.spokenReply)
        assertEquals(listOf("holly", "molly", "jolly"), result.suggestedWords)
    }

    @Test
    fun `guard applies with non-empty history, ungrounded prose never spoken verbatim`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("find_rhymes", mapOf("word" to "melancholy"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "ok: holly,molly,jolly"
        // Non-refusal prose that ignores the prefetched tool result.
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "Melancholy rhymes with 'zebra' and 'quantum'.",
        )

        val result = orchestrator.handleUserUtterance("What rhymes would go with melancholy?")
        assertEquals("Top rhymes for melancholy: holly, molly, jolly.", result.spokenReply)
        assertEquals(listOf("holly", "molly", "jolly"), result.suggestedWords)
        assertTrue(result.toolEvents.any { it.startsWith("find_rhymes") })
        // Guard reused the prefetch result; it did not re-execute the tool.
        coVerify(exactly = 1) { tools.execute(call) }
        coVerify(exactly = 1) { llm.complete(any(), any(), any()) }
    }

    @Test
    fun `duplicate speak_word from the model is skipped, not spoken twice`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val speakCall = ToolCall("speak_word", mapOf("word" to "melancholy", "mode" to "sound_it_out"))
        every { router.detectPrefetch(any(), any()) } returns speakCall
        coEvery { tools.execute(speakCall) } returns "ok: spoken:melancholy"
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(speakCall)),
            LlmResponse(content = "Done."),
        )

        val result = orchestrator.handleUserUtterance("sound out melancholy")
        assertEquals("", result.spokenReply)
        assertEquals(listOf("melancholy"), result.suggestedWords)
        assertEquals(1, result.toolEvents.size)
        // Prefetch spoke it once; the model's identical re-call was skipped.
        coVerify(exactly = 1) { tools.execute(speakCall) }
    }

    @Test
    fun `prose after a speak_word in the history is silenced, guard path`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val prefetchCall = ToolCall("lookup_word", mapOf("lemma" to "melancholy"))
        every { router.detectPrefetch(any(), any()) } returns prefetchCall
        coEvery { tools.execute(prefetchCall) } returns "ok: melancholy (noun, 4 syl): a gloomy mood"
        val speakCall = ToolCall("speak_word", mapOf("word" to "melancholy", "mode" to "sound_it_out"))
        coEvery { tools.execute(speakCall) } returns "ok: spoken:melancholy"
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(speakCall)),
            LlmResponse(content = "Melancholy is a sad word."),
        )

        val result = orchestrator.handleUserUtterance("sound out melancholy")
        // The guard's deterministic define turn must not truncate the syllables
        // already speaking via speakNormal.
        assertEquals("", result.spokenReply)
        assertEquals(2, result.toolEvents.size)
    }

    @Test
    fun `prose with no prefetch is silenced when history holds speak_word`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val speakCall = ToolCall("speak_word", mapOf("word" to "heart", "mode" to "sound_it_out"))
        val lookupCall = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        coEvery { tools.execute(speakCall) } returns "ok: spoken:heart"
        coEvery { tools.execute(lookupCall) } returns "ok: heart (noun, 1 syl): organ"
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(speakCall)),
            LlmResponse(content = "'heart' is an organ."),
        )

        val result = orchestrator.handleUserUtterance("sound out heart")
        assertEquals("", result.spokenReply)
        // The quoted chip survives validation: 'heart' is in the lexicon.
        assertEquals(listOf("heart"), result.suggestedWords)
    }

    @Test
    fun `quoted chips are validated against the lexicon`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        coEvery { tools.execute(ToolCall("lookup_word", mapOf("lemma" to "zebra"))) } returns
            "error: lookup_word:not_found — 'zebra' is not in the local lexicon. " +
            "Fix: check the spelling or try a different word."
        coEvery { tools.execute(ToolCall("lookup_word", mapOf("lemma" to "heart"))) } returns
            "ok: heart (noun, 1 syl): organ"
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "Try 'zebra' or 'heart' for this.",
        )

        val result = orchestrator.handleUserUtterance("give me a word like heart")
        assertEquals("Try 'zebra' or 'heart' for this.", result.spokenReply)
        // 'zebra' is not in the lexicon, so it must never become a chip.
        assertEquals(listOf("heart"), result.suggestedWords)
    }

    @Test
    fun `widened refusal patterns trigger the grounded path`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("find_rhymes", mapOf("word" to "melancholy"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "ok: holly,molly,jolly"
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(content = "I can't help with that."),
            LlmResponse(content = "I don't know."),
            LlmResponse(content = "I don't have access to the lexicon."),
        )

        for (utterance in listOf(
            "What rhymes would go with melancholy?",
            "What rhymes would go with melancholy?",
            "What rhymes would go with melancholy?",
        )) {
            val result = orchestrator.handleUserUtterance(utterance)
            assertEquals("Top rhymes for melancholy: holly, molly, jolly.", result.spokenReply)
        }
    }

    @Test
    fun `refusal with no resolvable target word gets the generic grounded fallback`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        every { router.detectDomain(any()) } returns LexiconDomain.RHYME
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "I don't know.",
        )

        val result = orchestrator.handleUserUtterance("what rhymes would go with this?")
        assertEquals(
            "I couldn't find that in your local lexicon. Try naming the word.",
            result.spokenReply,
        )
        assertTrue(result.suggestedWords.isEmpty())
    }

    @Test
    fun `refusal for a non-domain question is spoken as-is`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        every { router.detectDomain(any()) } returns null
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "I don't know.",
        )

        val result = orchestrator.handleUserUtterance("write me a poem about rain")
        assertEquals("I don't know.", result.spokenReply)
    }

    @Test
    fun `tool context is trimmed to the LITE budget`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val lite = AiOrchestrator(router, tools, llm, contextBudgetChars = ToolContextBudget.LITE_CONTEXT_BUDGET_CHARS)
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        val capturedContext = mutableListOf<String>()
        coEvery { llm.complete(any(), capture(capturedContext), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(content = "done"),
        )
        coEvery { tools.execute(any()) } returns "ok: " + "x".repeat(3000)

        val result = lite.handleUserUtterance("where does heart come from")
        assertEquals("done", result.spokenReply)
        assertEquals("{}", capturedContext.first())
        assertTrue(capturedContext[1].length <= ToolContextBudget.LITE_CONTEXT_BUDGET_CHARS)
    }

    // R6: offline pre-flight — the cloud turn fails at once, the LLM is never called.
    @Test fun `offline preflight throws Offline before any LLM call`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val gated = AiOrchestrator(router, tools, llm, connectivityCheck = { false })
        try {
            gated.handleUserUtterance("define heart")
            fail("expected LlmFailureException")
        } catch (e: LlmFailureException) {
            assertTrue(e.failure is NetResult.Offline)
        }
        coVerify(exactly = 0) { llm.complete(any(), any(), any()) }
    }

    @Test fun `online preflight lets the turn through`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val gated = AiOrchestrator(router, tools, llm, connectivityCheck = { true })
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(content = "online answer")
        val result = gated.handleUserUtterance("define heart")
        assertEquals("online answer", result.spokenReply)
    }

    // R6: turn deadline — a hung endpoint ends the turn at the cap, stops
    // the native generation, and does not surface as a cancellation.
    @Test fun `hung turn ends at the deadline with a timeout message`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        every { llm.cancelGeneration() } just runs
        coEvery { llm.complete(any(), any(), any()) } coAnswers {
            delay(10_000)
            LlmResponse(content = "too slow")
        }
        val timed = AiOrchestrator(router, tools, llm, turnTimeoutMs = 100)
        val result = timed.handleUserUtterance("define heart")
        assertTrue(result.spokenReply.contains("took too long"))
        verify(exactly = 1) { llm.cancelGeneration() }
    }
    // -- MB-P1: hop-loop failure budget (Glenn's rule: 2) ------------------
    // Adapted to the MC-2 envelope: a thrown tool failure surfaces as an
    // `error: <tool>:exception` envelope (the exception message is never
    // leaked into the model context), and every registry error code is
    // deterministic for the same call + args.

    @Test fun `retryable tool failure is executed at most twice per turn`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("find_rhymes", mapOf("word" to "night"))
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(content = "done"),
        )
        coEvery { tools.execute(call) } throws RuntimeException("boom")

        val result = orchestrator.handleUserUtterance("give me rhymes")
        assertEquals("done", result.spokenReply)
        // 2 real executions, then 2 budget markers — the model kept
        // re-emitting the call, but it was never executed a third time.
        coVerify(exactly = 2) { tools.execute(call) }
        assertEquals(4, result.toolEvents.size)
        assertEquals(2, result.toolEvents.count { it.contains("error: find_rhymes:exception") })
        assertEquals(2, result.toolEvents.count { it.contains("retry_budget_exhausted") })
        assertTrue(result.toolEvents.none { it.contains("not_retryable") })
    }

    @Test fun `non-retryable tool failure is executed once per turn`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("bogus_tool", mapOf("word" to "melancholy"))
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(content = "done"),
        )
        coEvery { tools.execute(call) } returns
            "error: bogus_tool:unknown_tool — 'bogus_tool' is not one of the 11 tools. " +
            "Fix: call one of the tools."

        val result = orchestrator.handleUserUtterance("do the bogus thing")
        assertEquals("done", result.spokenReply)
        coVerify(exactly = 1) { tools.execute(call) }
        assertEquals(4, result.toolEvents.size)
        assertEquals(1, result.toolEvents.count { it.contains("error: bogus_tool:unknown_tool") })
        assertEquals(3, result.toolEvents.count { it.contains("not_retryable") })
    }

    @Test fun `deterministic lookup miss is executed once per turn`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("lookup_word", mapOf("lemma" to "zebra"))
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(content = "done"),
        )
        coEvery { tools.execute(call) } returns
            "error: lookup_word:not_found — 'zebra' is not in the local lexicon. " +
            "Fix: check the spelling or try a different word."

        val result = orchestrator.handleUserUtterance("define zebra")
        assertEquals("done", result.spokenReply)
        coVerify(exactly = 1) { tools.execute(call) }
        assertEquals(3, result.toolEvents.count { it.contains("not_retryable") })
    }

    @Test fun `failure budget leaves normal multi-hop turns unaffected`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val lookup = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        val rhymes = ToolCall("find_rhymes", mapOf("word" to "night"))
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(lookup)),
            LlmResponse(toolCalls = listOf(rhymes)),
            LlmResponse(content = "done"),
        )
        coEvery { tools.execute(lookup) } returns "ok: heart (noun, 1 syl): organ"
        coEvery { tools.execute(rhymes) } returns "ok: light"

        val result = orchestrator.handleUserUtterance("heart rhymes")
        assertEquals("done", result.spokenReply)
        coVerify(exactly = 1) { tools.execute(lookup) }
        coVerify(exactly = 1) { tools.execute(rhymes) }
        assertEquals(2, result.toolEvents.size)
        assertTrue(result.toolEvents.none { it.contains("budget_exhausted") || it.contains("not_retryable") })
    }

    @Test fun `failure budget resets every turn`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("find_rhymes", mapOf("word" to "night"))
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(toolCalls = listOf(call))
        coEvery { tools.execute(call) } throws RuntimeException("boom")

        orchestrator.handleUserUtterance("give me rhymes")
        orchestrator.handleUserUtterance("give me rhymes")
        // 2 executions per turn, not 2 total: the budget is per-turn.
        coVerify(exactly = 4) { tools.execute(call) }
    }

    @Test fun `guard does not re-execute a call that failed in prefetch beyond the budget`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("find_rhymes", mapOf("word" to "melancholy"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } throws RuntimeException("boom")
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "I don't know.",
        )

        val result = orchestrator.handleUserUtterance("What rhymes would go with melancholy?")
        // Prefetch (1) + guard (2, the last allowed attempt) — then the
        // honest grounded fallback instead of a third execution.
        coVerify(exactly = 2) { tools.execute(call) }
        assertEquals(
            "I couldn't find that in your local lexicon. Try naming the word.",
            result.spokenReply,
        )
    }

    @Test fun `tool failure classification pins the retryable split`() {
        assertEquals(
            ToolFailureKind.RETRYABLE,
            toolFailureKind(
                ToolResult.error(
                    "find_rhymes", "exception",
                    "the find_rhymes tool failed unexpectedly (RuntimeException)",
                    "retry the request once",
                ),
            ),
        )
        assertEquals(
            ToolFailureKind.NON_RETRYABLE,
            toolFailureKind(
                ToolResult.error(
                    "bogus_tool", "unknown_tool",
                    "'bogus_tool' is not one of the 11 tools",
                    "call one of the tools",
                ),
            ),
        )
        assertEquals(
            ToolFailureKind.NON_RETRYABLE,
            toolFailureKind(
                ToolResult.error(
                    "get_ontology", "unknown_relation",
                    "'FOO' is not a known relation",
                    "use one of SYN, ANT, HYPER, HYPO, DERIVED, MERO",
                ),
            ),
        )
        assertEquals(
            ToolFailureKind.NON_RETRYABLE,
            toolFailureKind(
                ToolResult.error(
                    "remember_preference", "unavailable",
                    "creative memory is unavailable on this device",
                    "save the preference in Mind & Soul settings instead",
                ),
            ),
        )
        assertEquals(
            ToolFailureKind.NON_RETRYABLE,
            toolFailureKind(
                ToolResult.error(
                    "lookup_word", "not_found",
                    "'zebra' is not in the local lexicon",
                    "check the spelling or try a different word",
                ),
            ),
        )
        // Legacy bare payloads (a mocked registry, an older caller) keep
        // their old classification so they can never be misread as success.
        assertEquals(ToolFailureKind.RETRYABLE, toolFailureKind("tool_error: boom"))
        assertEquals(ToolFailureKind.NON_RETRYABLE, toolFailureKind("unknown_tool:bogus"))
        assertEquals(ToolFailureKind.NON_RETRYABLE, toolFailureKind("not_found"))
        assertEquals(ToolFailureKind.NON_RETRYABLE, toolFailureKind("no_etymology"))
        assertEquals(ToolFailureKind.NONE, toolFailureKind("ok: heart (noun, 1 syl): organ"))
        assertEquals(ToolFailureKind.NONE, toolFailureKind("ok: spoken:melancholy"))
        assertEquals(ToolFailureKind.NONE, toolFailureKind("ok: pinned:melancholy"))
        assertEquals(
            ToolFailureKind.NONE,
            toolFailureKind("ok: empty — no rhymes found for 'night' in the lexicon"),
        )
        assertEquals(2, MAX_RETRY_ATTEMPTS_PER_CALL)
    }

    // MC-6: dispatcher error paths the existing suite never exercised —
    // a hop that over-calls, a model that throws, a tool that cancels,
    // and the guard/prefetch auto-executions that throw.
    @Test fun `more than MAX_CALLS_PER_HOP calls in one hop executes only the first four`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val calls = (1..5).map { ToolCall("lookup_word", mapOf("lemma" to "w$it")) }
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = calls),
            LlmResponse(content = "done"),
        )
        coEvery { tools.execute(any()) } returns "ok: w (noun, 1 syl): thing"
        val result = orchestrator.handleUserUtterance("define five words")
        // AiOrchestrator.MAX_CALLS_PER_HOP is a private companion const (4):
        // the fifth call is dropped silently and the turn still completes.
        assertEquals(4, result.toolEvents.size)
        calls.take(4).forEach { coVerify(exactly = 1) { tools.execute(it) } }
        coVerify(exactly = 0) { tools.execute(calls[4]) }
    }

    @Test fun `a model error escapes the dispatcher instead of becoming a spoken answer`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        coEvery { llm.complete(any(), any(), any()) } throws RuntimeException("boom")
        var thrown: Throwable? = null
        try {
            orchestrator.handleUserUtterance("define heart")
        } catch (e: RuntimeException) {
            thrown = e
        }
        assertEquals("boom", thrown?.message)
    }

    @Test fun `a cancelled tool call escapes instead of becoming an error envelope`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(toolCalls = listOf(call))
        coEvery { tools.execute(call) } throws CancellationException("cancelled")
        var thrown: Throwable? = null
        try {
            orchestrator.handleUserUtterance("define heart")
        } catch (e: CancellationException) {
            thrown = e
        }
        assertEquals("cancelled", thrown?.message)
        coVerify(exactly = 1) { tools.execute(call) }
    }

    @Test fun `a guard auto-execution that throws never hides the model's answer`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } throws RuntimeException("boom")
        coEvery { llm.complete(any(), any(), any()) } returns
            LlmResponse(content = "The word heart means an organ.")
        val result = orchestrator.handleUserUtterance("tell me about heart")
        // Prefetch throws (1 execution) and the guard's re-execution throws
        // too (2nd) — the guard swallows it and the model's prose is spoken
        // verbatim rather than the turn crashing or going silent.
        assertEquals("The word heart means an organ.", result.spokenReply)
        coVerify(exactly = 2) { tools.execute(call) }
    }

    @Test fun `a throwing prefetch does not kill the turn and spends one budget slot`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        every { router.detectPrefetch(any(), any()) } returns call
        var executions = 0
        coEvery { tools.execute(call) } answers {
            if (executions++ == 0) throw RuntimeException("boom")
            else "ok: heart (noun, 1 syl): organ"
        }
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(content = "done"),
        )
        val result = orchestrator.handleUserUtterance("tell me about heart")
        // Prefetch throws (budget slot 1), hop 0 retries the same call
        // successfully (slot 2), and the guard grounds the turn from the
        // retry result instead of the model's bare "done".
        assertEquals("heart (noun, 1 syl): organ", result.spokenReply)
        coVerify(exactly = 2) { tools.execute(call) }
        coVerify(exactly = 2) { llm.complete(any(), any(), any()) }
    }

    // MC-4: the guard + prefetch now cover the four bypassing intents
    // (pin/open/reverse/remember, MC-M5). A refusal of one of those
    // questions gets the same deterministic answer the fast path would
    // have given — never the refusal spoken verbatim.
    @Test fun `guard answers a refused pin with the deterministic pin reply`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("pin_to_mindmap", mapOf("word" to "melancholy"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "ok: pinned:melancholy"
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "I'm sorry, but I can't pin words to the mind map.",
        )
        val result = orchestrator.handleUserUtterance("pin melancholy")
        assertEquals("Pinned melancholy to your mind map.", result.spokenReply)
        assertEquals(listOf("melancholy"), result.suggestedWords)
        coVerify(exactly = 1) { tools.execute(call) }
    }

    @Test fun `guard answers a refused open with the deterministic open reply`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("open_word", mapOf("word" to "melancholy", "target" to "dossier"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "ok: opened:melancholy -> DOSSIER"
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "I'm sorry, but I can't open words.",
        )
        val result = orchestrator.handleUserUtterance("open melancholy")
        assertEquals("Opened the dossier for melancholy.", result.spokenReply)
        assertEquals(listOf("melancholy"), result.suggestedWords)
    }

    @Test fun `guard answers a refused reverse search with the deterministic matches`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("reverse_search", mapOf("keywords" to "smell of rain"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "ok: petrichor"
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "I'm sorry, but I don't have the ability to search by meaning.",
        )
        val result = orchestrator.handleUserUtterance("I need a word for the smell of rain")
        assertEquals("Top matches for \"smell of rain\": petrichor.", result.spokenReply)
        assertEquals(listOf("petrichor"), result.suggestedWords)
    }

    @Test fun `guard answers a refused remember with the deterministic saved reply`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("remember_preference", mapOf("fact" to "I like Greek roots"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "ok: memory_saved"
        coEvery { llm.complete(any(), any(), any()) } returns LlmResponse(
            content = "I'm sorry, but I can't remember preferences.",
        )
        val result = orchestrator.handleUserUtterance("please remember that I like Greek roots")
        assertEquals("Remembered your creative preference.", result.spokenReply)
        coVerify(exactly = 1) { tools.execute(call) }
    }

    @Test fun `a model re-emission of a prefetched pin executes only once`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("pin_to_mindmap", mapOf("word" to "melancholy"))
        every { router.detectPrefetch(any(), any()) } returns call
        coEvery { tools.execute(call) } returns "ok: pinned:melancholy"
        coEvery { llm.complete(any(), any(), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(content = "done"),
        )
        val result = orchestrator.handleUserUtterance("pin melancholy")
        // Prefetch already pinned it; the hop-0 re-emission is skipped (MC-4
        // M2 extension), and the guard grounds the turn from the prefetch
        // result instead of the model's bare "done".
        assertEquals("Pinned melancholy to your mind map.", result.spokenReply)
        coVerify(exactly = 1) { tools.execute(call) }
        coVerify(exactly = 2) { llm.complete(any(), any(), any()) }
    }

    // C2-B14 (MB-M1): a malformed model call surfaces as an isError-style
    // marker in the history — the next hop's grounded context shows the
    // model what it got wrong, so it can re-issue the call correctly.
    // The marker never executes and the guard never mistakes it for a
    // tool result.
    @Test fun `a malformed model call surfaces as an error marker the next hop can see`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        val captured = mutableListOf<String>()
        coEvery { llm.complete(any(), capture(captured), any()) } returnsMany listOf(
            LlmResponse(
                toolCalls = listOf(call),
                malformedToolCalls = listOf("'speak_word': mode must be one of normal, sound_it_out"),
            ),
            LlmResponse(content = "done"),
        )
        coEvery { tools.execute(call) } returns "ok: heart (noun, 1 syl): organ"
        val result = orchestrator.handleUserUtterance("define heart")
        assertTrue(result.toolEvents.any { it.contains("invalid_tool_call") && it.contains("malformed_args") })
        assertTrue(captured[1].contains("malformed_args"))
        assertTrue(captured[1].contains("speak_word"))
        coVerify(exactly = 1) { tools.execute(call) }
        coVerify(exactly = 2) { llm.complete(any(), any(), any()) }
    }

    // C2-B14 (MB-m5): a secret in a tool result is scrubbed before it
    // reaches the model. The tool events shown to the user keep the full
    // result — the scrubber guards the model-bound copy only (the MC-9
    // redaction precedent: the envelope is untouched everywhere else).
    @Test fun `a secret in a tool result is scrubbed before it reaches the model`() = runTest {
        coEvery { router.tryHandle(any()) } returns null
        val key = "sk-" + "a".repeat(32)
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        val captured = mutableListOf<String>()
        coEvery { llm.complete(any(), capture(captured), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)),
            LlmResponse(content = "done"),
        )
        coEvery { tools.execute(call) } returns "ok: heart (noun, 1 syl): the key is $key"
        val result = orchestrator.handleUserUtterance("define heart")
        assertTrue(captured[1].contains("[redacted]"))
        assertFalse(captured[1].contains(key))
        assertTrue(result.toolEvents.any { it.contains(key) })
        coVerify(exactly = 2) { llm.complete(any(), any(), any()) }
    }

    // C2-B19 (LA-m2): fitJson serializes stable grounded steps first and
    // volatile creative_context last, whatever order the keys arrived in —
    // the order is canonical by construction, not whatever the JSONObject
    // map implementation happens to iterate.
    @Test fun `fitJson orders stable steps first and creative context last`() {
        val scrambled = JSONObject()
            .put("creative_context", "bpm=97 flowPattern=2-1-4-2")
            .put("step2", JSONObject().put("tool", "find_rhymes").put("result", "rhyme"))
            .put("step1", JSONObject().put("tool", "lookup_word").put("result", "heart"))
            .toString()
        val fitted = ToolContextBudget.fitJson(scrambled, 1000)
        val parsed = JSONObject(fitted)
        assertEquals("heart", parsed.getJSONObject("step1").getString("result"))
        assertTrue(fitted.indexOf("\"step1\"") < fitted.indexOf("\"step2\""))
        assertTrue(fitted.indexOf("\"step2\"") < fitted.indexOf("\"creative_context\""))
    }

    // C2-B19 (LA-m2): the tool context handed to the model on a later hop
    // leads with the stable grounded steps and puts the volatile
    // creative_context last, so the native suffix cache can reuse the
    // unchanged leading tokens instead of re-prefilling the whole suffix.
    @Test fun `later hops lead with stable steps and put creative context last`() = runTest {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        store.saveFile(PersonaFile.INTENT, "A dark Greek hook")
        val telemetry = PersonaTelemetry(97, "2-1-4-2")
        val aware = AiOrchestrator(router, tools, llm, personaStore = store, liveSession = { telemetry })
        coEvery { router.tryHandle(any(), any()) } returns null
        val captured = mutableListOf<String>()
        val call = ToolCall("lookup_word", mapOf("lemma" to "heart"))
        coEvery { llm.complete(any(), capture(captured), any()) } returnsMany listOf(
            LlmResponse(toolCalls = listOf(call)), LlmResponse(content = "A grounded hook."),
        )
        coEvery { tools.execute(call) } returns "ok: heart (noun, 1 syl): organ"
        aware.handleUserUtterance("Compose a hook", "night")
        assertEquals(2, captured.size)
        val second = captured[1]
        assertTrue(second.contains("\"step1\""))
        assertTrue(second.contains("\"creative_context\""))
        assertTrue(second.indexOf("\"step1\"") < second.indexOf("\"creative_context\""))
    }

}


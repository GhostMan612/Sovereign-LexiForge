// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import io.mockk.mockk
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * C2-B14 (MC-m15): golden tool-selection evals. The dispatcher had no
 * golden transcript — a routing regression (a new matcher shadowing an
 * old one, a domain keyword drifting) showed up only as a wrong answer
 * in a live turn. These twelve cases pin the canonical tool call for
 * one utterance per reachable (prefetchable) tool, read from
 * `src/test/resources/golden/tool-selection.jsonl` so a new case is a
 * data row, not a code change. The two LLM-only tools
 * (`trace_etymology`, `find_root_cousins`) are deliberately NOT here:
 * the fast path must decline those phrasings so the LLM picks them per
 * the MC-3 pick rule — that boundary is pinned by
 * ToolSelectionGoldenTest ("trace and root-cousins phrasings stay
 * LLM-only"). The dispatcher error-path half of MC-m15 already lives
 * in AiOrchestratorTest (the MC-6 block: over-call, model throws, tool
 * cancels, guard/prefetch throw).
 *
 * Every case runs through the real [FastPathRouter.detectPrefetch] —
 * the same entry the orchestrator's RAG-lite prefetch and refusal guard
 * use — with a mocked lexicon: selection is pure intent matching, so no
 * case may depend on a lexicon lookup.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class AiOrchestratorGoldenTest {
    private val lexicon = mockk<LexiconRepository>()
    private val voice = mockk<VoiceOutputEngine>(relaxed = true)
    private val router = FastPathRouter(lexicon, voice)

    @Test fun `golden tool-selection cases all resolve to their canonical call`() {
        val stream = javaClass.classLoader
            ?.getResourceAsStream("golden/tool-selection.jsonl")
            ?: throw AssertionError("golden/tool-selection.jsonl missing from test resources")
        val cases = stream.bufferedReader().readLines().filter { it.isNotBlank() }
        assertEquals("golden file lost a case", 12, cases.size)
        for (line in cases) {
            val golden = JSONObject(line)
            val utterance = golden.getString("utterance")
            val call = router.detectPrefetch(utterance, null)
                ?: throw AssertionError("no prefetch for golden utterance: $utterance")
            assertEquals("wrong tool for: $utterance", golden.getString("tool"), call.name)
            val expectedArgs = golden.getJSONObject("args")
            val expected = mutableMapOf<String, String>()
            expectedArgs.keys().forEach { key -> expected[key] = expectedArgs.getString(key) }
            assertEquals("wrong args for: $utterance", expected, call.args)
        }
    }
}

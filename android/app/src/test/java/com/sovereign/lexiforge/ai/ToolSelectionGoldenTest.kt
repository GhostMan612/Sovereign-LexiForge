// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import com.sovereign.lexiforge.data.lexicon.EtymologyNodeId
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.OntologyNeighbor
import com.sovereign.lexiforge.data.lexicon.RhymeMatch
import com.sovereign.lexiforge.data.lexicon.RhymeTier
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordId
import com.sovereign.lexiforge.data.lexicon.WordSense
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * MC-6 (MC-m15): golden tool-selection evals — one table of utterances
 * pinned to the tool each must select, covering all 11 tools plus the
 * LLM-only boundary. The fast path answers 9 intents directly
 * (tryHandle) and the orchestrator's RAG-lite prefetch grounds hop 0 for
 * the 6 [LexiconDomain] tools (detectPrefetch); `trace_etymology` and
 * `find_root_cousins` are LLM-only by design, so the goldens assert the
 * fast path declines them (tryHandle null) instead of answering with the
 * wrong tool. The MC-3 pick rule is pinned here too: origin phrasings
 * select `get_etymology`, never `trace_etymology`.
 *
 * Each case asserts the tool the user-visible path selects — the
 * tryHandle tool event for fast-path intents, the prefetch [ToolCall]
 * for the six domain tools — never the reply prose, so a wording change
 * does not break the eval.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class ToolSelectionGoldenTest {
    @get:Rule val temporary = TemporaryFolder()
    private val lexicon = mockk<LexiconRepository>()
    private val voice = mockk<VoiceOutputEngine>(relaxed = true)
    private val router = FastPathRouter(lexicon, voice)
    private val pinned = mutableListOf<String>()
    private val opened = mutableListOf<Pair<String, NavigationTarget>>()
    private val actionRouter = FastPathRouter(
        lexicon, voice,
        onPinWord = { word -> pinned += word; Result.success(Unit) },
        onOpenWord = { word, target -> opened += word to target },
    )

    private fun dossier(word: String) = WordDossier(
        id = WordId(1), lemma = word, pos = "adj",
        ipa = null, syllableText = "mel·an·chol·y", syllableCount = 4, stressPattern = "1020",
        firstEra = null, etymologySummary = "From Greek melas.",
        senses = listOf(WordSense(0, "a gloomy mood", emptyList(), null)),
        morphemes = emptyList(), doublets = emptyList(),
    )

    @Before fun setUp() {
        every { lexicon.lookupDossier(any()) } answers { dossier(firstArg()) }
        every { lexicon.findRhymes(any(), any(), any()) } returns listOf(
            RhymeMatch(WordId(2), "holly", 2, "10", RhymeTier.PERFECT),
        )
        every { lexicon.getOntology(any(), any()) } returns listOf(
            OntologyNeighbor(WordId(3), "gloomy", "SYN"),
        )
        every { lexicon.traceEtymology(any()) } returns listOf(
            EtymologyNode(EtymologyNodeId(10), 1, "derived", "la", "Latin", "cor", "heart", null),
        )
        every { lexicon.findRootCousins(any(), any(), any()) } returns emptyList()
        every { lexicon.reverseSearch(any(), any()) } returns listOf(WordId(4) to "petrichor")
    }

    /** (utterance, expected fast-path tool event prefix, expected prefetch call). */
    private data class Golden(
        val utterance: String,
        val fastPathEvent: String?,
        val prefetch: ToolCall?,
    )

    private val goldens = listOf(
        // Fast-path domain tools: prefetch grounds hop 0 with the same tool.
        Golden(
            "What rhymes would go with melancholy?",
            "find_rhymes(melancholy)",
            ToolCall("find_rhymes", mapOf("word" to "melancholy")),
        ),
        Golden(
            "Give me rhymes for melancholy",
            "find_rhymes(melancholy)",
            ToolCall("find_rhymes", mapOf("word" to "melancholy")),
        ),
        Golden(
            "Where does melancholy come from?",
            "get_etymology(melancholy)",
            ToolCall("get_etymology", mapOf("word" to "melancholy")),
        ),
        Golden(
            "What is the etymology of melancholy?",
            "get_etymology(melancholy)",
            ToolCall("get_etymology", mapOf("word" to "melancholy")),
        ),
        Golden(
            "What's the origin of melancholy?",
            "get_etymology(melancholy)",
            ToolCall("get_etymology", mapOf("word" to "melancholy")),
        ),
        Golden(
            "What does melancholy mean?",
            "lookup_word(melancholy)",
            ToolCall("lookup_word", mapOf("lemma" to "melancholy")),
        ),
        Golden(
            "Define melancholy",
            "lookup_word(melancholy)",
            ToolCall("lookup_word", mapOf("lemma" to "melancholy")),
        ),
        Golden(
            "Synonyms for melancholy",
            "get_ontology(melancholy, SYN)",
            ToolCall("get_ontology", mapOf("word" to "melancholy", "relation" to "SYN")),
        ),
        Golden(
            "What is the opposite of melancholy?",
            "get_ontology(melancholy, ANT)",
            ToolCall("get_ontology", mapOf("word" to "melancholy", "relation" to "ANT")),
        ),
        Golden(
            "Sound out melancholy",
            "sound_it_out(melancholy)",
            ToolCall("speak_word", mapOf("word" to "melancholy", "mode" to "sound_it_out")),
        ),
        Golden(
            "How do you say melancholy?",
            "sound_it_out(melancholy)",
            ToolCall("speak_word", mapOf("word" to "melancholy", "mode" to "sound_it_out")),
        ),
        // MC-4: the action tools ground the prefetch too (MC-M5) — the
        // fast path answers them first in production, but the prefetch is
        // what the refusal guard grounds on when the fast path misses.
        Golden(
            "Pin melancholy to the mind map",
            "pin_to_mindmap(melancholy)",
            ToolCall("pin_to_mindmap", mapOf("word" to "melancholy")),
        ),
        Golden(
            "Open melancholy",
            "open_word(melancholy -> DOSSIER)",
            ToolCall("open_word", mapOf("word" to "melancholy", "target" to "dossier")),
        ),
        Golden(
            // MC-4 fixes the MC-6 wart: the action intent wins over the
            // loose "root" domain keyword, so this prefetches open_word,
            // not get_etymology.
            "Open the root map for melancholy",
            "open_word(melancholy -> ROOT_MAP)",
            ToolCall("open_word", mapOf("word" to "melancholy", "target" to "root_map")),
        ),
        Golden(
            "What smells like rain?",
            "reverse_search(smell of rain)",
            ToolCall("reverse_search", mapOf("keywords" to "smell of rain")),
        ),
        Golden(
            "Remember that I favor dark Greek hooks",
            "remember_preference: saved",
            ToolCall("remember_preference", mapOf("fact" to "I favor dark Greek hooks")),
        ),
    )

    @Test fun `golden utterances select the right tool`() = runTest {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        val learning = FastPathRouter(lexicon, voice, store)
        for ((utterance, fastPathEvent, prefetch) in goldens) {
            val r = if (fastPathEvent?.startsWith("pin_to_mindmap") == true ||
                fastPathEvent?.startsWith("open_word") == true
            ) actionRouter else if (fastPathEvent?.startsWith("remember_preference") == true) {
                learning
            } else router
            val turn = r.tryHandle(utterance)
            assertTrue(
                "tryHandle('$utterance') must select $fastPathEvent, got ${turn?.toolEvents}",
                turn != null && turn.toolEvents.any { it.startsWith(fastPathEvent!!) },
            )
            assertEquals("prefetch('$utterance')", prefetch, r.detectPrefetch(utterance, null))
        }
        assertEquals(listOf("melancholy"), pinned)
        assertEquals(
            listOf("melancholy" to NavigationTarget.DOSSIER, "melancholy" to NavigationTarget.ROOT_MAP),
            opened,
        )
    }

    // MC-4: loose action phrasings the strict matchers miss — only the
    // prefetch can ground these, which is the whole point of the extension.
    @Test fun `loose action phrasings prefetch the right tool`() = runTest {
        assertEquals(
            ToolCall("pin_to_mindmap", mapOf("word" to "melancholy")),
            router.detectPrefetch("pin melancholy", null),
        )
        assertEquals(
            ToolCall("open_word", mapOf("word" to "melancholy", "target" to "root_map")),
            router.detectPrefetch("show me the root map of melancholy", null),
        )
        assertEquals(
            ToolCall("reverse_search", mapOf("keywords" to "smell of rain")),
            router.detectPrefetch("I need a word for the smell of rain", null),
        )
        assertEquals(
            ToolCall("remember_preference", mapOf("fact" to "I like Greek roots")),
            router.detectPrefetch("please remember that I like Greek roots", null),
        )
        // "pin down the meaning" is a definition, not a pin: the loose pin
        // detector stands down when a domain keyword is present, and the
        // domain path answers lookup_word instead.
        assertEquals(
            ToolCall("lookup_word", mapOf("lemma" to "melancholy")),
            router.detectPrefetch("pin down the meaning of melancholy", null),
        )
        // "do you remember…?" is a question, never a save: the loose
        // remember matcher strips politeness, not interrogatives.
        assertTrue(
            router.detectPrefetch("do you remember that I like Greek roots?", null)?.name !=
                "remember_preference",
        )
    }

    // LLM-only boundary: the fast path must decline these so the LLM path
    // picks trace_etymology / find_root_cousins per the MC-3 pick rule —
    // answering with get_etymology instead would be the wrong tool.
    @Test fun `trace and root-cousins phrasings stay LLM-only`() = runTest {
        for (utterance in listOf(
            "Trace the ancestors of melancholy",
            "Show me the lineage of melancholy",
            "Find words sharing the root of melancholy",
            "What words share the root of melancholy?",
            "Find words from the same root as melancholy",
        )) {
            assertNull("tryHandle('$utterance') must decline (LLM-only)", router.tryHandle(utterance))
        }
    }
}

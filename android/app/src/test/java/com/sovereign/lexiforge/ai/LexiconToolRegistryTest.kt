// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.MorphemePart
import com.sovereign.lexiforge.data.lexicon.OntologyNeighbor
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordSense
import com.sovereign.lexiforge.data.studio.StudioDao
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File

class LexiconToolRegistryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val lexicon = mockk<LexiconRepository>()
    private val studioDao = mockk<StudioDao>(relaxed = true)
    private val voice = mockk<VoiceOutputEngine>(relaxed = true)
    private val registry = LexiconToolRegistry(lexicon, studioDao, voice)

    private fun melancholy() = WordDossier(
        id = 1,
        lemma = "melancholy",
        pos = "adj",
        ipa = "/ˈmɛl.ən.kɒl.i/",
        syllableText = "mel·an·chol·y",
        syllableCount = 4,
        stressPattern = "1020",
        firstEra = null,
        etymologySummary = "From Greek melas, black, and khole, bile.",
        senses = listOf(WordSense(0, "a gloomy mood", emptyList(), null)),
        morphemes = listOf(MorphemePart("melan-", "root", "black")),
        doublets = listOf("melancholia"),
    )

    private fun chain() = listOf(
        EtymologyNode(10, 1, "inh", "enm", "Middle English", "malencolie", null, null),
        EtymologyNode(11, 2, "inh", "fro", "Old French", "melancolie", null, null),
    )

    @Test
    fun `lookup_word carries definition, etymology, morphemes and doublets`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val result = registry.execute(ToolCall("lookup_word", mapOf("lemma" to "melancholy")))
        assertEquals(
            "melancholy (adj, 4 syl): a gloomy mood | etym: From Greek melas, black, and khole, bile. " +
                "| morph: melan- (root) | doublets: melancholia",
            result,
        )
    }

    @Test
    fun `lookup_word never prints null syl for a word without a CMU row`() = runTest {
        every { lexicon.lookupDossier("petrichor") } returns melancholy().copy(
            lemma = "petrichor", syllableText = null, syllableCount = null,
        )
        val result = registry.execute(ToolCall("lookup_word", mapOf("lemma" to "petrichor")))
        assertTrue(!result.contains("null syl"))
        assertTrue(result.startsWith("petrichor (adj, syllables unknown): a gloomy mood"))
    }

    @Test
    fun `lookup_word for an unknown word is not_found`() = runTest {
        every { lexicon.lookupDossier("zqxj") } returns null
        assertEquals("not_found", registry.execute(ToolCall("lookup_word", mapOf("lemma" to "zqxj"))))
    }

    @Test
    fun `trace_etymology returns the chain plus the summary`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.traceEtymology(1) } returns chain()
        val result = registry.execute(ToolCall("trace_etymology", mapOf("word" to "melancholy")))
        assertEquals(
            "Middle English:malencolie() -> Old French:melancolie() " +
                "| summary: From Greek melas, black, and khole, bile.",
            result,
        )
    }

    @Test
    fun `get_etymology returns summary, chain, morphemes and doublets in one result`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.traceEtymology(1) } returns chain()
        val result = registry.execute(ToolCall("get_etymology", mapOf("word" to "melancholy")))
        assertTrue(result.startsWith("etymology of melancholy: From Greek melas, black, and khole, bile."))
        assertTrue(result.contains("chain: Middle English:malencolie() -> Old French:melancolie()"))
        assertTrue(result.contains("morph: melan- (root)"))
        assertTrue(result.contains("doublets: melancholia"))
    }

    @Test
    fun `find_root_cousins returns words sharing the deepest ancestor, excluding the word itself`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.traceEtymology(1) } returns chain()
        every { lexicon.findRootCousins(11) } returns listOf(
            EtymologyNode(20, 1, "inh", "en", "Modern English", "melancholy", null, 1),
            EtymologyNode(21, 1, "inh", "en", "Modern English", "sorrow", null, 2),
        )
        val result = registry.execute(ToolCall("find_root_cousins", mapOf("word" to "melancholy")))
        assertEquals("sorrow", result)
    }

    @Test
    fun `tool specs advertise the two new tools`() {
        val names = registry.toolSpecs().map { it.name }
        assertEquals(11, names.size)
        assertTrue(names.contains("remember_preference"))
        assertTrue(names.contains("get_etymology"))
        assertTrue(names.contains("find_root_cousins"))
    }

    @Test fun `remember preference tool persists only nonblank new facts`() = runTest {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        val tools = LexiconToolRegistry(lexicon, studioDao, voice, personaStore = store)
        assertEquals("memory_error:empty_fact", tools.execute(ToolCall("remember_preference", emptyMap())))
        val call = ToolCall("remember_preference", mapOf("fact" to "I favor dark Greek roots"))
        assertEquals("memory_saved", tools.execute(call))
        assertEquals("memory_already_saved", tools.execute(call))
        assertEquals("- I favor dark Greek roots\n", store.readFile(PersonaFile.MEMORY))
    }

    @Test
    fun `get_ontology accepts DERIVED, the real relation the schema used to omit`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.getOntology(1, "DERIVED") } returns listOf(
            OntologyNeighbor(30, "melancholic", "DERIVED"),
        )
        assertEquals(
            "melancholic",
            registry.execute(ToolCall("get_ontology", mapOf("word" to "melancholy", "relation" to "DERIVED"))),
        )
    }

    @Test
    fun `get_ontology fails loudly on an unknown relation and never queries the lexicon`() = runTest {
        val result = registry.execute(
            ToolCall("get_ontology", mapOf("word" to "melancholy", "relation" to "RELATED")),
        )
        assertEquals(
            "ontology_error:unknown_relation:RELATED (valid: SYN, ANT, HYPER, HYPO, DERIVED, MERO)",
            result,
        )
        verify(exactly = 0) { lexicon.getOntology(any(), any()) }
    }

    @Test
    fun `get_ontology fails loudly when the relation is missing instead of silently defaulting to SYN`() = runTest {
        assertEquals(
            "ontology_error:missing_relation (valid: SYN, ANT, HYPER, HYPO, DERIVED, MERO)",
            registry.execute(ToolCall("get_ontology", mapOf("word" to "melancholy"))),
        )
        verify(exactly = 0) { lexicon.getOntology(any(), any()) }
    }

    @Test
    fun `get_ontology normalises a lowercase relation instead of erroring`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.getOntology(1, "SYN") } returns listOf(
            OntologyNeighbor(31, "gloomy", "SYN"),
        )
        assertEquals(
            "gloomy",
            registry.execute(ToolCall("get_ontology", mapOf("word" to "melancholy", "relation" to "syn"))),
        )
    }

    @Test
    fun `open_word honours every target synonym in its enum`() = runTest {
        val seen = mutableListOf<NavigationTarget>()
        val navigating = LexiconToolRegistry(lexicon, studioDao, voice, onOpenWord = { _, target -> seen += target })
        for (target in listOf("root_map", "root", "roots", "etymology")) {
            navigating.execute(ToolCall("open_word", mapOf("word" to "melancholy", "target" to target)))
        }
        navigating.execute(ToolCall("open_word", mapOf("word" to "melancholy", "target" to "dossier")))
        assertEquals(
            listOf(
                NavigationTarget.ROOT_MAP, NavigationTarget.ROOT_MAP,
                NavigationTarget.ROOT_MAP, NavigationTarget.ROOT_MAP,
                NavigationTarget.DOSSIER,
            ),
            seen,
        )
    }

    @Test
    fun `speak_word sound_it_out falls back to the whole word when syllable data is missing`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy().copy(syllableText = null)
        val result = registry.execute(
            ToolCall("speak_word", mapOf("word" to "melancholy", "mode" to "sound_it_out")),
        )
        assertEquals("spoken:melancholy", result)
        verify(exactly = 1) { voice.soundItOut(listOf("melancholy")) }
        verify(exactly = 0) { voice.soundItOut(emptyList()) }
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.MorphemePart
import com.sovereign.lexiforge.data.lexicon.OntologyNeighbor
import com.sovereign.lexiforge.data.lexicon.RhymeMatch
import com.sovereign.lexiforge.data.lexicon.RhymeTier
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordSense
import com.sovereign.lexiforge.data.studio.StudioDao
import com.sovereign.lexiforge.data.lexicon.EtymologyNodeId
import com.sovereign.lexiforge.data.lexicon.WordId
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import io.mockk.coVerify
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

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconToolRegistryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val lexicon = mockk<LexiconRepository>()
    private val studioDao = mockk<StudioDao>(relaxed = true)
    private val voice = mockk<VoiceOutputEngine>(relaxed = true)
    private val registry = LexiconToolRegistry(lexicon, studioDao, voice)

    private fun melancholy() = WordDossier(
        id = WordId(1),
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
        EtymologyNode(EtymologyNodeId(10), 1, "inh", "enm", "Middle English", "malencolie", null, null),
        EtymologyNode(EtymologyNodeId(11), 2, "inh", "fro", "Old French", "melancolie", null, null),
    )

    @Test
    fun `lookup_word carries definition, etymology, morphemes and doublets`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val result = registry.execute(ToolCall("lookup_word", mapOf("lemma" to "melancholy")))
        assertEquals(
            "ok: melancholy (adj, 4 syl): a gloomy mood | etym: From Greek melas, black, and khole, bile. " +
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
        assertTrue(result.startsWith("ok: petrichor (adj, syllables unknown): a gloomy mood"))
    }

    @Test
    fun `lookup_word for an unknown word is a not_found error with a fix hint`() = runTest {
        every { lexicon.lookupDossier("zqxj") } returns null
        assertEquals(
            "error: lookup_word:not_found — 'zqxj' is not in the local lexicon. " +
                "Fix: check the spelling or try a different word.",
            registry.execute(ToolCall("lookup_word", mapOf("lemma" to "zqxj"))),
        )
    }

    @Test
    fun `trace_etymology returns the chain plus the summary`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.traceEtymology(WordId(1)) } returns chain()
        val result = registry.execute(ToolCall("trace_etymology", mapOf("word" to "melancholy")))
        assertEquals(
            "ok: Middle English:malencolie() -> Old French:melancolie() " +
                "| summary: From Greek melas, black, and khole, bile.",
            result,
        )
    }

    @Test
    fun `get_etymology returns summary, chain, morphemes and doublets in one result`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.traceEtymology(WordId(1)) } returns chain()
        val result = registry.execute(ToolCall("get_etymology", mapOf("word" to "melancholy")))
        assertTrue(result.startsWith("ok: etymology of melancholy: From Greek melas, black, and khole, bile."))
        assertTrue(result.contains("chain: Middle English:malencolie() -> Old French:melancolie()"))
        assertTrue(result.contains("morph: melan- (root)"))
        assertTrue(result.contains("doublets: melancholia"))
    }

    @Test
    fun `find_root_cousins returns words sharing the deepest ancestor, excluding the word itself`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.traceEtymology(WordId(1)) } returns chain()
        every { lexicon.findRootCousins(EtymologyNodeId(11), limit = 10) } returns listOf(
            EtymologyNode(EtymologyNodeId(20), 1, "inh", "en", "Modern English", "melancholy", null, WordId(1)),
            EtymologyNode(EtymologyNodeId(21), 1, "inh", "en", "Modern English", "sorrow", null, WordId(2)),
        )
        val result = registry.execute(ToolCall("find_root_cousins", mapOf("word" to "melancholy")))
        assertEquals("ok: sorrow", result)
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
        assertEquals(
            "error: remember_preference:empty_fact — no preference was given to save. " +
                "Fix: state the preference outright, e.g. 'remember that I favor dark Greek roots'.",
            tools.execute(ToolCall("remember_preference", emptyMap())),
        )
        val call = ToolCall("remember_preference", mapOf("fact" to "I favor dark Greek roots"))
        assertEquals("ok: memory_saved", tools.execute(call))
        assertEquals("ok: memory_already_saved", tools.execute(call))
        assertEquals("- I favor dark Greek roots\n", store.readFile(PersonaFile.MEMORY))
    }

    // MC-9 (MC-m14): a secret-shaped fact is a loud denied_secret error,
    // never a silent "already saved" — and nothing is persisted.
    @Test fun `remember preference refuses secret-shaped facts with denied_secret`() = runTest {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        val tools = LexiconToolRegistry(lexicon, studioDao, voice, personaStore = store)
        val denied = "error: remember_preference:denied_secret — that looks like a secret (API key, password, token, or address) and cannot be saved as a preference. " +
            "Fix: save only creative style preferences; keep keys, passwords, and addresses out of memory."
        assertEquals(
            denied,
            tools.execute(ToolCall("remember_preference", mapOf("fact" to "my api key is sk-abcdefghijklmnopqrstuvwx"))),
        )
        assertEquals(
            denied,
            tools.execute(ToolCall("remember_preference", mapOf("fact" to "I live at 541 Manomin Ave"))),
        )
        assertEquals("", store.readFile(PersonaFile.MEMORY))
    }

    @Test
    fun `get_ontology accepts DERIVED, the real relation the schema used to omit`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.getOntology(WordId(1), "DERIVED") } returns listOf(
            OntologyNeighbor(WordId(30), "melancholic", "DERIVED"),
        )
        assertEquals(
            "ok: melancholic",
            registry.execute(ToolCall("get_ontology", mapOf("word" to "melancholy", "relation" to "DERIVED"))),
        )
    }

    @Test
    fun `get_ontology fails loudly on an unknown relation and never queries the lexicon`() = runTest {
        val result = registry.execute(
            ToolCall("get_ontology", mapOf("word" to "melancholy", "relation" to "RELATED")),
        )
        assertEquals(
            "error: get_ontology:unknown_relation — 'RELATED' is not a known relation. " +
                "Fix: use one of SYN, ANT, HYPER, HYPO, DERIVED, MERO.",
            result,
        )
        verify(exactly = 0) { lexicon.getOntology(any(), any()) }
    }

    @Test
    fun `get_ontology fails loudly when the relation is missing instead of silently defaulting to SYN`() = runTest {
        assertEquals(
            "error: get_ontology:missing_relation — no relation was given. " +
                "Fix: call get_ontology with a 'relation' — one of SYN, ANT, HYPER, HYPO, DERIVED, MERO.",
            registry.execute(ToolCall("get_ontology", mapOf("word" to "melancholy"))),
        )
        verify(exactly = 0) { lexicon.getOntology(any(), any()) }
    }

    @Test
    fun `get_ontology normalises a lowercase relation instead of erroring`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.getOntology(WordId(1), "SYN") } returns listOf(
            OntologyNeighbor(WordId(31), "gloomy", "SYN"),
        )
        assertEquals(
            "ok: gloomy",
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
        assertEquals("ok: spoken:melancholy", result)
        verify(exactly = 1) { voice.soundItOut(listOf("melancholy")) }
        verify(exactly = 0) { voice.soundItOut(emptyList()) }
    }

    // -- MC-2: uniform ok/fail envelope -------------------------------------

    @Test
    fun `every tool result is enveloped and never a bare empty string`() = runTest {
        every { lexicon.lookupDossier(any()) } returns null
        every { lexicon.findRhymes(any(), any(), any()) } returns emptyList()
        every { lexicon.reverseSearch(any(), any()) } returns emptyList()
        every { lexicon.getOntology(any(), any()) } returns emptyList()
        every { lexicon.traceEtymology(any()) } returns emptyList()
        every { lexicon.findRootCousins(any(), limit = 10) } returns emptyList()
        val calls = listOf(
            ToolCall("lookup_word", mapOf("lemma" to "zqxj")),
            ToolCall("find_rhymes", mapOf("word" to "zqxj")),
            ToolCall("get_ontology", mapOf("word" to "zqxj", "relation" to "SYN")),
            ToolCall("trace_etymology", mapOf("word" to "zqxj")),
            ToolCall("get_etymology", mapOf("word" to "zqxj")),
            ToolCall("find_root_cousins", mapOf("word" to "zqxj")),
            ToolCall("reverse_search", mapOf("keywords" to "smell of rain")),
            ToolCall("pin_to_mindmap", mapOf("word" to "melancholy")),
            ToolCall("speak_word", mapOf("word" to "melancholy")),
            ToolCall("open_word", mapOf("word" to "melancholy")),
            ToolCall("remember_preference", mapOf("fact" to "I favor dark Greek roots")),
            ToolCall("lookup_word", emptyMap()),
            ToolCall("no_such_tool", mapOf("word" to "melancholy")),
        )
        for (call in calls) {
            val result = registry.execute(call)
            assertTrue("empty result for $call", result.isNotBlank())
            assertTrue(
                "unenveloped result for $call: $result",
                result.startsWith("ok: ") || result.startsWith("error: "),
            )
        }
    }

    @Test
    fun `missing word arguments are loud missing_arg errors, never an empty lookup`() = runTest {
        for ((name, args) in listOf(
            "lookup_word" to emptyMap<String, String>(),
            "find_rhymes" to emptyMap(),
            "trace_etymology" to emptyMap(),
            "get_etymology" to emptyMap(),
            "find_root_cousins" to emptyMap(),
            "pin_to_mindmap" to emptyMap(),
            "speak_word" to emptyMap(),
            "open_word" to emptyMap(),
        )) {
            val result = registry.execute(ToolCall(name, args))
            assertTrue("expected missing_arg for $name, got: $result", result.contains("missing_arg"))
            assertTrue("expected a fix hint for $name, got: $result", result.contains("Fix: "))
        }
        // get_ontology without a relation has its own code (MC-M3), same shape.
        val missingRelation = registry.execute(ToolCall("get_ontology", mapOf("word" to "melancholy")))
        assertTrue(missingRelation.contains("missing_relation"))
        assertTrue(missingRelation.contains("Fix: "))
        val reverse = registry.execute(ToolCall("reverse_search", emptyMap()))
        assertTrue(reverse.contains("missing_arg"))
        assertTrue(reverse.contains("Fix: "))
        verify(exactly = 0) { lexicon.lookupDossier("") }
    }

    @Test
    fun `find_rhymes rejects a non-numeric or zero syllable count instead of ignoring it`() = runTest {
        for (bad in listOf("abc", "0", "-2", "2.5")) {
            val result = registry.execute(
                ToolCall("find_rhymes", mapOf("word" to "melancholy", "syllables" to bad)),
            )
            assertTrue("expected invalid_arg for syllables=$bad, got: $result", result.contains("invalid_arg"))
        }
        verify(exactly = 0) { lexicon.findRhymes(any(), any(), any()) }
    }

    @Test
    fun `speak_word rejects an unknown mode instead of speaking normally`() = runTest {
        val result = registry.execute(
            ToolCall("speak_word", mapOf("word" to "melancholy", "mode" to "shout")),
        )
        assertTrue(result.contains("invalid_arg"))
        assertTrue(result.contains("Fix: "))
        verify(exactly = 0) { voice.speakNormal(any()) }
        verify(exactly = 0) { voice.soundItOut(any()) }
    }

    // C2-B20 (SE-m9): speak_word speaks one word. A sentence, a paragraph,
    // or any crafted string is rejected as invalid_arg and never reaches
    // the speaker — the model cannot make the device speak arbitrary text.
    @Test
    fun `speak_word rejects arbitrary text instead of speaking it`() = runTest {
        for (bad in listOf(
            "speak this sentence aloud",
            "two words",
            "word\nwith newline",
            "a".repeat(65),
            "word!",
        )) {
            val result = registry.execute(ToolCall("speak_word", mapOf("word" to bad)))
            assertTrue("expected invalid_arg for word=$bad, got: $result", result.contains("invalid_arg"))
            assertTrue("expected a fix hint for word=$bad, got: $result", result.contains("Fix: "))
        }
        verify(exactly = 0) { voice.speakNormal(any()) }
        verify(exactly = 0) { voice.soundItOut(any()) }
    }

    @Test
    fun `pin_to_mindmap rejects an unknown branch_type instead of storing it verbatim`() = runTest {
        val result = registry.execute(
            ToolCall("pin_to_mindmap", mapOf("word" to "melancholy", "branch_type" to "vibes")),
        )
        assertTrue(result.contains("invalid_arg"))
        assertTrue(result.contains("Fix: "))
        coVerify(exactly = 0) { studioDao.pinWord(any(), any(), any()) }
    }

    @Test
    fun `open_word rejects an unknown target instead of silently opening the dossier`() = runTest {
        val seen = mutableListOf<NavigationTarget>()
        val navigating = LexiconToolRegistry(lexicon, studioDao, voice, onOpenWord = { _, target -> seen += target })
        val result = navigating.execute(
            ToolCall("open_word", mapOf("word" to "melancholy", "target" to "mindmap")),
        )
        assertTrue(result.contains("invalid_arg"))
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `an unknown tool is a loud error naming the valid tools`() = runTest {
        val result = registry.execute(ToolCall("define_word", mapOf("word" to "melancholy")))
        assertTrue(result.startsWith("error: define_word:unknown_tool — "))
        assertTrue(result.contains("lookup_word"))
    }

    @Test
    fun `empty list results are ok-empty answers, never blank strings`() = runTest {
        every { lexicon.findRhymes(any(), any(), any()) } returns emptyList()
        assertEquals(
            "ok: empty — no rhymes found for 'melancholy' in the lexicon",
            registry.execute(ToolCall("find_rhymes", mapOf("word" to "melancholy"))),
        )
        every { lexicon.reverseSearch(any(), any()) } returns emptyList()
        assertEquals(
            "ok: empty — no words found for \"smell of rain\" in the lexicon",
            registry.execute(ToolCall("reverse_search", mapOf("keywords" to "smell of rain"))),
        )
        every { lexicon.lookupDossier("melancholy") } returns melancholy().copy(
            etymologySummary = null, senses = emptyList(), morphemes = emptyList(), doublets = emptyList(),
        )
        every { lexicon.traceEtymology(WordId(1)) } returns emptyList()
        assertEquals(
            "ok: empty — no etymology found for 'melancholy' in the lexicon",
            registry.execute(ToolCall("get_etymology", mapOf("word" to "melancholy"))),
        )
        assertEquals(
            "ok: empty — no etymology found for 'melancholy' in the lexicon",
            registry.execute(ToolCall("find_root_cousins", mapOf("word" to "melancholy"))),
        )
    }

    @Test
    fun `find_rhymes flags truncation and shows exactly the first 20`() = runTest {
        val matches = (1..21).map { n ->
            RhymeMatch(WordId(n.toLong()), "rhyme$n", 2, "10", RhymeTier.PERFECT)
        }
        every { lexicon.findRhymes("melancholy", null, 21) } returns matches
        val result = registry.execute(ToolCall("find_rhymes", mapOf("word" to "melancholy")))
        assertTrue(result.contains(" | truncated: more than 20 rhymes exist; showing the first 20"))
        assertEquals(20, ToolResult.listItems(result).size)
        assertEquals("rhyme1 (PERFECT)", ToolResult.listItems(result).first())
        assertEquals("rhyme20 (PERFECT)", ToolResult.listItems(result).last())
    }


    // MC-3 (MC-M6): every rhyme carries its tier, most similar first —
    // the description promises PERFECT / TAIL / SLANT and the result
    // used to discard that work with bare lemmas.
    @Test
    fun `find_rhymes labels every result with its tier`() = runTest {
        val matches = listOf(
            RhymeMatch(WordId(1), "holly", 2, "10", RhymeTier.PERFECT),
            RhymeMatch(WordId(2), "molly", 2, "10", RhymeTier.TAIL),
            RhymeMatch(WordId(3), "jolly", 2, "10", RhymeTier.SLANT),
        )
        every { lexicon.findRhymes("melancholy", null, 21) } returns matches
        val result = registry.execute(ToolCall("find_rhymes", mapOf("word" to "melancholy")))
        assertEquals("ok: holly (PERFECT),molly (TAIL),jolly (SLANT)", result)
        assertEquals(
            listOf("holly (PERFECT)", "molly (TAIL)", "jolly (SLANT)"),
            ToolResult.listItems(result),
        )
    }
    @Test
    fun `reverse_search flags truncation and shows exactly the first 15`() = runTest {
        val hits = (1..16).map { n -> WordId(n.toLong()) to "hit$n" }
        every { lexicon.reverseSearch("smell of rain", 16) } returns hits
        val result = registry.execute(ToolCall("reverse_search", mapOf("keywords" to "smell of rain")))
        assertTrue(result.contains(" | truncated: more than 15 matches exist; showing the first 15"))
        assertEquals(15, ToolResult.listItems(result).size)
    }

    @Test
    fun `find_root_cousins flags truncation with the exact cousin count`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.traceEtymology(WordId(1)) } returns chain()
        every { lexicon.findRootCousins(EtymologyNodeId(11), limit = 10) } returns (1..12).map { n ->
            EtymologyNode(EtymologyNodeId(20L + n), 1, "inh", "en", "Modern English", "cousin$n", null, WordId(1))
        }
        val result = registry.execute(ToolCall("find_root_cousins", mapOf("word" to "melancholy")))
        assertTrue(result.contains(" | truncated: showing 10 of 12 root cousins"))
        assertEquals(10, ToolResult.listItems(result).size)
    }

    @Test
    fun `get_ontology flags truncation with the exact neighbour count`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.getOntology(WordId(1), "SYN") } returns (1..41).map { n ->
            OntologyNeighbor(WordId(30L + n), "syn$n", "SYN")
        }
        val result = registry.execute(
            ToolCall("get_ontology", mapOf("word" to "melancholy", "relation" to "SYN")),
        )
        assertTrue(result.contains(" | truncated: showing 40 of 41 SYN neighbours"))
        assertEquals(40, ToolResult.listItems(result).size)
    }

    @Test
    fun `lookup_word flags every shortened section in one truncation note`() = runTest {
        val longDef = "d".repeat(200)
        val longSummary = "e".repeat(300)
        val dossier = melancholy().copy(
            senses = listOf(WordSense(0, longDef, emptyList(), null)),
            etymologySummary = longSummary,
            morphemes = (1..7).map { MorphemePart("m$it-", "root", null) },
            doublets = (1..5).map { "doublet$it" },
        )
        every { lexicon.lookupDossier("melancholy") } returns dossier
        val result = registry.execute(ToolCall("lookup_word", mapOf("lemma" to "melancholy")))
        assertTrue(
            result.contains(
                " | truncated: definition shortened; etymology shortened; " +
                    "showing 6 of 7 morphemes; showing 4 of 5 doublets",
            ),
        )
    }

    // C2-B14 (MC-m4): lookup_word returns up to SENSE_LIMIT senses, not
    // just the first — the first-sense head is unchanged, senses 2..3 ride
    // in a numbered section. The shape is pinned word-for-word in
    // etl/test_lora_mirror_contract.py; the two must move together.
    @Test
    fun `lookup_word lists extra senses instead of returning the first only`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy().copy(
            senses = listOf(
                WordSense(0, "a gloomy mood", emptyList(), null),
                WordSense(1, "a pensive sadness", emptyList(), null),
                WordSense(2, "a medieval humour of black bile", emptyList(), null),
            ),
        )
        val result = registry.execute(ToolCall("lookup_word", mapOf("lemma" to "melancholy")))
        assertEquals(
            "ok: melancholy (adj, 4 syl): a gloomy mood" +
                " | senses: 2. a pensive sadness; 3. a medieval humour of black bile" +
                " | etym: From Greek melas, black, and khole, bile." +
                " | morph: melan- (root) | doublets: melancholia",
            result,
        )
    }

    @Test
    fun `lookup_word notes when more senses exist than the limit`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy().copy(
            senses = listOf(
                WordSense(0, "a gloomy mood", emptyList(), null),
                WordSense(1, "a pensive sadness", emptyList(), null),
                WordSense(2, "a medieval humour of black bile", emptyList(), null),
                WordSense(3, "a dark delight", emptyList(), null),
            ),
        )
        val result = registry.execute(ToolCall("lookup_word", mapOf("lemma" to "melancholy")))
        assertTrue(result.contains("senses: 2. a pensive sadness; 3. a medieval humour of black bile"))
        assertTrue(result.contains("truncated: showing 3 of 4 senses"))
    }

    // C2-B14 (MB-m3 / MC-m5): schema bounds are enforced at execute()
    // entry, before any hand-rolled check or lexicon query runs.
    @Test
    fun `an over-long lemma is a loud invalid_arg and never queries the lexicon`() = runTest {
        val result = registry.execute(ToolCall("lookup_word", mapOf("lemma" to "x".repeat(65))))
        assertTrue(result.contains("invalid_arg"))
        assertTrue(result.contains("maxLength"))
        verify(exactly = 0) { lexicon.lookupDossier(any()) }
    }

    @Test
    fun `a syllable count over the schema maximum is a loud invalid_arg`() = runTest {
        val result = registry.execute(
            ToolCall("find_rhymes", mapOf("word" to "melancholy", "syllables" to "13")),
        )
        assertTrue(result.contains("invalid_arg"))
        assertTrue(result.contains("maximum"))
        verify(exactly = 0) { lexicon.findRhymes(any(), any(), any()) }
    }

    @Test
    fun `an over-long reverse-search query is a loud invalid_arg`() = runTest {
        val result = registry.execute(ToolCall("reverse_search", mapOf("keywords" to "x".repeat(201))))
        assertTrue(result.contains("invalid_arg"))
        assertTrue(result.contains("maxLength"))
        verify(exactly = 0) { lexicon.reverseSearch(any(), any()) }
    }
}

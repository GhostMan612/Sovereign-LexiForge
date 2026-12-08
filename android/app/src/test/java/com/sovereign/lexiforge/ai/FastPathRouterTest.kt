// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import com.sovereign.lexiforge.data.lexicon.EtymologyNodeId
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.OntologyNeighbor
import com.sovereign.lexiforge.data.lexicon.RhymeMatch
import com.sovereign.lexiforge.data.lexicon.RhymeTier
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordSense
import com.sovereign.lexiforge.data.lexicon.WordId
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File

class FastPathRouterTest {
    @get:Rule val temporary = TemporaryFolder()
    private val lexicon = mockk<LexiconRepository>()
    private val voice = mockk<VoiceOutputEngine>(relaxed = true)
    private val router = FastPathRouter(lexicon, voice)

    // M9: captures the pin/open side effects instead of the app wiring, so
    // the tests prove the intents fire the callbacks (and nothing else).
    private val pinned = mutableListOf<String>()
    private val opened = mutableListOf<Pair<String, NavigationTarget>>()
    private val actionRouter = FastPathRouter(
        lexicon, voice,
        onPinWord = { word -> pinned += word; Result.success(Unit) },
        onOpenWord = { word, target -> opened += word to target },
    )

    @Test fun `remember I persists a preference offline before rhyme detection without speaking twice`() = runTest {
        val directory = File(temporary.root, "persona")
        val store = PersonaMemoryStore(directory)
        val learning = FastPathRouter(lexicon, voice, store)
        val turn = learning.tryHandle("Remember I hate cliché moon rhymes")
        assertEquals("Remembered your creative preference.", turn?.spokenReply)
        assertEquals("- I hate cliché moon rhymes\n", PersonaMemoryStore(directory).readFile(PersonaFile.MEMORY))
        verify(exactly = 0) { lexicon.lookupDossier(any()) }
        verify(exactly = 0) { lexicon.findRhymes(any(), any(), any()) }
        verify(exactly = 0) { voice.speakNormal(any()) }
    }

    @Test fun `remember that preserves casing and duplicate learning confirms without adding a line`() = runTest {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        val learning = FastPathRouter(lexicon, voice, store)
        learning.tryHandle("remember that I love Bone Thugs triplet flows")
        val repeat = learning.tryHandle("Remember I LOVE Bone Thugs triplet flows")
        assertEquals("That preference is already in memory.", repeat?.spokenReply)
        assertEquals("- I love Bone Thugs triplet flows\n", store.readFile(PersonaFile.MEMORY))
    }

    private fun melancholy() = WordDossier(
        id = WordId(1),
        lemma = "melancholy",
        pos = "adj",
        ipa = "/ˈmɛl.ən.kɒl.i/",
        syllableText = "mel·an·chol·y",
        syllableCount = 4,
        stressPattern = "1020",
        firstEra = null,
        etymologySummary = null,
        senses = listOf(WordSense(0, "a gloomy mood", emptyList(), null)),
        morphemes = emptyList(),
        doublets = emptyList(),
    )

    @Test
    fun `define command is answered from local lexicon without double speaking`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("define melancholy")
        assertEquals("melancholy: a gloomy mood", turn?.spokenReply)
        verify(exactly = 0) { voice.speakNormal(any()) }
    }

    @Test
    fun `sound out command splits hyphenation and returns the word as its reply`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("sound out melancholy")
        assertEquals("melancholy", turn?.spokenReply)
        assertTrue(turn?.toolEvents?.first()?.startsWith("sound_it_out") == true)
        verify(exactly = 1) { voice.soundItOut(listOf("mel", "an", "chol", "y")) }
        verify(exactly = 0) { voice.speakNormal(any()) }
    }

    @Test
    fun `pronounce command delegates speech to view model via spokenReply`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("pronounce melancholy")
        assertEquals("melancholy", turn?.spokenReply)
        verify(exactly = 0) { voice.speakNormal(any()) }
        verify(exactly = 0) { voice.soundItOut(any()) }
    }

    @Test
    fun `rhyme command reports an empty local result without double speaking`() = runTest {
        every { lexicon.findRhymes(any(), any(), any()) } returns emptyList()
        val turn = router.tryHandle("rhymes with melancholy")
        assertEquals("No rhymes found for melancholy in lexicon.", turn?.spokenReply)
        verify(exactly = 0) { voice.speakNormal(any()) }
    }

    @Test
    fun `unrecognised utterance falls through to the AI layer`() = runTest {
        assertNull(router.tryHandle("tell me something strange"))
    }

    @Test
    fun `natural rhyme phrasing from the orb screenshot is answered`() = runTest {
        every { lexicon.findRhymes(any(), any(), any()) } returns listOf(
            RhymeMatch(WordId(2), "holly", 2, "10", RhymeTier.PERFECT),
            RhymeMatch(WordId(3), "molly", 2, "10", RhymeTier.PERFECT),
            RhymeMatch(WordId(4), "jolly", 2, "10", RhymeTier.PERFECT),
        )
        val turn = router.tryHandle("What rhymes would go with melancholy?")
        assertEquals("Top rhymes for melancholy: holly, molly, jolly.", turn?.spokenReply)
        assertEquals(listOf("holly", "molly", "jolly"), turn?.suggestedWords)
        verify(exactly = 0) { voice.speakNormal(any()) }
    }

    @Test
    fun `etymology question is answered from the dossier summary`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy().copy(
            etymologySummary = "From Greek melas, black, and khole, bile.",
        )
        every { lexicon.traceEtymology(any()) } returns emptyList()
        val turn = router.tryHandle("where does melancholy come from")
        assertEquals("melancholy: From Greek melas, black, and khole, bile.", turn?.spokenReply)
        assertEquals(listOf("melancholy"), turn?.suggestedWords)
    }

    @Test
    fun `rhymes for this resolves to the on-screen word`() = runTest {
        every { lexicon.findRhymes(any(), any(), any()) } returns emptyList()
        val turn = router.tryHandle("rhymes for this", "melancholy")
        assertEquals("No rhymes found for melancholy in lexicon.", turn?.spokenReply)
        verify { lexicon.findRhymes("melancholy", null, 12) }
    }

    @Test
    fun `define this resolves to the on-screen word`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("define this", "melancholy")
        assertEquals("melancholy: a gloomy mood", turn?.spokenReply)
    }

    @Test
    fun `synonyms are answered from ontology neighbours`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.getOntology(any(), "SYN") } returns listOf(
            OntologyNeighbor(WordId(2), "gloomy", "SYN"),
            OntologyNeighbor(WordId(3), "sorrowful", "SYN"),
        )
        val turn = router.tryHandle("synonyms for melancholy")
        assertEquals("Synonyms for melancholy: gloomy, sorrowful.", turn?.spokenReply)
        assertEquals(listOf("gloomy", "sorrowful"), turn?.suggestedWords)
    }

    @Test
    fun `sound out with no syllable data speaks the whole word once, never an empty list`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy().copy(syllableText = null)
        val turn = router.tryHandle("sound out melancholy")
        assertEquals("melancholy", turn?.spokenReply)
        verify(exactly = 1) { voice.soundItOut(listOf("melancholy")) }
        verify(exactly = 0) { voice.soundItOut(emptyList()) }
    }

    // -- M9: pin_to_mindmap -------------------------------------------------

    @Test
    fun `pin to mind map pins the named word and confirms it`() = runTest {
        val turn = actionRouter.tryHandle("pin melancholy to my mind map")
        assertEquals("Pinned melancholy to your mind map.", turn?.spokenReply)
        assertEquals(listOf("melancholy"), turn?.suggestedWords)
        assertEquals(listOf("pin_to_mindmap(melancholy)"), turn?.toolEvents)
        assertEquals(listOf("melancholy"), pinned)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `pin failure is reported instead of falsely confirming success`() = runTest {
        val failingRouter = FastPathRouter(
            lexicon, voice,
            onPinWord = { Result.failure(IllegalStateException("db full")) },
        )
        val turn = failingRouter.tryHandle("pin melancholy to my mind map")
        assertEquals("I couldn't pin melancholy to your mind map. Please try again.", turn?.spokenReply)
        assertEquals(emptyList<String>(), turn?.suggestedWords)
        assertEquals(listOf("pin_to_mindmap_failed(melancholy)"), turn?.toolEvents)
    }

    @Test
    fun `pin this to the mind map pins the on-screen word`() = runTest {
        val turn = actionRouter.tryHandle("pin this to the mind map", "melancholy")
        assertEquals("Pinned melancholy to your mind map.", turn?.spokenReply)
        assertEquals(listOf("melancholy"), pinned)
    }

    @Test
    fun `pin the mind map with no word and no on-screen word falls through`() = runTest {
        assertNull(actionRouter.tryHandle("pin the mind map"))
        assertTrue(pinned.isEmpty())
    }

    // -- M9: open_word ------------------------------------------------------

    @Test
    fun `open command navigates to the dossier`() = runTest {
        val turn = actionRouter.tryHandle("open melancholy")
        assertEquals("Opened the dossier for melancholy.", turn?.spokenReply)
        assertEquals(listOf("melancholy"), turn?.suggestedWords)
        assertEquals(listOf("open_word(melancholy -> DOSSIER)"), turn?.toolEvents)
        assertEquals(listOf("melancholy" to NavigationTarget.DOSSIER), opened)
        assertTrue(pinned.isEmpty())
    }

    @Test
    fun `show me the root map navigates to the root map`() = runTest {
        val turn = actionRouter.tryHandle("show me the root map for melancholy")
        assertEquals("Opened the root map for melancholy.", turn?.spokenReply)
        assertEquals(listOf("melancholy" to NavigationTarget.ROOT_MAP), opened)
    }

    @Test
    fun `show me the dossier for this resolves to the on-screen word`() = runTest {
        val turn = actionRouter.tryHandle("show me the dossier for this", "melancholy")
        assertEquals("Opened the dossier for melancholy.", turn?.spokenReply)
        assertEquals(listOf("melancholy" to NavigationTarget.DOSSIER), opened)
    }

    @Test
    fun `open this resolves to the on-screen word`() = runTest {
        val turn = actionRouter.tryHandle("open this", "melancholy")
        assertEquals("Opened the dossier for melancholy.", turn?.spokenReply)
        assertEquals(listOf("melancholy" to NavigationTarget.DOSSIER), opened)
    }

    // -- M9: reverse_search -------------------------------------------------

    @Test
    fun `what smells like rain reverse-searches and returns matches as reply and chips`() = runTest {
        every { lexicon.reverseSearch(any(), any()) } returns listOf(
            WordId(1) to "petrichor",
            WordId(2) to "rain",
            WordId(3) to "drizzle",
        )
        val turn = router.tryHandle("what smells like rain")
        assertEquals("Top matches for \"smell of rain\": petrichor, rain, drizzle.", turn?.spokenReply)
        assertEquals(listOf("petrichor", "rain", "drizzle"), turn?.suggestedWords)
        assertEquals(listOf("reverse_search(smell of rain)"), turn?.toolEvents)
        verify { lexicon.reverseSearch("smell of rain", any()) }
    }

    @Test
    fun `what's the word for the smell of rain reverse-searches instead of defining smell`() = runTest {
        every { lexicon.reverseSearch(any(), any()) } returns listOf(
            WordId(1) to "petrichor",
            WordId(2) to "rain",
        )
        val turn = router.tryHandle("what's the word for the smell of rain")
        assertEquals("Top matches for \"the smell of rain\": petrichor, rain.", turn?.spokenReply)
        assertEquals(listOf("petrichor", "rain"), turn?.suggestedWords)
        assertEquals(listOf("reverse_search(the smell of rain)"), turn?.toolEvents)
        verify { lexicon.reverseSearch("the smell of rain", any()) }
        verify(exactly = 0) { lexicon.lookupDossier(any()) }
    }

    @Test
    fun `what word means phrasing reverse-searches instead of defining the trailing word`() = runTest {
        every { lexicon.reverseSearch(any(), any()) } returns listOf(WordId(1) to "sorrowful")
        val turn = router.tryHandle("what word means a deep sadness")
        assertEquals("Top matches for \"a deep sadness\": sorrowful.", turn?.spokenReply)
        verify { lexicon.reverseSearch("a deep sadness", any()) }
        verify(exactly = 0) { lexicon.lookupDossier(any()) }
    }

    @Test
    fun `describe phrasing reverse-searches the description`() = runTest {
        every { lexicon.reverseSearch(any(), any()) } returns listOf(WordId(1) to "acrophobia")
        val turn = router.tryHandle("describe: a fear of heights")
        assertEquals("Top matches for \"a fear of heights\": acrophobia.", turn?.spokenReply)
        verify { lexicon.reverseSearch("a fear of heights", any()) }
    }

    @Test
    fun `reverse search with no matches says so without chips`() = runTest {
        every { lexicon.reverseSearch(any(), any()) } returns emptyList()
        val turn = router.tryHandle("what smells like rain")
        assertEquals("No words found for \"smell of rain\" in lexicon.", turn?.spokenReply)
        assertEquals(emptyList<String>(), turn?.suggestedWords)
    }

    @Test
    fun `what does X mean still defines and is not stolen by reverse search`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("what does melancholy mean")
        assertEquals("melancholy: a gloomy mood", turn?.spokenReply)
        verify(exactly = 0) { lexicon.reverseSearch(any(), any()) }
    }

    // -- SW-j9: tryHandle is suspend; cancellation must propagate, not
    // masquerade as a pin failure --------------------------------------

    @Test fun `a cancelled pin propagates cancellation instead of reporting a pin failure`() {
        val cancellingRouter = FastPathRouter(
            lexicon, voice,
            onPinWord = { throw CancellationException("turn cancelled") },
        )
        assertThrows(CancellationException::class.java) {
            runBlocking { cancellingRouter.tryHandle("pin melancholy to my mind map") }
        }
        assertTrue(pinned.isEmpty())
    }

    // C2-B14 (MC-M5): root-cousins questions were LLM-only — the MC-6
    // guard kept them out of get_etymology and nothing else caught them.
    // They now answer here, through the same trace-then-cousins path the
    // find_root_cousins tool uses. The bare "root" question stays an
    // etymology question.
    @Test fun `words sharing the same root answers with root cousins`() = runTest {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.traceEtymology(WordId(1)) } returns listOf(
            EtymologyNode(EtymologyNodeId(10), 1, "inh", "enm", "Middle English", "malencolie", null, null),
            EtymologyNode(EtymologyNodeId(11), 2, "inh", "fro", "Old French", "melancolie", null, null),
        )
        every { lexicon.findRootCousins(EtymologyNodeId(11), limit = 10) } returns listOf(
            EtymologyNode(EtymologyNodeId(20), 1, "inh", "en", "Modern English", "melancholy", null, WordId(1)),
            EtymologyNode(EtymologyNodeId(21), 1, "inh", "en", "Modern English", "sorrow", null, WordId(2)),
        )
        val turn = router.tryHandle("words sharing the same root as melancholy")
        assertEquals("Words sharing the root of melancholy include sorrow.", turn?.spokenReply)
        assertEquals(listOf("sorrow"), turn?.suggestedWords)
        assertTrue(turn?.toolEvents?.first()?.startsWith("find_root_cousins") == true)
    }

    @Test fun `root cousins prefetch resolves to find_root_cousins`() {
        val call = router.detectPrefetch("words sharing the same root as melancholy", null)
        assertEquals("find_root_cousins", call?.name)
        assertEquals(mapOf("word" to "melancholy"), call?.args)
    }

    @Test fun `what is the root of X stays an etymology question`() {
        val call = router.detectPrefetch("what is the root of melancholy", null)
        assertEquals("get_etymology", call?.name)
        assertEquals(mapOf("word" to "melancholy"), call?.args)
    }
}

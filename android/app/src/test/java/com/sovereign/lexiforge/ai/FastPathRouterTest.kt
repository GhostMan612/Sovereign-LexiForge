package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.OntologyNeighbor
import com.sovereign.lexiforge.data.lexicon.RhymeMatch
import com.sovereign.lexiforge.data.lexicon.RhymeTier
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordSense
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun `remember I persists a preference offline before rhyme detection without speaking twice`() {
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

    @Test fun `remember that preserves casing and duplicate learning confirms without adding a line`() {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        val learning = FastPathRouter(lexicon, voice, store)
        learning.tryHandle("remember that I love Bone Thugs triplet flows")
        val repeat = learning.tryHandle("Remember I LOVE Bone Thugs triplet flows")
        assertEquals("That preference is already in memory.", repeat?.spokenReply)
        assertEquals("- I love Bone Thugs triplet flows\n", store.readFile(PersonaFile.MEMORY))
    }

    private fun melancholy() = WordDossier(
        id = 1,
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
    fun `define command is answered from local lexicon without double speaking`() {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("define melancholy")
        assertEquals("melancholy: a gloomy mood", turn?.spokenReply)
        verify(exactly = 0) { voice.speakNormal(any()) }
    }

    @Test
    fun `sound out command splits hyphenation and returns the word as its reply`() {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("sound out melancholy")
        assertEquals("melancholy", turn?.spokenReply)
        assertTrue(turn?.toolEvents?.first()?.startsWith("sound_it_out") == true)
        verify(exactly = 1) { voice.soundItOut(listOf("mel", "an", "chol", "y")) }
        verify(exactly = 0) { voice.speakNormal(any()) }
    }

    @Test
    fun `pronounce command delegates speech to view model via spokenReply`() {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("pronounce melancholy")
        assertEquals("melancholy", turn?.spokenReply)
        verify(exactly = 0) { voice.speakNormal(any()) }
        verify(exactly = 0) { voice.soundItOut(any()) }
    }

    @Test
    fun `rhyme command reports an empty local result without double speaking`() {
        every { lexicon.findRhymes(any(), any(), any()) } returns emptyList()
        val turn = router.tryHandle("rhymes with melancholy")
        assertEquals("No rhymes found for melancholy in lexicon.", turn?.spokenReply)
        verify(exactly = 0) { voice.speakNormal(any()) }
    }

    @Test
    fun `unrecognised utterance falls through to the AI layer`() {
        assertNull(router.tryHandle("tell me something strange"))
    }

    @Test
    fun `natural rhyme phrasing from the orb screenshot is answered`() {
        every { lexicon.findRhymes(any(), any(), any()) } returns listOf(
            RhymeMatch(2, "holly", 2, "10", RhymeTier.PERFECT),
            RhymeMatch(3, "molly", 2, "10", RhymeTier.PERFECT),
            RhymeMatch(4, "jolly", 2, "10", RhymeTier.PERFECT),
        )
        val turn = router.tryHandle("What rhymes would go with melancholy?")
        assertEquals("Top rhymes for melancholy: holly, molly, jolly.", turn?.spokenReply)
        assertEquals(listOf("holly", "molly", "jolly"), turn?.suggestedWords)
        verify(exactly = 0) { voice.speakNormal(any()) }
    }

    @Test
    fun `etymology question is answered from the dossier summary`() {
        every { lexicon.lookupDossier("melancholy") } returns melancholy().copy(
            etymologySummary = "From Greek melas, black, and khole, bile.",
        )
        every { lexicon.traceEtymology(any()) } returns emptyList()
        val turn = router.tryHandle("where does melancholy come from")
        assertEquals("melancholy: From Greek melas, black, and khole, bile.", turn?.spokenReply)
        assertEquals(listOf("melancholy"), turn?.suggestedWords)
    }

    @Test
    fun `rhymes for this resolves to the on-screen word`() {
        every { lexicon.findRhymes(any(), any(), any()) } returns emptyList()
        val turn = router.tryHandle("rhymes for this", "melancholy")
        assertEquals("No rhymes found for melancholy in lexicon.", turn?.spokenReply)
        verify { lexicon.findRhymes("melancholy", null, 12) }
    }

    @Test
    fun `define this resolves to the on-screen word`() {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("define this", "melancholy")
        assertEquals("melancholy: a gloomy mood", turn?.spokenReply)
    }

    @Test
    fun `synonyms are answered from ontology neighbours`() {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        every { lexicon.getOntology(any(), "SYN") } returns listOf(
            OntologyNeighbor(2, "gloomy", "SYN"),
            OntologyNeighbor(3, "sorrowful", "SYN"),
        )
        val turn = router.tryHandle("synonyms for melancholy")
        assertEquals("Synonyms for melancholy: gloomy, sorrowful.", turn?.spokenReply)
        assertEquals(listOf("gloomy", "sorrowful"), turn?.suggestedWords)
    }

    @Test
    fun `sound out with no syllable data speaks the whole word once, never an empty list`() {
        every { lexicon.lookupDossier("melancholy") } returns melancholy().copy(syllableText = null)
        val turn = router.tryHandle("sound out melancholy")
        assertEquals("melancholy", turn?.spokenReply)
        verify(exactly = 1) { voice.soundItOut(listOf("melancholy")) }
        verify(exactly = 0) { voice.soundItOut(emptyList()) }
    }
}

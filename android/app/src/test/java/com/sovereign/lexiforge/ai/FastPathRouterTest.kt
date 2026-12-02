package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.data.lexicon.LexiconRepository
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

class FastPathRouterTest {
    private val lexicon = mockk<LexiconRepository>()
    private val voice = mockk<VoiceOutputEngine>(relaxed = true)
    private val router = FastPathRouter(lexicon, voice)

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
    fun `sound out command splits hyphenation and returns empty spoken reply`() {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("sound out melancholy")
        assertEquals("", turn?.spokenReply)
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
}

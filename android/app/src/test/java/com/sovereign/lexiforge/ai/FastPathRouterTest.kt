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
    fun `define command is answered from local lexicon`() {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("define melancholy")
        assertEquals("melancholy: a gloomy mood", turn?.spokenReply)
        verify { voice.speakNormal(any()) }
    }

    @Test
    fun `sound out command splits hyphenation and triggers TTS`() {
        every { lexicon.lookupDossier("melancholy") } returns melancholy()
        val turn = router.tryHandle("sound out melancholy")
        assertTrue(turn?.toolEvents?.first()?.startsWith("sound_it_out") == true)
        verify { voice.soundItOut(listOf("mel", "an", "chol", "y")) }
    }

    @Test
    fun `rhyme command reports an empty local result`() {
        every { lexicon.findRhymes(any(), any(), any()) } returns emptyList()
        val turn = router.tryHandle("rhymes with melancholy")
        assertEquals("No rhymes found for melancholy in lexicon.", turn?.spokenReply)
        verify { voice.speakNormal(any()) }
    }

    @Test
    fun `unrecognised utterance falls through to the AI layer`() {
        assertNull(router.tryHandle("tell me something strange"))
    }
}

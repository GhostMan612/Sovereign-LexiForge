// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * S3: JVM boundary-matrix pack for [FastPathRouter.detectIntent] — the pure,
 * synchronous intent matcher. Every row was derived from the matcher code
 * (normalize + the per-intent functions), not from wishful thinking:
 *
 * - empty / whitespace / punctuation-only input normalizes to nothing, so
 *   no intent fires;
 * - a bare keyword with no word ("rhyme", "define", "define ") matches no
 *   intent — the matchers need a word after the marker or an on-screen word;
 * - "this"/"that" resolve to the on-screen word only when one exists;
 * - normalize lowercases, trims, and strips trailing punctuation, so
 *   "DEFINE CORDIAL" and "  define cordial??  " both define cordial;
 * - non-English keywords ("définir") match nothing;
 * - emoji is not a token, so "🔥 rhyme with cordial" still rhymes cordial;
 * - a 10,000-character word passes through intact (no truncation, no crash).
 */
@RunWith(Parameterized::class)
class FastPathRouterBoundaryTest(
    private val utterance: String,
    private val activeWord: String?,
    private val expectedType: String?,
    private val expectedWord: String?,
) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{index}: expect {2}({3})")
        fun cases(): Collection<Array<Any?>> {
            val longWord = "a".repeat(10_000)
            return listOf(
                arrayOf<Any?>("", null, null, null),
                arrayOf<Any?>("   ", null, null, null),
                arrayOf<Any?>("???", null, null, null),
                arrayOf<Any?>("...", null, null, null),
                arrayOf<Any?>("rhyme", null, null, null),
                arrayOf<Any?>("define", null, null, null),
                arrayOf<Any?>("define ", null, null, null),
                arrayOf<Any?>("define this", null, null, null),
                arrayOf<Any?>("define this", "cordial", "Define", "cordial"),
                arrayOf<Any?>("DEFINE CORDIAL", null, "Define", "cordial"),
                arrayOf<Any?>("  define cordial??  ", null, "Define", "cordial"),
                arrayOf<Any?>("what does cordial mean?", null, "Define", "cordial"),
                arrayOf<Any?>("what does this mean?", "cordial", "Define", "cordial"),
                arrayOf<Any?>("what does this mean?", null, null, null),
                arrayOf<Any?>("rhyme with cordial", null, "Rhyme", "cordial"),
                arrayOf<Any?>("rhyme with this", "cordial", "Rhyme", "cordial"),
                arrayOf<Any?>("rhyme with this", null, null, null),
                arrayOf<Any?>("définir cordial", null, null, null),
                arrayOf<Any?>("🔥 rhyme with cordial", null, "Rhyme", "cordial"),
                arrayOf<Any?>("define $longWord", null, "Define", longWord),
                arrayOf<Any?>("sound out this", "cordial", "SoundOut", "cordial"),
                arrayOf<Any?>("sound out this", null, null, null),
                arrayOf<Any?>("meaning of cordial", null, "Define", "cordial"),
                arrayOf<Any?>("cordial's etymology", null, "Etymology", "cordial"),
                arrayOf<Any?>("synonym for cordial", null, "Synonyms", "cordial"),
                arrayOf<Any?>("antonym of cordial", null, "Antonyms", "cordial"),
                arrayOf<Any?>("what word means a deep sadness", null, "ReverseSearch", "a deep sadness"),
                arrayOf<Any?>("what smells like rain", null, "ReverseSearch", "smell of rain"),
                arrayOf<Any?>("pin this to the mind map", "cordial", "PinToMindMap", "cordial"),
                arrayOf<Any?>("open the dossier", null, null, null),
                arrayOf<Any?>("open the dossier", "cordial", "OpenWord", "cordial"),
                arrayOf<Any?>("open cordial", null, "OpenWord", "cordial"),
            )
        }
    }

    private val router = FastPathRouter(
        mockk<LexiconRepository>(),
        mockk<VoiceOutputEngine>(relaxed = true),
    )

    @Test fun `detectIntent boundary matrix`() {
        val intent = router.detectIntent(utterance, activeWord)
        if (expectedType == null) {
            assertNull("expected no intent for <$utterance> active=$activeWord, got $intent", intent)
        } else {
            assertNotNull("expected $expectedType for <$utterance>", intent)
            assertEquals(expectedType, intent!!::class.simpleName)
            assertEquals(expectedWord, intent.word)
        }
    }

    @Test fun `open targets distinguish dossier from root map`() {
        val dossier = router.detectIntent("open the dossier", "cordial") as? VoiceIntent.OpenWord
        assertNotNull(dossier)
        assertEquals(NavigationTarget.DOSSIER, dossier!!.target)
        val root = router.detectIntent("open the root map", "cordial") as? VoiceIntent.OpenWord
        assertNotNull(root)
        assertEquals(NavigationTarget.ROOT_MAP, root!!.target)
    }
}

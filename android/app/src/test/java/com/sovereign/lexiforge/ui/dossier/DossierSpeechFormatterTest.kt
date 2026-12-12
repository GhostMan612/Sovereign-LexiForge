// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.dossier
import org.junit.runner.RunWith

import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordSense
import com.sovereign.lexiforge.data.lexicon.WordId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class DossierSpeechFormatterTest {
    private fun sampleDossier(
        senses: List<WordSense> = listOf(
            WordSense(order = 0, definition = "Satisfied, pleased, contented.", tags = emptyList(), example = null),
            // Duplicate order=0 simulates multi-POS merged rows from LexiconRepository.
            WordSense(order = 0, definition = "Contained within something.", tags = listOf("obsolete"), example = null),
            WordSense(order = 1, definition = "That which is contained.", tags = emptyList(), example = null),
            WordSense(order = 2, definition = "Subject matter or topics.", tags = emptyList(), example = null),
        ),
        etymologySummary: String? = "From Proto-Indo-European *ten-\nFrom Latin contentus (“satisfied”).",
    ) = WordDossier(
        id = WordId(1),
        lemma = "content",
        pos = "adj",
        ipa = "/kənˈtɛnt/",
        syllableText = "con·tent",
        syllableCount = 2,
        stressPattern = "10",
        firstEra = "Middle English",
        etymologySummary = etymologySummary,
        senses = senses,
        morphemes = emptyList(),
        doublets = emptyList(),
    )

    @Test fun `formatOverview includes headword, sequential capped meanings, and cleaned etymology`() {
        val spoken3 = DossierSpeechFormatter.formatOverview(sampleDossier(), maxSenses = 3)
        val lines3 = spoken3.lines()
        assertEquals("content.", lines3[0])
        assertEquals("1. Satisfied, pleased, contented.", lines3[1])
        assertEquals("2. Contained within something.", lines3[2])
        assertEquals("3. That which is contained.", lines3[3])
        assertEquals(
            "Etymology: From Proto-Indo-European ten- From Latin contentus (“satisfied”).",
            lines3[4],
        )
        assertEquals(5, lines3.size)
        assertFalse("4th sense must be capped out", spoken3.contains("Subject matter"))
        assertFalse("Reconstructed PIE asterisk must be stripped for TTS", spoken3.contains("*ten-"))

        val spoken2 = DossierSpeechFormatter.formatOverview(sampleDossier(), maxSenses = 2)
        assertEquals(4, spoken2.lines().size)
        assertFalse(spoken2.contains("3."))
    }

    @Test fun `formatMeanings and formatEtymology handle single sense and missing etymology`() {
        val single = sampleDossier(
            senses = listOf(WordSense(0, "The scent of rain on dry earth.", emptyList(), null)),
            etymologySummary = null,
        )
        assertEquals(
            "Meaning of content.\nThe scent of rain on dry earth.",
            DossierSpeechFormatter.formatMeanings(single),
        )
        assertEquals(
            "No etymology summary indexed for content.",
            DossierSpeechFormatter.formatEtymology(single),
        )
        val overview = DossierSpeechFormatter.formatOverview(single, maxSenses = 3)
        assertEquals("content.\nMeaning: The scent of rain on dry earth.", overview)
        assertTrue(DossierSpeechFormatter.formatEtymology(sampleDossier()).startsWith("Etymology of content.\n"))
    }
}

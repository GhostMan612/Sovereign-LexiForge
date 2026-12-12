// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// W6 tests: the dossier section model (buildDossierPage) and its UiState
// exposure. The builder is a pure function, so most tests need no repo;
// the last test drives a real ViewModel to prove UiState.sections tracks
// the loaded dossier and its companions.

package com.sovereign.lexiforge.ui.dossier
import org.junit.runner.RunWith

import android.app.Application
import com.sovereign.lexiforge.data.lexicon.BacklinkReferrer
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.MorphemePart
import com.sovereign.lexiforge.data.lexicon.OntologyNeighbor
import com.sovereign.lexiforge.data.lexicon.RhymeMatch
import com.sovereign.lexiforge.data.lexicon.RhymeTier
import com.sovereign.lexiforge.data.lexicon.UnlinkedMention
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordId
import com.sovereign.lexiforge.data.lexicon.WordSense
import com.sovereign.lexiforge.test.MainDispatcherRule
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class DossierSectionsTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()
    private val testDispatcher get() = mainDispatcherRule.testDispatcher

    private fun dossier(
        senses: List<WordSense> = listOf(WordSense(0, "Warm and friendly.", emptyList(), null)),
        etymologySummary: String? = "From Latin cor (heart).",
        morphemes: List<MorphemePart> = listOf(MorphemePart("cor", "root", "heart")),
        doublets: List<String> = listOf("courage", "cordiality"),
    ) = WordDossier(
        id = WordId(1), lemma = "cordial", pos = "adj", ipa = null,
        syllableText = "cor·dial", syllableCount = 2, stressPattern = "10",
        firstEra = null, etymologySummary = etymologySummary,
        senses = senses, morphemes = morphemes, doublets = doublets,
    )

    private val rhymes = listOf(
        RhymeMatch(WordId(2), "fragile", 2, "10", RhymeTier.PERFECT),
        RhymeMatch(WordId(3), "docile", 2, "10", RhymeTier.TAIL),
    )
    private val ontology = listOf(OntologyNeighbor(WordId(4), "amiable", "SYN"))

    @Test fun `lead section is id 0 with the lemma title and the first sense as summary`() {
        val page = buildDossierPage(dossier(), rhymes, ontology)
        assertEquals("cordial", page.word)
        assertEquals("Warm and friendly.", page.summary)
        val lead = page.sections.first()
        assertTrue(lead.isLead)
        assertEquals(0, lead.id)
        assertEquals("cordial", lead.title)
        assertEquals(DossierAnchors.LEAD, lead.anchor)
        assertEquals("Warm and friendly.", lead.text)
    }

    @Test fun `summary falls back to the etymology summary when there are no senses`() {
        val page = buildDossierPage(dossier(senses = emptyList()), rhymes, ontology)
        assertEquals("From Latin cor (heart).", page.summary)
        assertEquals("From Latin cor (heart).", page.sections.first().text)
    }

    @Test fun `summary is null when neither senses nor etymology exist`() {
        val page = buildDossierPage(
            dossier(senses = emptyList(), etymologySummary = null), rhymes, ontology,
        )
        assertNull(page.summary)
        assertEquals("", page.sections.first().text)
    }

    @Test fun `sections are nine fixed slots in display order with stable anchors`() {
        val page = buildDossierPage(dossier(), rhymes, ontology)
        assertEquals(9, page.sections.size)
        assertEquals(
            listOf(
                DossierAnchors.LEAD, DossierAnchors.ETYMOLOGY, DossierAnchors.MEANINGS,
                DossierAnchors.MORPHEMES, DossierAnchors.DOUBLETS, DossierAnchors.RHYMES,
                DossierAnchors.ONTOLOGY, DossierAnchors.LINKED_REFERENCES,
                DossierAnchors.UNLINKED_MENTIONS,
            ),
            page.sections.map { it.anchor },
        )
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8), page.sections.map { it.id })
        assertEquals(
            listOf("cordial", "Etymology", "Meanings", "Morphemes", "Doublets", "Rhymes", "Ontology", "Linked references", "Unlinked mentions"),
            page.sections.map { it.title },
        )
        assertTrue(page.sections.all { it.level == 1 })
        assertEquals(listOf(true, false, false, false, false, false, false, false, false), page.sections.map { it.isLead })
    }

    @Test fun `section texts render the dossier and companion content as plain text`() {
        val senses = listOf(
            WordSense(0, "Warm and friendly.", listOf("formal"), "A cordial greeting."),
            WordSense(1, "A sweet liqueur.", emptyList(), null),
        )
        val page = buildDossierPage(dossier(senses = senses), rhymes, ontology)
        val byAnchor = page.sections.associateBy { it.anchor }
        assertEquals("From Latin cor (heart).", byAnchor.getValue(DossierAnchors.ETYMOLOGY).text)
        assertEquals(
            "1. Warm and friendly. [formal] “A cordial greeting.”\n2. A sweet liqueur.",
            byAnchor.getValue(DossierAnchors.MEANINGS).text,
        )
        assertEquals("cor · root · heart", byAnchor.getValue(DossierAnchors.MORPHEMES).text)
        assertEquals("courage, cordiality", byAnchor.getValue(DossierAnchors.DOUBLETS).text)
        assertEquals("fragile, docile", byAnchor.getValue(DossierAnchors.RHYMES).text)
        assertEquals("amiable", byAnchor.getValue(DossierAnchors.ONTOLOGY).text)
    }

    @Test fun `empty slots carry empty text and keep their fixed ids`() {
        val page = buildDossierPage(
            dossier(
                senses = emptyList(), etymologySummary = null,
                morphemes = emptyList(), doublets = emptyList(),
            ),
            rhymes = emptyList(), ontology = emptyList(),
        )
        assertEquals(9, page.sections.size)
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8), page.sections.map { it.id })
        assertTrue(page.sections.drop(1).all { it.text.isEmpty() })
    }

    // L3: the two new slots render their lists as plain text — linked
    // referrer lemmas, unlinked source lemmas — like the other slots.
    @Test fun `linked and unlinked slots render backlink lemmas as plain text`() {
        val page = buildDossierPage(
            dossier(), rhymes, ontology,
            linkedReferences = listOf(
                BacklinkReferrer(WordId(2), "fragile", "SYN", 2),
                BacklinkReferrer(WordId(3), "vigilant", "SYN", 1),
            ),
            unlinkedMentions = listOf(
                UnlinkedMention(WordId(4), "amiable", "A cordial greeting."),
            ),
        )
        val byAnchor = page.sections.associateBy { it.anchor }
        assertEquals("fragile, vigilant", byAnchor.getValue(DossierAnchors.LINKED_REFERENCES).text)
        assertEquals("amiable", byAnchor.getValue(DossierAnchors.UNLINKED_MENTIONS).text)
    }

    // W6: UiState.sections derives from the loaded dossier + companions —
    // empty before any dossier loads, nine slots once it does.
    @Test fun `UiState sections track the loaded dossier and companions`() = runTest(testDispatcher) {
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        every { repo.wordOfTheDay(any()) } returns "cordial"
        every { repo.lookupDossier(any()) } returns dossier()
        every { repo.findRhymes(any(), any(), any()) } returns rhymes
        every { repo.getOntology(any(), any()) } returns ontology
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        every { repo.readMeta() } returns emptyMap()
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
        assertTrue(vm.uiState.value.sections.isEmpty())
        advanceUntilIdle()
        val sections = vm.uiState.value.sections
        assertEquals(9, sections.size)
        assertEquals("cordial", sections.first().title)
        assertTrue(sections.first().isLead)
        assertEquals("fragile, docile", sections.first { it.anchor == DossierAnchors.RHYMES }.text)
        assertEquals("amiable", sections.first { it.anchor == DossierAnchors.ONTOLOGY }.text)
        assertFalse(vm.uiState.value.companionsLoading)
    }
}

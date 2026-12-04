package com.sovereign.lexiforge.ui.etymology

import android.app.Application
import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.ui.dossier.DossierViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EtymologyViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val app = mockk<Application>(relaxed = true)
    private val lexicon = mockk<LexiconRepository>(relaxed = true)
    private val ancestor = EtymologyNode(10, 1, "derived", "la", "Latin", "cor", "heart", null)

    private fun dossier(word: String) = WordDossier(
        id = if (word == "cordial") 1 else 2, lemma = word, pos = "adj",
        ipa = null, syllableText = null, syllableCount = null, stressPattern = null,
        firstEra = null, etymologySummary = null, senses = emptyList(),
        morphemes = emptyList(), doublets = emptyList(),
    )

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { lexicon.lookupDossier(any()) } answers { dossier(firstArg()) }
        every { lexicon.traceEtymology(any()) } returns listOf(ancestor)
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm() = EtymologyViewModel(app, lexicon, dispatcher)

    @Test fun `cold start waits for a real active lemma instead of a hardcoded seed`() = runTest(dispatcher) {
        val vm = vm()
        vm.syncActiveWord(null)
        vm.syncActiveWord(" ")
        advanceUntilIdle()
        assertEquals("", vm.uiState.value.seedWord)
        assertFalse(vm.uiState.value.isLoading)
        verify(exactly = 0) { lexicon.lookupDossier(any()) }
    }

    @Test fun `cold start Word of the Day and later Dossier changes seed the roots`() = runTest(dispatcher) {
        every { lexicon.wordOfTheDay(any()) } returns "cordial"
        val roots = vm()
        val dossier = DossierViewModel(app, lexicon, dispatcher, epochDayProvider = { 20_001 })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            dossier.uiState.map { it.dossier?.lemma }.distinctUntilChanged().collect(roots::syncActiveWord)
        }
        advanceUntilIdle()
        assertTrue(dossier.uiState.value.isWordOfTheDay)
        assertEquals("cordial", roots.uiState.value.seedWord)
        assertEquals(listOf(ancestor), roots.uiState.value.nodes)

        dossier.selectWord("fragile")
        advanceUntilIdle()
        assertEquals("fragile", roots.uiState.value.seedWord)
        dossier.clearQuery()
        advanceUntilIdle()
        assertEquals("cordial", roots.uiState.value.seedWord)
    }

    @Test fun `explicit root selection survives unchanged dossier emissions then follows a new lemma`() = runTest(dispatcher) {
        val vm = vm()
        vm.syncActiveWord("cordial")
        advanceUntilIdle()
        vm.load("vigilant")
        advanceUntilIdle()
        vm.syncActiveWord(" CORDIAL ")
        vm.syncActiveWord(null)
        advanceUntilIdle()
        assertEquals("vigilant", vm.uiState.value.seedWord)
        vm.syncActiveWord("fragile")
        advanceUntilIdle()
        assertEquals("fragile", vm.uiState.value.seedWord)
    }

    @Test fun `voice root override is not reloaded when requested dossier catches up`() = runTest(dispatcher) {
        val vm = vm()
        vm.syncActiveWord("cordial")
        advanceUntilIdle()
        vm.load("vigilant")
        advanceUntilIdle()
        vm.syncActiveWord("vigilant")
        advanceUntilIdle()
        assertEquals("vigilant", vm.uiState.value.seedWord)
        verify(exactly = 1) { lexicon.lookupDossier("vigilant") }
    }

    @Test fun `new word clears old selection and blooms and latest request wins`() = runTest(dispatcher) {
        every { lexicon.findRootCousins(10, any()) } returns listOf(ancestor.copy(id = 11, lemma = "courage"))
        val vm = vm()
        vm.syncActiveWord("cordial")
        advanceUntilIdle()
        vm.toggleBloom(ancestor)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.selectedNode)
        assertFalse(vm.uiState.value.bloomedCousins.isEmpty())
        vm.syncActiveWord("fragile")
        vm.syncActiveWord("vigilant")
        advanceUntilIdle()
        assertEquals("vigilant", vm.uiState.value.seedWord)
        assertNull(vm.uiState.value.selectedNode)
        assertTrue(vm.uiState.value.bloomedCousins.isEmpty())
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test fun `unknown explicit word reports its own error not previous lineage`() = runTest(dispatcher) {
        every { lexicon.lookupDossier("unknown") } returns null
        val vm = vm()
        vm.syncActiveWord("cordial")
        advanceUntilIdle()
        vm.load("unknown")
        advanceUntilIdle()
        assertEquals("unknown", vm.uiState.value.seedWord)
        assertTrue(vm.uiState.value.nodes.isEmpty())
        assertTrue(vm.uiState.value.error.orEmpty().startsWith("unknown"))
    }
}

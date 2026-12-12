// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.etymology
import org.junit.runner.RunWith

import app.cash.turbine.test
import android.app.Application
import androidx.lifecycle.SavedStateHandle
import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.EtymologyNodeId
import com.sovereign.lexiforge.data.lexicon.WordId
import com.sovereign.lexiforge.test.MainDispatcherRule
import com.sovereign.lexiforge.ui.dossier.DossierViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class EtymologyViewModelTest {
    // R8: shared Main-dispatcher rule (StandardTestDispatcher) replaces the
    // hand-rolled setMain/resetMain block. The background collector below
    // is the ONE documented Unconfined exception (see the comment there):
    // it must subscribe before the dossier's Word-of-the-Day load
    // completes, and with Standard the launch queues behind that load and
    // the sync is missed (CI run 47734758401).
    @get:Rule val mainDispatcherRule = MainDispatcherRule()
    private val dispatcher get() = mainDispatcherRule.testDispatcher
    private val app = mockk<Application>(relaxed = true)
    private val lexicon = mockk<LexiconRepository>(relaxed = true)
    private val ancestor = EtymologyNode(EtymologyNodeId(10), 1, "derived", "la", "Latin", "cor", "heart", null)

    private fun dossier(word: String) = WordDossier(
        id = WordId(if (word == "cordial") 1 else 2), lemma = word, pos = "adj",
        ipa = null, syllableText = null, syllableCount = null, stressPattern = null,
        firstEra = null, etymologySummary = null, senses = emptyList(),
        morphemes = emptyList(), doublets = emptyList(),
    )

    @Before fun setUp() {
        every { lexicon.lookupDossier(any()) } answers { dossier(firstArg()) }
        every { lexicon.traceEtymology(any()) } returns listOf(ancestor)
    }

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
        // R8 exception: Unconfined, not the rule's Standard dispatcher. The
        // collector must subscribe to dossier.uiState BEFORE the dossier's
        // Word-of-the-Day load completes, so it observes the null -> lemma
        // transition and syncs it into the roots. With Standard the launch
        // queues behind the load job and the sync is missed (the WOTD
        // assertion at the end of this test fails — CI run 47734758401).
        // Unconfined executes the subscription eagerly at launch time.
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

    // M8: the old contract ("an explicit selection survives unchanged dossier
    // emissions") pinned the stale behaviour — it is incompatible with the
    // fix. An explicit load() records the displayed word, and a later sync of
    // the dossier lemma must follow it; the "unchanged emissions never
    // reload" protection now lives at the call site (MainActivity only calls
    // syncActiveWord when the lemma or the selected word changes).
    @Test fun `explicit root selection is replaced when the dossier lemma is re-asserted`() = runTest(dispatcher) {
        val vm = vm()
        vm.syncActiveWord("cordial")
        advanceUntilIdle()
        vm.load("vigilant")
        advanceUntilIdle()
        vm.syncActiveWord(" CORDIAL ")
        vm.syncActiveWord(null)
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.seedWord)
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
        every { lexicon.findRootCousins(EtymologyNodeId(10), any()) } returns listOf(ancestor.copy(id = EtymologyNodeId(11), lemma = "courage"))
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

    @Test fun `re-selecting the previous dossier word after a voice root override reloads it`() = runTest(dispatcher) {
        val vm = vm()
        vm.syncActiveWord("melancholy")
        advanceUntilIdle()
        assertEquals("melancholy", vm.uiState.value.seedWord)
        // Voice open_word ROOT_MAP to a word whose dossier lookup fails: the
        // Dossier lemma never leaves melancholy (it goes null, not
        // petrichor), while the explicit load() diverges the Root Map.
        vm.syncActiveWord(null)
        vm.load("petrichor")
        advanceUntilIdle()
        assertEquals("petrichor", vm.uiState.value.seedWord)
        // Re-selecting melancholy in the Dossier must reload it (M8) instead
        // of early-returning on the pre-override lemma.
        vm.syncActiveWord("melancholy")
        advanceUntilIdle()
        assertEquals("melancholy", vm.uiState.value.seedWord)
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

    // P4: a saved seed word restores on init instead of waiting for a sync.
    @Test fun `saved seed word restores on init instead of waiting for a sync`() = runTest(dispatcher) {
        val handle = SavedStateHandle(
            mapOf(EtymologyViewModel.SEED_WORD_KEY to "cordial"),
        )
        val vm = EtymologyViewModel(app, lexicon, dispatcher, savedStateHandle = handle)
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.seedWord)
        assertEquals(listOf(ancestor), vm.uiState.value.nodes)
    }

    // P4: selection + blooms persist in the handle, and a new VM built over
    // the same handle (process-death simulation) restores them with the seed.
    @Test fun `selection and blooms persist and restore with the seed`() = runTest(dispatcher) {
        every { lexicon.findRootCousins(EtymologyNodeId(10), any()) } returns listOf(ancestor.copy(id = EtymologyNodeId(11), lemma = "courage"))
        val handle = SavedStateHandle()
        val vm = EtymologyViewModel(app, lexicon, dispatcher, savedStateHandle = handle)
        vm.load("cordial")
        advanceUntilIdle()
        vm.toggleBloom(ancestor)
        advanceUntilIdle()
        assertEquals("cordial", handle[EtymologyViewModel.SEED_WORD_KEY])
        assertEquals(10L, handle[EtymologyViewModel.SELECTED_NODE_ID_KEY])
        assertEquals(
            listOf(10L),
            handle.get<LongArray>(EtymologyViewModel.BLOOMED_NODE_IDS_KEY)?.toList(),
        )

        val restored = EtymologyViewModel(app, lexicon, dispatcher, savedStateHandle = handle)
        advanceUntilIdle()
        assertEquals("cordial", restored.uiState.value.seedWord)
        assertEquals(ancestor, restored.uiState.value.selectedNode)
        assertTrue(restored.uiState.value.bloomedCousins.containsKey(EtymologyNodeId(10)))
    }

    // S2: the load() UiState sequence as an ordered stream: initial
    // (empty, not loading) -> loading (seed set, nodes cleared) -> loaded
    // with the ancestor chain.
    @Test fun `load emits initial then loading then nodes via Turbine`() = runTest(dispatcher) {
        val vm = vm()
        vm.uiState.test {
            val initial = awaitItem()
            assertEquals("", initial.seedWord)
            assertFalse(initial.isLoading)
            vm.load("cordial")
            val loading = awaitItem()
            assertEquals("cordial", loading.seedWord)
            assertTrue(loading.isLoading)
            assertTrue(loading.nodes.isEmpty())
            testScheduler.advanceUntilIdle()
            val loaded = awaitItem()
            assertFalse(loaded.isLoading)
            assertEquals(listOf(ancestor), loaded.nodes)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // S2: syncActiveWord dedups on the displayed word (M8) — re-syncing
    // the same lemma must emit nothing at all.
    @Test fun `syncActiveWord with the same lemma emits nothing via Turbine`() = runTest(dispatcher) {
        val vm = vm()
        vm.uiState.test {
            awaitItem() // initial
            vm.load("cordial")
            awaitItem() // loading
            testScheduler.advanceUntilIdle()
            val loaded = awaitItem()
            assertEquals("cordial", loaded.seedWord)
            vm.syncActiveWord("cordial")
            testScheduler.advanceUntilIdle()
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // P7: a generation bump reloads the current seed word without
    // re-selection. The trace count is tracked with a local answers
    // stub (not verify(exactly = …)): the lexicon mock is shared across
    // this class, so exact verify counts would be cumulative.
    @Test fun `generation bump reloads the current seed word`() = runTest(dispatcher) {
        val generation = MutableStateFlow(0L)
        every { lexicon.generation } returns generation
        var traceCalls = 0
        every { lexicon.traceEtymology(any()) } answers { traceCalls++; listOf(ancestor) }
        val vm = vm()
        vm.syncActiveWord("cordial")
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.seedWord)
        assertEquals(1, traceCalls)
        generation.value = 1L
        advanceUntilIdle()
        assertEquals(2, traceCalls)
        assertEquals("cordial", vm.uiState.value.seedWord)
        // Leave the shared relaxed mock's generation at 0 so later tests
        // start from the initial generation.
        every { lexicon.generation } returns MutableStateFlow(0L)
    }
}

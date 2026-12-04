package com.sovereign.lexiforge.ui.mindmap

import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.ai.AiSettings
import com.sovereign.lexiforge.data.lexicon.*
import com.sovereign.lexiforge.data.studio.*
import com.sovereign.lexiforge.studio.FlowPattern
import com.sovereign.lexiforge.voice.AndroidVoiceInputEngine
import com.sovereign.lexiforge.voice.AndroidVoiceOutputEngine
import com.sovereign.lexiforge.voice.MetronomeEngine
import com.sovereign.lexiforge.voice.SoundscapeManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StudioViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val lexicon = mockk<LexiconRepository>(relaxed = true)
    private val dao = mockk<StudioDao>(relaxed = true)
    private val app = mockk<LexiForgeApp>(relaxed = true)
    private val seed = MapNodeEntity(id = 1, mapId = 1, label = "cordial", x = 360f, y = 440f)
    private val branch = seed.copy(id = 2, label = "fragile", nodeType = "synonym")
    private val nodes = MutableStateFlow(listOf(seed, branch))

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        val db = mockk<StudioDatabase>()
        val settings = mockk<AiSettings>(relaxed = true)
        val output = mockk<AndroidVoiceOutputEngine>(relaxed = true)
        val soundscape = mockk<SoundscapeManager>()
        every { app.studioDb } returns db
        every { db.studioDao() } returns dao
        every { app.lexiconRepo } returns lexicon
        every { app.settings } returns settings
        every { settings.loadFlowPattern() } returns FlowPattern.CHOPPER_SURGE
        every { app.metronome } returns MetronomeEngine(onTick = {})
        every { app.voiceOutput } returns output
        every { app.voiceInput } returns mockk<AndroidVoiceInputEngine>(relaxed = true)
        every { output.activeBeatIndex } returns MutableStateFlow(-1)
        every { output.isSpeaking } returns MutableStateFlow(false)
        every { app.soundscape } returns soundscape
        every { soundscape.sfxEnabled } returns MutableStateFlow(true)
        coEvery { dao.ensureMap(1) } returns MindMapEntity(id = 1, title = "Test")
        every { dao.observeNodes(1) } returns nodes
        every { dao.observeEdges(1) } returns MutableStateFlow(emptyList())
        every { dao.observeLyrics(1) } returns MutableStateFlow(emptyList())
        every { lexicon.lookupDossier("cordial") } returns WordDossier(
            1, "cordial", "adj", null, null, null, null, null, null,
            emptyList(), emptyList(), emptyList(),
        )
    }

    @After fun tearDown() = Dispatchers.resetMain()
    private fun vm() = StudioViewModel(app, dispatcher)

    @Test fun `tap toggles only one expanded node and background collapses it`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        assertNull(vm.uiState.value.expandedNodeId)
        vm.toggleNode(1)
        assertEquals(1L, vm.uiState.value.expandedNodeId)
        vm.toggleNode(2)
        assertEquals(2L, vm.uiState.value.expandedNodeId)
        vm.toggleNode(2)
        assertNull(vm.uiState.value.expandedNodeId)
        vm.toggleNode(1)
        vm.collapseNode()
        assertNull(vm.uiState.value.expandedNodeId)
        vm.toggleNode(999)
        assertNull(vm.uiState.value.expandedNodeId)
    }

    @Test fun `rhymes dispatches directly for a closed node without modal state`() = runTest(dispatcher) {
        every { lexicon.findRhymes("cordial", null, 6) } returns listOf(
            RhymeMatch(3, "primordial", null, null, RhymeTier.PERFECT),
            RhymeMatch(3, "primordial", null, null, RhymeTier.PERFECT),
            RhymeMatch(1, "cordial", null, null, RhymeTier.PERFECT),
        )
        val vm = vm()
        advanceUntilIdle()
        vm.quickSpawn(1, QuickSpawnAction.RHYMES)
        advanceUntilIdle()
        coVerify(exactly = 1) { dao.pinWord(1, "primordial", "rhymes") }
        coVerify(exactly = 1) { dao.pinWord(any(), any(), any()) }
        assertNull(vm.uiState.value.expandedNodeId)
    }

    @Test fun `synonym action uses the requested node and leaves its card open`() = runTest(dispatcher) {
        every { lexicon.getOntology(1, "SYN") } returns listOf(OntologyNeighbor(3, "warm", "SYN"))
        val vm = vm()
        advanceUntilIdle()
        vm.toggleNode(1)
        vm.quickSpawn(1, QuickSpawnAction.SYNONYMS)
        advanceUntilIdle()
        coVerify { dao.pinWord(1, "warm", "synonyms") }
        assertEquals(1L, vm.uiState.value.expandedNodeId)
    }

    @Test fun `cousin action traces ancestors and dispatches grounded descendants`() = runTest(dispatcher) {
        val root = EtymologyNode(10, 1, "derived", "la", "Latin", "cor", "heart", null)
        every { lexicon.traceEtymology(1) } returns listOf(root)
        every { lexicon.findRootCousins(10, any()) } returns listOf(root.copy(id = 11, lemma = "courage"))
        val vm = vm()
        advanceUntilIdle()
        vm.quickSpawn(1, QuickSpawnAction.ROOT_COUSINS)
        advanceUntilIdle()
        coVerify { dao.pinWord(1, "courage", "root cousins") }
    }

    @Test fun `invalid action target cannot silently spawn from another node`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.quickSpawn(999, QuickSpawnAction.RHYMES)
        advanceUntilIdle()
        verify(exactly = 0) { lexicon.findRhymes(any(), any(), any()) }
        coVerify(exactly = 0) { dao.pinWord(any(), any(), any()) }
    }

    @Test fun `drag release updates coordinates and persists open or closed nodes`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.moveNode(1, 123f, 456f)
        vm.toggleNode(2)
        vm.moveNode(2, 789f, 321f)
        assertEquals(123f, vm.uiState.value.nodes.first().x)
        assertEquals(321f, vm.uiState.value.nodes.last().y)
        advanceUntilIdle()
        coVerify { dao.updateNodePosition(1, 123f, 456f) }
        coVerify { dao.updateNodePosition(2, 789f, 321f) }
        assertEquals(2L, vm.uiState.value.expandedNodeId)
    }

    @Test fun `delete clears expanded state immediately and removes edges through dao`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.toggleNode(1)
        vm.deleteNode(1)
        assertNull(vm.uiState.value.expandedNodeId)
        advanceUntilIdle()
        coVerify { dao.deleteNodeWithEdges(1) }
    }

    @Test fun `external node deletion also clears expanded state`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.toggleNode(1)
        nodes.value = listOf(branch)
        advanceUntilIdle()
        assertNull(vm.uiState.value.expandedNodeId)
    }
}

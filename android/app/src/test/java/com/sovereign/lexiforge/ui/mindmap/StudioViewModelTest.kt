// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.mindmap
import org.junit.runner.RunWith

import app.cash.turbine.test
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.ai.AiSettings
import com.sovereign.lexiforge.data.lexicon.*
import com.sovereign.lexiforge.data.studio.*
import com.sovereign.lexiforge.studio.FlowGridEngine
import com.sovereign.lexiforge.studio.FlowPattern
import com.sovereign.lexiforge.test.MainDispatcherRule
import com.sovereign.lexiforge.voice.AndroidVoiceInputEngine
import com.sovereign.lexiforge.voice.AndroidVoiceOutputEngine
import com.sovereign.lexiforge.voice.MetronomeEngine
import com.sovereign.lexiforge.voice.SoundscapeManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.slot
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class StudioViewModelTest {
    // R8: shared Main-dispatcher rule (StandardTestDispatcher) replaces the
    // hand-rolled setMain/resetMain block.
    @get:Rule val mainDispatcherRule = MainDispatcherRule()
    private val dispatcher get() = mainDispatcherRule.testDispatcher
    private val lexicon = mockk<LexiconRepository>(relaxed = true)
    private val dao = mockk<StudioDao>(relaxed = true)
    private val app = mockk<LexiForgeApp>(relaxed = true)
    private val seed = MapNodeEntity(id = MapNodeId(1), mapId = MapId(1), label = "cordial", x = 360f, y = 440f)
    private val branch = seed.copy(id = MapNodeId(2), label = "fragile", nodeType = "synonym")
    private val nodes = MutableStateFlow(listOf(seed, branch))

    // Fake metronome: a mockk mock of the concrete engine whose state lives in
    // flows, mirroring the real engine's clamping (60..180 BPM) without ever
    // starting a ticker. The real engine's tick/restart behaviour is covered
    // by MetronomeEngineTest; these tests cover the ViewModel wiring only.
    private val bpmFlow = MutableStateFlow(92)
    private val runningFlow = MutableStateFlow(false)
    private val metronome = mockk<MetronomeEngine>()
    private val settings = mockk<AiSettings>(relaxed = true)
    private val output = mockk<AndroidVoiceOutputEngine>(relaxed = true)
    private val input = mockk<AndroidVoiceInputEngine>(relaxed = true)

    @Before fun setUp() {
        val db = mockk<StudioDatabase>()
        val soundscape = mockk<SoundscapeManager>()
        every { app.studioDb } returns db
        every { db.studioDao() } returns dao
        every { app.lexiconRepo } returns lexicon
        every { app.settings } returns settings
        every { settings.loadFlowPattern() } returns FlowPattern.CHOPPER_SURGE
        every { metronome.bpm } returns bpmFlow
        every { metronome.isRunning } returns runningFlow
        every { metronome.currentBeat } returns MutableStateFlow(-1)
        every { metronome.setBpm(any()) } answers { bpmFlow.value = firstArg<Int>().coerceIn(60, 180) }
        every { metronome.tapTempo() } answers { bpmFlow.value }
        every { metronome.start() } answers { runningFlow.value = true }
        every { metronome.stop() } answers { runningFlow.value = false }
        every { app.metronome } returns metronome
        every { app.voiceOutput } returns output
        every { app.voiceInput } returns input
        every { output.activeBeatIndex } returns MutableStateFlow(-1)
        every { output.isSpeaking } returns MutableStateFlow(false)
        every { app.soundscape } returns soundscape
        every { soundscape.sfxEnabled } returns MutableStateFlow(true)
        coEvery { dao.ensureMap(MapId(1)) } returns MindMapEntity(id = MapId(1), title = "Test")
        every { dao.observeNodes(MapId(1)) } returns nodes
        every { dao.observeEdges(MapId(1)) } returns MutableStateFlow(emptyList())
        every { dao.observeLyrics(MapId(1)) } returns MutableStateFlow(emptyList())
        every { lexicon.lookupDossier("cordial") } returns WordDossier(
            WordId(1), "cordial", "adj", null, null, null, null, null, null,
            emptyList(), emptyList(), emptyList(),
        )
    }

    private fun vm() = StudioViewModel(app, dispatcher)

    @Test fun `tap toggles only one expanded node and background collapses it`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        assertNull(vm.uiState.value.expandedNodeId)
        vm.toggleNode(MapNodeId(1))
        assertEquals(MapNodeId(1), vm.uiState.value.expandedNodeId)
        vm.toggleNode(MapNodeId(2))
        assertEquals(MapNodeId(2), vm.uiState.value.expandedNodeId)
        vm.toggleNode(MapNodeId(2))
        assertNull(vm.uiState.value.expandedNodeId)
        vm.toggleNode(MapNodeId(1))
        vm.collapseNode()
        assertNull(vm.uiState.value.expandedNodeId)
        vm.toggleNode(MapNodeId(999))
        assertNull(vm.uiState.value.expandedNodeId)
    }

    @Test fun `rhymes dispatches directly for a closed node without modal state`() = runTest(dispatcher) {
        every { lexicon.findRhymes("cordial", null, 6) } returns listOf(
            RhymeMatch(WordId(3), "primordial", null, null, RhymeTier.PERFECT),
            RhymeMatch(WordId(3), "primordial", null, null, RhymeTier.PERFECT),
            RhymeMatch(WordId(1), "cordial", null, null, RhymeTier.PERFECT),
        )
        val vm = vm()
        advanceUntilIdle()
        vm.quickSpawn(MapNodeId(1), QuickSpawnAction.RHYMES)
        advanceUntilIdle()
        coVerify(exactly = 1) { dao.pinWord(MapId(1), "primordial", "rhymes") }
        coVerify(exactly = 1) { dao.pinWord(any(), any(), any()) }
        assertNull(vm.uiState.value.expandedNodeId)
    }

    @Test fun `synonym action uses the requested node and leaves its card open`() = runTest(dispatcher) {
        every { lexicon.getOntology(WordId(1), "SYN") } returns listOf(OntologyNeighbor(WordId(3), "warm", "SYN"))
        val vm = vm()
        advanceUntilIdle()
        vm.toggleNode(MapNodeId(1))
        vm.quickSpawn(MapNodeId(1), QuickSpawnAction.SYNONYMS)
        advanceUntilIdle()
        coVerify { dao.pinWord(MapId(1), "warm", "synonyms") }
        assertEquals(MapNodeId(1), vm.uiState.value.expandedNodeId)
    }

    @Test fun `cousin action traces ancestors and dispatches grounded descendants`() = runTest(dispatcher) {
        val root = EtymologyNode(EtymologyNodeId(10), 1, "derived", "la", "Latin", "cor", "heart", null)
        every { lexicon.traceEtymology(WordId(1)) } returns listOf(root)
        every { lexicon.findRootCousins(EtymologyNodeId(10), any()) } returns listOf(root.copy(id = EtymologyNodeId(11), lemma = "courage"))
        val vm = vm()
        advanceUntilIdle()
        vm.quickSpawn(MapNodeId(1), QuickSpawnAction.ROOT_COUSINS)
        advanceUntilIdle()
        coVerify { dao.pinWord(MapId(1), "courage", "root cousins") }
    }

    // C2-B15 (PF-M13): the cousins of a word are defined by its deepest
    // ancestor root — querying every chain node issued one findRootCousins
    // per node and discarded all but the deepest. A two-node chain must
    // cost exactly one cousins query, on the deepest node.
    @Test fun `cousin action queries only the deepest ancestor, not every chain node`() = runTest(dispatcher) {
        val shallow = EtymologyNode(EtymologyNodeId(10), 1, "derived", "la", "Latin", "cor", "heart", null)
        val deep = EtymologyNode(EtymologyNodeId(11), 2, "derived", "grc", "Greek", "kardia", "heart", null)
        every { lexicon.traceEtymology(WordId(1)) } returns listOf(shallow, deep)
        every { lexicon.findRootCousins(EtymologyNodeId(11), any()) } returns listOf(deep.copy(lemma = "courage"))
        val vm = vm()
        advanceUntilIdle()
        vm.quickSpawn(MapNodeId(1), QuickSpawnAction.ROOT_COUSINS)
        advanceUntilIdle()
        verify(exactly = 1) { lexicon.findRootCousins(EtymologyNodeId(11), any()) }
        verify(exactly = 0) { lexicon.findRootCousins(EtymologyNodeId(10), any()) }
        coVerify { dao.pinWord(MapId(1), "courage", "root cousins") }
    }

    @Test fun `invalid action target cannot silently spawn from another node`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.quickSpawn(MapNodeId(999), QuickSpawnAction.RHYMES)
        advanceUntilIdle()
        verify(exactly = 0) { lexicon.findRhymes(any(), any(), any()) }
        coVerify(exactly = 0) { dao.pinWord(any(), any(), any()) }
    }

    @Test fun `drag release updates coordinates and persists open or closed nodes`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.moveNode(MapNodeId(1), 123f, 456f)
        vm.toggleNode(MapNodeId(2))
        vm.moveNode(MapNodeId(2), 789f, 321f)
        assertEquals(123f, vm.uiState.value.nodes.first().x)
        assertEquals(321f, vm.uiState.value.nodes.last().y)
        advanceUntilIdle()
        coVerify { dao.updateNodePosition(MapNodeId(1), 123f, 456f) }
        coVerify { dao.updateNodePosition(MapNodeId(2), 789f, 321f) }
        assertEquals(MapNodeId(2), vm.uiState.value.expandedNodeId)
    }

    @Test fun `failed drag rolls the node back to its saved position and surfaces the error`() = runTest(dispatcher) {
        coEvery { dao.updateNodePosition(any(), any(), any()) } throws RuntimeException("disk full")
        val vm = vm()
        advanceUntilIdle()
        vm.moveNode(MapNodeId(1), 999f, 888f)
        // Optimistic move is visible immediately…
        assertEquals(999f, vm.uiState.value.nodes.first().x)
        advanceUntilIdle()
        // …then rolled back when the DB write fails, so UI and DB agree.
        assertEquals(360f, vm.uiState.value.nodes.first().x)
        assertEquals(440f, vm.uiState.value.nodes.first().y)
        assertEquals(360f, vm.uiState.value.nodes.last().x)
        assertEquals(440f, vm.uiState.value.nodes.last().y)
        assertTrue(vm.uiState.value.error?.contains("Could not move node") == true)
    }

    @Test fun `delete clears expanded state immediately and removes edges through dao`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.toggleNode(MapNodeId(1))
        vm.deleteNode(MapNodeId(1))
        assertNull(vm.uiState.value.expandedNodeId)
        advanceUntilIdle()
        coVerify { dao.deleteNodeWithEdges(MapNodeId(1)) }
    }

    @Test fun `external node deletion also clears expanded state`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.toggleNode(MapNodeId(1))
        nodes.value = listOf(branch)
        advanceUntilIdle()
        assertNull(vm.uiState.value.expandedNodeId)
    }

    // ---- M17: Flow / metronome surface ----

    @Test fun `set bpm updates state and persists the tempo`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.setBpm(120)
        assertEquals(120, vm.uiState.value.bpm)
        advanceUntilIdle()
        coVerify { dao.setBpm(MapId(1), 120) }
    }

    @Test fun `set bpm clamps to the metronome range before persisting`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.setBpm(30)
        assertEquals(60, vm.uiState.value.bpm)
        advanceUntilIdle() // drain the save: the persister reads the live bpm when it runs,
        coVerify { dao.setBpm(MapId(1), 60) } // so a second setBpm before this would collapse it to 180
        vm.setBpm(250)
        assertEquals(180, vm.uiState.value.bpm)
        advanceUntilIdle()
        coVerify { dao.setBpm(MapId(1), 180) }
    }

    @Test fun `stored map tempo seeds the view model on open`() = runTest(dispatcher) {
        coEvery { dao.ensureMap(MapId(1)) } returns MindMapEntity(id = MapId(1), title = "Test", bpm = 120)
        val vm = vm()
        advanceUntilIdle()
        assertEquals(120, vm.uiState.value.bpm)
    }

    @Test fun `tap tempo averages taps through the real engine clock and persists`() = runTest(dispatcher) {
        // The real engine with an injected fake clock: SystemClock is an Android
        // stub on the JVM, so tapTempo is untestable without the clock seam.
        var now = 0L
        every { app.metronome } returns MetronomeEngine(onTick = {}, clock = { now })
        val vm = vm()
        advanceUntilIdle()
        now = 500
        vm.tapTempo()
        assertEquals(92, vm.uiState.value.bpm) // first tap: no interval yet
        now = 1_000
        vm.tapTempo()
        assertEquals(120, vm.uiState.value.bpm) // 500 ms interval -> 120 BPM
        advanceUntilIdle()
        coVerify { dao.setBpm(MapId(1), 120) }
    }

    @Test fun `toggling the metronome starts then stops the tick`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        assertFalse(vm.metronomeRunning.value)
        vm.toggleMetronome()
        verify { metronome.start() }
        assertTrue(vm.metronomeRunning.value)
        vm.toggleMetronome()
        verify { metronome.stop() }
        assertFalse(vm.metronomeRunning.value)
    }

    @Test fun `selecting a flow pattern persists it and re-slices the current line`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.onLyricsChange("one two three four")
        advanceUntilIdle()
        assertEquals(
            listOf("one two", "three", "four", ""),
            vm.uiState.value.flowAnalysis?.slots?.map { it.textChunk },
        )
        vm.selectFlowPattern(FlowPattern.BOOM_BAP)
        assertEquals(FlowPattern.BOOM_BAP, vm.uiState.value.flowPattern)
        assertNull(vm.uiState.value.flowAnalysis) // stale pads cleared synchronously
        advanceUntilIdle()
        verify { settings.saveFlowPattern(FlowPattern.BOOM_BAP) }
        assertEquals(
            listOf("one two", "three four", "", ""),
            vm.uiState.value.flowAnalysis?.slots?.map { it.textChunk },
        )
    }

    @Test fun `cycling a beat retargets it and persists a custom pattern`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.cycleBeat(0) // CHOPPER_SURGE [2,1,4,2]: beat 1 target 2 -> 3
        val custom = FlowPattern("Custom", listOf(3, 1, 4, 2))
        assertEquals(custom, vm.uiState.value.flowPattern)
        verify { settings.saveFlowPattern(custom) }
        vm.cycleBeat(0) // 3 -> 4
        assertEquals(FlowPattern("Custom", listOf(4, 1, 4, 2)), vm.uiState.value.flowPattern)
        advanceUntilIdle()
    }

    @Test fun `cycling past six wraps the beat target back to rest`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.selectFlowPattern(FlowPattern.DOUBLE_TIME) // [1,1,4,4]
        vm.cycleBeat(2) // 4 -> 6
        assertEquals(listOf(1, 1, 6, 4), vm.uiState.value.flowPattern.beats)
        vm.cycleBeat(2) // 6 -> 0 (rest)
        assertEquals(listOf(1, 1, 0, 4), vm.uiState.value.flowPattern.beats)
        assertEquals("Custom", vm.uiState.value.flowPattern.name)
        advanceUntilIdle()
    }

    @Test fun `lyrics change updates state immediately and counts syllables after debounce`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.onLyricsChange("one two\nthree four")
        assertEquals("one two\nthree four", vm.uiState.value.lyrics)
        assertEquals("three four", vm.uiState.value.flowLine)
        assertNull(vm.uiState.value.flowAnalysis) // cleared synchronously, recompute pending
        advanceUntilIdle()
        val analysis = vm.uiState.value.flowAnalysis
        assertNotNull(analysis)
        assertEquals(2, analysis?.totalSyllables)
        assertEquals(listOf("three four", "", "", ""), analysis?.slots?.map { it.textChunk })
        // Lexicon mock returns no counts, so every word falls back to the estimator.
        assertEquals(4, vm.uiState.value.syllableCount)
        assertEquals(4, vm.uiState.value.estimatedWords)
        coVerify {
            dao.replaceLyrics(MapId(1),
                listOf(
                    LyricLineEntity(mapId = MapId(1), lineOrder = 0, text = "one two", syllableCount = 2),
                    LyricLineEntity(mapId = MapId(1), lineOrder = 1, text = "three four", syllableCount = 2),
                ),
            )
        }
    }

    @Test fun `lyrics save debounces 300ms and only the latest text persists`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.onLyricsChange("aaa")
        advanceTimeBy(200)
        vm.onLyricsChange("bbb")
        advanceTimeBy(200)
        coVerify(exactly = 0) { dao.replaceLyrics(any(), any()) }
        advanceTimeBy(100)
        advanceUntilIdle()
        coVerify(exactly = 1) {
            dao.replaceLyrics(MapId(1),
                listOf(LyricLineEntity(mapId = MapId(1), lineOrder = 0, text = "bbb", syllableCount = 1)),
            )
        }
    }

    @Test fun `spit flow stops listening and speaks the analysed bar at the current bpm`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.onLyricsChange("one two three four")
        advanceUntilIdle()
        vm.spitFlow()
        val expected = listOf(
            "one two" to FlowGridEngine.computeBeatRate(2, 92),
            "three" to FlowGridEngine.computeBeatRate(1, 92),
            "four" to FlowGridEngine.computeBeatRate(4, 92),
            "" to FlowGridEngine.computeBeatRate(2, 92),
        )
        verify { input.stopListening() }
        verify { output.speakFlowBar(expected, 92) }
    }

    @Test fun `spit flow uses the current bpm for chunk rates`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.setBpm(120)
        vm.onLyricsChange("one two three four")
        advanceUntilIdle()
        vm.spitFlow()
        val expected = listOf(
            "one two" to FlowGridEngine.computeBeatRate(2, 120),
            "three" to FlowGridEngine.computeBeatRate(1, 120),
            "four" to FlowGridEngine.computeBeatRate(4, 120),
            "" to FlowGridEngine.computeBeatRate(2, 120),
        )
        verify { output.speakFlowBar(expected, 120) }
    }

    @Test fun `spit flow is a no-op without an analysis or with a blank line`() = runTest(dispatcher) {
        val vm = vm()
        vm.spitFlow() // init has not run: no analysis yet
        verify(exactly = 0) { output.speakFlowBar(any(), any()) }
        advanceUntilIdle()
        vm.spitFlow() // analysis exists (empty bar) but the flow line is blank
        verify(exactly = 0) { output.speakFlowBar(any(), any()) }
        verify(exactly = 0) { input.stopListening() }
    }

    @Test fun `stop speech halts voice output`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.stopSpeech()
        verify { output.stop() }
    }

    @Test fun `stop pocket silences metronome input and output together`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.stopPocket()
        verify { metronome.stop() }
        verify { input.stopListening() }
        verify { output.stop() }
    }

    @Test fun `empty map seeds with the active dossier word`() = runTest(dispatcher) {
        nodes.value = emptyList()
        val vm = vm()
        advanceUntilIdle()
        vm.syncActiveWord("melancholy")
        advanceUntilIdle()
        coVerify(exactly = 1) { dao.pinWord(MapId(1), "melancholy", "rhyme") }
    }

    @Test fun `non-empty map never reseeds from the dossier`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.syncActiveWord("melancholy")
        advanceUntilIdle()
        coVerify(exactly = 0) { dao.pinWord(any(), any(), any()) }
    }

    @Test fun `seed waits for the first nodes emission when the lemma arrives early`() = runTest(dispatcher) {
        nodes.value = emptyList()
        val vm = vm()
        vm.syncActiveWord("melancholy")
        vm.syncActiveWord("melancholy")
        advanceUntilIdle()
        coVerify(exactly = 1) { dao.pinWord(MapId(1), "melancholy", "rhyme") }
    }

    @Test fun `lyric save preserves blank verse-break lines`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.onLyricsChange("one\n\nthree")
        advanceTimeBy(300L)
        advanceUntilIdle()
        val captured = slot<List<LyricLineEntity>>()
        coVerify(exactly = 1) { dao.replaceLyrics(MapId(1), capture(captured)) }
        assertEquals(listOf("one", "", "three"), captured.captured.map { it.text })
        assertEquals(listOf(0, 1, 2), captured.captured.map { it.lineOrder })
    }

    // SW-j7: trailing blank lines are a trailing newline, not a verse;
    // interior stanza breaks are still preserved.
    @Test fun `lyric save drops trailing empty lines but keeps interior stanza breaks`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.onLyricsChange("one\n\nthree\n\n")
        advanceTimeBy(300L)
        advanceUntilIdle()
        val captured = slot<List<LyricLineEntity>>()
        coVerify(exactly = 1) { dao.replaceLyrics(MapId(1), capture(captured)) }
        assertEquals(listOf("one", "", "three"), captured.captured.map { it.text })
        assertEquals(listOf(0, 1, 2), captured.captured.map { it.lineOrder })
    }

    // SW-j7: blank-only text saves as zero lines, not one phantom empty row.
    @Test fun `blank-only lyrics save as zero lines`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.onLyricsChange("")
        advanceTimeBy(300L)
        advanceUntilIdle()
        val captured = slot<List<LyricLineEntity>>()
        coVerify(exactly = 1) { dao.replaceLyrics(MapId(1), capture(captured)) }
        assertTrue(captured.captured.isEmpty())
    }

    // P8 (k2): a pin cancelled mid-flight must cancel the job, not land
    // in a spurious "Could not pin node" error state. The DAO call is
    // gated on a deferred the test never completes; clearing the VM
    // cancels viewModelScope, which must surface as cancellation, not
    // as a failed write.
    @Test fun `cancelled pin leaves no error state`() = runTest(dispatcher) {
        val release = CompletableDeferred<Unit>()
        coEvery { dao.pinWord(any(), any(), any()) } coAnswers { release.await() }
        val vm = vm()
        advanceUntilIdle()
        vm.pinWord("melancholy")
        advanceUntilIdle() // pin job is now parked inside the gated DAO call
        coVerify(exactly = 1) { dao.pinWord(MapId(1), "melancholy", "rhyme") }
        vm.viewModelScope.cancel() // cancels viewModelScope mid-pin
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
    }

    // P8 (k2): same rule for delete — a cancelled delete must not report
    // "Could not delete node" for a write that was cancelled, not failed.
    @Test fun `cancelled delete leaves no error state`() = runTest(dispatcher) {
        val release = CompletableDeferred<Unit>()
        coEvery { dao.deleteNodeWithEdges(any()) } coAnswers { release.await() }
        val vm = vm()
        advanceUntilIdle()
        vm.deleteNode(MapNodeId(1))
        advanceUntilIdle() // delete job is now parked inside the gated DAO call
        coVerify(exactly = 1) { dao.deleteNodeWithEdges(MapNodeId(1)) }
        vm.viewModelScope.cancel() // cancels viewModelScope mid-delete
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
    }

    @Test fun `a new lemma seeds again after every node is deleted`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        nodes.value = emptyList()
        advanceUntilIdle()
        vm.syncActiveWord("melancholy")
        advanceUntilIdle()
        coVerify(exactly = 1) { dao.pinWord(MapId(1), "melancholy", "rhyme") }
    }

    // S2: the init UiState sequence as an ordered stream: initial
    // (isLoading, no nodes) -> loaded map with the observed nodes. The
    // loop tolerates the ensureMap BPM update landing as its own emission
    // (it does not here — BPM is already 92 — but the sequence must not
    // depend on that): what is pinned is loading-then-loaded-with-nodes.
    @Test fun `init emits loading then loaded map via Turbine`() = runTest(dispatcher) {
        val vm = vm()
        vm.uiState.test {
            val initial = awaitItem()
            assertTrue(initial.isLoading)
            assertTrue(initial.nodes.isEmpty())
            testScheduler.advanceUntilIdle()
            var state = awaitItem()
            while (state.isLoading) state = awaitItem()
            assertEquals(listOf(seed, branch), state.nodes)
            assertFalse(state.isLoading)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // W3: collection save queue — the map opens SAVED (the row is already
    // in Room); forced-save / delete / purge drive the state machine.
    @Test fun `collection opens saved then forced save and markSaved round trip`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        assertEquals(StudioSaveStatus.SAVED, vm.saveState(MapId(1))?.status)
        assertFalse(vm.saveState(MapId(1))?.saving ?: true)
        vm.queueCollectionForForcedSave(MapId(1))
        assertEquals(StudioSaveStatus.QUEUE_FOR_FORCED_SAVE, vm.saveState(MapId(1))?.status)
        assertTrue(vm.saveState(MapId(1))?.saving ?: false)
        vm.markCollectionSaved(MapId(1))
        assertEquals(StudioSaveStatus.SAVED, vm.saveState(MapId(1))?.status)
    }

    @Test fun `queueForDelete then purge deletes the map and drops the state`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.queueCollectionForDelete(MapId(1))
        assertEquals(StudioSaveStatus.QUEUE_FOR_DELETE, vm.saveState(MapId(1))?.status)
        vm.purgeDeletedCollections()
        advanceUntilIdle()
        coVerify(exactly = 1) { dao.deleteMap(MapId(1)) }
        assertNull(vm.saveState(MapId(1)))
    }

    @Test fun `illegal save transition surfaces as an error banner not a crash`() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        // SAVED cannot markSaved again: the state machine refuses it.
        vm.markCollectionSaved(MapId(1))
        assertTrue(vm.uiState.value.error?.contains("Only a queued save can complete") == true)
    }

    // W4: collection ordering — default sticky on top, accent-insensitive
    // name sort, recent sorts, touch moves atime only.
    private fun collectionMaps() = listOf(
        MindMapEntity(id = MapId(2), title = "Émile", updatedAt = 1000),
        MindMapEntity(id = MapId(3), title = "banana", updatedAt = 3000),
        MindMapEntity(id = MapId(1), title = "LexiForge Studio", updatedAt = 2000),
    )

    @Test fun `collections load name-sorted with the default on top`() = runTest(dispatcher) {
        coEvery { dao.getAllMaps() } returns collectionMaps()
        val vm = vm()
        advanceUntilIdle()
        // NAME_ASC: default first (sticky), then banana ("banana" < "Emile").
        assertEquals(
            listOf(MapId(1), MapId(3), MapId(2)),
            vm.collections.value.map { it.mapId },
        )
    }

    @Test fun `setCollectionSortMode re-sorts newest first with the default still on top`() = runTest(dispatcher) {
        coEvery { dao.getAllMaps() } returns collectionMaps()
        val vm = vm()
        advanceUntilIdle()
        vm.setCollectionSortMode(StudioCollectionSort.SORT_BY_RECENT_ASC)
        // RECENT_ASC is newest-first: default (sticky), banana (3000), Émile (1000).
        assertEquals(
            listOf(MapId(1), MapId(3), MapId(2)),
            vm.collections.value.map { it.mapId },
        )
        assertEquals(StudioCollectionSort.SORT_BY_RECENT_ASC, vm.collectionSortMode.value)
    }

    @Test fun `touchCollection moves atime only`() = runTest(dispatcher) {
        coEvery { dao.getAllMaps() } returns collectionMaps()
        val vm = vm()
        advanceUntilIdle()
        val before = vm.collections.value.first { it.mapId == MapId(2) }
        vm.touchCollection(MapId(2))
        val after = vm.collections.value.first { it.mapId == MapId(2) }
        assertTrue(after.atime > before.atime)
        assertEquals(before.mtime, after.mtime)
        // The other summaries are untouched.
        assertEquals(
            vm.collections.value.first { it.mapId == MapId(3) }.atime,
            3000L,
        )
    }
}

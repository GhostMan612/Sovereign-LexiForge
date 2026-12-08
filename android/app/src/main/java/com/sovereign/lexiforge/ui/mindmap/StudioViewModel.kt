// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.mindmap

import android.app.Application
import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.studio.LyricLineEntity
import com.sovereign.lexiforge.data.studio.MapEdgeEntity
import com.sovereign.lexiforge.data.studio.MapId
import com.sovereign.lexiforge.data.studio.MapNodeEntity
import com.sovereign.lexiforge.data.studio.MapNodeId
import com.sovereign.lexiforge.data.studio.StudioCollectionSaveState
import com.sovereign.lexiforge.data.studio.StudioCollectionSort
import com.sovereign.lexiforge.data.studio.StudioCollectionSummary
import com.sovereign.lexiforge.data.studio.StudioSaveStatus
import com.sovereign.lexiforge.studio.FlowBarAnalysis
import com.sovereign.lexiforge.studio.FlowGridEngine
import com.sovereign.lexiforge.studio.FlowPattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import kotlin.coroutines.coroutineContext

enum class QuickSpawnAction(val label: String, val branchType: String) {
    RHYMES("+ Rhymes", "rhymes"),
    SYNONYMS("+ Synonyms", "synonyms"),
    ROOT_COUSINS("+ Cousins", "root cousins"),
}

/** Activity-scoped owner of the studio map, node positions and the lyric scratchpad. */
@Keep
class StudioViewModel internal constructor(
    application: Application,
    private val ioDispatcher: CoroutineDispatcher,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, Dispatchers.IO)
    private val app = application as LexiForgeApp
    private val dao = app.studioDb.studioDao()
    private val lexicon: LexiconRepository = app.lexiconRepo
    private val mapId = MapId(1)

    @Immutable
    sealed interface UiState {
        /**
         * P5: sealed state shape. The stored state is one of Loading / Ready /
         * Error — a load in flight and an error can no longer coexist. Error
         * carries the last Ready content, so a failed pin/move/delete shows
         * its banner over the map instead of replacing it (the old flat
         * state kept the content too — `error` was a banner, not a screen).
         *
         * The interface also carries read-only derived views of the old flat
         * fields ([nodes], [isLoading], [error], …) so existing readers
         * (VM-internal logic, tests) keep compiling: they are views, not
         * stored state. Screens must branch on the variants with an
         * exhaustive `when`, never on these views.
         */
        val draftWord: String
        val nodes: List<MapNodeEntity>
        val edges: List<MapEdgeEntity>
        val lyrics: String
        val syllableCount: Int
        val estimatedWords: Int
        val expandedNodeId: MapNodeId?
        val isLoading: Boolean
        val error: String?
        val bpm: Int
        val flowPattern: FlowPattern
        val flowLine: String
        val flowAnalysis: FlowBarAnalysis?

        /** The map is still opening; [content] is the (empty) map so far. */
        data class Loading(val content: Ready) : UiState {
            override val draftWord get() = content.draftWord
            override val nodes get() = content.nodes
            override val edges get() = content.edges
            override val lyrics get() = content.lyrics
            override val syllableCount get() = content.syllableCount
            override val estimatedWords get() = content.estimatedWords
            override val expandedNodeId get() = content.expandedNodeId
            override val isLoading = true
            override val error: String? = null
            override val bpm get() = content.bpm
            override val flowPattern get() = content.flowPattern
            override val flowLine get() = content.flowLine
            override val flowAnalysis get() = content.flowAnalysis
        }

        data class Ready(
            override val draftWord: String = "",
            override val nodes: List<MapNodeEntity> = emptyList(),
            override val edges: List<MapEdgeEntity> = emptyList(),
            override val lyrics: String = "",
            override val syllableCount: Int = 0,
            override val estimatedWords: Int = 0,
            override val expandedNodeId: MapNodeId? = null,
            override val bpm: Int = 92,
            override val flowPattern: FlowPattern = FlowPattern.CHOPPER_SURGE,
            override val flowLine: String = "",
            override val flowAnalysis: FlowBarAnalysis? = null,
        ) : UiState {
            override val isLoading = false
            override val error: String? = null
        }

        /** A failed write; [content] is the map as it stands, still shown. */
        data class Error(val message: String, val content: Ready) : UiState {
            override val draftWord get() = content.draftWord
            override val nodes get() = content.nodes
            override val edges get() = content.edges
            override val lyrics get() = content.lyrics
            override val syllableCount get() = content.syllableCount
            override val estimatedWords get() = content.estimatedWords
            override val expandedNodeId get() = content.expandedNodeId
            override val isLoading = false
            override val error get() = message
            override val bpm get() = content.bpm
            override val flowPattern get() = content.flowPattern
            override val flowLine get() = content.flowLine
            override val flowAnalysis get() = content.flowAnalysis
        }
    }

    /** Applies [transform] to the Ready content carried by any variant. */
    private fun UiState.withContent(
        transform: UiState.Ready.() -> UiState.Ready,
    ): UiState = when (this) {
        is UiState.Loading -> copy(content = content.transform())
        is UiState.Ready -> transform()
        is UiState.Error -> copy(content = content.transform())
    }

    /** The Ready content carried by any variant (Loading/Error unwrap to it). */
    private fun UiState.asReady(): UiState.Ready = when (this) {
        is UiState.Loading -> content
        is UiState.Ready -> this
        is UiState.Error -> content
    }

    /** Wraps a failed write as an Error over the current content. */
    private fun UiState.asError(message: String): UiState.Error =
        UiState.Error(message, asReady())

    private val _uiState: MutableStateFlow<UiState> =
        MutableStateFlow(UiState.Loading(UiState.Ready(flowPattern = app.settings.loadFlowPattern())))
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()
    val metronomeRunning = app.metronome.isRunning
    val metronomeBeat = app.metronome.currentBeat
    val activeBeatIndex = app.voiceOutput.activeBeatIndex
    val isSpeaking = app.voiceOutput.isSpeaking
    val sfxEnabled = app.soundscape.sfxEnabled

    /**
     * W3 — save-queue states for Studio collections (one per map), held in
     * memory: the state machine itself lives in [StudioCollectionSaveState]
     * and is pure; persisting it as Room columns needs a StudioDatabase
     * version bump + migration (follow-up, not this PR). The map row already
     * in Room is the saved word set, so a map that opens successfully starts
     * SAVED; the queue/delete transitions below drive the worker that would
     * (re)save or purge it.
     */
    private val _saveStates: MutableStateFlow<Map<MapId, StudioCollectionSaveState>> =
        MutableStateFlow(emptyMap())
    val saveStates: StateFlow<Map<MapId, StudioCollectionSaveState>> = _saveStates.asStateFlow()

    /** Current save-queue state for [mapId], or null if never queued/tracked. */
    fun saveState(mapId: MapId): StudioCollectionSaveState? = _saveStates.value[mapId]

    /**
     * W4 — all Studio collections, ordered by [collectionSortMode] with the
     * default collection sticky on top. Refreshed on open and after any
     * purge; [refreshCollections] re-reads it on demand.
     */
    private val _collections: MutableStateFlow<List<StudioCollectionSummary>> =
        MutableStateFlow(emptyList())
    val collections: StateFlow<List<StudioCollectionSummary>> = _collections.asStateFlow()

    private val _collectionSortMode: MutableStateFlow<Int> =
        MutableStateFlow(StudioCollectionSort.SORT_BY_NAME_ASC)
    val collectionSortMode: StateFlow<Int> = _collectionSortMode.asStateFlow()

    private var saveJob: Job? = null
    private var analysisJob: Job? = null
    private val bpmSaveMutex = Mutex()
    private var bpmEdited = false
    /** Last dossier lemma offered for seeding; only pins while the map is empty. */
    private var pendingSeedWord: String? = null
    /** Word already pinned as the seed for the current empty-map episode. */
    private var seededWord: String? = null
    /** True once the map has ever held nodes; the nodes-collector drain below
     *  only fires before that, so deleting every node never auto-re-seeds. */
    private var hasLoadedNodes = false

    init {
        viewModelScope.launch {
            runCatching {
                val map = withContext(ioDispatcher) { dao.ensureMap(mapId) }
                if (!bpmEdited) {
                    app.metronome.setBpm(map.bpm ?: 92)
                    _uiState.update { it.withContent { copy(bpm = app.metronome.bpm.value) } }
                }
                // W3: the map row already in Room is the saved word set, so
                // the collection opens SAVED, offline (LexiForge is
                // offline-first; there is no download toggle to default from).
                _saveStates.update { states ->
                    states + (mapId to StudioCollectionSaveState(
                        mapId = mapId,
                        offline = true,
                        status = StudioSaveStatus.SAVED,
                        mtime = map.updatedAt,
                        atime = map.updatedAt,
                    ))
                }
                // W4: load the ordered collection list once the map is open.
                refreshCollections()
            }.onFailure {
                if (it is CancellationException) throw it
                _uiState.update { state -> state.asError("Could not open studio map: ${it.message}") }
            }
        }
        viewModelScope.launch {
            dao.observeNodes(mapId).collect { nodes ->
                // P5: the first nodes emission settles Loading into Ready.
                // A later emission keeps the phase: an Error banner survives
                // a DAO refresh, exactly as the old flat state never cleared
                // `error` on a content update.
                _uiState.update { state ->
                    val ready = state.asReady().copy(
                        nodes = nodes,
                        expandedNodeId = state.asReady().expandedNodeId?.takeIf { id -> nodes.any { node -> node.id == id } },
                    )
                    when (state) {
                        is UiState.Loading -> ready
                        is UiState.Ready -> ready
                        is UiState.Error -> state.copy(content = ready)
                    }
                }
                if (nodes.isNotEmpty()) {
                    hasLoadedNodes = true
                    seededWord = null
                } else if (!hasLoadedNodes) {
                    // First emission landed on an empty map: a dossier lemma
                    // that arrived before the nodes were observed can seed now.
                    maybeSeedEmptyMap()
                }
            }
        }
        viewModelScope.launch {
            dao.observeEdges(mapId).collect { edges -> _uiState.update { it.withContent { copy(edges = edges) } } }
        }
        viewModelScope.launch {
            dao.observeLyrics(mapId).collect { lines ->
                if (saveJob?.isActive != true) {
                    val text = lines.sortedBy { it.lineOrder }.joinToString("\n") { it.text }
                    val count = withContext(ioDispatcher) { countSyllables(text) }
                    if (saveJob?.isActive != true) _uiState.update {
                        it.withContent { copy(lyrics = text, syllableCount = count.total, estimatedWords = count.estimatedWords) }
                    }
                    refreshFlowAnalysis()
                }
            }
        }
    }

    fun onDraftWordChange(text: String) = _uiState.update { it.withContent { copy(draftWord = text) } }

    /**
     * Seed-sync (m16): pin the active dossier word as the map seed when the
     * map is empty. A non-empty map is the user's own work and is never
     * overwritten; a later lemma re-seeds only if the map is empty again.
     * pinWord already creates a "seed" node when none exists (StudioDao
     * forces nodeType "seed" on the first pin), so no DAO change is needed.
     * Called from MainActivity alongside the Root Map sync.
     */
    fun syncActiveWord(lemma: String?) {
        val word = lemma?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return
        pendingSeedWord = word
        maybeSeedEmptyMap()
    }

    private fun maybeSeedEmptyMap() {
        val word = pendingSeedWord ?: return
        val state = _uiState.value
        if (state.nodes.isNotEmpty()) {
            // Map already has content: drop the pending seed; the user's map wins.
            pendingSeedWord = null
            return
        }
        // Nodes not observed yet; the collector drains this once the first
        // emission lands.
        if (state.isLoading) return
        if (word == seededWord) return
        seededWord = word
        pinWord(word)
    }

    fun addNode() {
        val word = _uiState.value.draftWord.trim()
        if (word.isBlank()) return
        pinWord(word)
        _uiState.update { it.withContent { copy(draftWord = "") } }
    }

    /** Pin a word from anywhere (Dossier chip, voice tool, Etymology long-press). */
    fun pinWord(word: String, nodeType: String = "rhyme") {
        if (word.isBlank()) return
        viewModelScope.launch(ioDispatcher) {
            runCatching { pinInternal(word.trim().lowercase(Locale.ROOT), nodeType) }
                .onFailure {
                    if (it is CancellationException) throw it
                    _uiState.update { state -> state.asError("Could not pin node: ${it.message}") }
                }
        }
    }

    private suspend fun pinInternal(word: String, nodeType: String) {
        dao.pinWord(mapId, word, nodeType)
    }

    fun moveNode(nodeId: MapNodeId, x: Float, y: Float) {
        // SW-l12: snapshot the pre-drag position so a failed DB write can
        // roll the UI back instead of leaving UI and DB diverged.
        val previous = _uiState.value.nodes.firstOrNull { it.id == nodeId }?.let { it.x to it.y }
        _uiState.update { state -> state.withContent { copy(nodes = nodes.map { if (it.id == nodeId) it.copy(x = x, y = y) else it }) } }
        viewModelScope.launch(ioDispatcher) {
            runCatching { dao.updateNodePosition(nodeId, x, y) }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    _uiState.update { state ->
                        val restored = previous?.let { (oldX, oldY) ->
                            state.nodes.map { if (it.id == nodeId) it.copy(x = oldX, y = oldY) else it }
                        } ?: state.nodes
                        UiState.Error("Could not move node: ${error.message}", state.asReady().copy(nodes = restored))
                    }
                }
        }
    }

    fun deleteNode(nodeId: MapNodeId) {
        _uiState.update { if (it.expandedNodeId == nodeId) it.withContent { copy(expandedNodeId = null) } else it }
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                dao.deleteNodeWithEdges(nodeId)
            }.onFailure {
                if (it is CancellationException) throw it
                _uiState.update { state -> state.asError("Could not delete node: ${it.message}") }
            }
        }
    }

    // -- W3: collection save queue -------------------------------------------
    // Each transition is a pure [StudioCollectionSaveState] step applied to
    // the in-memory queue. An illegal step throws IllegalArgumentException
    // from the state class; [updateSaveState] turns that into an Error
    // banner instead of a crash.

    private inline fun updateSaveState(
        crossinline transform: (Map<MapId, StudioCollectionSaveState>) -> Map<MapId, StudioCollectionSaveState>,
    ) {
        runCatching { _saveStates.update(transform) }
            .onFailure {
                if (it is CancellationException) throw it
                _uiState.update { state -> state.asError("Collection save failed: ${it.message}") }
            }
    }

    /** Queue a collection to save its word set offline (creates the state if new). */
    fun queueCollectionForSave(mapId: MapId) = updateSaveState { states ->
        val current = states[mapId] ?: StudioCollectionSaveState(mapId = mapId)
        states + (mapId to current.queueForSave())
    }

    /** Mark a queued (re-)save complete. No-op when the collection is untracked. */
    fun markCollectionSaved(mapId: MapId) = updateSaveState { states ->
        val current = states[mapId] ?: return@updateSaveState states
        states + (mapId to current.markSaved())
    }

    /** Queue an already-saved collection to re-save (forced refresh). */
    fun queueCollectionForForcedSave(mapId: MapId) = updateSaveState { states ->
        val current = states[mapId] ?: return@updateSaveState states
        states + (mapId to current.queueForForcedSave())
    }

    /** Queue a collection for deletion; [purgeDeletedCollections] executes it. */
    fun queueCollectionForDelete(mapId: MapId) = updateSaveState { states ->
        val current = states[mapId] ?: StudioCollectionSaveState(mapId = mapId)
        states + (mapId to current.queueForDelete())
    }

    /** Take a collection out of / into the offline set (Wikipedia `markPagesForOffline`). */
    fun setCollectionOffline(mapId: MapId, offline: Boolean) = updateSaveState { states ->
        val current = states[mapId] ?: return@updateSaveState states
        states + (mapId to current.setOffline(offline))
    }

    /**
     * Execute every QUEUE_FOR_DELETE state: delete the map row (nodes, edges
     * and lyrics cascade) and drop the state. Mirrors Wikipedia's
     * `purgeDeletedPages()`.
     */
    fun purgeDeletedCollections() {
        val queued = _saveStates.value.values.filter { it.isQueuedForDelete }
        if (queued.isEmpty()) return
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                queued.forEach { dao.deleteMap(it.mapId) }
                _saveStates.update { states -> states - queued.map { it.mapId }.toSet() }
                refreshCollections()
            }.onFailure {
                if (it is CancellationException) throw it
                _uiState.update { state -> state.asError("Could not delete collection: ${it.message}") }
            }
        }
    }

    // -- W4: collection ordering ---------------------------------------------
    // Summaries come from getAllMaps(); sorting is Wikipedia's ReadingList
    // order (name/recent, accent-insensitive, default sticky on top).

    /** Re-read all collections and re-apply the current sort mode. */
    fun refreshCollections() {
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                val summaries = dao.getAllMaps()
                    .map { StudioCollectionSummary.fromMap(it) }
                    .toMutableList()
                    .also { StudioCollectionSort.sort(it, _collectionSortMode.value) }
                _collections.value = summaries
            }.onFailure {
                if (it is CancellationException) throw it
                _uiState.update { state -> state.asError("Could not list collections: ${it.message}") }
            }
        }
    }

    /** Switch the collection sort mode and re-sort the loaded list. */
    fun setCollectionSortMode(sortMode: Int) {
        require(sortMode in 0..3) { "Unknown collection sort mode: $sortMode" }
        _collectionSortMode.value = sortMode
        _collections.update { current ->
            current.toMutableList().also { StudioCollectionSort.sort(it, sortMode) }
        }
    }

    /**
     * Mark a collection accessed: its `atime` moves, its `mtime` does not
     * (Wikipedia `ReadingList.touch()`). In-memory only — `atime` is not a
     * Room column yet (same follow-up as the W3 queue persistence).
     */
    fun touchCollection(mapId: MapId) = _collections.update { current ->
        current.map { if (it.mapId == mapId) it.touch() else it }
    }

    fun toggleNode(nodeId: MapNodeId) = _uiState.update {
        if (it.nodes.none { node -> node.id == nodeId }) it
        else it.withContent { copy(expandedNodeId = if (expandedNodeId == nodeId) null else nodeId) }
    }

    fun collapseNode() = _uiState.update { it.withContent { copy(expandedNodeId = null) } }

    /** Direct node action; no selected modal target or fallback seed is required. */
    fun quickSpawn(nodeId: MapNodeId, action: QuickSpawnAction) {
        val target = _uiState.value.nodes.firstOrNull { it.id == nodeId } ?: return
        val source = target.label.lowercase(Locale.ROOT)
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                val words = when (action) {
                    QuickSpawnAction.RHYMES -> lexicon.findRhymes(source, limit = 6).map { it.lemma }
                    QuickSpawnAction.SYNONYMS -> lexicon.lookupDossier(source)?.let { dossier ->
                        lexicon.getOntology(dossier.id, "SYN").map { it.lemma }
                    } ?: emptyList()
                    QuickSpawnAction.ROOT_COUSINS -> lexicon.lookupDossier(source)?.let { dossier ->
                        // PF-M13: one findRootCousins call, on the deepest
                        // ancestor only — the old flatMap over the whole
                        // chain issued one query per chain node (N+1) and
                        // every node but the deepest was discarded: cousins
                        // are defined by the deepest root. Same shape as
                        // LexiconToolRegistry.find_root_cousins and
                        // FastPathRouter.handleEtymology.
                        lexicon.traceEtymology(dossier.id).maxByOrNull { it.depth }
                            ?.let { lexicon.findRootCousins(it.id) }
                            ?.map { it.lemma }
                            ?.distinct()
                    } ?: emptyList()
                }
                words.distinct().filter { it.lowercase(Locale.ROOT) != source }.take(6).forEach {
                    pinInternal(it.lowercase(Locale.ROOT), action.branchType)
                }
            }.onFailure {
                if (it is CancellationException) throw it
                _uiState.update { state -> state.asError("Quick-spawn failed: ${it.message}") }
            }
        }
    }

    fun onLyricsChange(text: String) {
        _uiState.update { it.withContent { copy(lyrics = text) } }
        refreshFlowAnalysis()
        saveJob?.cancel()
        saveJob = viewModelScope.launch(ioDispatcher) {
            delay(300L)
            runCatching {
                persistLyricsNow(text)
            }.onFailure {
                if (it is CancellationException) throw it
                _uiState.update { state -> state.asError("Could not save lyrics: ${it.message}") }
            }
        }
    }

    /**
     * k8: the debounced persist body, shared by the 300 ms save job and
     * the [onCleared] flush. Counts syllables, updates the UI counts,
     * and replaces the lyric rows in Room. Throws on failure; callers
     * map it to the error banner, except onCleared, which swallows it —
     * there is no UI left to show it to.
     */
    private suspend fun persistLyricsNow(text: String) {
        val count = countSyllables(text)
        coroutineContext.ensureActive()
        _uiState.update { it.withContent { copy(syllableCount = count.total, estimatedWords = count.estimatedWords) } }
        // Preserve blank lines: they are verse/stanza breaks, not noise.
        // Trailing blank lines are just a trailing newline, not a
        // verse: drop them, and treat blank-only text as zero lines
        // (SW-j7: "" used to persist one phantom empty row).
        val lines = text.lines().dropLastWhile { it.isBlank() }.mapIndexed { index, line ->
                LyricLineEntity(
                    mapId = mapId,
                    lineOrder = index,
                    text = line,
                    syllableCount = countSyllables(line).total,
                )
        }
        coroutineContext.ensureActive()
        dao.replaceLyrics(mapId, lines)
    }

    fun setBpm(bpm: Int) {
        bpmEdited = true
        app.metronome.setBpm(bpm)
        _uiState.update { it.withContent { copy(bpm = app.metronome.bpm.value) } }
        viewModelScope.launch {
            runCatching {
                bpmSaveMutex.withLock {
                    withContext(ioDispatcher) { dao.setBpm(mapId, app.metronome.bpm.value) }
                }
            }.onFailure {
                if (it is CancellationException) throw it
                _uiState.update { state -> state.asError("Could not save tempo: ${it.message}") }
            }
        }
    }

    fun tapTempo() = setBpm(app.metronome.tapTempo())

    fun toggleMetronome() {
        if (metronomeRunning.value) app.metronome.stop() else app.metronome.start()
    }

    fun selectFlowPattern(pattern: FlowPattern) {
        app.settings.saveFlowPattern(pattern)
        _uiState.update { it.withContent { copy(flowPattern = pattern) } }
        refreshFlowAnalysis()
    }

    fun cycleBeat(index: Int) {
        val beats = _uiState.value.flowPattern.beats.mapIndexed { i, count ->
            if (i == index) FlowPattern.nextTarget(count) else count
        }
        selectFlowPattern(FlowPattern("Custom", beats))
    }

    private fun refreshFlowAnalysis() {
        analysisJob?.cancel()
        val state = _uiState.value
        val line = state.lyrics.lines().lastOrNull { it.isNotBlank() }.orEmpty()
        // Clear stale pads immediately when text or targets change.
        _uiState.update { it.withContent { copy(flowLine = line, flowAnalysis = null) } }
        analysisJob = viewModelScope.launch(ioDispatcher) {
            runCatching {
                val analysis = FlowGridEngine.sliceLineToBeats(line, state.flowPattern) { countSyllables(it).total }
                ensureActive()
                _uiState.update { it.withContent { copy(flowAnalysis = analysis) } }
            }.onFailure {
                if (it is CancellationException) throw it
                _uiState.update { state -> state.asError("Could not analyze flow: ${it.message}") }
            }
        }
    }

    fun spitFlow() {
        val state = _uiState.value
        val analysis = state.flowAnalysis ?: return
        if (state.flowLine.isBlank()) return
        app.voiceInput.stopListening()
        app.voiceOutput.speakFlowBar(
            analysis.slots.map { it.textChunk to FlowGridEngine.computeBeatRate(it.targetSyllables, state.bpm) },
            state.bpm,
        )
    }

    fun stopSpeech() = app.voiceOutput.stop()

    fun stopPocket() {
        app.metronome.stop()
        app.voiceInput.stopListening()
        app.voiceOutput.stop()
    }

    override fun onCleared() {
        // k8: flush a lyric edit still inside its 300 ms debounce window
        // instead of dropping it when the ViewModel goes away. The pending
        // job is cancelled first so the flush is the only writer
        // (replaceLyrics is @Transaction, so a half-run job is atomic
        // either way). The process-death-inside-300-ms window remains —
        // the debounce is deliberate, see onLyricsChange — this covers
        // navigation-away. The write is one small lyric set on IO; the
        // Main thread blocks only for its duration.
        val pending = saveJob?.isActive == true
        saveJob?.cancel()
        if (pending) {
            runBlocking(ioDispatcher) {
                runCatching { persistLyricsNow(_uiState.value.lyrics) }
            }
        }
        stopPocket()
        super.onCleared()
    }

    // PF-3: one bulk syllable-count query for the whole lyric instead of
    // one full lookupDossier per word (the old per-word lambda).
    private fun countSyllables(text: String) =
        LyricSyllableCounter.countBulk(text) { lexicon.lookupSyllableCounts(it) }
}

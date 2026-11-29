package com.sovereign.lexiforge.ui.mindmap

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.studio.LyricLineEntity
import com.sovereign.lexiforge.data.studio.MapEdgeEntity
import com.sovereign.lexiforge.data.studio.MapNodeEntity
import com.sovereign.lexiforge.data.studio.MindMapEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Activity-scoped owner of the studio map, node positions and the lyric scratchpad. */
class StudioViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LexiForgeApp
    private val dao = app.studioDb.studioDao()
    private val lexicon: LexiconRepository = app.lexiconRepo
    private val mapId = 1L

    data class UiState(
        val draftWord: String = "",
        val nodes: List<MapNodeEntity> = emptyList(),
        val edges: List<MapEdgeEntity> = emptyList(),
        val lyrics: String = "",
        val quickSpawnTarget: MapNodeEntity? = null,
        val isLoading: Boolean = true,
        val error: String? = null,
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private var saveJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                if (dao.getMap(mapId) == null) {
                    dao.upsertMap(MindMapEntity(id = mapId, title = "LexiForge Studio"))
                }
            }.onFailure { _uiState.update { state -> state.copy(error = "Could not open studio map: ${it.message}") } }
        }
        viewModelScope.launch {
            dao.observeNodes(mapId).collect { nodes ->
                _uiState.update { it.copy(nodes = nodes, isLoading = false) }
            }
        }
        viewModelScope.launch {
            dao.observeEdges(mapId).collect { edges -> _uiState.update { it.copy(edges = edges) } }
        }
        viewModelScope.launch {
            dao.observeLyrics(mapId).collect { lines ->
                if (lines.isNotEmpty()) {
                    val text = lines.sortedBy { it.lineOrder }.joinToString("\n") { it.text }
                    _uiState.update { it.copy(lyrics = text) }
                }
            }
        }
    }

    fun onDraftWordChange(text: String) = _uiState.update { it.copy(draftWord = text) }

    fun addNode() {
        val word = _uiState.value.draftWord.trim()
        if (word.isBlank()) return
        pinWord(word)
        _uiState.update { it.copy(draftWord = "") }
    }

    /** Pin a word from anywhere (Dossier chip, voice tool, Etymology long-press). */
    fun pinWord(word: String, nodeType: String = "rhyme") {
        if (word.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { pinInternal(word.trim().lowercase(), nodeType) }
                .onFailure { _uiState.update { state -> state.copy(error = "Could not pin node: ${it.message}") } }
        }
    }

    private suspend fun pinInternal(word: String, nodeType: String) {
        if (dao.getMap(mapId) == null) {
            dao.upsertMap(MindMapEntity(id = mapId, title = "LexiForge Studio"))
        }
        val seed = dao.getSeedNode(mapId)
        if (seed == null) {
            dao.upsertNode(MapNodeEntity(mapId = mapId, label = word, x = 360f, y = 440f, nodeType = "seed"))
            return
        }
        val nodeId = dao.upsertNode(
            MapNodeEntity(
                mapId = mapId, label = word,
                x = (120..600).random().toFloat(), y = (180..700).random().toFloat(),
                nodeType = nodeType,
            )
        )
        dao.upsertEdge(
            MapEdgeEntity(
                mapId = mapId, srcNodeId = seed.id, dstNodeId = nodeId,
                edgeType = nodeType, label = word,
            )
        )
    }

    fun moveNode(nodeId: Long, x: Float, y: Float) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { dao.updateNodePosition(nodeId, x, y) }
                .onFailure { _uiState.update { state -> state.copy(error = "Could not move node: ${it.message}") } }
        }
    }

    fun deleteNode(nodeId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                dao.deleteEdgesForNode(nodeId)
                dao.deleteNode(nodeId)
            }.onFailure { _uiState.update { state -> state.copy(error = "Could not delete node: ${it.message}") } }
        }
    }

    fun requestQuickSpawn(node: MapNodeEntity) = _uiState.update { it.copy(quickSpawnTarget = node) }
    fun dismissQuickSpawn() = _uiState.update { it.copy(quickSpawnTarget = null) }

    /** Grounded radial quick-spawn: all added words come from lexicon.db. */
    fun quickSpawn(kind: String) {
        val target = _uiState.value.quickSpawnTarget
        val source = (target?.label ?: _uiState.value.nodes.lastOrNull()?.label ?: "melancholy").lowercase()
        _uiState.update { it.copy(quickSpawnTarget = null) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val words = when (kind) {
                    "+ Rhymes" -> lexicon.findRhymes(source, limit = 6).map { it.lemma }
                    "+ Synonyms" -> lexicon.lookupDossier(source)?.let { dossier ->
                        lexicon.getOntology(dossier.id, "SYN").map { it.lemma }
                    } ?: emptyList()
                    "+ Root Cousins" -> lexicon.lookupDossier(source)?.let { dossier ->
                        lexicon.traceEtymology(dossier.id)
                            .flatMap { lexicon.findRootCousins(it.id) }
                            .map { it.lemma }
                            .distinct()
                    } ?: emptyList()
                    else -> emptyList()
                }
                words.distinct().filter { it.lowercase() != source }.take(6).forEach {
                    pinInternal(it.lowercase(), kind.trimStart('+', ' ').lowercase())
                }
            }.onFailure { _uiState.update { state -> state.copy(error = "Quick-spawn failed: ${it.message}") } }
        }
    }

    fun onLyricsChange(text: String) {
        _uiState.update { it.copy(lyrics = text) }
        saveJob?.cancel()
        saveJob = viewModelScope.launch(Dispatchers.IO) {
            delay(300L)
            runCatching {
                dao.clearLyrics(mapId)
                text.lines().filter { it.isNotBlank() }.forEachIndexed { index, line ->
                    dao.upsertLyricLine(
                        LyricLineEntity(
                            mapId = mapId,
                            lineOrder = index,
                            text = line,
                            syllableCount = line.split(Regex("\\s+")).count { it.isNotBlank() },
                        )
                    )
                }
            }.onFailure { _uiState.update { state -> state.copy(error = "Could not save lyrics: ${it.message}") } }
        }
    }
}

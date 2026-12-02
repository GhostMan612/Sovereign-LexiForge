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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale

enum class QuickSpawnAction(val label: String, val branchType: String) {
    RHYMES("+ Rhymes", "rhymes"),
    SYNONYMS("+ Synonyms", "synonyms"),
    ROOT_COUSINS("+ Root Cousins", "root cousins"),
}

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
        val syllableCount: Int = 0,
        val estimatedWords: Int = 0,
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
                if (saveJob?.isActive != true) {
                    val text = lines.sortedBy { it.lineOrder }.joinToString("\n") { it.text }
                    val count = withContext(Dispatchers.IO) { countSyllables(text) }
                    if (saveJob?.isActive != true) _uiState.update {
                        it.copy(lyrics = text, syllableCount = count.total, estimatedWords = count.estimatedWords)
                    }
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
            runCatching { pinInternal(word.trim().lowercase(Locale.ROOT), nodeType) }
                .onFailure { _uiState.update { state -> state.copy(error = "Could not pin node: ${it.message}") } }
        }
    }

    private suspend fun pinInternal(word: String, nodeType: String) {
        dao.pinWord(mapId, word, nodeType)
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
                dao.deleteNodeWithEdges(nodeId)
            }.onFailure { _uiState.update { state -> state.copy(error = "Could not delete node: ${it.message}") } }
        }
    }

    fun requestQuickSpawn(node: MapNodeEntity) = _uiState.update { it.copy(quickSpawnTarget = node) }
    fun dismissQuickSpawn() = _uiState.update { it.copy(quickSpawnTarget = null) }

    /** Grounded radial quick-spawn: all added words come from lexicon.db. */
    fun quickSpawn(action: QuickSpawnAction) {
        val target = _uiState.value.quickSpawnTarget
        val source = (target?.label ?: _uiState.value.nodes.lastOrNull()?.label ?: "melancholy").lowercase(Locale.ROOT)
        _uiState.update { it.copy(quickSpawnTarget = null) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val words = when (action) {
                    QuickSpawnAction.RHYMES -> lexicon.findRhymes(source, limit = 6).map { it.lemma }
                    QuickSpawnAction.SYNONYMS -> lexicon.lookupDossier(source)?.let { dossier ->
                        lexicon.getOntology(dossier.id, "SYN").map { it.lemma }
                    } ?: emptyList()
                    QuickSpawnAction.ROOT_COUSINS -> lexicon.lookupDossier(source)?.let { dossier ->
                        lexicon.traceEtymology(dossier.id)
                            .flatMap { lexicon.findRootCousins(it.id) }
                            .map { it.lemma }
                            .distinct()
                    } ?: emptyList()
                }
                words.distinct().filter { it.lowercase(Locale.ROOT) != source }.take(6).forEach {
                    pinInternal(it.lowercase(Locale.ROOT), action.branchType)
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
                val count = countSyllables(text)
                ensureActive()
                _uiState.update { it.copy(syllableCount = count.total, estimatedWords = count.estimatedWords) }
                val lines = text.lines().filter { it.isNotBlank() }.mapIndexed { index, line ->
                        LyricLineEntity(
                            mapId = mapId,
                            lineOrder = index,
                            text = line,
                            syllableCount = countSyllables(line).total,
                        )
                }
                ensureActive()
                dao.replaceLyrics(mapId, lines)
            }.onFailure {
                if (it is CancellationException) throw it
                _uiState.update { state -> state.copy(error = "Could not save lyrics: ${it.message}") }
            }
        }
    }

    private fun countSyllables(text: String) =
        LyricSyllableCounter.count(text) { lexicon.lookupDossier(it)?.syllableCount }
}

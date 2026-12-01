package com.sovereign.lexiforge.ui.etymology

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Loads the recursive ancestor chain for a seed word and manages bloomed descendant cousins. */
class EtymologyViewModel(application: Application) : AndroidViewModel(application) {
    private val lexicon = (application as LexiForgeApp).lexiconRepo

    data class UiState(
        val seedWord: String = "melancholy",
        val nodes: List<EtymologyNode> = emptyList(),
        val bloomedCousins: Map<Long, List<EtymologyNode>> = emptyMap(),
        val selectedNode: EtymologyNode? = null,
        val isLoading: Boolean = false,
        val error: String? = null,
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()
    private var loadJob: Job? = null
    private var bloomJob: Job? = null

    /** Ancestor node id -> modern English words descended from it. */
    val bloomedCousins: StateFlow<Map<Long, List<EtymologyNode>>> = uiState
        .map { it.bloomedCousins }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    init {
        load("melancholy")
    }

    fun load(seedWord: String) {
        loadJob?.cancel()
        bloomJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    seedWord = seedWord,
                    nodes = emptyList(),
                    bloomedCousins = emptyMap(),
                    selectedNode = null,
                    isLoading = true,
                    error = null,
                )
            }
            val dossier = withContext(Dispatchers.IO) { runCatching { lexicon.lookupDossier(seedWord) }.getOrNull() }
            ensureActive()
            if (dossier == null) {
                _uiState.update {
                    it.copy(isLoading = false, error = "$seedWord has no etymology entry in the local lexicon.")
                }
                return@launch
            }
            val nodes = withContext(Dispatchers.IO) { runCatching { lexicon.traceEtymology(dossier.id) }.getOrDefault(emptyList()) }
            ensureActive()
            _uiState.update { it.copy(seedWord = dossier.lemma, nodes = nodes, isLoading = false) }
        }
    }

    fun select(node: EtymologyNode) = _uiState.update { it.copy(selectedNode = node) }

    /** Tap an ancestor to expand/collapse its modern English descendants. */
    fun toggleBloom(node: EtymologyNode) {
        _uiState.update { it.copy(selectedNode = node) }
        if (_uiState.value.bloomedCousins.containsKey(node.id)) {
            _uiState.update { it.copy(bloomedCousins = it.bloomedCousins - node.id) }
            return
        }
        bloomJob?.cancel()
        bloomJob = viewModelScope.launch {
            val cousins = withContext(Dispatchers.IO) { runCatching { lexicon.findRootCousins(node.id) }.getOrDefault(emptyList()) }
            ensureActive()
            _uiState.update { it.copy(bloomedCousins = it.bloomedCousins + (node.id to cousins)) }
        }
    }
}

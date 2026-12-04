package com.sovereign.lexiforge.ui.etymology

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import kotlinx.coroutines.CoroutineDispatcher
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
import java.util.Locale

/** Loads the recursive ancestor chain for a seed word and manages bloomed descendant cousins. */
class EtymologyViewModel internal constructor(
    application: Application,
    private val lexicon: LexiconRepository,
    private val ioDispatcher: CoroutineDispatcher,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application, (application as LexiForgeApp).lexiconRepo, Dispatchers.IO,
    )

    data class UiState(
        val seedWord: String = "",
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
    private var activeWord: String? = null

    /** Ancestor node id -> modern English words descended from it. */
    val bloomedCousins: StateFlow<Map<Long, List<EtymologyNode>>> = uiState
        .map { it.bloomedCousins }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Only a new Dossier lemma replaces an explicit Root Map / voice selection. */
    fun syncActiveWord(lemma: String?) {
        val word = lemma?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return
        if (word == activeWord) return
        activeWord = word
        if (!_uiState.value.seedWord.equals(word, ignoreCase = true)) load(word)
    }

    fun load(seedWord: String) {
        val word = seedWord.trim().lowercase(Locale.ROOT)
        if (word.isEmpty()) return
        loadJob?.cancel()
        bloomJob?.cancel()
        _uiState.update {
            it.copy(
                seedWord = word,
                nodes = emptyList(),
                bloomedCousins = emptyMap(),
                selectedNode = null,
                isLoading = true,
                error = null,
            )
        }
        loadJob = viewModelScope.launch {
            val dossier = withContext(ioDispatcher) { runCatching { lexicon.lookupDossier(word) }.getOrNull() }
            ensureActive()
            if (dossier == null) {
                _uiState.update {
                    it.copy(isLoading = false, error = "$word has no etymology entry in the local lexicon.")
                }
                return@launch
            }
            val nodes = withContext(ioDispatcher) { runCatching { lexicon.traceEtymology(dossier.id) }.getOrDefault(emptyList()) }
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
            val cousins = withContext(ioDispatcher) { runCatching { lexicon.findRootCousins(node.id) }.getOrDefault(emptyList()) }
            ensureActive()
            _uiState.update { it.copy(bloomedCousins = it.bloomedCousins + (node.id to cousins)) }
        }
    }
}

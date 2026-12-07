// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.etymology
import androidx.compose.runtime.Immutable

import android.app.Application
import androidx.annotation.Keep
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

/** Loads the recursive ancestor chain for a seed word and manages bloomed descendant cousins. */
@Keep
class EtymologyViewModel internal constructor(
    application: Application,
    private val lexicon: LexiconRepository,
    private val ioDispatcher: CoroutineDispatcher,
    // P4: restores the seed word + selection + blooms after process death.
    // Null in unit tests that construct the VM directly (cold-start path).
    private val savedStateHandle: SavedStateHandle? = null,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application, (application as LexiForgeApp).lexiconRepo, Dispatchers.IO,
    )

    // P4: SavedStateViewModelFactory prefers the (Application,
    // SavedStateHandle) constructor for AndroidViewModel subclasses.
    constructor(application: Application, savedStateHandle: SavedStateHandle) : this(
        application, (application as LexiForgeApp).lexiconRepo, Dispatchers.IO,
        savedStateHandle = savedStateHandle,
    )

    companion object {
        /** P4: SavedStateHandle key for the seed word. */
        const val SEED_WORD_KEY = "etymology_seed_word"
        /** P4: SavedStateHandle key for the selected node id. */
        const val SELECTED_NODE_ID_KEY = "etymology_selected_node_id"
        /** P4: SavedStateHandle key for the bloomed node ids (LongArray). */
        const val BLOOMED_NODE_IDS_KEY = "etymology_bloomed_node_ids"
    }

    // P4: pending restore, consumed by applyPendingRestore once the seed's
    // nodes have loaded. A later user-triggered load of a different word
    // cannot apply the stale selection — the guard checks the loaded word.
    private var pendingSeedWord: String? = null
    private var pendingSelectedNodeId: Long? = null
    private var pendingBloomedNodeIds: Set<Long> = emptySet()

@Immutable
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
    /** Word the Root Map is currently showing, set by every load() (M8). */
    private var activeWord: String? = null

    init {
        // P4: restore the seed word; the selection and blooms apply once
        // its nodes have loaded (applyPendingRestore, in load()).
        pendingSeedWord = savedStateHandle?.get<String>(SEED_WORD_KEY)?.trim()
            ?.takeIf { it.isNotBlank() }
        pendingSelectedNodeId = savedStateHandle?.get<Long>(SELECTED_NODE_ID_KEY)
        pendingBloomedNodeIds = savedStateHandle?.get<LongArray>(BLOOMED_NODE_IDS_KEY)
            ?.toSet() ?: emptySet()
        pendingSeedWord?.let { load(it) }
    }

    /**
     * Follows the Dossier lemma whenever it differs from the word the Root Map
     * is showing. NOTE: this deliberately does NOT dedup on the last synced
     * lemma. The audit's literal fix direction ("set activeWord in load()")
     * is only half the story: with load() recording the displayed word, a
     * dedup on the last synced lemma would still swallow the re-select that
     * follows a voice override whose intermediate lemma was never observed
     * (failed/cancelled dossier load), and a dedup on activeWord alone breaks
     * the old "explicit selection survives" test. The "unchanged dossier
     * emissions never reload" protection now lives at the call site:
     * MainActivity only calls this when the dossier lemma or the selected
     * word changes, so a passive re-emission never reaches it.
     */
    fun syncActiveWord(lemma: String?) {
        val word = lemma?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return
        if (word == activeWord) return
        load(word)
    }

    fun load(seedWord: String) {
        val word = seedWord.trim().lowercase(Locale.ROOT)
        if (word.isEmpty()) return
        activeWord = word
        // P4: persist the seed so process death restores the Root Map.
        savedStateHandle?.set(SEED_WORD_KEY, word)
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
            val dossier = try {
                withContext(ioDispatcher) { lexicon.lookupDossier(word) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            ensureActive()
            if (dossier == null) {
                _uiState.update {
                    it.copy(isLoading = false, error = "$word has no etymology entry in the local lexicon.")
                }
                return@launch
            }
            val nodes = try {
                withContext(ioDispatcher) { lexicon.traceEtymology(dossier.id) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
            ensureActive()
            _uiState.update { it.copy(seedWord = dossier.lemma, nodes = nodes, isLoading = false) }
            applyPendingRestore(word, nodes)
        }
    }

    /**
     * P4: applies the process-death restore once the seed's nodes have
     * loaded. Only fires when the loaded word is the pending seed — a later
     * user-triggered load of a different word leaves the pending restore in
     * place until that seed loads again.
     */
    private fun applyPendingRestore(loadedWord: String, nodes: List<EtymologyNode>) {
        if (loadedWord != pendingSeedWord) return
        val selectedId = pendingSelectedNodeId
        val bloomedIds = pendingBloomedNodeIds
        pendingSeedWord = null
        pendingSelectedNodeId = null
        pendingBloomedNodeIds = emptySet()
        val selected = selectedId?.let { id -> nodes.firstOrNull { it.id == id } }
        selected?.let {
            _uiState.update { state -> state.copy(selectedNode = it) }
            saveSelection()
        }
        bloomedIds.forEach { id -> nodes.firstOrNull { it.id == id }?.let { bloom(it) } }
    }

    /** P4: persists the selected node id (null clears it). */
    private fun saveSelection() {
        val id = _uiState.value.selectedNode?.id
        if (id == null) savedStateHandle?.remove<Long>(SELECTED_NODE_ID_KEY)
        else savedStateHandle?.set(SELECTED_NODE_ID_KEY, id)
    }

    /** P4: persists the bloomed node ids. */
    private fun saveBloomedIds() {
        savedStateHandle?.set(BLOOMED_NODE_IDS_KEY, _uiState.value.bloomedCousins.keys.toLongArray())
    }

    fun select(node: EtymologyNode) {
        _uiState.update { it.copy(selectedNode = node) }
        // P4: persist the selection so process death restores it.
        saveSelection()
    }

    /** Tap an ancestor to expand/collapse its modern English descendants. */
    fun toggleBloom(node: EtymologyNode) {
        _uiState.update { it.copy(selectedNode = node) }
        saveSelection()
        if (_uiState.value.bloomedCousins.containsKey(node.id)) {
            _uiState.update { it.copy(bloomedCousins = it.bloomedCousins - node.id) }
            saveBloomedIds()
            return
        }
        bloom(node)
    }

    /** Loads a node's cousins and records the bloom (shared by toggle + P4 restore). */
    private fun bloom(node: EtymologyNode) {
        bloomJob?.cancel()
        bloomJob = viewModelScope.launch {
            val cousins = try {
                withContext(ioDispatcher) { lexicon.findRootCousins(node.id) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
            ensureActive()
            _uiState.update { it.copy(bloomedCousins = it.bloomedCousins + (node.id to cousins)) }
            saveBloomedIds()
        }
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.etymology
import androidx.compose.runtime.Immutable

import android.app.Application
import androidx.annotation.Keep
import androidx.lifecycle.AndroidViewModel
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
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application, (application as LexiForgeApp).lexiconRepo, Dispatchers.IO,
    )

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
            val cousins = try {
                withContext(ioDispatcher) { lexicon.findRootCousins(node.id) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
            ensureActive()
            _uiState.update { it.copy(bloomedCousins = it.bloomedCousins + (node.id to cousins)) }
        }
    }
}

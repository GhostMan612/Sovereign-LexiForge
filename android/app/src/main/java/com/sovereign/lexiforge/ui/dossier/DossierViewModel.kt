package com.sovereign.lexiforge.ui.dossier

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.data.lexicon.OntologyNeighbor
import com.sovereign.lexiforge.data.lexicon.RhymeMatch
import com.sovereign.lexiforge.data.lexicon.WordDossier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Owns the search field, the dossier and all of its grounded companion data. */
@OptIn(FlowPreview::class)
class DossierViewModel(application: Application) : AndroidViewModel(application) {
    private val lexicon = (application as LexiForgeApp).lexiconRepo

    data class UiState(
        val query: String = "melancholy",
        val word: String = "melancholy",
        val dossier: WordDossier? = null,
        val rhymes: List<RhymeMatch> = emptyList(),
        val ontology: List<OntologyNeighbor> = emptyList(),
        val relation: String = "SYN",
        val isLoading: Boolean = false,
        val error: String? = null,
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _query = MutableStateFlow("melancholy")
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            _query.debounce(200L)
                .filter { it.isNotBlank() }
                .map { it.trim() }
                .distinctUntilChanged()
                .collect { load(it) }
        }
    }

    fun onQueryChange(text: String) {
        _query.value = text
        _uiState.update { it.copy(query = text) }
    }

    /** Pick a word from a chip, the mind map, or the voice orb. */
    fun selectWord(word: String) {
        val trimmed = word.trim().lowercase(Locale.ROOT)
        _query.value = trimmed
        _uiState.update { it.copy(query = trimmed, word = trimmed) }
        load(trimmed)
    }

    fun setRelation(relation: String) {
        _uiState.update { it.copy(relation = relation) }
        val lemma = _uiState.value.dossier?.lemma ?: _uiState.value.word
        load(lemma)
    }

    private fun load(word: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val dossier = withContext(Dispatchers.IO) { runCatching { lexicon.lookupDossier(word) }.getOrNull() }
            ensureActive()
            if (dossier == null) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        dossier = null,
                        rhymes = emptyList(),
                        ontology = emptyList(),
                        error = "$word was not found in the local lexicon.",
                    )
                }
                return@launch
            }
            val relation = _uiState.value.relation
            val rhymes = withContext(Dispatchers.IO) {
                runCatching { lexicon.findRhymes(dossier.lemma, syllables = dossier.syllableCount, limit = 24) }
                    .getOrDefault(emptyList())
            }
            val ontology = withContext(Dispatchers.IO) {
                runCatching { lexicon.getOntology(dossier.id, relation) }.getOrDefault(emptyList())
            }
            ensureActive()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    word = dossier.lemma,
                    dossier = dossier,
                    rhymes = rhymes,
                    ontology = ontology,
                    error = null,
                )
            }
        }
    }
}

package com.sovereign.lexiforge.ui.dossier

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.OntologyNeighbor
import com.sovereign.lexiforge.data.lexicon.RhymeMatch
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale

/** Owns the search field, the dossier and all of its grounded companion data. */
@OptIn(FlowPreview::class)
class DossierViewModel internal constructor(
    application: Application,
    private val lexicon: LexiconRepository,
    private val ioDispatcher: CoroutineDispatcher,
    private val epochDayProvider: () -> Long,
    private val voiceOutput: VoiceOutputEngine? = null,
    private val isAutoReadEnabled: () -> Boolean = { false },
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application = application,
        lexicon = (application as LexiForgeApp).lexiconRepo,
        ioDispatcher = Dispatchers.IO,
        epochDayProvider = { LocalDate.now().toEpochDay() },
        voiceOutput = (application as LexiForgeApp).voiceOutput,
        isAutoReadEnabled = { (application as LexiForgeApp).settings.isAutoReadAfterSearchEnabled() },
    )

    data class UiState(
        val query: String = "",
        val word: String = "",
        val isWordOfTheDay: Boolean = true,
        val dossier: WordDossier? = null,
        val rhymes: List<RhymeMatch> = emptyList(),
        val ontology: List<OntologyNeighbor> = emptyList(),
        val relation: String = "SYN",
        val isLoading: Boolean = false,
        val error: String? = null,
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _query = MutableStateFlow("")
    private var loadJob: Job? = null

    init {
        loadWordOfTheDay()
        viewModelScope.launch {
            _query.debounce(200L)
                .map { it.trim() }
                .collect { trimmed ->
                    val current = _uiState.value
                    if (trimmed.isEmpty()) {
                        if (!current.isWordOfTheDay || (!current.isLoading && current.dossier == null)) {
                            loadWordOfTheDay()
                        }
                    } else if (
                        current.isWordOfTheDay ||
                        !current.word.equals(trimmed, ignoreCase = true) ||
                        (!current.isLoading && current.dossier == null && current.error == null)
                    ) {
                        load(trimmed, isWordOfTheDay = false, triggerAutoRead = true)
                    }
                }
        }
    }

    fun onQueryChange(text: String) {
        voiceOutput?.stop()
        _query.value = text
        _uiState.update { it.copy(query = text) }
    }

    /** Clears the search box, stops playback, and returns to the Word of the Day home view. */
    fun clearQuery() {
        voiceOutput?.stop()
        _query.value = ""
        _uiState.update { it.copy(query = "", isWordOfTheDay = true, error = null) }
        loadWordOfTheDay()
    }

    /** Pick a word from a chip, the mind map, or the voice orb. */
    fun selectWord(word: String, allowAutoRead: Boolean = true) {
        val trimmed = word.trim().lowercase(Locale.ROOT)
        if (trimmed.isEmpty()) {
            clearQuery()
            return
        }
        if (allowAutoRead) {
            voiceOutput?.stop()
        }
        _query.value = trimmed
        _uiState.update { it.copy(query = trimmed, word = trimmed, isWordOfTheDay = false, error = null) }
        load(trimmed, isWordOfTheDay = false, triggerAutoRead = allowAutoRead)
    }

    fun setRelation(relation: String) {
        _uiState.update { it.copy(relation = relation) }
        val lemma = _uiState.value.dossier?.lemma ?: _uiState.value.word
        if (lemma.isNotBlank()) {
            load(lemma, isWordOfTheDay = _uiState.value.isWordOfTheDay, triggerAutoRead = false)
        }
    }

    private fun loadWordOfTheDay() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, isWordOfTheDay = true, error = null) }
            val daily = withContext(ioDispatcher) {
                runCatching { lexicon.wordOfTheDay(epochDayProvider()) }.getOrNull()
            }
            ensureActive()
            if (daily.isNullOrBlank()) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isWordOfTheDay = true,
                        dossier = null,
                        rhymes = emptyList(),
                        ontology = emptyList(),
                        error = null,
                    )
                }
                return@launch
            }
            loadDossierIntoState(daily, isWordOfTheDay = true, triggerAutoRead = false)
        }
    }

    private fun load(word: String, isWordOfTheDay: Boolean, triggerAutoRead: Boolean) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, word = word, isWordOfTheDay = isWordOfTheDay, error = null) }
            loadDossierIntoState(word, isWordOfTheDay = isWordOfTheDay, triggerAutoRead = triggerAutoRead)
        }
    }

    private suspend fun loadDossierIntoState(
        word: String,
        isWordOfTheDay: Boolean,
        triggerAutoRead: Boolean,
    ) {
        val dossier = withContext(ioDispatcher) { runCatching { lexicon.lookupDossier(word) }.getOrNull() }
        kotlin.coroutines.coroutineContext.ensureActive()
        if (dossier == null) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    word = word,
                    isWordOfTheDay = isWordOfTheDay,
                    dossier = null,
                    rhymes = emptyList(),
                    ontology = emptyList(),
                    error = if (isWordOfTheDay) null else "$word was not found in the local lexicon.",
                )
            }
            return
        }
        val relation = _uiState.value.relation
        val rhymes = withContext(ioDispatcher) {
            runCatching { lexicon.findRhymes(dossier.lemma, syllables = dossier.syllableCount, limit = 24) }
                .getOrDefault(emptyList())
        }
        val ontology = withContext(ioDispatcher) {
            runCatching { lexicon.getOntology(dossier.id, relation) }.getOrDefault(emptyList())
        }
        kotlin.coroutines.coroutineContext.ensureActive()
        _uiState.update {
            it.copy(
                isLoading = false,
                word = dossier.lemma,
                isWordOfTheDay = isWordOfTheDay,
                dossier = dossier,
                rhymes = rhymes,
                ontology = ontology,
                error = null,
            )
        }
        if (!isWordOfTheDay && triggerAutoRead && isAutoReadEnabled() && voiceOutput?.isSpeaking?.value != true) {
            // Skip while the orb is speaking: the dossier load is async, so an
            // orb turn can start mid-load and this auto-read would cut it off
            // (enqueue stops anything in flight).
            voiceOutput?.speakCadence(DossierSpeechFormatter.formatOverview(dossier, maxSenses = 2))
        }
    }
}

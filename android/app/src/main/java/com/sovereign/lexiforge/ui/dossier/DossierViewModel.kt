// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.dossier

import android.app.Application
import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.OntologyNeighbor
import com.sovereign.lexiforge.data.lexicon.RhymeMatch
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.util.PerfTrace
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
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale

/** Owns the search field, the dossier and all of its grounded companion data. */
@OptIn(FlowPreview::class)
@Keep
class DossierViewModel internal constructor(
    application: Application,
    private val lexicon: LexiconRepository,
    private val ioDispatcher: CoroutineDispatcher,
    private val epochDayProvider: () -> Long,
    private val voiceOutput: VoiceOutputEngine? = null,
    private val isAutoReadEnabled: () -> Boolean = { false },
    // P4: restores the last viewed word after process death. Null in unit
    // tests that construct the VM directly (defaults to WOTD).
    private val savedStateHandle: SavedStateHandle? = null,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application = application,
        lexicon = (application as LexiForgeApp).lexiconRepo,
        ioDispatcher = Dispatchers.IO,
        epochDayProvider = { LocalDate.now().toEpochDay() },
        voiceOutput = (application as LexiForgeApp).voiceOutput,
        isAutoReadEnabled = { (application as LexiForgeApp).settings.isAutoReadAfterSearchEnabled() },
    )

    // P4: SavedStateViewModelFactory prefers the (Application,
    // SavedStateHandle) constructor for AndroidViewModel subclasses.
    constructor(application: Application, savedStateHandle: SavedStateHandle) : this(
        application = application,
        lexicon = (application as LexiForgeApp).lexiconRepo,
        ioDispatcher = Dispatchers.IO,
        epochDayProvider = { LocalDate.now().toEpochDay() },
        voiceOutput = (application as LexiForgeApp).voiceOutput,
        isAutoReadEnabled = { (application as LexiForgeApp).settings.isAutoReadAfterSearchEnabled() },
        savedStateHandle = savedStateHandle,
    )

    companion object {
        /** Chips shown when a typed query misses exact lookup and reverseSearch hits. */
        private const val REVERSE_MATCH_LIMIT = 8

        /** P4: SavedStateHandle key for the last viewed (non-WOTD) word. */
        const val SAVED_WORD_KEY = "dossier_word"
    }

    @Immutable
    data class UiState(
        val query: String = "",
        val word: String = "",
        val isWordOfTheDay: Boolean = true,
        val dossier: WordDossier? = null,
        val rhymes: List<RhymeMatch> = emptyList(),
        val ontology: List<OntologyNeighbor> = emptyList(),
        /** Lemmas from the reverse-search fallback when the exact lookup misses. */
        val reverseMatches: List<String> = emptyList(),
        val relation: String = "SYN",
        val isLoading: Boolean = false,
        val error: String? = null,
        /** Non-fatal note when rhymes/related words failed to load while the dossier itself did. */
        val companionNote: String? = null,
        /** Non-null when the installed lexicon is the bundled starter seed. */
        val starterSeedWords: Int? = null,
        /**
         * Non-null when the installed lexicon was quarantined and the seed
         * restored (SW-J1/SW-k1). Shown in the starter-seed banner with the
         * re-download path via Settings; cleared by [DossierViewModel.dismissQuarantineNotice].
         */
        val quarantineNotice: String? = null,
        /** Latest TTS failure (locale/focus), shown instead of silently swallowing taps. */
        val ttsError: String? = null,
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _query = MutableStateFlow("")
    private var loadJob: Job? = null

    init {
        voiceOutput?.let { output ->
            viewModelScope.launch {
                output.ttsError.collect { message ->
                    _uiState.update { it.copy(ttsError = message) }
                }
            }
        }
        // P4: restore-before-WOTD — a saved word replaces the cold-start Word
        // of the Day, and isWordOfTheDay=false keeps the query-debounce
        // collector below from reloading WOTD over it.
        val savedWord = savedStateHandle?.get<String>(SAVED_WORD_KEY)?.trim()
            ?.takeIf { it.isNotBlank() }
        if (savedWord != null) load(savedWord, isWordOfTheDay = false, triggerAutoRead = false) else loadWordOfTheDay()
        viewModelScope.launch {
            // P4: drop(1) skips the StateFlow's initial "" replay. Without it
            // the empty branch below would reload WOTD over a restored word
            // (restored state has isWordOfTheDay=false, so the
            // "!current.isWordOfTheDay" guard fires). A real user-clear still
            // reaches the branch as a later "" emission and restores WOTD.
            _query.drop(1).debounce(200L)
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
        _uiState.update { it.copy(query = "", isWordOfTheDay = true, error = null, reverseMatches = emptyList()) }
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
        _uiState.update { it.copy(query = trimmed, word = trimmed, isWordOfTheDay = false, error = null, reverseMatches = emptyList()) }
        load(trimmed, isWordOfTheDay = false, triggerAutoRead = allowAutoRead)
    }

    fun setRelation(relation: String) {
        _uiState.update { it.copy(relation = relation) }
        val lemma = _uiState.value.dossier?.lemma ?: _uiState.value.word
        if (lemma.isNotBlank()) {
            load(lemma, isWordOfTheDay = _uiState.value.isWordOfTheDay, triggerAutoRead = false)
        }
    }

    private suspend fun currentStarterSeedWords(): Int? = try {
        withContext(ioDispatcher) { lexicon.starterSeedWordCount()?.toInt() }
    } catch (error: kotlinx.coroutines.CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    /**
     * SW-J1/SW-k1: the pending quarantine notice, if the installed lexicon
     * was set aside and the seed restored. A plain volatile read on the
     * repository, so it is safe to call from the state-update sites below
     * alongside [currentStarterSeedWords]. Returns null when there is no
     * pending notice (never quarantined, dismissed, or already repaired by
     * a fresh download).
     */
    private fun currentQuarantineNotice(): String? =
        lexicon.peekQuarantineNotice()?.userMessage()

    /** Dismisses the quarantine notice for this session (the quarantined file itself is deleted on the next successful re-download). */
    fun dismissQuarantineNotice() {
        lexicon.clearQuarantineNotice()
        _uiState.update { it.copy(quarantineNotice = null) }
    }

    private fun loadWordOfTheDay() {
        // P4: WOTD is the default view — drop any saved word so the next
        // cold start (or a clearQuery) shows the new Word of the Day.
        savedStateHandle?.remove<String>(SAVED_WORD_KEY)
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, isWordOfTheDay = true, error = null, reverseMatches = emptyList()) }
            val dailyOutcome = try {
                withContext(ioDispatcher) { lexicon.wordOfTheDay(epochDayProvider()) }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                val seedWords = currentStarterSeedWords()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isWordOfTheDay = true,
                        dossier = null,
                        rhymes = emptyList(),
                        ontology = emptyList(),
                        reverseMatches = emptyList(),
                        starterSeedWords = seedWords,
                        quarantineNotice = currentQuarantineNotice(),
                        error = "Lexicon couldn't be read (${error.message ?: "unknown error"}). Re-download it in Settings.",
                    )
                }
                return@launch
            }
            ensureActive()
            if (dailyOutcome.isNullOrBlank()) {
                val seedWords = currentStarterSeedWords()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isWordOfTheDay = true,
                        dossier = null,
                        rhymes = emptyList(),
                        ontology = emptyList(),
                        reverseMatches = emptyList(),
                        starterSeedWords = seedWords,
                        quarantineNotice = currentQuarantineNotice(),
                        error = null,
                    )
                }
                return@launch
            }
            loadDossierIntoState(dailyOutcome, isWordOfTheDay = true, triggerAutoRead = false)
        }
    }

    private fun load(word: String, isWordOfTheDay: Boolean, triggerAutoRead: Boolean) {
        // P4: persist the viewed word so process death restores it; a WOTD
        // load drops the key, so the next cold start shows the new WOTD.
        if (isWordOfTheDay) savedStateHandle?.remove<String>(SAVED_WORD_KEY)
        else savedStateHandle?.set(SAVED_WORD_KEY, word)
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, word = word, isWordOfTheDay = isWordOfTheDay, error = null, companionNote = null, reverseMatches = emptyList()) }
            loadDossierIntoState(word, isWordOfTheDay = isWordOfTheDay, triggerAutoRead = triggerAutoRead)
        }
    }

    private suspend fun loadDossierIntoState(
        word: String,
        isWordOfTheDay: Boolean,
        triggerAutoRead: Boolean,
    ) {
        // A DB/schema failure must never masquerade as "word not found": keep the
        // exception path distinct from a genuine miss (null result).
        // PF-1 (PF-M1): the dossier render path is three IO-bound repo calls
        // (lookup, rhymes, ontology) plus the reverse-search fallback; each
        // gets its own slice so Perfetto shows which leg a slow render is in.
        var dossier: WordDossier? = null
        var lookupFailure: Exception? = null
        try {
            dossier = withContext(ioDispatcher) {
                PerfTrace.sectionSuspend("LexiForge.dossier.lookup") {
                    lexicon.lookupDossier(word)
                }
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            lookupFailure = error
        }
        kotlin.coroutines.coroutineContext.ensureActive()
        if (lookupFailure != null) {
            val seedWords = currentStarterSeedWords()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    word = word,
                    isWordOfTheDay = isWordOfTheDay,
                    dossier = null,
                    rhymes = emptyList(),
                    ontology = emptyList(),
                    reverseMatches = emptyList(),
                    starterSeedWords = seedWords,
                    quarantineNotice = currentQuarantineNotice(),
                    error = "Lexicon couldn't be read (${lookupFailure.message ?: "unknown error"}). Re-download it in Settings.",
                    companionNote = null,
                )
            }
            return
        }
        if (dossier == null) {
            // No exact lemma match. The search box advertises reverse-describe,
            // so fall back to reverseSearch for typed queries (never for Word of
            // the Day, which already comes from the lexicon itself) and offer
            // the top hits as selectable words. reverseSearch returns
            // (word_id, lemma) pairs, so each hit maps to a dossier via the
            // same selectWord -> lookupDossier path as every other chip.
            // A DB failure here must surface as a read error (SW-j2), never
            // as "word not found": keep the exception, don't swallow it.
            var reverseFailure: Exception? = null
            val matches = if (isWordOfTheDay) {
                emptyList()
            } else {
                withContext(ioDispatcher) {
                    PerfTrace.sectionSuspend("LexiForge.dossier.reverseSearch") {
                        try {
                            lexicon.reverseSearch(word, limit = REVERSE_MATCH_LIMIT)
                        } catch (error: kotlinx.coroutines.CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            reverseFailure = error
                            emptyList()
                        }
                    }
                }
            }
            kotlin.coroutines.coroutineContext.ensureActive()
            val seedWords = currentStarterSeedWords()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    word = word,
                    isWordOfTheDay = isWordOfTheDay,
                    dossier = null,
                    rhymes = emptyList(),
                    ontology = emptyList(),
                    starterSeedWords = seedWords,
                    quarantineNotice = currentQuarantineNotice(),
                    reverseMatches = matches.map { it.second },
                    companionNote = null,
                    // When reverse matches exist the chips carry the answer;
                    // only a total miss keeps the "not found" error. A
                    // reverse-search failure is a read error, not a miss.
                    error = when {
                        reverseFailure != null ->
                            "Lexicon couldn't be read (${reverseFailure.message ?: "unknown error"}). Re-download it in Settings."
                        isWordOfTheDay || matches.isNotEmpty() -> null
                        else -> "$word was not found in the local lexicon."
                    },
                )
            }
            return
        }
        val relation = _uiState.value.relation
        // Rhymes/ontology are companion data: a DB failure here must not
        // silently empty the sections (SW-j3). Keep the failures and note
        // them; the dossier itself still renders.
        // PF-3: rhymes and ontology are independent IO-bound companion
        // loads — run them concurrently (async/await) instead of
        // sequentially. Each leg keeps its own failure: a DB failure in
        // one still renders the other plus the dossier (SW-j3), and a
        // CancellationException still propagates out of the scope.
        val rhymesResult: Pair<List<RhymeMatch>, Exception?>
        val ontologyResult: Pair<List<OntologyNeighbor>, Exception?>
        coroutineScope {
            val rhymesDeferred = async(ioDispatcher) {
                PerfTrace.sectionSuspend("LexiForge.dossier.rhymes") {
                    try {
                        Pair(lexicon.findRhymes(dossier.lemma, syllables = dossier.syllableCount, limit = 24), null)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Pair(emptyList<RhymeMatch>(), error)
                    }
                }
            }
            val ontologyDeferred = async(ioDispatcher) {
                PerfTrace.sectionSuspend("LexiForge.dossier.ontology") {
                    try {
                        Pair(lexicon.getOntology(dossier.id, relation), null)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Pair(emptyList<OntologyNeighbor>(), error)
                    }
                }
            }
            rhymesResult = rhymesDeferred.await()
            ontologyResult = ontologyDeferred.await()
        }
        val rhymes = rhymesResult.first
        val rhymesFailure = rhymesResult.second
        val ontology = ontologyResult.first
        val ontologyFailure = ontologyResult.second
        kotlin.coroutines.coroutineContext.ensureActive()
        val seedWords = currentStarterSeedWords()
        _uiState.update {
            it.copy(
                isLoading = false,
                word = dossier.lemma,
                isWordOfTheDay = isWordOfTheDay,
                dossier = dossier,
                rhymes = rhymes,
                ontology = ontology,
                starterSeedWords = seedWords,
                quarantineNotice = currentQuarantineNotice(),
                reverseMatches = emptyList(),
                error = null,
                companionNote = when {
                    rhymesFailure != null && ontologyFailure != null ->
                        "Rhymes and related words couldn't be loaded."
                    rhymesFailure != null -> "Rhymes couldn't be loaded."
                    ontologyFailure != null -> "Related words couldn't be loaded."
                    else -> null
                },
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

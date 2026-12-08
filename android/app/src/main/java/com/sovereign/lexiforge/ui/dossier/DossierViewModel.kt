// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// W5 (REA auto-copy — design adapted from Wikipedia Android, Apache-2.0,
// wikimedia/apps-android-wikipedia @ 5e9511d, PageFragmentLoadState.kt):
// cancel the in-flight load, fetch the companion legs in parallel,
// publish the summary first, and flag offline-served content with its
// save date. LexiForge is fully offline/local, so the legs adapt: the
// "offline response" leg becomes the lexicon db_meta built_at badge, the
// "history upsert" leg is the existing SavedStateHandle last-viewed word
// (LexiForge has no history store — adding one would touch
// LexiconDatabase.kt, out of scope), there is no view-count event, and
// the WebView/HTML legs do not transfer (dossiers render in Compose).
// No Wikipedia code is copied verbatim; the load-state shape is
// re-implemented against LexiconRepository.
//
// W6 (REA auto-copy — model adapted from Wikipedia Android, Apache-2.0,
// wikimedia/apps-android-wikipedia @ 5e9511d, page/Page.kt,
// page/Section.kt): Page(title, sections, summary) + Section(id, level,
// title, anchor, text) with isLead = id == 0. LexiForge renders dossiers
// in Compose, so only the model transfers — the WebView JS bridge
// (bridge/CommunicationBridge.kt: evaluateJavascript out,
// @JavascriptInterface in) is NOT transferred; there is no WebView to
// bridge to. Sections are fixed slots (lead + etymology / meanings /
// morphemes / doublets / rhymes / ontology), all level 1 — the dossier
// is flat, Wikipedia's nesting levels do not apply.
//
// L3 (REA auto-copy — behaviour adapted from Logseq, AGPL-3.0,
// ideas-only; no Logseq code, identifiers, or verbatim text is used):
// the dossier gains Linked references (the inverse join over the stored
// ontology / etymology / doublet edges, plus user-created LINK edges
// from the fresh user lexicon store) and Unlinked mentions (FTS5
// occurrences of the lemma that do not link yet), with a per-word
// include/exclude filter persisted in that store. Backlinks are
// per-word-id with SYN-alias expansion (see LexiconRepository);
// rhymes are phonetic similarity, not references, and stay in the
// Rhymes section. The backlink legs are companion legs in the same
// coroutineScope shape as rhymes/ontology, and a failure in one is
// non-fatal via the companionNote pattern.

package com.sovereign.lexiforge.ui.dossier

import android.app.Application
import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.data.lexicon.BacklinkFilter
import com.sovereign.lexiforge.data.lexicon.BacklinkReferrer
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.OntologyNeighbor
import com.sovereign.lexiforge.data.lexicon.RhymeMatch
import com.sovereign.lexiforge.data.lexicon.UnlinkedMention
import com.sovereign.lexiforge.data.lexicon.UserEdge
import com.sovereign.lexiforge.data.lexicon.UserLexiconDao
import com.sovereign.lexiforge.data.lexicon.UserLexiconDatabase
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordId
import com.sovereign.lexiforge.data.lexicon.matchesBacklinkFilter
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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** W5: formats a lexicon db_meta `built_at` ISO-8601 instant as a short
 * local date ("7 Dec 2026") for the offline badge. Null in, null out;
 * unparseable input yields null rather than a crash. [zone] is exposed
 * for tests so the date does not depend on the machine's timezone. */
internal fun formatOfflineSavedDate(
    builtAtIso: String?,
    zone: ZoneId = ZoneId.systemDefault(),
): String? {
    if (builtAtIso.isNullOrBlank()) return null
    val instant = runCatching { Instant.parse(builtAtIso) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(builtAtIso).toInstant() }.getOrNull()
        ?: return null
    return DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)
        .format(LocalDateTime.ofInstant(instant, zone))
}

/**
 * W6: the dossier section model, adapted from Wikipedia Android's
 * `Section` (`page/Section.kt`, Apache-2.0 — same fields, same
 * `isLead = id == 0` rule). [anchor] is a stable lowercase key the
 * screen dispatches on; [level] is always 1 — LexiForge dossier
 * sections are flat, Wikipedia's nesting levels do not apply.
 */
data class DossierSection(
    val id: Int = 0,
    val level: Int = 1,
    val title: String = "",
    val anchor: String = "",
    val text: String = "",
) {
    val isLead get() = id == 0
}

/**
 * W6: the dossier page model, adapted from Wikipedia Android's `Page`
 * (`page/Page.kt`, Apache-2.0 — title + sections + summary). [word] is
 * the lemma, [summary] the lead text (first sense definition, falling
 * back to the etymology summary), [sections] the fixed slots in display
 * order, lead first. [text] on each section is a plain-text rendering
 * of that section's content for find-in-dossier / read-aloud use; the
 * screen still renders the rich per-section UI from the dossier itself.
 */
data class DossierPage(
    val word: String,
    val summary: String?,
    val sections: List<DossierSection>,
)

/** Stable anchors for [DossierSection.anchor], in display order. */
object DossierAnchors {
    const val LEAD = "lead"
    const val ETYMOLOGY = "etymology"
    const val MEANINGS = "meanings"
    const val MORPHEMES = "morphemes"
    const val DOUBLETS = "doublets"
    const val RHYMES = "rhymes"
    const val ONTOLOGY = "ontology"
    const val LINKED_REFERENCES = "linked-references"
    const val UNLINKED_MENTIONS = "unlinked-mentions"
}

/**
 * L3: the colour-coded state of the per-word backlink filter, for the
 * filter button in the Linked references section — NONE is the default
 * (no filter), the other three are distinct accents.
 */
enum class FilterState {
    NONE,
    INCLUDE_ONLY,
    EXCLUDE_ONLY,
    BOTH,
}

/**
 * L3: per-word backlink filter state, persisted in the user lexicon
 * store keyed by `lemma_lower`. [include]/[exclude] are normalised
 * `lemma_lower` lists (see [normaliseFilterLemmas]); [state] is the
 * colour-coded summary the screen renders.
 */
data class BacklinkFilterUiState(
    val include: List<String> = emptyList(),
    val exclude: List<String> = emptyList(),
) {
    val state: FilterState
        get() = when {
            include.isNotEmpty() && exclude.isNotEmpty() -> FilterState.BOTH
            include.isNotEmpty() -> FilterState.INCLUDE_ONLY
            exclude.isNotEmpty() -> FilterState.EXCLUDE_ONLY
            else -> FilterState.NONE
        }
}

/**
 * L3: normalises raw filter lemmas to stored form — trimmed,
 * lowercased (`lemma_lower`), blank-dropped, deduplicated, sorted —
 * so " Vigilant ", "VIGILANT" and "vigilant" persist as one entry.
 */
internal fun normaliseFilterLemmas(lemmas: List<String>): List<String> =
    lemmas.map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() }
        .distinct()
        .sorted()

/** L3: the unit separator joining stored filter lemmas in one column. */
internal const val BACKLINK_FILTER_LEMMA_SEPARATOR = '\u001F'

/**
 * W6: builds the dossier page model from a loaded dossier and its
 * companion data. Pure function — no Android, no I/O — so it is unit
 * tested directly. All nine slots are always present with fixed ids
 * (lead 0, etymology 1, meanings 2, morphemes 3, doublets 4, rhymes 5,
 * ontology 6, linked references 7, unlinked mentions 8); an empty slot
 * carries empty text and the screen renders its usual empty state,
 * exactly as before — except the two backlink slots, which the screen
 * count-gates (it renders them only when their list is non-empty).
 */
fun buildDossierPage(
    dossier: WordDossier,
    rhymes: List<RhymeMatch>,
    ontology: List<OntologyNeighbor>,
    linkedReferences: List<BacklinkReferrer> = emptyList(),
    unlinkedMentions: List<UnlinkedMention> = emptyList(),
): DossierPage {
    val summary = dossier.senses.firstOrNull()?.definition
        ?: dossier.etymologySummary
    val meaningsText = dossier.senses.mapIndexed { idx, sense ->
        buildString {
            append("${idx + 1}. ${sense.definition}")
            if (sense.tags.isNotEmpty()) append(" [${sense.tags.joinToString(" · ")}]")
            sense.example?.let { append(" “$it”") }
        }
    }.joinToString("\n")
    val morphemesText = dossier.morphemes.joinToString("\n") {
        "${it.form} · ${it.kind} · ${it.meaning ?: "—"}"
    }
    val sections = listOf(
        DossierSection(
            id = 0, level = 1, title = dossier.lemma,
            anchor = DossierAnchors.LEAD, text = summary.orEmpty(),
        ),
        DossierSection(
            id = 1, level = 1, title = "Etymology",
            anchor = DossierAnchors.ETYMOLOGY,
            text = dossier.etymologySummary.orEmpty(),
        ),
        DossierSection(
            id = 2, level = 1, title = "Meanings",
            anchor = DossierAnchors.MEANINGS, text = meaningsText,
        ),
        DossierSection(
            id = 3, level = 1, title = "Morphemes",
            anchor = DossierAnchors.MORPHEMES, text = morphemesText,
        ),
        DossierSection(
            id = 4, level = 1, title = "Doublets",
            anchor = DossierAnchors.DOUBLETS,
            text = dossier.doublets.joinToString(", "),
        ),
        DossierSection(
            id = 5, level = 1, title = "Rhymes",
            anchor = DossierAnchors.RHYMES,
            text = rhymes.joinToString(", ") { it.lemma },
        ),
        DossierSection(
            id = 6, level = 1, title = "Ontology",
            anchor = DossierAnchors.ONTOLOGY,
            text = ontology.joinToString(", ") { it.lemma },
        ),
        DossierSection(
            id = 7, level = 1, title = "Linked references",
            anchor = DossierAnchors.LINKED_REFERENCES,
            text = linkedReferences.joinToString(", ") { it.lemma },
        ),
        DossierSection(
            id = 8, level = 1, title = "Unlinked mentions",
            anchor = DossierAnchors.UNLINKED_MENTIONS,
            text = unlinkedMentions.joinToString(", ") { it.sourceLemma },
        ),
    )
    return DossierPage(word = dossier.lemma, summary = summary, sections = sections)
}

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
    // W8: online check for the offline-availability predicate
    // ([LexiconRepository.isAvailableOffline]). Defaults to false —
    // fail closed — so tests and any caller that does not wire
    // connectivity read as offline; production wiring of
    // ConnectivityObserver.isOnlineNow lives in LexiForgeApp.
    private val isOnlineProvider: () -> Boolean = { false },
    // P4: restores the last viewed word after process death. Null in unit
    // tests that construct the VM directly (defaults to WOTD).
    private val savedStateHandle: SavedStateHandle? = null,
    // L3: the user lexicon store (fresh v1 Room DB) holding user-created
    // LINK edges and per-word backlink filters. Null in unit tests that
    // construct the VM directly — the backlink legs then skip the user
    // merge, and filter persistence degrades to in-memory only.
    private val userLexiconDao: UserLexiconDao? = null,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application = application,
        lexicon = (application as LexiForgeApp).lexiconRepo,
        ioDispatcher = Dispatchers.IO,
        epochDayProvider = { LocalDate.now().toEpochDay() },
        voiceOutput = (application as LexiForgeApp).voiceOutput,
        isAutoReadEnabled = { (application as LexiForgeApp).settings.isAutoReadAfterSearchEnabled() },
        userLexiconDao = UserLexiconDatabase.getInstance(application).userLexiconDao(),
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
        userLexiconDao = UserLexiconDatabase.getInstance(application).userLexiconDao(),
    )

    companion object {
        /** Chips shown when a typed query misses exact lookup and reverseSearch hits. */
        private const val REVERSE_MATCH_LIMIT = 8

        /** P4: SavedStateHandle key for the last viewed (non-WOTD) word. */
        const val SAVED_WORD_KEY = "dossier_word"
    }

    @Immutable
    sealed interface UiState {
        /**
         * P5: sealed state shape. The stored state is one of Loading / Ready /
         * Error — a load in flight and an error can no longer coexist, and a
         * "not found" (Ready with no dossier) is distinct from a read
         * failure (Error). Loading carries the previous Ready content, so a
         * reload keeps the old dossier on screen under the loading line,
         * exactly as the old flat state did (it never cleared `dossier` on
         * load). Error carries the context that was current when the load
         * failed (query/word/reverse matches/seed + quarantine state).
         *
         * The interface also carries read-only derived views of the old flat
         * fields ([query], [dossier], [isLoading], [error], …) so existing
         * readers (MainActivity sync, the query-debounce collector, tests)
         * keep compiling: they are views, not stored state. Screens must
         * branch on the variants with an exhaustive `when`, never on these
         * views.
         */
        val query: String
        val word: String
        val isWordOfTheDay: Boolean
        val dossier: WordDossier?
        val rhymes: List<RhymeMatch>
        val ontology: List<OntologyNeighbor>
        /** Lemmas from the reverse-search fallback when the exact lookup misses. */
        val reverseMatches: List<String>
        val relation: String
        val isLoading: Boolean
        val error: String?
        /** Non-fatal note when rhymes/related words failed to load while the dossier itself did. */
        val companionNote: String?
        /** Non-null when the installed lexicon is the bundled starter seed. */
        val starterSeedWords: Int?
        /**
         * Non-null when the installed lexicon was quarantined and the seed
         * restored (SW-J1/SW-k1). Shown in the starter-seed banner with the
         * re-download path via Settings; cleared by [DossierViewModel.dismissQuarantineNotice].
         */
        val quarantineNotice: String?
        /** Latest TTS failure (locale/focus), shown instead of silently swallowing taps. */
        val ttsError: String?
        /** W5 summary-first: true while the dossier summary is shown and
         * rhymes/ontology are still loading. */
        val companionsLoading: Boolean
        /** W5 offline badge: the installed lexicon's build date
         * (db_meta `built_at`, short local date) — null when unknown. */
        val offlineSavedAt: String?
        /** W2: cached dossier-asset bytes refcounted to this word
         * ([LexiconRepository.offlineBytesForWord]) — null when the
         * word has no cached assets or the total could not be read. */
        val offlineBytes: Long?
        /** W8: the offline-availability predicate for the loaded word
         * ([LexiconRepository.isAvailableOffline]) — online OR
         * installed in the lexicon. False when there is no dossier
         * or the check could not run. */
        val isAvailableOffline: Boolean
        /** W6 section model: the dossier as a lead + fixed body slots,
         * derived from [dossier]/[rhymes]/[ontology] — empty when there
         * is no dossier. The screen renders its sections from this list. */
        val sections: List<DossierSection>
            get() = dossier?.let {
                buildDossierPage(it, rhymes, ontology, linkedReferences, unlinkedMentions).sections
            }.orEmpty()
        /** L3: direct backlinks to this word (lexicon edges ∪ user LINK
         * edges, deduped by word id), in edge-count order. Empty when
         * the word has no referrers — the screen renders no section. */
        val linkedReferences: List<BacklinkReferrer>
        /** L3: FTS5 occurrences of this word's lemma in entries that do
         * not link to it yet. Empty when there are none — the screen
         * renders no section. */
        val unlinkedMentions: List<UnlinkedMention>
        /** L3: true while the backlink legs are still loading. */
        val backlinksLoading: Boolean
        /** L3: the per-word backlink filter (persisted in the user lexicon
         * store, restored on load); empty include/exclude means unfiltered. */
        val backlinkFilter: BacklinkFilterUiState

        /** A load is in flight; [content] is the last settled state, still shown. */
        data class Loading(val content: Ready) : UiState {
            override val query get() = content.query
            override val word get() = content.word
            override val isWordOfTheDay get() = content.isWordOfTheDay
            override val dossier get() = content.dossier
            override val rhymes get() = content.rhymes
            override val ontology get() = content.ontology
            override val reverseMatches get() = content.reverseMatches
            override val relation get() = content.relation
            override val isLoading = true
            override val error: String? = null
            override val companionNote get() = content.companionNote
            override val starterSeedWords get() = content.starterSeedWords
            override val quarantineNotice get() = content.quarantineNotice
            override val ttsError get() = content.ttsError
            override val companionsLoading get() = content.companionsLoading
            override val offlineSavedAt get() = content.offlineSavedAt
            override val offlineBytes get() = content.offlineBytes
            override val isAvailableOffline get() = content.isAvailableOffline
            override val linkedReferences get() = content.linkedReferences
            override val unlinkedMentions get() = content.unlinkedMentions
            override val backlinksLoading get() = content.backlinksLoading
            override val backlinkFilter get() = content.backlinkFilter
        }

        data class Ready(
            override val query: String = "",
            override val word: String = "",
            override val isWordOfTheDay: Boolean = true,
            override val dossier: WordDossier? = null,
            override val rhymes: List<RhymeMatch> = emptyList(),
            override val ontology: List<OntologyNeighbor> = emptyList(),
            override val linkedReferences: List<BacklinkReferrer> = emptyList(),
            override val unlinkedMentions: List<UnlinkedMention> = emptyList(),
            override val backlinksLoading: Boolean = false,
            override val backlinkFilter: BacklinkFilterUiState = BacklinkFilterUiState(),
            override val reverseMatches: List<String> = emptyList(),
            override val relation: String = "SYN",
            override val companionNote: String? = null,
            override val starterSeedWords: Int? = null,
            override val quarantineNotice: String? = null,
            override val ttsError: String? = null,
            override val companionsLoading: Boolean = false,
            override val offlineSavedAt: String? = null,
            override val offlineBytes: Long? = null,
            override val isAvailableOffline: Boolean = false,
        ) : UiState {
            override val isLoading = false
            override val error: String? = null
        }

        /** A load failed; [content] is the context that was current. */
        data class Error(val message: String, val content: Ready) : UiState {
            override val query get() = content.query
            override val word get() = content.word
            override val isWordOfTheDay get() = content.isWordOfTheDay
            override val dossier get() = content.dossier
            override val rhymes get() = content.rhymes
            override val ontology get() = content.ontology
            override val reverseMatches get() = content.reverseMatches
            override val relation get() = content.relation
            override val isLoading = false
            override val error get() = message
            override val companionNote get() = content.companionNote
            override val starterSeedWords get() = content.starterSeedWords
            override val quarantineNotice get() = content.quarantineNotice
            override val ttsError get() = content.ttsError
            override val companionsLoading get() = content.companionsLoading
            override val offlineSavedAt get() = content.offlineSavedAt
            override val offlineBytes get() = content.offlineBytes
            override val isAvailableOffline get() = content.isAvailableOffline
            override val linkedReferences get() = content.linkedReferences
            override val unlinkedMentions get() = content.unlinkedMentions
            override val backlinksLoading get() = content.backlinksLoading
            override val backlinkFilter get() = content.backlinkFilter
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

    /** Wraps a failed load as an Error over the current content. */
    private fun UiState.asError(message: String): UiState.Error =
        UiState.Error(message, asReady())

    private val _uiState: MutableStateFlow<UiState> = MutableStateFlow(UiState.Ready())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _query = MutableStateFlow("")
    private var loadJob: Job? = null

    init {
        voiceOutput?.let { output ->
            viewModelScope.launch {
                output.ttsError.collect { message ->
                    _uiState.update { it.withContent { copy(ttsError = message) } }
                }
            }
        }
        // P4: restore-before-WOTD — a saved word replaces the cold-start Word
        // of the Day, and isWordOfTheDay=false keeps the query-debounce
        // collector below from reloading WOTD over it.
        val savedWord = savedStateHandle?.get<String>(SAVED_WORD_KEY)?.trim()
            ?.takeIf { it.isNotBlank() }
        if (savedWord != null) load(savedWord, isWordOfTheDay = false, triggerAutoRead = false) else loadWordOfTheDay()
        // P7: reload the current screen when the installed lexicon
        // changes (tier download / swap). drop(1) skips the initial
        // generation — the init load above already covers it. Reloads the
        // Word of the Day when showing it, else the current word;
        // triggerAutoRead=false so a tier change never re-speaks
        // unprompted. load()/loadWordOfTheDay() cancel the in-flight load,
        // so a burst of bumps still settles on one reload.
        viewModelScope.launch {
            lexicon.generation.drop(1).collect {
                val current = _uiState.value
                if (current.isWordOfTheDay) loadWordOfTheDay()
                else load(current.word, isWordOfTheDay = false, triggerAutoRead = false)
            }
        }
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
        _uiState.update { it.withContent { copy(query = text) } }
    }

    /** Clears the search box, stops playback, and returns to the Word of the Day home view. */
    fun clearQuery() {
        voiceOutput?.stop()
        _query.value = ""
        _uiState.update { it.asReady().copy(query = "", isWordOfTheDay = true, reverseMatches = emptyList()) }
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
        _uiState.update { it.asReady().copy(query = trimmed, word = trimmed, isWordOfTheDay = false, reverseMatches = emptyList()) }
        load(trimmed, isWordOfTheDay = false, triggerAutoRead = allowAutoRead)
    }

    fun setRelation(relation: String) {
        _uiState.update { it.withContent { copy(relation = relation) } }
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

    /**
     * W5 offline badge: the installed lexicon's build date, read from
     * db_meta `built_at` (written by etl/build_lexicon.py). A plain
     * guarded read like [currentStarterSeedWords]: any failure yields
     * null (no badge) rather than failing the load, and an unstubbed
     * mock in tests degrades the same way.
     */
    private suspend fun currentOfflineSavedDate(): String? = try {
        val builtAt = withContext(ioDispatcher) { lexicon.readMeta()["built_at"] }
        formatOfflineSavedDate(builtAt)
    } catch (error: kotlinx.coroutines.CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    /**
     * W2 per-dossier byte total: cached offline-asset bytes refcounted
     * to [wordId]. A plain guarded read like [currentOfflineSavedDate]:
     * any failure (including an unstubbed mock in tests) yields null
     * (no total) rather than failing the load. Zero bytes is also null
     * — the word simply has no cached assets.
     */
    private suspend fun currentOfflineBytes(wordId: WordId): Long? = try {
        withContext(ioDispatcher) { lexicon.offlineBytesForWord(wordId) }.takeIf { it > 0L }
    } catch (error: kotlinx.coroutines.CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    /**
     * W8: the offline-availability predicate for the loaded word
     * ([LexiconRepository.isAvailableOffline]), fed by
     * [isOnlineProvider]. A plain guarded read like
     * [currentOfflineBytes]: any failure (including an unstubbed mock
     * in tests) yields false — fail closed — rather than failing the
     * load.
     */
    private suspend fun currentOfflineAvailability(lemma: String): Boolean = try {
        withContext(ioDispatcher) { lexicon.isAvailableOffline(lemma, isOnlineProvider()) }
    } catch (error: kotlinx.coroutines.CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }

    /** Dismisses the quarantine notice for this session (the quarantined file itself is deleted on the next successful re-download). */
    fun dismissQuarantineNotice() {
        lexicon.clearQuarantineNotice()
        _uiState.update { it.withContent { copy(quarantineNotice = null) } }
    }

    /**
     * L3: the persisted per-word backlink filter for [lemmaLower], read
     * from the user lexicon store. A plain guarded read like
     * [currentOfflineBytes]: no DAO, no stored filter, or any failure
     * yields the empty (unfiltered) state rather than failing the load.
     * The stored lemmas are unit-separator-joined (see
     * [BACKLINK_FILTER_LEMMA_SEPARATOR]).
     */
    private suspend fun currentBacklinkFilter(lemmaLower: String): BacklinkFilterUiState {
        val dao = userLexiconDao ?: return BacklinkFilterUiState()
        return try {
            val stored = withContext(ioDispatcher) { dao.getFilter(lemmaLower) }
                ?: return BacklinkFilterUiState()
            BacklinkFilterUiState(
                include = stored.includeLemmas.split(BACKLINK_FILTER_LEMMA_SEPARATOR)
                    .map { it.trim() }.filter { it.isNotEmpty() },
                exclude = stored.excludeLemmas.split(BACKLINK_FILTER_LEMMA_SEPARATOR)
                    .map { it.trim() }.filter { it.isNotEmpty() },
            )
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            BacklinkFilterUiState()
        }
    }

    /**
     * L3: resolves filter lemmas to word ids for the include side. Null
     * when any include lemma has no dossier row — a lemma that is not in
     * the lexicon cannot appear in any referrer's effective references,
     * so such an include matches nothing (rather than vacuously
     * matching everything, which dropping the term would do).
     */
    private fun resolveIncludeWordIds(lemmas: List<String>): Set<WordId>? {
        val ids = mutableSetOf<WordId>()
        for (lemma in lemmas) {
            ids += lexicon.lookupDossier(lemma)?.id ?: return null
        }
        return ids
    }

    /**
     * L3: resolves filter lemmas to word ids for the exclude side. An
     * unresolvable exclude lemma simply excludes nothing — unlike the
     * include side it cannot turn the whole filter empty.
     */
    private fun resolveExcludeWordIds(lemmas: List<String>): Set<WordId> =
        lemmas.mapNotNull { lexicon.lookupDossier(it)?.id }.toSet()

    /** L3: the merged result of one backlink-leg run for a dossier. */
    private data class BacklinkLoad(
        val linked: List<BacklinkReferrer> = emptyList(),
        val unlinked: List<UnlinkedMention> = emptyList(),
    )

    /**
     * L3: loads the backlink companion data for [dossier] under [filter].
     * Runs on [ioDispatcher] (called from an `async(ioDispatcher)` leg
     * or [refreshBacklinks]); the repository calls are blocking, exactly
     * like the rhymes/ontology legs.
     *
     * Order: count first via [LexiconRepository.getBacklinkCount] — a
     * zero count loads no backlink list (DQ8); the lexicon backlink list
     * loads only when the count is positive. Unlinked mentions load
     * independently of the backlink count (DQ8 correction): a word with
     * zero backlinks is exactly the word most likely to have unlinked
     * mentions to convert, so gating mentions on the backlink count
     * would hide the convert action where it matters most. The FTS5
     * mention query is bounded (LIMIT 40) and is itself the cheap
     * probe; the section still renders only when the list is non-empty.
     * User edges merge in regardless (the
     * count covers lexicon edges only): lexicon backlinks ∪ user edges
     * from [UserLexiconDao.getEdgesForTarget], deduped by word id with
     * counts summed, the lexicon relation winning over "LINK" when a
     * source links both ways, re-sorted edge-count desc, lemma asc.
     * User-linked sources are filtered out of the unlinked list (the
     * repository query already excludes lexicon-linked sources; this is
     * the VM's half for user edges). The §1.4 filter applies per
     * referrer via [matchesBacklinkFilter] ONLY when a filter is active;
     * with no filter active no effective-reference query runs (DQ7).
     * The exclude lemmas feed the queries' `excludedWordIds` (DQ4) and
     * the traversal pruning inside `getEffectiveReferences` (DQ5).
     */
    private suspend fun loadBacklinks(
        dossier: WordDossier,
        filter: BacklinkFilterUiState,
    ): BacklinkLoad {
        val includeIds = if (filter.include.isEmpty()) emptySet() else resolveIncludeWordIds(filter.include)
        val excludeIds = if (filter.exclude.isEmpty()) emptySet() else resolveExcludeWordIds(filter.exclude)
        val userEdges = userLexiconDao?.getEdgesForTarget(dossier.id.value).orEmpty()
        val userReferrers = userEdges.map { edge ->
            BacklinkReferrer(WordId(edge.srcWordId), edge.srcLemma, "LINK", 1)
        }
        val userSourceIds = userEdges.map { WordId(it.srcWordId) }.toSet()
        val count = lexicon.getBacklinkCount(dossier.id)
        val lexiconLinked = if (count > 0) {
            lexicon.getBacklinks(dossier.id, excludeIds)
        } else {
            emptyList()
        }
        // DQ8 correction: unlinked mentions are NOT gated on the backlink count.
        val lexiconUnlinked = lexicon.getUnlinkedMentions(dossier.id, dossier.lemma, excludeIds)
        val merged = (lexiconLinked + userReferrers)
            .groupBy { it.wordId }
            .map { (wordId, rows) ->
                BacklinkReferrer(
                    wordId = wordId,
                    lemma = rows.first().lemma,
                    relation = rows.firstOrNull { it.relation != "LINK" }?.relation ?: "LINK",
                    edgeCount = rows.sumOf { it.edgeCount },
                )
            }
            .sortedWith(compareByDescending<BacklinkReferrer> { it.edgeCount }.thenBy { it.lemma })
        val unlinked = lexiconUnlinked.filterNot { it.sourceWordId in userSourceIds }
        val linked = when {
            filter.include.isEmpty() && filter.exclude.isEmpty() -> merged
            includeIds == null -> emptyList()
            else -> merged.filter { referrer ->
                val effective = lexicon.getEffectiveReferences(referrer.wordId, excludeIds)
                matchesBacklinkFilter(effective, includeIds, excludeIds)
            }
        }
        return BacklinkLoad(linked = linked, unlinked = unlinked)
    }

    /**
     * L3: converts one unlinked mention into a link. Inserts the user
     * edge (source = the mentioning word, target = the current word,
     * `relType = "LINK"`) on [ioDispatcher], then reloads the current
     * word — the mention then appears under Linked references because
     * the reload re-merges lexicon backlinks ∪ user edges and filters
     * user-linked sources out of the unlinked list (DQ9). The reload
     * runs even when there is no DAO or the insert fails; it shows the
     * truth either way. Never auto-reads.
     */
    fun convertMentionToLink(mention: UnlinkedMention) {
        val dossier = _uiState.value.dossier ?: return
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    userLexiconDao?.insertEdge(
                        UserEdge(
                            srcWordId = mention.sourceWordId.value,
                            dstWordId = dossier.id.value,
                            srcLemma = mention.sourceLemma,
                            dstLemma = dossier.lemma,
                            relType = "LINK",
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                // Non-fatal: the reload below shows whether the edge landed.
            }
            load(dossier.lemma, isWordOfTheDay = _uiState.value.isWordOfTheDay, triggerAutoRead = false)
        }
    }

    /**
     * L3: sets the per-word backlink filter. Normalises the lemmas
     * (`lemma_lower`, deduped, sorted), persists them via DAO
     * `upsertFilter`, updates state, then re-runs only the backlink leg
     * for the current word — no full dossier reload. The leg re-runs
     * (rather than filtering the already-loaded lists in place) so a
     * narrowed exclude list restores referrers the query-level
     * exclusion (DQ4) had removed; the dossier, rhymes, and ontology
     * are never re-fetched. A persist failure still applies the filter
     * in memory for this session.
     */
    fun setBacklinkFilter(include: List<String>, exclude: List<String>) {
        val filter = BacklinkFilterUiState(
            include = normaliseFilterLemmas(include),
            exclude = normaliseFilterLemmas(exclude),
        )
        val dossier = _uiState.value.dossier ?: return
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    userLexiconDao?.upsertFilter(
                        BacklinkFilter(
                            wordLemma = dossier.lemma.lowercase(Locale.ROOT),
                            includeLemmas = filter.include.joinToString(BACKLINK_FILTER_LEMMA_SEPARATOR.toString()),
                            excludeLemmas = filter.exclude.joinToString(BACKLINK_FILTER_LEMMA_SEPARATOR.toString()),
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                // Non-fatal: the in-memory filter still applies below.
            }
            _uiState.update { it.withContent { copy(backlinkFilter = filter) } }
            refreshBacklinks(dossier, filter)
        }
    }

    /** L3: deletes the persisted filter, clears state, re-runs only the backlink leg (see [setBacklinkFilter]). */
    fun clearBacklinkFilter() {
        val dossier = _uiState.value.dossier ?: return
        val filter = BacklinkFilterUiState()
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    userLexiconDao?.deleteFilter(dossier.lemma.lowercase(Locale.ROOT))
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                // Non-fatal: the in-memory filter still clears below.
            }
            _uiState.update { it.withContent { copy(backlinkFilter = filter) } }
            refreshBacklinks(dossier, filter)
        }
    }

    /**
     * L3: re-runs only the backlink leg for [dossier] under [filter] and
     * publishes the result. A leg failure keeps the previous lists and
     * notes it (non-fatal, same pattern as the main load). Drops the
     * result if the dossier changed while the leg ran — a newer load
     * owns the state then.
     */
    private suspend fun refreshBacklinks(dossier: WordDossier, filter: BacklinkFilterUiState) {
        _uiState.update { it.withContent { copy(backlinksLoading = true) } }
        var loaded: BacklinkLoad?
        var failure: Exception?
        try {
            loaded = withContext(ioDispatcher) { loadBacklinks(dossier, filter) }
            failure = null
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            loaded = null
            failure = error
        }
        if (_uiState.value.dossier?.id != dossier.id) return
        _uiState.update { state ->
            val ready = state.asReady()
            ready.copy(
                linkedReferences = loaded?.linked ?: ready.linkedReferences,
                unlinkedMentions = loaded?.unlinked ?: ready.unlinkedMentions,
                backlinksLoading = false,
                backlinkFilter = filter,
                companionNote = if (failure != null) {
                    "Linked references couldn't be loaded."
                } else {
                    ready.companionNote
                },
            )
        }
    }

    private fun loadWordOfTheDay() {
        // P4: WOTD is the default view — drop any saved word so the next
        // cold start (or a clearQuery) shows the new Word of the Day.
        savedStateHandle?.remove<String>(SAVED_WORD_KEY)
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { UiState.Loading(it.asReady().copy(isWordOfTheDay = true, reverseMatches = emptyList())) }
            val dailyOutcome = try {
                withContext(ioDispatcher) { lexicon.wordOfTheDay(epochDayProvider()) }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                val seedWords = currentStarterSeedWords()
                _uiState.update {
                    UiState.Error(
                        "Lexicon couldn't be read (${error.message ?: "unknown error"}). Re-download it in Settings.",
                        it.asReady().copy(
                            isWordOfTheDay = true,
                            dossier = null,
                            rhymes = emptyList(),
                            ontology = emptyList(),
                            linkedReferences = emptyList(),
                            unlinkedMentions = emptyList(),
                            backlinksLoading = false,
                            reverseMatches = emptyList(),
                            starterSeedWords = seedWords,
                            quarantineNotice = currentQuarantineNotice(),
                        ),
                    )
                }
                return@launch
            }
            ensureActive()
            if (dailyOutcome.isNullOrBlank()) {
                val seedWords = currentStarterSeedWords()
                _uiState.update {
                    it.asReady().copy(
                        isWordOfTheDay = true,
                        dossier = null,
                        rhymes = emptyList(),
                        ontology = emptyList(),
                        linkedReferences = emptyList(),
                        unlinkedMentions = emptyList(),
                        backlinksLoading = false,
                        reverseMatches = emptyList(),
                        starterSeedWords = seedWords,
                        quarantineNotice = currentQuarantineNotice(),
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
            _uiState.update { UiState.Loading(it.asReady().copy(word = word, isWordOfTheDay = isWordOfTheDay, companionNote = null, reverseMatches = emptyList())) }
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
                UiState.Error(
                    "Lexicon couldn't be read (${lookupFailure.message ?: "unknown error"}). Re-download it in Settings.",
                    it.asReady().copy(
                        word = word,
                        isWordOfTheDay = isWordOfTheDay,
                        dossier = null,
                        rhymes = emptyList(),
                        ontology = emptyList(),
                        linkedReferences = emptyList(),
                        unlinkedMentions = emptyList(),
                        backlinksLoading = false,
                        reverseMatches = emptyList(),
                        starterSeedWords = seedWords,
                        quarantineNotice = currentQuarantineNotice(),
                        companionNote = null,
                    ),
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
            // When reverse matches exist the chips carry the answer;
            // only a total miss keeps the "not found" error. A
            // reverse-search failure is a read error, not a miss.
            val missError = when {
                reverseFailure != null ->
                    "Lexicon couldn't be read (${reverseFailure.message ?: "unknown error"}). Re-download it in Settings."
                isWordOfTheDay || matches.isNotEmpty() -> null
                else -> "$word was not found in the local lexicon."
            }
            _uiState.update { state ->
                val ready = state.asReady().copy(
                    word = word,
                    isWordOfTheDay = isWordOfTheDay,
                    dossier = null,
                    rhymes = emptyList(),
                    ontology = emptyList(),
                    linkedReferences = emptyList(),
                    unlinkedMentions = emptyList(),
                    backlinksLoading = false,
                    starterSeedWords = seedWords,
                    quarantineNotice = currentQuarantineNotice(),
                    reverseMatches = matches.map { it.second },
                    companionNote = null,
                )
                if (missError != null) UiState.Error(missError, ready) else ready
            }
            return
        }
        val relation = _uiState.value.relation
        // W5 summary-first (Wikipedia PageFragmentLoadState, adapted):
        // publish the dossier header the moment the lookup returns, so
        // the summary renders while the companion legs run — the state
        // leaves Loading here with companionsLoading=true and the final
        // publish below clears it. Wikipedia's three parallel fetches
        // (summary + watched + categories) cannot run in parallel here:
        // the companion legs need the dossier's lemma/id, so the parallel
        // leg is rhymes + ontology (PF-3 async/await, unchanged below).
        // Cancel-in-flight is the existing loadJob?.cancel() in load() /
        // loadWordOfTheDay(): a new load cancels this coroutine, so a
        // superseded summary publish never lands after the newer load.
        val seedWords = currentStarterSeedWords()
        val offlineSavedAt = currentOfflineSavedDate()
        val offlineBytes = currentOfflineBytes(dossier.id)
        val isAvailableOffline = currentOfflineAvailability(dossier.lemma)
        // L3: the persisted per-word filter restores here so the screen
        // shows the filter state while the backlink leg runs, and the
        // leg below applies it.
        val backlinkFilter = currentBacklinkFilter(dossier.lemma.lowercase(Locale.ROOT))
        _uiState.update {
            it.asReady().copy(
                word = dossier.lemma,
                isWordOfTheDay = isWordOfTheDay,
                dossier = dossier,
                rhymes = emptyList(),
                ontology = emptyList(),
                linkedReferences = emptyList(),
                unlinkedMentions = emptyList(),
                backlinksLoading = true,
                backlinkFilter = backlinkFilter,
                starterSeedWords = seedWords,
                quarantineNotice = currentQuarantineNotice(),
                reverseMatches = emptyList(),
                companionNote = null,
                companionsLoading = true,
                offlineSavedAt = offlineSavedAt,
                offlineBytes = offlineBytes,
                isAvailableOffline = isAvailableOffline,
            )
        }
        kotlin.coroutines.coroutineContext.ensureActive()
        // Rhymes/ontology are companion data: a DB failure here must not
        // silently empty the sections (SW-j3). Keep the failures and note
        // them; the dossier itself still renders.
        // PF-3: rhymes and ontology are independent IO-bound companion
        // loads — run them concurrently (async/await) instead of
        // sequentially. Each leg keeps its own failure: a DB failure in
        // one still renders the other plus the dossier (SW-j3), and a
        // CancellationException still propagates out of the scope.
        // L3: the backlink leg joins the same shape — count first, then
        // the full lists only when the count is positive (see
        // loadBacklinks); its failure is non-fatal the same way.
        val rhymesResult: Pair<List<RhymeMatch>, Exception?>
        val ontologyResult: Pair<List<OntologyNeighbor>, Exception?>
        val backlinksResult: Pair<BacklinkLoad, Exception?>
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
            val backlinksDeferred = async(ioDispatcher) {
                PerfTrace.sectionSuspend("LexiForge.dossier.backlinks") {
                    try {
                        Pair(loadBacklinks(dossier, backlinkFilter), null)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Pair(BacklinkLoad(), error)
                    }
                }
            }
            rhymesResult = rhymesDeferred.await()
            ontologyResult = ontologyDeferred.await()
            backlinksResult = backlinksDeferred.await()
        }
        val rhymes = rhymesResult.first
        val rhymesFailure = rhymesResult.second
        val ontology = ontologyResult.first
        val ontologyFailure = ontologyResult.second
        val backlinks = backlinksResult.first
        val backlinksFailure = backlinksResult.second
        kotlin.coroutines.coroutineContext.ensureActive()
        _uiState.update {
            it.asReady().copy(
                    word = dossier.lemma,
                    isWordOfTheDay = isWordOfTheDay,
                    dossier = dossier,
                    rhymes = rhymes,
                    ontology = ontology,
                    linkedReferences = backlinks.linked,
                    unlinkedMentions = backlinks.unlinked,
                    backlinksLoading = false,
                    backlinkFilter = backlinkFilter,
                    starterSeedWords = seedWords,
                    quarantineNotice = currentQuarantineNotice(),
                    reverseMatches = emptyList(),
                    companionsLoading = false,
                    offlineSavedAt = offlineSavedAt,
                    offlineBytes = offlineBytes,
                    isAvailableOffline = isAvailableOffline,
                    companionNote = run {
                        // One note naming every failed companion leg, in
                        // display order. The single- and two-leg strings
                        // are exactly the pre-L3 ones, so the SW-j3 test
                        // keeps passing verbatim.
                        val failed = listOfNotNull(
                            rhymesFailure?.let { "Rhymes" },
                            ontologyFailure?.let { "related words" },
                            backlinksFailure?.let { "linked references" },
                        )
                        when (failed.size) {
                            0 -> null
                            1 -> "${failed.single()} couldn't be loaded."
                            else -> "${failed.dropLast(1).joinToString(", ")} and ${failed.last()} couldn't be loaded."
                        }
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

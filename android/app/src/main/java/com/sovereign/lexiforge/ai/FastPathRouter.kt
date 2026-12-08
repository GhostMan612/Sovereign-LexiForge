// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import kotlinx.coroutines.CancellationException
import java.util.Locale

import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.voice.VoiceOutputEngine

/**
 * Lexicon domains the orb can answer deterministically, with the tool that
 * answers each one. The orchestrator reuses this mapping for RAG-lite
 * pre-retrieval and for its refusal guard, so a domain question always has
 * exactly one canonical tool.
 */
enum class LexiconDomain(val toolName: String, val argName: String) {
    RHYME("find_rhymes", "word"),
    ETYMOLOGY("get_etymology", "word"),
    DEFINE("lookup_word", "lemma"),
    SYNONYM("get_ontology", "word"),
    ANTONYM("get_ontology", "word"),
    SOUND_OUT("speak_word", "word"),
    /** MC-M5: root-cousins questions finally have a domain (was LLM-only). */
    ROOT_COUSINS("find_root_cousins", "word");

    fun toToolCall(word: String): ToolCall = when (this) {
        SYNONYM -> ToolCall(toolName, mapOf(argName to word, "relation" to "SYN"))
        ANTONYM -> ToolCall(toolName, mapOf(argName to word, "relation" to "ANT"))
        SOUND_OUT -> ToolCall(toolName, mapOf(argName to word, "mode" to "sound_it_out"))
        else -> ToolCall(toolName, mapOf(argName to word))
    }
}

/** A lexicon intent the fast path (or the orchestrator's prefetch) can answer. */
sealed class VoiceIntent {
    abstract val word: String
    data class Rhyme(override val word: String) : VoiceIntent()
    data class Etymology(override val word: String) : VoiceIntent()
    data class Define(override val word: String) : VoiceIntent()
    data class Synonyms(override val word: String) : VoiceIntent()
    data class Antonyms(override val word: String) : VoiceIntent()
    data class SoundOut(override val word: String) : VoiceIntent()
    data class Pronounce(override val word: String) : VoiceIntent()
    /** Words sharing [word]'s deepest ancestor root (MC-M5: was LLM-only). */
    data class RootCousins(override val word: String) : VoiceIntent()
    /** Pin [word] onto the active mind map (M9: was LLM-only). */
    data class PinToMindMap(override val word: String) : VoiceIntent()
    /** Navigate to [word]'s dossier, or its root map when [target] says so (M9: was LLM-only). */
    data class OpenWord(override val word: String, val target: NavigationTarget = NavigationTarget.DOSSIER) : VoiceIntent()
    /**
     * Reverse-dictionary search. [word] holds the description phrase, not a
     * lemma (e.g. "smell of rain"), passed verbatim to [LexiconRepository.reverseSearch].
     * M9: was LLM-only.
     */
    data class ReverseSearch(override val word: String) : VoiceIntent()
}

/** "from Middle English malencolie, from Old French melancolie". */
internal fun formatEtymologyChain(nodes: List<EtymologyNode>): String =
    nodes.sortedBy { it.depth }.joinToString(", ") { node ->
        "from ${node.eraLabel} ${node.lemma}" +
            if (node.gloss.isNullOrBlank()) "" else " (${node.gloss})"
    }

/**
 * Offline command router that bypasses LLM inference for direct dictionary/rhyme/root queries.
 *
 * Matches natural phrasings, not just terse commands: "what rhymes would go
 * with melancholy", "where does melancholy come from", "what does melancholy
 * mean", "synonyms for melancholy", "sound out melancholy". A bare "this" /
 * "that" / "it" (or a missing word) resolves to [activeWord], the lemma open
 * on screen. Anything unrecognised returns null so the LLM path can try.
 *
 * Pin/open delegate to the same execution paths the LLM tools use: [onPinWord]
 * is wired to [LexiconToolRegistry.execute] for `pin_to_mindmap` and
 * [onOpenWord] is the same navigation callback the registry receives, so
 * there is exactly one pin path and one navigation path in the app.
 */
class FastPathRouter(
    private val lexicon: LexiconRepository,
    private val voiceOutput: VoiceOutputEngine,
    private val personaStore: PersonaMemoryStore? = null,
    private val onPinWord: suspend (String) -> Result<Unit> = { Result.success(Unit) },
    private val onOpenWord: (String, NavigationTarget) -> Unit = { _, _ -> Unit },
) {
    /**
     * Suspends: the pin path is a suspending Room write, and the old
     * runBlocking bridge was cancellation-opaque (a cancelled turn waited
     * out the whole write) and main-thread-hostile (SW-j9). The sole
     * production caller, AiOrchestrator.handleUserUtterance, is already
     * suspend, so no bridging is needed anywhere.
     */
    suspend fun tryHandle(utterance: String, activeWord: String? = null): AssistantTurn? {
        // Must precede rhyme/root/definition detection: those words can occur inside a preference.
        val fact = rememberFact(utterance)
        if (fact != null) {
            val store = personaStore ?: return AssistantTurn("Creative memory is unavailable right now.")
            return runCatching {
                val added = store.appendMemory(fact)
                AssistantTurn(
                    if (added) "Remembered your creative preference." else "That preference is already in memory.",
                    toolEvents = listOf("remember_preference: ${if (added) "saved" else "already_saved"}"),
                )
            }.getOrElse { AssistantTurn("I couldn't save that preference. Please try again in Mind & Soul settings.") }
        }
        val intent = detectIntent(utterance, activeWord) ?: return null
        return when (intent) {
            is VoiceIntent.Rhyme -> handleRhymes(intent.word)
            is VoiceIntent.Etymology -> handleEtymology(intent.word)
            is VoiceIntent.Define -> handleDefine(intent.word)
            is VoiceIntent.Synonyms -> handleOntology(intent.word, "SYN")
            is VoiceIntent.Antonyms -> handleOntology(intent.word, "ANT")
            is VoiceIntent.SoundOut -> handleSoundOut(intent.word, soundOut = true)
            is VoiceIntent.Pronounce -> handleSoundOut(intent.word, soundOut = false)
            is VoiceIntent.RootCousins -> handleRootCousins(intent.word)
            is VoiceIntent.PinToMindMap -> handlePin(intent.word)
            is VoiceIntent.OpenWord -> handleOpen(intent.word, intent.target)
            is VoiceIntent.ReverseSearch -> handleReverseSearch(intent.word)
        }
    }

    /** Strict intent matchers, tried in order. Shared with [detectTargetWord]. */
    fun detectIntent(utterance: String, activeWord: String?): VoiceIntent? {
        val clean = normalize(utterance)
        // M9 action intents first: "open the root map" contains "root", which
        // would otherwise read as an etymology question, and "what is a word
        // for ..." would otherwise read as a definition of the trailing word.
        pinIntent(clean, activeWord)?.let { return it }
        openIntent(clean, activeWord)?.let { return it }
        reverseIntent(clean)?.let { return it }
        rhymeIntent(clean, activeWord)?.let { return it }
        rootCousinsIntent(clean, activeWord)?.let { return it }
        etymologyIntent(clean, activeWord)?.let { return it }
        ontologyIntent(clean, activeWord)?.let { return it }
        defineIntent(clean, activeWord)?.let { return it }
        return soundIntent(clean, activeWord)
    }

    /**
     * Looser target detection for the orchestrator's RAG-lite prefetch and
     * refusal guard: an explicit intent word, a pronoun reference to the
     * on-screen word, or the last known lemma in the utterance.
     */
    fun detectTargetWord(utterance: String, activeWord: String?): String? {
        val clean = normalize(utterance)
        detectIntent(utterance, activeWord)?.word?.let { return it }
        if (Regex("""\b(this|that|it)\b""").containsMatchIn(clean)) {
            activeWord?.let { return it }
        }
        return lastKnownLemma(clean)
    }

    /** Keyword-based domain detection for prefetch/guard (no word needed). */
    fun detectDomain(utterance: String): LexiconDomain? {
        val clean = normalize(utterance)
        return when {
            clean.contains("rhyme") -> LexiconDomain.RHYME
            // MC-M5: a root-cousins question ("same root", "common root",
            // "sharing the root") is find_root_cousins, not get_etymology —
            // checked before the bare "root" etymology branch below.
            isRootCousinsQuestion(clean) -> LexiconDomain.ROOT_COUSINS
            clean.contains("etymology") || clean.contains("origin") || clean.contains("root") ||
                clean.contains("come from") || clean.contains("comes from") ||
                clean.contains("derived") || clean.contains("history of") ||
                clean.contains("story behind") -> LexiconDomain.ETYMOLOGY
            clean.contains("antonym") || clean.contains("opposite") -> LexiconDomain.ANTONYM
            clean.contains("synonym") || clean.contains("another word") ||
                clean.contains("other word") -> LexiconDomain.SYNONYM
            clean.contains("defin") || clean.contains("mean") ||
                clean.contains("about") -> LexiconDomain.DEFINE
            clean.contains("sound out") || clean.contains("pronounce") ||
                clean.contains("how do you say") || clean.contains("how to say") -> LexiconDomain.SOUND_OUT
            else -> null
        }
    }

    /** One canonical tool call for a prefetch/guard, or null when no domain+target is visible. */
    fun detectPrefetch(utterance: String, activeWord: String?): ToolCall? {
        // MC-4: the bypassing intents (pin/open/reverse/remember) ground hop 0
        // and the refusal guard like the six LexiconDomain tools. Action
        // intents are checked first: "open the root map" contains "root",
        // which the loose domain keywords would otherwise read as
        // get_etymology (the MC-6 golden pinned that wart; this fixes it).
        detectActionCall(utterance, activeWord)?.let { return it }
        val word = detectTargetWord(utterance, activeWord) ?: return null
        val domain = detectDomain(utterance) ?: return null
        return domain.toToolCall(word)
    }

    /**
     * MC-4: the [ToolCall] for the four intents the fast path answers
     * directly but the prefetch/guard never covered (MC-M5). The strict
     * [detectIntent] mapping comes first so the call is exact where the
     * intent is unambiguous; the loose detectors below cover only the
     * phrasings the strict matchers miss — "pin melancholy" (no "mind
     * map"), "show me the root map of melancholy" (no "open"), "I need a
     * word for the smell of rain" (no leading "what"), "please remember
     * that…" (leading politeness). A call is returned only when a target
     * word, query, or fact resolves; a bare "pin it" with no word and no
     * on-screen word still returns null, and the guard then has nothing
     * to ground — the same boundary the six domain tools have.
     */
    private fun detectActionCall(utterance: String, activeWord: String?): ToolCall? {
        detectIntent(utterance, activeWord)?.let { intent ->
            // A domain intent (rhyme/define/…) falls through to the loose
            // detectors below — it must not return null here and cut them off.
            when (intent) {
                is VoiceIntent.PinToMindMap -> return ToolCall("pin_to_mindmap", mapOf("word" to intent.word))
                is VoiceIntent.OpenWord -> return ToolCall(
                    "open_word",
                    mapOf("word" to intent.word, "target" to targetArg(intent.target)),
                )
                is VoiceIntent.ReverseSearch -> return ToolCall("reverse_search", mapOf("keywords" to intent.word))
                else -> Unit
            }
        }
        rememberFact(utterance)?.let { return ToolCall("remember_preference", mapOf("fact" to it)) }
        val clean = normalize(utterance)
        // Loose pin: the word right after "pin" must be a real lemma, and
        // the utterance must carry no domain keyword — otherwise "pin down
        // the meaning of melancholy" would pin instead of defining (the
        // domain path answers that one). "pin down melancholy" stays
        // ambiguous by design: the strict matcher has the same wart.
        if (Regex("""\bpin\b""").containsMatchIn(clean) && detectDomain(utterance) == null) {
            wordImmediatelyAfter(clean, "pin", activeWord)
                ?.takeIf { lexicon.lookupDossier(it) != null }
                ?.let { return ToolCall("pin_to_mindmap", mapOf("word" to it)) }
        }
        // Loose open: a root-map/dossier mention with the word after
        // "of"/"for" ("show me the root map of melancholy"). A bare "open
        // the root map" has no word and returns null here, as it should.
        if (clean.contains("root map") || clean.contains("rootmap") || clean.contains("dossier")) {
            val target = if (clean.contains("root map") || clean.contains("rootmap")) "root_map" else "dossier"
            wordAfter(clean, listOf("of", "for"))
                ?.takeIf { lexicon.lookupDossier(it) != null }
                ?.let { return ToolCall("open_word", mapOf("word" to it, "target" to target)) }
        }
        looseReverseQuery(clean)?.let { return ToolCall("reverse_search", mapOf("keywords" to it)) }
        return null
    }

    /** Canonical `open_word` target arg for a [NavigationTarget]. */
    private fun targetArg(target: NavigationTarget): String = when (target) {
        NavigationTarget.DOSSIER -> "dossier"
        NavigationTarget.ROOT_MAP -> "root_map"
    }

    /**
     * MC-4: the reverse-dictionary query for phrasings the strict
     * [reverseIntent] misses ("I need a word for the smell of rain",
     * "what's a word that smells like rain"). Mirrors the strict
     * patterns' query shapes: "smell of X" for smell phrasings, the raw
     * phrase (leading "the" stripped) for "word for" phrasings.
     */
    private fun looseReverseQuery(clean: String): String? {
        Regex("""\bword for\s+(.+)""").find(clean)?.let {
            val query = it.groupValues[1].trim().removePrefix("the ").trim()
            if (query.isNotBlank()) return query
        }
        Regex("""\bsmells?\s+(?:like|of)\s+(.+)""").find(clean)?.let {
            val query = it.groupValues[1].trim()
            if (query.isNotBlank()) return "smell of $query"
        }
        return null
    }

    /**
     * The stated preference in a "remember that…" / "remember I…" utterance,
     * or null when the utterance is not a preference statement. Shared by
     * [tryHandle] and the prefetch, so both agree on what counts. MC-4: one
     * leading politeness prefix ("please", "could you", "can you", "hey")
     * is stripped first — "please remember that…" is a request to save,
     * while "do you remember that…?" is a question and must never save.
     */
    private fun rememberFact(utterance: String): String? {
        val stripped = utterance.trim().replace(
            Regex("""^(?:please|could you|can you|hey),?\s+""", RegexOption.IGNORE_CASE), "",
        )
        val remember = Regex("""^\s*remember\s+(?:that\s+(.+)|((?:I|I['’]m)\b.*))\s*$""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matchEntire(stripped)
            ?: return null
        return remember.groupValues[1].ifBlank { remember.groupValues[2] }.trim()
            .takeIf { it.isNotBlank() }
    }

    // -- handlers -----------------------------------------------------------

    private fun handleRhymes(word: String): AssistantTurn {
        // MC-m10: the fetch cap is the registry's RHYME_LIMIT (20) and the
        // spoken/chip slices are the shared SPOKEN_TOP/CHIP_TOP — the same
        // slices the LLM tool path and the guard use. Fetching 12 used to
        // silently cap the chips below the tool path's 20.
        val rhymes = lexicon.findRhymes(word, limit = LexiconToolRegistry.RHYME_LIMIT)
            .map { it.lemma }
            .distinctBy { it.lowercase(Locale.ROOT) }
        val reply = if (rhymes.isEmpty()) "No rhymes found for $word in lexicon."
        else "Top rhymes for $word: ${rhymes.take(LexiconToolRegistry.SPOKEN_TOP).joinToString(", ")}."
        return AssistantTurn(reply, suggestedWords = rhymes.take(LexiconToolRegistry.CHIP_TOP), toolEvents = listOf("find_rhymes($word)"))
    }

    private fun handleDefine(word: String): AssistantTurn {
        val dossier = lexicon.lookupDossier(word)
        val firstDef = dossier?.senses?.firstOrNull()?.definition
        val reply = firstDef?.let { "$word: $it" } ?: "I couldn't find $word in your local lexicon."
        return AssistantTurn(reply, suggestedWords = listOf(word), toolEvents = listOf("lookup_word($word)"))
    }

    private fun handleEtymology(word: String): AssistantTurn {
        val dossier = lexicon.lookupDossier(word)
            ?: return AssistantTurn(
                "I couldn't find $word in your local lexicon.",
                suggestedWords = listOf(word),
                toolEvents = listOf("get_etymology($word)"),
            )
        val summary = dossier.etymologySummary?.take(400)?.trim()
        val chain = lexicon.traceEtymology(dossier.id)
        val chainText = formatEtymologyChain(chain)
        val reply = when {
            !summary.isNullOrBlank() -> "$word: $summary"
            chainText.isNotBlank() -> "$word comes $chainText."
            else -> "I couldn't find an etymology for $word in your local lexicon."
        }
        val cousins = chain.maxByOrNull { it.depth }
            // PF-2 (PF-M15): the SQL LIMIT does the old .take(8) truncation
            // in the query, after GROUP BY dedup — same 8 chips, no over-fetch.
            ?.let { lexicon.findRootCousins(it.id, limit = 8).map { node -> node.lemma } }
            ?.filter { !it.equals(word, ignoreCase = true) } ?: emptyList()
        val chips = (dossier.doublets + cousins).distinctBy { it.lowercase(Locale.ROOT) }.take(8)
        return AssistantTurn(
            reply,
            suggestedWords = chips.ifEmpty { listOf(word) },
            toolEvents = listOf("get_etymology($word)"),
        )
    }

    private fun handleOntology(word: String, relation: String): AssistantTurn {
        val dossier = lexicon.lookupDossier(word)
        val lemmas = dossier?.let { lexicon.getOntology(it.id, relation) }
            ?.map { it.lemma }?.distinctBy { it.lowercase(Locale.ROOT) }?.take(LexiconToolRegistry.CHIP_TOP) ?: emptyList()
        val label = if (relation == "SYN") "Synonyms" else "Antonyms"
        val reply = if (lemmas.isEmpty()) "No ${label.lowercase(Locale.ROOT)} found for $word in lexicon."
        else "$label for $word: ${lemmas.take(LexiconToolRegistry.SPOKEN_TOP).joinToString(", ")}."
        return AssistantTurn(
            reply,
            suggestedWords = lemmas.ifEmpty { listOf(word) },
            toolEvents = listOf("get_ontology($word, $relation)"),
        )
    }

    /**
     * MC-M5: root-cousins questions were LLM-only — the MC-6 guard in
     * [etymologyIntent] deliberately kept them out of get_etymology, and
     * nothing else caught them. They now answer here, through the same
     * trace-then-cousins path the `find_root_cousins` tool uses, with the
     * same reply shape the guard gives for a refused cousins question.
     */
    private fun handleRootCousins(word: String): AssistantTurn {
        val dossier = lexicon.lookupDossier(word)
            ?: return AssistantTurn(
                "I couldn't find $word in your local lexicon.",
                suggestedWords = listOf(word),
                toolEvents = listOf("find_root_cousins($word)"),
            )
        val deepest = lexicon.traceEtymology(dossier.id).maxByOrNull { it.depth }
        val cousins = deepest
            ?.let { lexicon.findRootCousins(it.id, limit = LexiconToolRegistry.COUSIN_LIMIT).map { node -> node.lemma } }
            ?.filter { !it.equals(word, ignoreCase = true) }
            ?.distinctBy { it.lowercase(Locale.ROOT) } ?: emptyList()
        val reply = if (cousins.isEmpty()) "No words share the root of $word in lexicon."
        else "Words sharing the root of $word include ${cousins.take(LexiconToolRegistry.SPOKEN_TOP).joinToString(", ")}."
        return AssistantTurn(
            reply,
            suggestedWords = cousins.take(LexiconToolRegistry.CHIP_TOP).ifEmpty { listOf(word) },
            toolEvents = listOf("find_root_cousins($word)"),
        )
    }

    /**
     * M9: pins through [onPinWord], which the app wires to the same
     * `pin_to_mindmap` execution the LLM tool uses
     * ([LexiconToolRegistry.execute] → `StudioDao.pinWord`), so there is no
     * second pin path. The tool pins any word without a lexicon lookup, and
     * so does this handler.
     */
    private suspend fun handlePin(word: String): AssistantTurn {
        // tryHandle is suspend, so the pin runs directly: no runBlocking
        // bridge, and a cancelled turn now cancels the Room write instead
        // of waiting it out. Success is still confirmed only after the
        // write has committed.
        val result = try {
            onPinWord(word)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
        return result.fold(
            onSuccess = {
                AssistantTurn(
                    "Pinned $word to your mind map.",
                    suggestedWords = listOf(word),
                    toolEvents = listOf("pin_to_mindmap($word)"),
                )
            },
            onFailure = {
                AssistantTurn(
                    "I couldn't pin $word to your mind map. Please try again.",
                    toolEvents = listOf("pin_to_mindmap_failed($word)"),
                )
            },
        )
    }

    /** M9: navigates through [onOpenWord], the same callback the LLM `open_word` tool uses. */
    private fun handleOpen(word: String, target: NavigationTarget): AssistantTurn {
        onOpenWord(word, target)
        val where = if (target == NavigationTarget.ROOT_MAP) "the root map for $word" else "the dossier for $word"
        return AssistantTurn(
            "Opened $where.",
            suggestedWords = listOf(word),
            toolEvents = listOf("open_word($word -> $target)"),
        )
    }

    /**
     * M9: reverse-dictionary search over definitions, mirroring the LLM
     * `reverse_search` tool result (comma-joined lemmas from
     * [LexiconRepository.reverseSearch]) in the same reply/chip shape as
     * [handleRhymes]: top 5 spoken, top 12 as tappable chips. Chips are
     * lexicon-grounded by construction — every hit is a real lemma.
     */
    private fun handleReverseSearch(query: String): AssistantTurn {
        // MC-m10: the fetch cap is the registry's REVERSE_LIMIT (15) and
        // the spoken/chip slices are the shared SPOKEN_TOP/CHIP_TOP — the
        // same slices the LLM tool path and the guard use.
        val hits = lexicon.reverseSearch(query, limit = LexiconToolRegistry.REVERSE_LIMIT)
            .map { it.second }
            .distinctBy { it.lowercase(Locale.ROOT) }
        val reply = if (hits.isEmpty()) "No words found for \"$query\" in lexicon."
        else "Top matches for \"$query\": ${hits.take(LexiconToolRegistry.SPOKEN_TOP).joinToString(", ")}."
        return AssistantTurn(
            reply,
            suggestedWords = hits.take(LexiconToolRegistry.CHIP_TOP),
            toolEvents = listOf("reverse_search($query)"),
        )
    }

    private fun handleSoundOut(word: String, soundOut: Boolean): AssistantTurn {
        val dossier = lexicon.lookupDossier(word)
        val syls = dossier?.syllableText?.split("·")?.filter { it.isNotBlank() }
            ?.ifEmpty { listOf(word) } ?: listOf(word)
        return if (soundOut) {
            voiceOutput.soundItOut(syls)
            // The syllables are already speaking; spokenReply is the word
            // itself so the orb shows it (m17), and AiVoiceViewModel will
            // not re-speak it while the syllables are in flight.
            AssistantTurn(
                spokenReply = word,
                suggestedWords = listOf(word),
                toolEvents = listOf("sound_it_out($word)"),
            )
        } else {
            AssistantTurn(
                spokenReply = word,
                suggestedWords = listOf(word),
                toolEvents = listOf("sound_it_out($word)"),
            )
        }
    }

    // -- M9 intent matchers -------------------------------------------------

    private fun pinIntent(clean: String, activeWord: String?): VoiceIntent.PinToMindMap? {
        if (!clean.contains("mind map") && !clean.contains("mindmap") && !clean.contains("mind-map")) return null
        val verb = when {
            Regex("""\bpin\b""").containsMatchIn(clean) -> "pin"
            Regex("""\badd\b""").containsMatchIn(clean) -> "add"
            else -> return null
        }
        // Word named right after the verb ("pin melancholy ..."); a bare
        // "pin the mind map" / "pin this ..." falls back to the on-screen word.
        val word = wordImmediatelyAfter(clean, verb, activeWord)
            ?.takeUnless { it == "mind" || it == "map" }
            ?: activeWord
        return word?.let { VoiceIntent.PinToMindMap(it) }
    }

    private fun openIntent(clean: String, activeWord: String?): VoiceIntent.OpenWord? {
        val mentionsRootMap = clean.contains("root map") || clean.contains("rootmap") || clean.contains("root-map")
        val mentionsDossier = clean.contains("dossier")
        if (mentionsRootMap || mentionsDossier) {
            // "show me the dossier for melancholy" / "open the root map for this" /
            // "melancholy's dossier" / "show me the dossier" (on-screen word).
            val target = if (mentionsRootMap) NavigationTarget.ROOT_MAP else NavigationTarget.DOSSIER
            wordAfter(clean, listOf("for"))?.let { return VoiceIntent.OpenWord(it, target) }
            wordBefore(clean, listOf("dossier", "root"))?.let { return VoiceIntent.OpenWord(it, target) }
            if (clean.contains("this") || clean.contains("that") || clean.contains("it")) {
                activeWord?.let { return VoiceIntent.OpenWord(it, target) }
            }
            return activeWord?.let { VoiceIntent.OpenWord(it, target) }
        }
        if (clean.startsWith("open ") || clean.contains(" open ")) {
            wordImmediatelyAfter(clean, "open", activeWord)?.let {
                return VoiceIntent.OpenWord(it, NavigationTarget.DOSSIER)
            }
            if (clean.contains("this") || clean.contains("that") || clean.contains("it")) {
                activeWord?.let { return VoiceIntent.OpenWord(it, NavigationTarget.DOSSIER) }
            }
            return activeWord?.let { VoiceIntent.OpenWord(it, NavigationTarget.DOSSIER) }
        }
        return null
    }

    private fun reverseIntent(clean: String): VoiceIntent.ReverseSearch? {
        // "what word means a deep sadness" / "what's a word for feeling blue" /
        // "what smells like rain" / "describe: a fear of heights". Runs before
        // defineIntent: "what is a word for ..." is a reverse search, not a
        // definition of the trailing word.
        for ((pattern, queryOf) in REVERSE_PATTERNS) {
            val match = pattern.find(clean) ?: continue
            val query = queryOf(match.groupValues[1]).trim()
            if (query.isNotBlank()) return VoiceIntent.ReverseSearch(query)
        }
        return null
    }

    // -- intent matchers ----------------------------------------------------

    private fun rhymeIntent(clean: String, activeWord: String?): VoiceIntent.Rhyme? {
        if (!clean.contains("rhyme")) return null
        wordAfter(clean, listOf("with", "for"))?.let { return VoiceIntent.Rhyme(it) }
        if (clean.contains("this") || clean.contains("that")) {
            activeWord?.let { return VoiceIntent.Rhyme(it) }
        }
        return null
    }

    /**
     * MC-M5: a question about words sharing a root ("words sharing the
     * same root as X", "what words share a root with X", "X's root
     * cousins") asks for root cousins. Runs before [etymologyIntent]:
     * the bare word "root" alone ("what is the root of X") stays an
     * etymology question. The MC-6 guard in [etymologyIntent] keeps the
     * same boundary on the other side.
     */
    private fun rootCousinsIntent(clean: String, activeWord: String?): VoiceIntent.RootCousins? {
        if (!isRootCousinsQuestion(clean)) return null
        wordAfter(clean, listOf("of", "as", "with"))?.let { return VoiceIntent.RootCousins(it) }
        wordBefore(clean, listOf("root"))?.let { return VoiceIntent.RootCousins(it) }
        if (clean.contains("this") || clean.contains("that")) {
            activeWord?.let { return VoiceIntent.RootCousins(it) }
        }
        return null
    }

    private fun etymologyIntent(clean: String, activeWord: String?): VoiceIntent.Etymology? {
        if (!hasEtymologyKeyword(clean)) return null
        // MC-6: "words sharing the same root" is a find_root_cousins
        // question (LLM-only) — not an etymology question. Without this
        // guard the "root" keyword routed it to get_etymology, answering
        // with the lineage instead of the cousins.
        if (isRootCousinsQuestion(clean)) return null
        Regex("""where (does|did) ([\p{L}'-]+) come from""").find(clean)?.let {
            resolveWord(it.groupValues[2], activeWord)?.let { word -> return VoiceIntent.Etymology(word) }
        }
        wordAfter(clean, listOf("of", "from"))?.let { return VoiceIntent.Etymology(it) }
        wordBefore(clean, listOf("etymology", "origin", "roots", "root"))?.let {
            return VoiceIntent.Etymology(it)
        }
        if (clean.contains("this") || clean.contains("that")) {
            activeWord?.let { return VoiceIntent.Etymology(it) }
        }
        return null
    }

    private fun ontologyIntent(clean: String, activeWord: String?): VoiceIntent? {
        if (clean.contains("antonym") || clean.contains("opposite of")) {
            wordAfter(clean, listOf("of", "for"))?.let { return VoiceIntent.Antonyms(it) }
            if (clean.contains("this")) activeWord?.let { return VoiceIntent.Antonyms(it) }
            return null
        }
        if (clean.contains("synonym") || clean.contains("another word for") || clean.contains("other word for")) {
            wordAfter(clean, listOf("for", "of"))?.let { return VoiceIntent.Synonyms(it) }
            if (clean.contains("this")) activeWord?.let { return VoiceIntent.Synonyms(it) }
            return null
        }
        return null
    }

    private fun defineIntent(clean: String, activeWord: String?): VoiceIntent.Define? {
        if (clean.startsWith("define ")) {
            wordAfter(clean, listOf("define"))?.let { return VoiceIntent.Define(it) }
            if (clean.contains("this")) activeWord?.let { return VoiceIntent.Define(it) }
            return null
        }
        if (clean.contains("what does") && clean.contains("mean")) {
            Regex("""what does ([\p{L}'-]+) mean""").find(clean)?.let {
                resolveWord(it.groupValues[1], activeWord)?.let { word -> return VoiceIntent.Define(word) }
            }
            return null
        }
        if (clean.contains("meaning of")) {
            wordAfter(clean, listOf("of"))?.let { return VoiceIntent.Define(it) }
            return null
        }
        if (clean.startsWith("what is ") || clean.startsWith("what's ")) {
            wordAfter(clean, listOf("is", "what's"))?.let { return VoiceIntent.Define(it) }
            return null
        }
        if (clean.contains("meaning")) {
            wordBefore(clean, listOf("meaning"))?.let { return VoiceIntent.Define(it) }
            return null
        }
        return null
    }

    private fun soundIntent(clean: String, activeWord: String?): VoiceIntent? {
        if (clean.startsWith("sound out ") || clean.contains("sound out ")) {
            wordAfter(clean, listOf("out"))?.let { return VoiceIntent.SoundOut(it) }
            if (clean.contains("this")) activeWord?.let { return VoiceIntent.SoundOut(it) }
            return null
        }
        if (clean.startsWith("pronounce ") || clean.contains("pronounce ") ||
            clean.contains("how do you say ") || clean.contains("how do i say ") ||
            clean.contains("how to say ") || clean.contains("how to pronounce ")
        ) {
            wordAfter(clean, listOf("pronounce", "say"))?.let { return VoiceIntent.Pronounce(it) }
            if (clean.contains("this")) activeWord?.let { return VoiceIntent.Pronounce(it) }
            return null
        }
        return null
    }

    // -- word extraction ----------------------------------------------------

    /** First content word directly after [marker] ("open melancholy"); pronouns resolve to [activeWord]. */
    private fun wordImmediatelyAfter(clean: String, marker: String, activeWord: String?): String? {
        val match = Regex("""\b${Regex.escape(marker)}\b""").find(clean) ?: return null
        for (token in tokenize(clean.substring(match.range.last + 1))) {
            if (token in FILLERS || token == "up") continue
            return resolveWord(token, activeWord)
        }
        return null
    }

    /** First content word after the earliest of [markers]; pronouns resolve to [activeWord]. */
    private fun wordAfter(clean: String, markers: List<String>): String? {
        var best: MatchResult? = null
        for (marker in markers) {
            val match = Regex("""\b${Regex.escape(marker)}\b""").find(clean) ?: continue
            if (best == null || match.range.first < best.range.first) best = match
        }
        val rest = best?.let { clean.substring(it.range.last + 1) } ?: return null
        for (token in tokenize(rest)) {
            if (token in FILLERS) continue
            return resolveWord(token, null) ?: continue
        }
        return null
    }

    /** Content word immediately before the earliest of [keywords] ("melancholy's etymology"). */
    private fun wordBefore(clean: String, keywords: List<String>): String? {
        var best: MatchResult? = null
        for (keyword in keywords) {
            val match = Regex("""\b${Regex.escape(keyword)}\b""").find(clean) ?: continue
            if (best == null || match.range.first < best.range.first) best = match
        }
        val before = best?.let { clean.substring(0, it.range.first) } ?: return null
        val token = tokenize(before).lastOrNull() ?: return null
        if (token in FILLERS) return null
        return resolveWord(token, null)
    }

    /** Last token that is a real lemma in the lexicon (bounded to 4 lookups). */
    private fun lastKnownLemma(clean: String): String? {
        var checked = 0
        for (token in tokenize(clean).asReversed()) {
            if (token in STOPWORDS) continue
            if (++checked > 4) break
            if (lexicon.lookupDossier(token) != null) return token
        }
        return null
    }

    private fun resolveWord(token: String, activeWord: String?): String? {
        val cleaned = token.trim('\'', '-').removeSuffix("'s")
        if (cleaned.isBlank()) return null
        if (cleaned == "this" || cleaned == "that" || cleaned == "it") return activeWord
        if (cleaned in STOPWORDS) return null
        return cleaned
    }

    /**
     * MC-6: a question about words sharing a root ("words sharing the
     * root", "same root", "common root") asks for root cousins, not for
     * the word's own etymology. The bare word "root" alone ("what is the
     * root of X") stays an etymology question.
     */
    private fun isRootCousinsQuestion(clean: String): Boolean {
        if (!clean.contains("root")) return false
        return clean.contains("shar") ||
            clean.contains("same root") ||
            clean.contains("common root")
    }

    private fun hasEtymologyKeyword(clean: String): Boolean =
        clean.contains("etymology") || clean.contains("origin") || clean.contains("root") ||
            clean.contains("come from") || clean.contains("comes from") ||
            clean.contains("derived") || clean.contains("history of") ||
            clean.contains("story behind") || clean.contains("where does") ||
            clean.contains("where did")

    companion object {
        /**
         * Reverse-dictionary triggers, each mapping its capture to the query
         * handed to [LexiconRepository.reverseSearch]. "what smells like X"
         * normalises to "smell of X": the FTS query ANDs every token and
         * definitions say "smell", not "smells", so the raw phrasing would
         * miss — "smell of rain" is the shape proven to rank petrichor first
         * (LexiconDownloadManagerTest).
         */
        private val REVERSE_PATTERNS: List<Pair<Regex, (String) -> String>> = listOf(
            Regex("""^what(?:'s| is)\s+(?:a|the) word for\s+(.+)""") to { it },
            Regex("""^what(?:'s| is)\s+a word that means\s+(.+)""") to { it },
            Regex("""^what word means\s+(.+)""") to { it },
            Regex("""^which word means\s+(.+)""") to { it },
            Regex("""^what word describes\s+(.+)""") to { it },
            Regex("""^what smells? like\s+(.+)""") to { "smell of $it" },
            Regex("""^what smells? of\s+(.+)""") to { "smell of $it" },
            Regex("""^describe[:\s]+(.+)""") to { it },
        )

        /** Words skipped when scanning for a target after a marker. */
        private val FILLERS = setOf("the", "a", "an", "word", "words")

        /** Words that are never a target on their own. */
        private val STOPWORDS = FILLERS + setOf(
            "this", "that", "it", "its", "my", "your", "his", "her", "their", "our",
            "is", "are", "was", "were", "do", "does", "did", "what", "where", "when",
            "why", "how", "can", "could", "would", "should", "will", "shall", "may",
            "might", "i", "you", "he", "she", "we", "they", "me", "him", "us", "them",
            "in", "on", "at", "of", "for", "with", "from", "to", "and", "or", "but",
            "not", "no", "yes", "please", "tell", "give", "find", "show", "get", "know",
            "like", "love", "want", "need", "some", "any", "all", "about", "would",
            "go", "goes", "going", "come", "comes", "coming", "mean", "means", "say",
            "says", "sound", "pronounce", "rhyme", "rhymes", "rhyming", "define",
        )

        private val WORD_TOKEN = Regex("""[\p{L}'-]+""")

        fun normalize(utterance: String): String =
            utterance.trim().lowercase(Locale.ROOT)
                .replace('’', '\'')
                .trimEnd('?', '.', '!', '…')
                .trim()

        fun tokenize(clean: String): List<String> =
            WORD_TOKEN.findAll(clean).map { it.value }.toList()
    }
}

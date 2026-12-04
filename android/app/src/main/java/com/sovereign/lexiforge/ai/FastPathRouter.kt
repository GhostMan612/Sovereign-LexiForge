package com.sovereign.lexiforge.ai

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
    SOUND_OUT("speak_word", "word");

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
 */
class FastPathRouter(
    private val lexicon: LexiconRepository,
    private val voiceOutput: VoiceOutputEngine,
    private val personaStore: PersonaMemoryStore? = null,
) {
    fun tryHandle(utterance: String, activeWord: String? = null): AssistantTurn? {
        // Must precede rhyme/root/definition detection: those words can occur inside a preference.
        val remember = Regex("""^\s*remember\s+(?:that\s+(.+)|((?:I|I['’]m)\b.*))\s*$""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matchEntire(utterance)
        if (remember != null) {
            val fact = remember.groupValues[1].ifBlank { remember.groupValues[2] }.trim()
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
        }
    }

    /** Strict intent matchers, tried in order. Shared with [detectTargetWord]. */
    fun detectIntent(utterance: String, activeWord: String?): VoiceIntent? {
        val clean = normalize(utterance)
        rhymeIntent(clean, activeWord)?.let { return it }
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
        val word = detectTargetWord(utterance, activeWord) ?: return null
        val domain = detectDomain(utterance) ?: return null
        return domain.toToolCall(word)
    }

    // -- handlers -----------------------------------------------------------

    private fun handleRhymes(word: String): AssistantTurn {
        val rhymes = lexicon.findRhymes(word, limit = 12)
            .map { it.lemma }
            .distinctBy { it.lowercase(Locale.ROOT) }
        val reply = if (rhymes.isEmpty()) "No rhymes found for $word in lexicon."
        else "Top rhymes for $word: ${rhymes.take(5).joinToString(", ")}."
        return AssistantTurn(reply, suggestedWords = rhymes, toolEvents = listOf("find_rhymes($word)"))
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
            ?.let { lexicon.findRootCousins(it.id).map { node -> node.lemma } }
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
            ?.map { it.lemma }?.distinctBy { it.lowercase(Locale.ROOT) }?.take(12) ?: emptyList()
        val label = if (relation == "SYN") "Synonyms" else "Antonyms"
        val reply = if (lemmas.isEmpty()) "No ${label.lowercase(Locale.ROOT)} found for $word in lexicon."
        else "$label for $word: ${lemmas.take(5).joinToString(", ")}."
        return AssistantTurn(
            reply,
            suggestedWords = lemmas.ifEmpty { listOf(word) },
            toolEvents = listOf("get_ontology($word, $relation)"),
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

    // -- intent matchers ----------------------------------------------------

    private fun rhymeIntent(clean: String, activeWord: String?): VoiceIntent.Rhyme? {
        if (!clean.contains("rhyme")) return null
        wordAfter(clean, listOf("with", "for"))?.let { return VoiceIntent.Rhyme(it) }
        if (clean.contains("this") || clean.contains("that")) {
            activeWord?.let { return VoiceIntent.Rhyme(it) }
        }
        return null
    }

    private fun etymologyIntent(clean: String, activeWord: String?): VoiceIntent.Etymology? {
        if (!hasEtymologyKeyword(clean)) return null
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

    private fun hasEtymologyKeyword(clean: String): Boolean =
        clean.contains("etymology") || clean.contains("origin") || clean.contains("root") ||
            clean.contains("come from") || clean.contains("comes from") ||
            clean.contains("derived") || clean.contains("history of") ||
            clean.contains("story behind") || clean.contains("where does") ||
            clean.contains("where did")

    companion object {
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

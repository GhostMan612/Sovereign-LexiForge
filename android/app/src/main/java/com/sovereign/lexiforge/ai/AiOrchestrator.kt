package com.sovereign.lexiforge.ai

import java.util.Locale
import org.json.JSONObject

/**
 * Deterministic fast path first, then a bounded ReAct loop:
 * LLM -> tools -> grounded results: 3 local / 4 cloud tool hops, then a final completion.
 *
 * Two grounding nets catch what the fast path and the model miss:
 * - RAG-lite pre-retrieval: on hop 0, if the utterance names a lexicon domain
 *   and a target word, the matching tool runs first and its result is already
 *   in the context when the model answers.
 * - Domain guard: prose with no tool calls is never spoken verbatim for a
 *   tool-domain question, and a refusal is never spoken when the lexicon can
 *   answer. The matching tool auto-executes and its result becomes the spoken
 *   answer (or an honest "couldn't find" when the lexicon has nothing).
 */
class AiOrchestrator(
    private val fastPathRouter: FastPathRouter,
    private val toolRegistry: LexiconToolRegistry,
    private val llmProvider: LlmProvider,
    private val maxHops: Int = 4,
    private val contextBudgetChars: Int = ToolContextBudget.FULL_CONTEXT_BUDGET_CHARS,
    private val onDebugLog: ((String) -> Unit)? = null,
    private val personaStore: PersonaMemoryStore? = null,
    private val liveSession: () -> PersonaTelemetry = { PersonaTelemetry() },
) {
    suspend fun handleUserUtterance(utterance: String, activeWord: String? = null): AssistantTurn {
        fastPathRouter.tryHandle(utterance, activeWord)?.let { return it }

        val history = mutableListOf<ToolExchange>()
        // RAG-lite: ground hop 0 before the model sees the question.
        prefetch(utterance, activeWord)?.let { history += it }

        repeat(maxHops) { hop ->
            val response = llmProvider.complete(
                prompt = if (hop == 0) {
                    utterance
                } else {
                    "$utterance\n\nTool results are provided in the grounded context. " +
                        "Answer now, or call one more tool only if strictly necessary."
                },
                toolContextJson = buildToolContext(history, creativeContext(utterance, activeWord)),
                tools = toolRegistry.toolSpecs(),
            )
            onDebugLog?.invoke("hop=$hop content=${response.content.take(300)} calls=${response.toolCalls.map { it.name }}")
            if (response.toolCalls.isEmpty()) {
                guard(utterance, activeWord, response.content, history, response.requiresModelSetup)
                    ?.let { return it }
                return AssistantTurn(
                    spokenReply = response.content.trim(),
                    suggestedWords = suggestedWordsFrom(response.content),
                    toolEvents = history.toEvents(),
                    requiresModelSetup = response.requiresModelSetup,
                )
            }
            response.toolCalls.take(MAX_CALLS_PER_HOP).forEach { call ->
                val result = runCatching { toolRegistry.execute(call) }
                    .getOrElse { error -> "tool_error: ${error.message ?: "unknown error"}" }
                history += ToolExchange(call, result)
            }
        }

        // Budget exhausted: force a grounded final answer with no tools available.
        val final = llmProvider.complete(
            "$utterance\n\nYou have used the maximum number of tool hops. " +
                "Answer now using only the tool results; do not call any more tools.",
            buildToolContext(history, creativeContext(utterance, activeWord)),
            emptyList(),
        )
        onDebugLog?.invoke("final content=${final.content.take(300)}")
        guard(utterance, activeWord, final.content, history, final.requiresModelSetup)
            ?.let { return it }
        return AssistantTurn(
            spokenReply = final.content.trim(),
            suggestedWords = suggestedWordsFrom(final.content),
            toolEvents = history.toEvents(),
            requiresModelSetup = final.requiresModelSetup,
        )
    }

    /** RAG-lite: one canonical tool call for the utterance's domain+target, if visible. */
    private suspend fun prefetch(utterance: String, activeWord: String?): ToolExchange? {
        val call = fastPathRouter.detectPrefetch(utterance, activeWord) ?: return null
        val result = runCatching { toolRegistry.execute(call) }.getOrNull() ?: return null
        onDebugLog?.invoke("rag-lite prefetch ${call.name}(${call.args}) -> ${result.take(120)}")
        return ToolExchange(call, result)
    }

    /**
     * Never speak ungrounded prose for a tool-domain question, and never speak
     * a refusal when the lexicon can answer. Returns a deterministic turn
     * built from the auto-executed tool result, or null to keep the LLM prose.
     */
    private suspend fun guard(
        utterance: String,
        activeWord: String?,
        content: String,
        history: List<ToolExchange>,
        requiresModelSetup: Boolean,
    ): AssistantTurn? {
        if (requiresModelSetup) return null
        val call = fastPathRouter.detectPrefetch(utterance, activeWord) ?: return null
        val isRefusal = REFUSAL_PATTERNS.any { it.containsMatchIn(content) }
        if (!isRefusal && history.isNotEmpty()) return null
        // Reuse a prefetch result when the same call already ran: re-executing
        // speak_word would speak the word twice.
        val prior = history.firstOrNull { it.call == call }
        val result = prior?.result
            ?: runCatching { toolRegistry.execute(call) }.getOrNull() ?: return null
        val turn = deterministicTurn(call, result) ?: return null
        onDebugLog?.invoke("guard auto-executed ${call.name}(${call.args}) -> ${result.take(120)}")
        return if (prior != null) turn.copy(toolEvents = history.toEvents())
        else turn.copy(toolEvents = (history + ToolExchange(call, result)).toEvents())
    }

    /** Spoken answer built from a tool result; never invents, never refuses. */
    private fun deterministicTurn(call: ToolCall, result: String): AssistantTurn? {
        val word = call.args["word"] ?: call.args["lemma"] ?: return null
        val domain = when (call.name) {
            "find_rhymes" -> LexiconDomain.RHYME
            "get_etymology", "trace_etymology" -> LexiconDomain.ETYMOLOGY
            "lookup_word" -> LexiconDomain.DEFINE
            "get_ontology" -> if (call.args["relation"] == "ANT") LexiconDomain.ANTONYM else LexiconDomain.SYNONYM
            "speak_word" -> LexiconDomain.SOUND_OUT
            else -> return null
        }
        return when (domain) {
            LexiconDomain.RHYME -> {
                val rhymes = result.split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinctBy { it.lowercase(Locale.ROOT) }
                if (rhymes.isEmpty()) {
                    AssistantTurn("No rhymes found for $word in lexicon.", suggestedWords = listOf(word))
                } else {
                    AssistantTurn(
                        "Top rhymes for $word: ${rhymes.take(5).joinToString(", ")}.",
                        suggestedWords = rhymes.take(12),
                    )
                }
            }
            LexiconDomain.ETYMOLOGY -> {
                val summary = result.substringAfter("etymology of $word: ", "").substringBefore(" | chain:").trim()
                val spoken = when {
                    summary.isNotBlank() -> "$word: ${summary.take(400)}"
                    result.contains("chain: ") -> {
                        val chain = result.substringAfter("chain: ")
                            .substringBefore(" | morph:").substringBefore(" | doublets:").trim()
                        val spokenChain = chainStringToSpoken(chain)
                        if (spokenChain.isNotBlank()) "$word comes $spokenChain." else null
                    }
                    else -> null
                } ?: "I couldn't find an etymology for $word in your local lexicon."
                AssistantTurn(spoken, suggestedWords = listOf(word))
            }
            LexiconDomain.DEFINE -> {
                if (result == "not_found") {
                    AssistantTurn("I couldn't find $word in your local lexicon.", suggestedWords = listOf(word))
                } else {
                    AssistantTurn(result.substringBefore(" | etym:").trim().take(400), suggestedWords = listOf(word))
                }
            }
            LexiconDomain.SYNONYM, LexiconDomain.ANTONYM -> {
                val label = if (domain == LexiconDomain.SYNONYM) "Synonyms" else "Antonyms"
                val lemmas = result.split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinctBy { it.lowercase(Locale.ROOT) }
                if (lemmas.isEmpty()) {
                    AssistantTurn("No ${label.lowercase(Locale.ROOT)} found for $word in lexicon.", suggestedWords = listOf(word))
                } else {
                    AssistantTurn(
                        "$label for $word: ${lemmas.take(5).joinToString(", ")}.",
                        suggestedWords = lemmas.take(12),
                    )
                }
            }
            LexiconDomain.SOUND_OUT -> {
                // speak_word already spoke the word/syllables; nothing extra to say.
                AssistantTurn(spokenReply = "", suggestedWords = listOf(word))
            }
        }
    }

    private data class ToolExchange(val call: ToolCall, val result: String)

    private fun creativeContext(utterance: String, activeWord: String?): String {
        val state = liveSession()
        return personaStore?.contextSlice(utterance, activeWord, state.bpm, state.flowPattern).orEmpty()
    }

    private fun buildToolContext(history: List<ToolExchange>, creativeContext: String): String {
        val trimmed = history.map {
            it.copy(result = ToolContextBudget.trimResult(it.result, contextBudgetChars, history.size))
        }
        return trimmed.mapIndexed { index, exchange ->
            val args = exchange.call.args.entries.joinToString(prefix = "{", postfix = "}") { (key, value) ->
                "${jsonQuote(key)}:${jsonQuote(value)}"
            }
            "\"step${index + 1}\":{" +
                "\"tool\":${jsonQuote(exchange.call.name)}," +
                "\"args\":$args," +
                "\"result\":${jsonQuote(exchange.result)}}"
        }.toMutableList().let { steps ->
            if (creativeContext.isNotBlank()) steps.add(0, "\"creative_context\":${jsonQuote(creativeContext)}")
            ToolContextBudget.fitJson(steps.joinToString(prefix = "{", postfix = "}"), contextBudgetChars)
        }
    }

    private fun jsonQuote(value: String): String = buildString {
        append('"')
        value.forEach { character ->
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (character.code < 0x20) {
                    append("\\u")
                    append(character.code.toString(16).padStart(4, '0'))
                } else {
                    append(character)
                }
            }
        }
        append('"')
    }

    private fun List<ToolExchange>.toEvents(): List<String> =
        map { "${it.call.name}(${it.call.args}) -> ${it.result.take(120)}" }

    private fun suggestedWordsFrom(text: String): List<String> =
        QUOTED_WORD.findAll(text).map { it.groupValues[1] }.distinctBy { it.lowercase(Locale.ROOT) }.take(8).toList()

    private companion object {
        const val MAX_CALLS_PER_HOP = 4
        val QUOTED_WORD = Regex("""'([A-Za-z][A-Za-z-]{1,30})'""")

        /** "I don't have the ability to look up rhymes" and its siblings. */
        val REFUSAL_PATTERNS = listOf(
            Regex("""don'?t have the ability""", RegexOption.IGNORE_CASE),
            Regex("""do not have the ability""", RegexOption.IGNORE_CASE),
            Regex("""can'?t look up""", RegexOption.IGNORE_CASE),
            Regex("""cannot look up""", RegexOption.IGNORE_CASE),
            Regex("""don'?t have the capability""", RegexOption.IGNORE_CASE),
            Regex("""can'?t (find|provide|generate|give)""", RegexOption.IGNORE_CASE),
            Regex("""unable to (look up|find|provide|generate)""", RegexOption.IGNORE_CASE),
            Regex("""i'?m sorry""", RegexOption.IGNORE_CASE),
        )
    }
}

/**
 * Deterministic cap on the tool-context JSON handed to the model.
 * Shared budget for grounded results and creative context. Character caps bound transport,
 * not token count; LocalGgufLlmProvider additionally checks the real model tokenizer.
 */
object ToolContextBudget {
    const val LITE_CONTEXT_BUDGET_CHARS = 1000
    const val FULL_CONTEXT_BUDGET_CHARS = 2600

    fun maxCharsFor(nCtx: Int): Int =
        if (nCtx <= 1024) LITE_CONTEXT_BUDGET_CHARS else FULL_CONTEXT_BUDGET_CHARS

    /** Truncate one tool result to its per-step share of the budget. */
    fun trimResult(result: String, maxChars: Int, steps: Int = 1): String {
        if (steps <= 0 || result.isEmpty()) return result
        // 90% factor absorbs JSON quoting/escaping expansion around each result.
        val perStep = ((maxChars * 0.9) - JSON_OVERHEAD_PER_STEP * steps) / steps
        val cap = perStep.coerceAtLeast(MIN_RESULT_CHARS.toDouble()).toInt()
        return if (result.length <= cap) result else result.take(cap) + "…"
    }

    /** Shrink values before dropping old steps. Never cut serialized JSON mid-string. */
    fun fitJson(json: String, maxChars: Int): String {
        require(maxChars >= 2)
        val root = runCatching { JSONObject(json.ifBlank { "{}" }) }
            .getOrElse { JSONObject().put("context", json) }
        fun shorten(node: JSONObject, stringLimit: Int) {
            node.keys().asSequence().toList().forEach { key ->
                when (val value = node.opt(key)) {
                    is JSONObject -> shorten(value, stringLimit)
                    is String -> if (key != "tool") node.put(key, PersonaMemoryStore.bounded(value, stringLimit))
                }
            }
        }
        var limit = maxChars.coerceAtLeast(8)
        while (root.toString().length > maxChars && limit > 8) {
            limit = (limit / 2).coerceAtLeast(8)
            shorten(root, limit)
        }
        while (root.toString().length > maxChars && root.length() > 0) {
            // Prefer keeping live context and the most recent grounded step.
            val keys = root.keys().asSequence().toList()
            val oldestStep = keys.filter { it.startsWith("step") }
                .minByOrNull { it.removePrefix("step").toIntOrNull() ?: Int.MAX_VALUE }
            root.remove(oldestStep ?: keys.firstOrNull { it != "creative_context" } ?: keys.first())
        }
        return root.toString()
    }

    private const val JSON_OVERHEAD_PER_STEP = 120
    private const val MIN_RESULT_CHARS = 60
}

/** "Middle English:malencolie() -> Old French:melancolie()" -> spoken form. */
internal fun chainStringToSpoken(chain: String): String {
    val segments = chain.split(" -> ").mapNotNull { seg ->
        val era = seg.substringBefore(":").trim()
        val rest = seg.substringAfter(":", "").trim()
        if (era.isEmpty() || rest.isEmpty() || era == seg) return@mapNotNull null
        val lemma = rest.substringBefore("(").trim()
        val gloss = rest.substringAfter("(", "").substringBefore(")").trim()
        if (lemma.isEmpty()) null
        else "from $era $lemma" + if (gloss.isNotBlank()) " ($gloss)" else ""
    }
    return segments.joinToString(", ")
}

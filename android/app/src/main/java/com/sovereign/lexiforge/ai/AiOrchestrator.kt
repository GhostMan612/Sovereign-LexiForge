// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/**
 * Deterministic fast path first, then a bounded ReAct loop:
 * LLM -> tools -> grounded results: 3 local / 4 cloud tool hops, then a final completion.
 *
 * Two grounding nets catch what the fast path and the model miss:
 * - RAG-lite pre-retrieval: on hop 0, if the utterance names a lexicon domain
 *   and a target word, the matching tool runs first and its result is already
 *   in the context when the model answers.
 * - Domain guard: runs on EVERY turn with a resolvable domain+target, even
 *   when prefetch already filled the history — prose with no tool calls is
 *   never spoken verbatim for a tool-domain question, and a refusal is never
 *   spoken when the lexicon can answer. The matching tool auto-executes and
 *   its result becomes the spoken answer (or an honest "couldn't find" when
 *   the lexicon has nothing). A refusal for a domain question with no
 *   resolvable target word gets a generic grounded fallback instead.
 * - Speak safety: a `speak_word` already in the history is never re-executed
 *   by a later hop, and no prose reply may truncate syllables already
 *   speaking — those turns return an empty spoken reply.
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
    /**
     * R6: synchronous connectivity pre-flight, wired only for the cloud
     * engine by [LexiForgeApp.configureAi] (null = no gate: the offline
     * default path and the on-device engine never consult it). A failed
     * pre-flight throws [LlmFailureException] with [NetResult.Offline] so
     * an airplane-mode cloud turn fails at once instead of paying the full
     * 30 s connect timeout — and never as a spoken reply.
     */
    private val connectivityCheck: (() -> Boolean)? = null,
    /**
     * R6: wall-clock cap for one whole turn (all hops + the budget-exhausted
     * final call). Without it a turn is up to 5 sequential 180 s calls —
     * ~15 min of sequential timeouts (X-m4). The cap is a proposal, not a
     * rule Glenn set: 10 minutes allows three full 180 s calls and still
     * bounds the pathological turn; adjust the number, not the mechanism.
     * A timeout stops the native generation too ([cancelGeneration]) — a
     * cancelled coroutine alone cannot interrupt the blocking JNI call.
     * Cancellation by the user still propagates as [CancellationException];
     * only a genuine timeout returns the timeout turn.
     */
    private val turnTimeoutMs: Long = DEFAULT_TURN_TIMEOUT_MS,
) {
    /**
     * SW-K2: forward a turn-cancel to the provider's native abort (if any).
     * Cloud/offline providers ignore it — their turns already abort on
     * coroutine cancellation.
     */
    fun cancelGeneration() {
        llmProvider.cancelGeneration()
    }

    /**
     * R6: the whole turn runs under the turn deadline. [withTimeoutOrNull]
     * returns null only on a genuine timeout — an external cancellation
     * still throws [CancellationException] and propagates.
     */
    suspend fun handleUserUtterance(utterance: String, activeWord: String? = null): AssistantTurn {
        val turn = withTimeoutOrNull(turnTimeoutMs) { runTurn(utterance, activeWord) }
        if (turn != null) return turn
        // Timed out, not cancelled: stop the native generation too, or the
        // GGUF decode would keep running behind the timeout message.
        cancelGeneration()
        onDebugLog?.invoke("turn timed out after ${turnTimeoutMs}ms")
        return AssistantTurn(spokenReply = TURN_TIMEOUT_MESSAGE)
    }

    private suspend fun runTurn(utterance: String, activeWord: String? = null): AssistantTurn {
        fastPathRouter.tryHandle(utterance, activeWord)?.let { return it }

        // R6: offline pre-flight — cloud only (connectivityCheck is null for
        // the offline and on-device engines). Runs after the fast path, so
        // offline commands still work with no connection.
        if (connectivityCheck?.invoke() == false) {
            throw LlmFailureException(NetResult.Offline())
        }

        val history = mutableListOf<ToolExchange>()
        // MB-P1: per-turn failure budget (Glenn's rule: 2). A failing
        // call the model keeps re-emitting is executed at most twice;
        // a deterministic (non-retryable) failure is executed once.
        // The budget is per turn — a fresh turn starts at zero.
        val failures = FailureBudget()
        // RAG-lite: ground hop 0 before the model sees the question.
        prefetch(utterance, activeWord, failures)?.let { history += it }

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
            // MB-M1: malformed model calls surface as error markers in the
            // history, so the next hop's grounded context shows the model
            // what it got wrong instead of the calls vanishing silently.
            recordMalformed(history, response)
            onDebugLog?.invoke("hop=$hop content=${response.content.take(300)} calls=${response.toolCalls.map { it.name }}")
            if (response.toolCalls.isEmpty()) {
                guard(utterance, activeWord, response.content, history, response.requiresModelSetup, failures)
                    ?.let { return it }
                return AssistantTurn(
                    spokenReply = spokenReplyFor(response.content, history),
                    suggestedWords = suggestedWordsFrom(response.content),
                    toolEvents = history.toEvents(),
                    requiresModelSetup = response.requiresModelSetup,
                )
            }
            response.toolCalls.take(MAX_CALLS_PER_HOP).forEach { call ->
                // M2: prefetch may already have executed (and spoken) this exact
                // call before hop 0. Executing it again would speak it twice.
                // MC-4: the same holds for the action tools — a prefetched pin
                // or remember must not run twice (pinWord is idempotent, but
                // a redundant write and a redundant history entry are still
                // wrong), and a prefetched reverse/open need not run again.
                if (call.name in DUPLICATE_SKIP_TOOLS && history.any { it.call == call }) {
                    onDebugLog?.invoke("skipping duplicate ${call.name} ${call.args} already in history")
                    return@forEach
                }
                // MB-P1: the budget is spent — do not execute the call
                // again. A marker goes into the history so the model sees
                // the failure is closed, not retryable, and moves on.
                // Markers are flagged (budgetSkipped) so the guard never
                // mistakes one for a tool result.
                if (failures.exhausted(call)) {
                    val marker = if (failures.isNonRetryable(call)) {
                        "not_retryable: ${call.name} failed deterministically earlier this turn; do not call it again"
                    } else {
                        "retry_budget_exhausted: ${call.name} already failed $MAX_RETRY_ATTEMPTS_PER_CALL times this turn; do not call it again"
                    }
                    onDebugLog?.invoke("skipping ${call.name} ${call.args}: $marker")
                    history += ToolExchange(call, marker, budgetSkipped = true)
                    return@forEach
                }
                // MC-2: a thrown tool failure is an envelope error, not a
                // bare "tool_error: …" string, and it never leaks the
                // exception message into the model context.
                // Cancellation is rethrown (main's structured-concurrency
                // hygiene), never converted into an envelope error.
                val result = try {
                    toolRegistry.execute(call)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    ToolResult.error(
                        call.name, "exception",
                        "the ${call.name} tool failed unexpectedly (${error::class.simpleName ?: "error"})",
                        "retry the request once; if it repeats, the lexicon may need attention",
                    )
                }
                failures.record(call, result)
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
        // MB-M1: a malformed call on the final hop is still recorded — the
        // guard below reads the history, and the marker is the only trace
        // the call ever existed.
        recordMalformed(history, final)
        onDebugLog?.invoke("final content=${final.content.take(300)}")
        guard(utterance, activeWord, final.content, history, final.requiresModelSetup, failures)
            ?.let { return it }
        return AssistantTurn(
            spokenReply = spokenReplyFor(final.content, history),
            suggestedWords = suggestedWordsFrom(final.content),
            toolEvents = history.toEvents(),
            requiresModelSetup = final.requiresModelSetup,
        )
    }

    /** RAG-lite: one canonical tool call for the utterance's domain+target, if visible. */
    private suspend fun prefetch(
        utterance: String,
        activeWord: String?,
        failures: FailureBudget,
    ): ToolExchange? {
        val call = fastPathRouter.detectPrefetch(utterance, activeWord) ?: return null
        // MB-P1: a failed prefetch counts toward the turn's budget — the
        // model must not get two free re-emissions of a call that already
        // proved it fails before hop 0. A thrown prefetch failure records
        // as the same "exception" envelope the hop loop would have built.
        val result = try {
            toolRegistry.execute(call)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failures.record(
                call,
                ToolResult.error(
                    call.name, "exception",
                    "the ${call.name} tool failed unexpectedly (${error::class.simpleName ?: "error"})",
                    "retry the request once; if it repeats, the lexicon may need attention",
                ),
            )
            return null
        }
        failures.record(call, result)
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
        failures: FailureBudget,
    ): AssistantTurn? {
        if (requiresModelSetup) return null
        val isRefusal = REFUSAL_PATTERNS.any { it.containsMatchIn(content) }
        val call = fastPathRouter.detectPrefetch(utterance, activeWord)
        if (call == null) {
            // m33: a domain question with no resolvable target word has nothing
            // to ground against. A refusal there still gets an honest grounded
            // answer instead of the model's refusal spoken verbatim.
            return if (isRefusal && fastPathRouter.detectDomain(utterance) != null) {
                genericFallbackTurn(history)
            } else null
        }
        // M1: no history early-return. RAG-lite prefetch fills history before
        // hop 0, so returning early when history is non-empty let ungrounded
        // prose be spoken verbatim for exactly the questions this guard exists
        // to ground. The guard runs on every turn with a resolvable prefetch.
        // Reuse a prefetch result when the same call already ran: re-executing
        // speak_word would speak the word twice. Budget markers are not
        // results — the guard never treats one as a tool answer.
        val prior = history.firstOrNull { it.call == call && !it.budgetSkipped }
        val result = prior?.result
            ?: if (failures.exhausted(call)) {
                // MB-P1: the hop loop already proved this call fails; the
                // guard does not spend an execution re-proving it.
                onDebugLog?.invoke("guard skipping ${call.name}(${call.args}): failure budget exhausted")
                return if (isRefusal) genericFallbackTurn(history) else null
            } else try {
                toolRegistry.execute(call)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return if (isRefusal) genericFallbackTurn(history) else null
            }
        val turn = deterministicTurn(call, result) ?: return null
        onDebugLog?.invoke("guard auto-executed ${call.name}(${call.args}) -> ${result.take(120)}")
        // M3: a speak_word already in the history is speaking (or has spoken);
        // a prose-length reply would be spoken via speakNormal, whose enqueue
        // stops the in-flight syllables mid-word. Say nothing extra.
        val spoken = spokenReplyFor(turn.spokenReply, history)
        return if (prior != null) turn.copy(spokenReply = spoken, toolEvents = history.toEvents())
        else turn.copy(spokenReply = spoken, toolEvents = (history + ToolExchange(call, result)).toEvents())
    }

    /**
     * M3: whenever a `speak_word` call is already in the history, the spoken
     * reply is empty — nothing may truncate the syllables in flight.
     */
    private fun spokenReplyFor(content: String, history: List<ToolExchange>): String =
        // MB-P1: a budget marker is not a speak — a failed speak_word the
        // budget refused to re-execute must not silence the reply.
        if (history.any { it.call.name == "speak_word" && !it.budgetSkipped }) "" else content.trim()

    /** m33: honest grounded answer when no target word can be resolved. */
    private fun genericFallbackTurn(history: List<ToolExchange>): AssistantTurn =
        AssistantTurn(spokenReply = NO_TARGET_FALLBACK, toolEvents = history.toEvents())

    /** Spoken answer built from a tool result; never invents, never refuses. */
    private fun deterministicTurn(call: ToolCall, result: String): AssistantTurn? {
        // MC-4: the four action tools answer deterministically too, mirroring
        // the fast-path handlers' replies so a refusal still gets the same
        // answer the fast path would have given. An error result answers
        // honestly instead of speaking the refusal; a missing arg means the
        // call was never grounded, so the guard falls through to the prose.
        when (call.name) {
            "pin_to_mindmap" -> {
                val word = call.args["word"] ?: return null
                return if (ToolResult.isOk(result)) {
                    AssistantTurn("Pinned $word to your mind map.", suggestedWords = listOf(word))
                } else {
                    AssistantTurn("I couldn't pin $word to your mind map.", suggestedWords = listOf(word))
                }
            }
            "open_word" -> {
                val word = call.args["word"] ?: return null
                val where = if (call.args["target"] == "root_map") "the root map for $word" else "the dossier for $word"
                return if (ToolResult.isOk(result)) {
                    AssistantTurn("Opened $where.", suggestedWords = listOf(word))
                } else {
                    AssistantTurn("I couldn't open $word.", suggestedWords = listOf(word))
                }
            }
            "reverse_search" -> {
                val query = call.args["keywords"] ?: return null
                val hits = ToolResult.listItems(result).distinctBy { it.lowercase(Locale.ROOT) }
                return if (hits.isEmpty()) {
                    AssistantTurn("No words found for \"$query\" in lexicon.")
                } else {
                    AssistantTurn(
                        "Top matches for \"$query\": ${hits.take(LexiconToolRegistry.SPOKEN_TOP).joinToString(", ")}.",
                        suggestedWords = hits.take(LexiconToolRegistry.CHIP_TOP),
                    )
                }
            }
            "remember_preference" -> {
                if (call.args["fact"].isNullOrBlank()) return null
                return when {
                    ToolResult.payloadOf(result) == "memory_already_saved" ->
                        AssistantTurn("That preference is already in memory.")
                    ToolResult.isOk(result) ->
                        AssistantTurn("Remembered your creative preference.")
                    else -> AssistantTurn("I couldn't save that preference.")
                }
            }
        }
        val word = call.args["word"] ?: call.args["lemma"] ?: return null
        // MC-2: parse through the envelope. An error or empty-ok result has
        // no payload to speak from; the list branches below already answer
        // honestly on an empty list, and DEFINE answers not-found here.
        val payload = ToolResult.payloadOf(result)
        val domain = when (call.name) {
            "find_rhymes" -> LexiconDomain.RHYME
            "get_etymology" -> LexiconDomain.ETYMOLOGY
            "lookup_word" -> LexiconDomain.DEFINE
            "get_ontology" -> if (call.args["relation"] == "ANT") LexiconDomain.ANTONYM else LexiconDomain.SYNONYM
            "speak_word" -> LexiconDomain.SOUND_OUT
            else -> return null
        }
        return when (domain) {
            LexiconDomain.RHYME -> {
                // MC-3: the tool result labels tiers ("lemma (TIER)");
                // the deterministic reply and the chips use bare lemmas —
                // a chip must be a tappable word and TTS reads the reply
                // aloud. The tiers stay visible to the model in the tool
                // result itself, which is what MC-M6 asked for.
                val rhymes = ToolResult.listItems(result)
                    .map { ToolResult.bareLemma(it) }
                    .distinctBy { it.lowercase(Locale.ROOT) }
                if (rhymes.isEmpty()) {
                    AssistantTurn("No rhymes found for $word in lexicon.", suggestedWords = listOf(word))
                } else {
                    AssistantTurn(
                        "Top rhymes for $word: ${rhymes.take(LexiconToolRegistry.SPOKEN_TOP).joinToString(", ")}.",
                        suggestedWords = rhymes.take(LexiconToolRegistry.CHIP_TOP),
                    )
                }
            }
            LexiconDomain.ETYMOLOGY -> {
                val text = payload.orEmpty()
                val summary = text.substringAfter("etymology of $word: ", "").substringBefore(" | chain:").trim()
                val spoken = when {
                    summary.isNotBlank() -> "$word: ${summary.take(400)}"
                    text.contains("chain: ") -> {
                        val chain = text.substringAfter("chain: ")
                            .substringBefore(" | morph:").substringBefore(" | doublets:").trim()
                        val spokenChain = chainStringToSpoken(chain)
                        if (spokenChain.isNotBlank()) "$word comes $spokenChain." else null
                    }
                    else -> null
                } ?: "I couldn't find an etymology for $word in your local lexicon."
                AssistantTurn(spoken, suggestedWords = listOf(word))
            }
            LexiconDomain.DEFINE -> {
                if (payload == null) {
                    AssistantTurn("I couldn't find $word in your local lexicon.", suggestedWords = listOf(word))
                } else {
                    val spoken = payload.substringBefore(" | etym:")
                        .substringBefore(ToolResult.TRUNCATED_MARKER).trim().take(400)
                    AssistantTurn(spoken, suggestedWords = listOf(word))
                }
            }
            LexiconDomain.SYNONYM, LexiconDomain.ANTONYM -> {
                val label = if (domain == LexiconDomain.SYNONYM) "Synonyms" else "Antonyms"
                val lemmas = ToolResult.listItems(result)
                    .distinctBy { it.lowercase(Locale.ROOT) }
                if (lemmas.isEmpty()) {
                    AssistantTurn("No ${label.lowercase(Locale.ROOT)} found for $word in lexicon.", suggestedWords = listOf(word))
                } else {
                    AssistantTurn(
                        "$label for $word: ${lemmas.take(LexiconToolRegistry.SPOKEN_TOP).joinToString(", ")}.",
                        suggestedWords = lemmas.take(LexiconToolRegistry.CHIP_TOP),
                    )
                }
            }
            LexiconDomain.SOUND_OUT -> {
                // speak_word already spoke the word/syllables; nothing extra to say.
                AssistantTurn(spokenReply = "", suggestedWords = listOf(word))
            }
        }
    }

    /**
     * MB-P1: a marker exchange is not a tool result. `budgetSkipped`
     * marks history entries the failure budget refused to execute, so
     * the guard never mistakes one for a grounded answer and M3 never
     * treats a failed `speak_word` as syllables in flight.
     */
    private data class ToolExchange(
        val call: ToolCall,
        val result: String,
        val budgetSkipped: Boolean = false,
    )

    private fun creativeContext(utterance: String, activeWord: String?): String {
        val state = liveSession()
        return personaStore?.contextSlice(utterance, activeWord, state.bpm, state.flowPattern).orEmpty()
    }

    private fun buildToolContext(history: List<ToolExchange>, creativeContext: String): String {
        val trimmed = history.map {
            // MB-m5: a secret-shaped string in a tool result is masked
            // before it reaches the model; the error-envelope redaction
            // below it only strips server text from error results.
            it.copy(result = ToolContextBudget.trimResult(SecretScrubber.scrub(redactForModel(it.result)), contextBudgetChars, history.size))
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
            // LA-m2: volatile telemetry goes LAST, never first. The native
            // generate caches the previous turn's suffix and reuses its
            // common leading tokens (jni.cpp); creative_context changes
            // every turn (bpm / flow pattern), so at index 0 it poisoned
            // the whole suffix and suffix KV reuse was ~dead. Stable
            // grounded steps lead, so an unchanged leading run reuses its
            // cached KV cells; the request (last in the suffix) never
            // blocks reuse of the context before it.
            if (creativeContext.isNotBlank()) steps.add("\"creative_context\":${jsonQuote(SecretScrubber.scrub(creativeContext))}")
            ToolContextBudget.fitJson(steps.joinToString(prefix = "{", postfix = "}"), contextBudgetChars)
        }
    }

    /**
     * MB-M1: a malformed model call is an isError-style marker in the
     * history, not a silent drop. The next hop's grounded context shows
     * the model the call failed and why, so it can re-issue the call
     * correctly. Markers are flagged (budgetSkipped) so the guard never
     * mistakes one for a tool result and M3 never treats one as speech
     * in flight; they are never executed.
     */
    private fun recordMalformed(history: MutableList<ToolExchange>, response: LlmResponse) {
        response.malformedToolCalls.forEach { detail ->
            history += ToolExchange(
                ToolCall("invalid_tool_call", mapOf("detail" to detail)),
                ToolResult.error(
                    "invalid_tool_call", "malformed_args",
                    "a tool call the model emitted could not be used ($detail)",
                    "re-issue the call with valid JSON arguments matching the tool schema",
                ),
                budgetSkipped = true,
            )
        }
    }

    /**
     * MC-9 (MC-m17): a tool error envelope never reaches the model with
     * its message + fix hint — an error result enters the LLM-bound
     * context as its code only (`error: lookup_word:not_found`). The
     * model still sees the call failed and why, by code; echoed input
     * (and any future server text) stays out of the cloud prompt. The
     * full envelope is untouched everywhere else — tool events shown to
     * the user keep it; only this model-bound copy is redacted.
     */
    private fun redactForModel(result: String): String = when {
        !ToolResult.isError(result) -> result
        else -> "error: ${ToolResult.errorCode(result) ?: "unknown"}"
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

    /**
     * Chips from LLM prose: only words the lexicon actually contains. A quoted
     * hallucination must never become a tappable chip (m32) — tapping it would
     * land on "not found in the local lexicon". Validated through the same
     * read-only `lookup_word` path the tools use; fail-closed on error.
     * Chips from tool results (deterministic turns) are already lexicon-grounded.
     */
    private suspend fun suggestedWordsFrom(text: String): List<String> {
        val quoted = QUOTED_WORD.findAll(text).map { it.groupValues[1] }
            .distinctBy { it.lowercase(Locale.ROOT) }.take(8).toList()
        if (quoted.isEmpty()) return emptyList()
        return quoted.filter { word ->
            // MC-2: an error envelope is not a lexicon hit. Cancellation is
            // rethrown (main's structured-concurrency hygiene), never
            // swallowed into a false chip.
            try {
                !ToolResult.isError(toolRegistry.execute(ToolCall("lookup_word", mapOf("lemma" to word))))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
        }
    }

    private companion object {
        /** MC-4: tools whose prefetch execution must not repeat in a hop. */
        val DUPLICATE_SKIP_TOOLS = setOf(
            "speak_word", "pin_to_mindmap", "open_word", "reverse_search", "remember_preference",
        )
        const val MAX_CALLS_PER_HOP = 4
        /** R6: turn deadline default (10 min) — a proposal, see [turnTimeoutMs]. */
        const val DEFAULT_TURN_TIMEOUT_MS = 600_000L
        /** R6: spoken when a turn hits the deadline. */
        const val TURN_TIMEOUT_MESSAGE =
            "That turn took too long and was stopped. Try a shorter request."
        val QUOTED_WORD = Regex("""'([A-Za-z][A-Za-z-]{1,30})'""")

        /** "I don't have the ability to look up rhymes" and its siblings. */
        val REFUSAL_PATTERNS = listOf(
            Regex("""don'?t have the ability""", RegexOption.IGNORE_CASE),
            Regex("""do not have the ability""", RegexOption.IGNORE_CASE),
            Regex("""can'?t look up""", RegexOption.IGNORE_CASE),
            Regex("""cannot look up""", RegexOption.IGNORE_CASE),
            Regex("""don'?t have the capability""", RegexOption.IGNORE_CASE),
            Regex("""can'?t (find|provide|generate|give|help|answer)""", RegexOption.IGNORE_CASE),
            Regex("""cannot (find|provide|generate|give|help|answer)""", RegexOption.IGNORE_CASE),
            Regex("""unable to (look up|find|provide|generate|help|answer)""", RegexOption.IGNORE_CASE),
            Regex("""don'?t know""", RegexOption.IGNORE_CASE),
            Regex("""do not know""", RegexOption.IGNORE_CASE),
            Regex("""don'?t have access""", RegexOption.IGNORE_CASE),
            Regex("""do not have access""", RegexOption.IGNORE_CASE),
            Regex("""i'?m sorry""", RegexOption.IGNORE_CASE),
        )

        /** m33: spoken when a domain question has no resolvable target word. */
        const val NO_TARGET_FALLBACK =
            "I couldn't find that in your local lexicon. Try naming the word."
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
        return serializeOrdered(root)
    }

    /**
     * LA-m2: canonical top-level key order — grounded steps numeric first,
     * other keys next, volatile `creative_context` last — so the suffix's
     * leading tokens are the stable ones. Built by hand with
     * [JSONObject.quote], NOT via JSONObject.toString(): the serialized
     * order must not depend on which JSONObject map implementation the
     * runtime uses (org.json 20240303 under test vs AOSP on-device).
     * Nested objects serialize with toString() as before; only the top
     * level carries the reuse-relevant order.
     */
    private fun serializeOrdered(root: JSONObject): String {
        val keys = root.keys().asSequence().toList()
        val steps = keys.filter { it.startsWith("step") }
            .sortedBy { it.removePrefix("step").toIntOrNull() ?: Int.MAX_VALUE }
        val rest = keys.filter { it !in steps && it != "creative_context" }
        val ordered = steps + rest + keys.filter { it == "creative_context" }
        return ordered.joinToString(prefix = "{", postfix = "}", separator = ",") { key ->
            val valueText = when (val value = root.get(key)) {
                is JSONObject -> value.toString()
                is String -> JSONObject.quote(value)
                JSONObject.NULL -> "null"
                else -> JSONObject.quote(value.toString())
            }
            "${JSONObject.quote(key)}:$valueText"
        }
    }

    private const val JSON_OVERHEAD_PER_STEP = 120
    private const val MIN_RESULT_CHARS = 60
}

/**
 * MB-P1: hop-loop failure budget (Glenn's rule: 2, set #21 §11.11 — it
 * wins over the book's Pack 7 table of 3–5 tries). A retryable failure
 * may be re-attempted until it has been executed this many times in one
 * turn; a non-retryable failure is executed once.
 */
internal const val MAX_RETRY_ATTEMPTS_PER_CALL = 2

/**
 * MB-P1: how a tool result fails, for the hop-loop failure budget.
 * Classification reads the MC-2 envelope: a thrown exception surfaces
 * as an `error: <tool>:exception` envelope and is retryable (transient);
 * every error the registry itself returns (`unknown_tool`, `not_found`,
 * `missing_arg`, `invalid_arg`, `missing_relation`, `unknown_relation`,
 * `empty_fact`, `unavailable`) is deterministic for the same call and
 * args, so it is never re-emitted. Legacy bare payloads (a mocked
 * registry, an older caller) classify by their old shapes so they can
 * never be misread as success.
 */
internal enum class ToolFailureKind { NONE, RETRYABLE, NON_RETRYABLE }

internal fun toolFailureKind(result: String): ToolFailureKind {
    val code = ToolResult.errorCode(result)?.substringAfter(":")
    if (code != null) {
        return if (code == "exception") ToolFailureKind.RETRYABLE else ToolFailureKind.NON_RETRYABLE
    }
    return when {
        result.startsWith("tool_error:") -> ToolFailureKind.RETRYABLE
        result.startsWith("unknown_tool:") ||
            result.startsWith("ontology_error:") ||
            result.startsWith("memory_error:") ||
            result == "not_found" ||
            result == "no_etymology" -> ToolFailureKind.NON_RETRYABLE
        else -> ToolFailureKind.NONE
    }
}

/**
 * MB-P1: per-turn failure budget for one [AiOrchestrator] turn.
 * Keyed by the identical call (same name + args — [ToolCall] is a
 * data class). Created fresh per turn; never shared across turns.
 */
internal class FailureBudget {
    private val retryableFailures = mutableMapOf<ToolCall, Int>()
    private val nonRetryableFailures = mutableSetOf<ToolCall>()

    fun record(call: ToolCall, result: String) {
        when (toolFailureKind(result)) {
            ToolFailureKind.RETRYABLE ->
                retryableFailures[call] = (retryableFailures[call] ?: 0) + 1
            ToolFailureKind.NON_RETRYABLE -> nonRetryableFailures += call
            ToolFailureKind.NONE -> Unit
        }
    }

    fun isNonRetryable(call: ToolCall): Boolean = call in nonRetryableFailures

    fun exhausted(call: ToolCall): Boolean =
        call in nonRetryableFailures ||
            (retryableFailures[call] ?: 0) >= MAX_RETRY_ATTEMPTS_PER_CALL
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


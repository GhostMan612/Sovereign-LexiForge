// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

enum class AiEngineMode { OFFLINE_FAST_PATH, ONBOARD_GGUF, CLOUD_AI }

data class ToolCall(val name: String, val args: Map<String, String>)

enum class NavigationTarget { DOSSIER, ROOT_MAP }

data class NavigationEvent(val word: String, val target: NavigationTarget)

/** Declarative description handed to an OpenAI-compatible LLM so it can emit tool calls. */
data class ToolSpec(
    val name: String,
    val description: String,
    val parametersJson: String,
)

/**
 * MC-2: the uniform ok/fail envelope every [LexiconToolRegistry.execute]
 * result is wrapped in, and the single place that builds and parses it.
 *
 * Contract (Pack 4 §4.5 — no silent `""`, no ad-hoc strings):
 * - Success: `"ok: <payload>"`, where `<payload>` keeps the tool's
 *   established compact shape (comma-joined lemmas, `" | "` sections,
 *   `"pinned:<word>"`). Callers that parse payloads must go through
 *   [payloadOf] / [listItems], never raw string matching.
 * - Empty success: `"ok: empty — <human sentence>"`, e.g. no rhymes for a
 *   word. An empty result is an answer, not an absence of one.
 * - Failure: `"error: <tool>:<code> — <human sentence>. Fix: <hint>."`
 *   The tool name + code identify the failure; the hint tells the model
 *   (or the user) how to recover. Self-healing: a model that sees
 *   `missing_relation` can retry with a valid relation instead of
 *   receiving SYN neighbours it never asked for.
 * - Truncation (MC-m3): a capped payload carries a
 *   `" | truncated: <what was cut>"` suffix so a shortened result is
 *   never mistaken for a complete one. [listItems] strips it.
 *
 * Parsing is deliberately tolerant of legacy bare payloads: a result with
 * neither prefix is treated as an ok payload, so a mocked or older caller
 * can never be misread as an error. Only the `"error: "` prefix means
 * failure. All production paths go through [ok] / [okEmpty] / [error].
 */
object ToolResult {
    const val OK_PREFIX = "ok: "
    const val ERROR_PREFIX = "error: "
    const val EMPTY_MARKER = "empty — "
    const val TRUNCATED_MARKER = " | truncated: "

    fun ok(payload: String): String = "$OK_PREFIX$payload"

    fun okEmpty(message: String): String = "$OK_PREFIX$EMPTY_MARKER$message"

    fun error(tool: String, code: String, message: String, fix: String): String =
        "$ERROR_PREFIX$tool:$code — $message. Fix: $fix."

    fun isError(result: String): Boolean = result.startsWith(ERROR_PREFIX)

    fun isOk(result: String): Boolean = !isError(result)

    /** True for an `ok: empty — …` result: the tool ran, the lexicon had nothing. */
    fun isEmptyOk(result: String): Boolean =
        result.startsWith(OK_PREFIX + EMPTY_MARKER)

    /**
     * Payload of an ok result, or null for an error result. Legacy bare
     * payloads (neither prefix) pass through unchanged.
     */
    fun payloadOf(result: String): String? = when {
        result.startsWith(ERROR_PREFIX) -> null
        result.startsWith(OK_PREFIX) -> result.removePrefix(OK_PREFIX)
        else -> result
    }

    /** `"tool:code"` of an error result, or null for an ok result. */
    fun errorCode(result: String): String? {
        if (!result.startsWith(ERROR_PREFIX)) return null
        return result.removePrefix(ERROR_PREFIX)
            .substringBefore(" — ").substringBefore(" ")
            .takeIf { it.contains(":") }
    }

    /**
     * Items of a comma-joined list payload (rhymes, ontology neighbours,
     * root cousins, reverse-search hits), with the truncation note
     * stripped. Empty for error and empty-ok results, so callers can
     * treat "no rows" and "tool failed" with the same honest branch.
     */
    fun listItems(result: String): List<String> {
        val payload = payloadOf(result) ?: return emptyList()
        if (payload.startsWith(EMPTY_MARKER)) return emptyList()
        return payload.substringBefore(TRUNCATED_MARKER)
            .split(",").map { it.trim() }.filter { it.isNotBlank() }
    }

    /**
     * MC-3: `find_rhymes` items are `"lemma (TIER)"`. The bare lemma
     * before the tier suffix — what word chips and spoken replies use
     * (a chip must be a tappable word, and TTS reads the reply aloud).
     * A plain lemma without a suffix passes through unchanged, so
     * pre-tier results keep working.
     */
    fun bareLemma(item: String): String = item.substringBefore(" (").trim()
}

/** One LLM turn: either prose, tool calls, or both. */
data class LlmResponse(
    val content: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
    val requiresModelSetup: Boolean = false,
)

data class AssistantTurn(
    val spokenReply: String,
    val suggestedWords: List<String> = emptyList(),
    val toolEvents: List<String> = emptyList(),
    val requiresModelSetup: Boolean = false,
)

interface LlmProvider {
    val providerName: String
    suspend fun complete(prompt: String, toolContextJson: String, tools: List<ToolSpec>): LlmResponse
    fun close() = Unit

    /**
     * SW-K2: ask an in-flight generation to stop WITHOUT destroying the
     * engine. Default no-op: providers without a native decode loop (cloud,
     * offline stub) already abort via coroutine cancellation, so there is
     * nothing extra to stop. The on-board GGUF provider overrides this to
     * set the native cancel flag for its running generation.
     */
    fun cancelGeneration() = Unit
}

/**
 * Setup guidance when only deterministic offline commands are enabled.
 * The offline fast path still works; this only handles the fallback turn.
 */
class StubOfflineLlmProvider : LlmProvider {
    override val providerName: String = "Offline Commands (AI model not configured)"
    override suspend fun complete(prompt: String, toolContextJson: String, tools: List<ToolSpec>): LlmResponse {
        return LlmResponse(
            content = MODEL_SETUP_MESSAGE,
            requiresModelSetup = true,
        )
    }
}

const val MODEL_SETUP_MESSAGE =
    "No on-device AI model is configured. Open Settings → On-Device AI and download your recommended GGUF, " +
        "then select On-Device GGUF. You can already use offline commands such as 'define vigilant', " +
        "'rhymes with rain', or 'pronounce cordial'."

class OnDeviceAiException(message: String) : IllegalStateException(message)

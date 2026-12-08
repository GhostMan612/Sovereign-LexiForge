// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import org.json.JSONObject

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
    /**
     * MB-M1: model-emitted tool calls that could not be used — unparseable
     * JSON, a missing name, an unknown tool, or args failing the tool
     * schema. The orchestrator surfaces these as error markers in the
     * next hop's context so the model can self-correct, instead of the
     * calls vanishing silently.
     */
    val malformedToolCalls: List<String> = emptyList(),
)

/**
 * MB-M2 / MC-m5: schema-driven argument validation against a tool's
 * [ToolSpec.parametersJson] — the hardened schemas the cloud provider
 * already sends with every request. The on-device provider validates
 * what the small model emitted ([LocalGgufLlmProvider]); the registry
 * enforces the bounds half at execute() entry. Required/enum failures
 * stay hand-rolled in the registry — their specific error codes
 * (`missing_arg`, `missing_relation`, `unknown_relation`) are pinned by
 * tests — so this validator is the single source for the length/range
 * half and for provider-side validation. Extra args the schema does not
 * declare are ignored: the registry ignores them too.
 */
object ToolArgValidator {
    data class Violation(val arg: String, val reason: String) {
        override fun toString(): String = "$arg $reason"
    }

    /** All schema violations: missing required, wrong type, bad enum, out-of-bounds. */
    fun validate(call: ToolCall, spec: ToolSpec): List<Violation> {
        val schema = parseSchema(spec) ?: return emptyList()
        val violations = mutableListOf<Violation>()
        val properties = schema.optJSONObject("properties") ?: JSONObject()
        schema.optJSONArray("required")?.let { required ->
            for (i in 0 until required.length()) {
                val name = required.optString(i)
                if (call.args[name].isNullOrBlank()) {
                    violations += Violation(name, "is required but missing")
                }
            }
        }
        for (name in call.args.keys) {
            val prop = properties.optJSONObject(name) ?: continue
            val value = call.args.getValue(name)
            violations += checkBounds(name, value, prop)
            when (prop.optString("type")) {
                "integer" -> if (value.toIntOrNull() == null) {
                    violations += Violation(name, "must be an integer, got '$value'")
                }
                else -> Unit
            }
            prop.optJSONArray("enum")?.let { enum ->
                val allowed = (0 until enum.length()).map { enum.optString(it) }
                if (value !in allowed) {
                    violations += Violation(name, "must be one of ${allowed.joinToString(", ")}")
                }
            }
        }
        return violations
    }

    /**
     * Bounds only (minLength/maxLength/minimum/maximum) for args that are
     * present — the half the registry did not already hand-check. A
     * non-numeric integer arg is left to the caller's own check (the
     * registry's `find_rhymes` syllable check reports it); a missing arg
     * is the caller's problem, never this one's.
     */
    fun validateBounds(call: ToolCall, spec: ToolSpec): List<Violation> {
        val schema = parseSchema(spec) ?: return emptyList()
        val properties = schema.optJSONObject("properties") ?: JSONObject()
        val violations = mutableListOf<Violation>()
        for (name in call.args.keys) {
            val prop = properties.optJSONObject(name) ?: continue
            violations += checkBounds(name, call.args.getValue(name), prop)
        }
        return violations
    }

    private fun checkBounds(name: String, value: String, prop: JSONObject): List<Violation> {
        val violations = mutableListOf<Violation>()
        (prop.opt("maxLength") as? Number)?.let { max ->
            if (value.length > max.toInt()) {
                violations += Violation(name, "is ${value.length} chars, over the maxLength of ${max.toInt()}")
            }
        }
        (prop.opt("minLength") as? Number)?.let { min ->
            if (value.length < min.toInt()) {
                violations += Violation(name, "is ${value.length} chars, under the minLength of ${min.toInt()}")
            }
        }
        if (prop.optString("type") == "integer") {
            value.toIntOrNull()?.let { intValue ->
                (prop.opt("minimum") as? Number)?.let { min ->
                    if (intValue < min.toInt()) {
                        violations += Violation(name, "is $intValue, under the minimum of ${min.toInt()}")
                    }
                }
                (prop.opt("maximum") as? Number)?.let { max ->
                    if (intValue > max.toInt()) {
                        violations += Violation(name, "is $intValue, over the maximum of ${max.toInt()}")
                    }
                }
            }
        }
        return violations
    }

    private fun parseSchema(spec: ToolSpec): JSONObject? =
        runCatching { JSONObject(spec.parametersJson) }.getOrNull()
}

/**
 * MB-m5: secret scrubber for model-bound prompt assembly. Tool results
 * and creative context can carry a pasted key — a definition quoting
 * one, a preference saved before the MC-m14 denylist — so secret-shaped
 * text is masked before it reaches the model, in either provider's
 * prompt. Shape-based like [PersonaMemoryStore.SECRET_DENYLIST], but
 * redaction, not detection: labels are kept ("api-key: [redacted]") so
 * the model still sees that a credential was present. Deliberately NOT
 * applied to spoken replies, and hex runs are NOT scrubbed — a SHA-256
 * is legitimate tool output (download verification) and must survive.
 */
object SecretScrubber {
    private const val REDACTED = "[redacted]"

    private val TOKEN_PATTERNS = listOf(
        Regex("""sk-[A-Za-z0-9]{20,}"""),
        Regex("""sk-ant-[A-Za-z0-9\-_]{10,}"""),
        Regex("""ghp_[A-Za-z0-9]{20,}"""),
        Regex("""gho_[A-Za-z0-9]{20,}"""),
        Regex("""github_pat_[A-Za-z0-9_]{20,}"""),
        Regex("""AKIA[0-9A-Z]{16}"""),
        Regex("""eyJ[A-Za-z0-9_\-]{10,}"""),
        // Token-shaped runs (40+ — above the longest ordinary English
        // word, same bar as the MC-m14 denylist) — but NOT a pure hex
        // run: a SHA-256 is legitimate tool output (download
        // verification) and must survive. The negative lookahead keeps
        // any 32+ hex run followed by a boundary out of this pattern.
        Regex("""\b(?![0-9a-fA-F]{32,}\b)[A-Za-z0-9_\-]{40,}\b"""),
    )
    private val PRIVATE_KEY_PATTERN = Regex(
        """-----BEGIN (?:RSA |EC |OPENSSH |PGP )?PRIVATE KEY-----.*?-----END (?:RSA |EC |OPENSSH |PGP )?PRIVATE KEY-----""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val BEARER_PATTERN = Regex("""Bearer\s+\S+""")
    private val LABELLED_PATTERN =
        Regex("""(?i)\b(password|passwd|api[-_ ]?key|secret|token)\s*[:=]\s*\S+""")

    fun scrub(text: String): String {
        var out = text
        out = PRIVATE_KEY_PATTERN.replace(out, REDACTED)
        TOKEN_PATTERNS.forEach { pattern -> out = pattern.replace(out, REDACTED) }
        out = BEARER_PATTERN.replace(out, "Bearer $REDACTED")
        out = LABELLED_PATTERN.replace(out) { match ->
            "${match.groupValues[1]}: $REDACTED"
        }
        return out
    }

    /** True when the text contains anything [scrub] would mask. */
    fun containsSecret(text: String): Boolean = scrub(text) != text
}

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

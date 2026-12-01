package com.sovereign.lexiforge.ai

/**
 * Deterministic fast path first, then a bounded ReAct loop:
 * LLM -> tools -> grounded results: 2 local / 4 cloud tool hops, then a final completion.
 */
class AiOrchestrator(
    private val fastPathRouter: FastPathRouter,
    private val toolRegistry: LexiconToolRegistry,
    private val llmProvider: LlmProvider,
    private val maxHops: Int = 4,
) {
    suspend fun handleUserUtterance(utterance: String): AssistantTurn {
        fastPathRouter.tryHandle(utterance)?.let { return it }

        val history = mutableListOf<ToolExchange>()
        repeat(maxHops) { hop ->
            val response = llmProvider.complete(
                prompt = if (hop == 0) {
                    utterance
                } else {
                    "$utterance\n\nTool results are provided in the grounded context. " +
                        "Answer now, or call one more tool only if strictly necessary."
                },
                toolContextJson = buildToolContext(history),
                tools = toolRegistry.toolSpecs(),
            )
            if (response.toolCalls.isEmpty()) {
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
            buildToolContext(history),
            emptyList(),
        )
        return AssistantTurn(
            spokenReply = final.content.trim(),
            suggestedWords = suggestedWordsFrom(final.content),
            toolEvents = history.toEvents(),
            requiresModelSetup = final.requiresModelSetup,
        )
    }

    private data class ToolExchange(val call: ToolCall, val result: String)

    // Built without org.json so this class also runs in plain JVM unit tests.
    private fun buildToolContext(history: List<ToolExchange>): String {
        if (history.isEmpty()) return "{}"
        return history.mapIndexed { index, exchange ->
            val args = exchange.call.args.entries.joinToString(prefix = "{", postfix = "}") { (key, value) ->
                "${jsonQuote(key)}:${jsonQuote(value)}"
            }
            "\"step${index + 1}\":{" +
                "\"tool\":${jsonQuote(exchange.call.name)}," +
                "\"args\":$args," +
                "\"result\":${jsonQuote(exchange.result)}}"
        }.joinToString(prefix = "{", postfix = "}")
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
        QUOTED_WORD.findAll(text).map { it.groupValues[1] }.distinct().take(8).toList()

    private companion object {
        const val MAX_CALLS_PER_HOP = 4
        val QUOTED_WORD = Regex("""'([A-Za-z][A-Za-z-]{1,30})'""")
    }
}

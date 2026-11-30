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

/** One LLM turn: either prose, tool calls, or both. */
data class LlmResponse(
    val content: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
)

data class AssistantTurn(
    val spokenReply: String,
    val suggestedWords: List<String> = emptyList(),
    val toolEvents: List<String> = emptyList(),
)

interface LlmProvider {
    val providerName: String
    suspend fun complete(prompt: String, toolContextJson: String, tools: List<ToolSpec>): LlmResponse
    fun close() = Unit
}

/**
 * Placeholder provider used until a GGUF runtime or Boost endpoint is configured.
 * The offline fast path still works; this only handles the fallback turn.
 */
class StubOfflineLlmProvider : LlmProvider {
    override val providerName: String = "On-Board Specialist (Stub)"
    override suspend fun complete(prompt: String, toolContextJson: String, tools: List<ToolSpec>): LlmResponse {
        return LlmResponse(
            content = "On-board AI is ready for your GGUF model or Boost endpoint. " +
                "Fast-path dictionary, rhymes, and root tracing are live offline.",
        )
    }
}

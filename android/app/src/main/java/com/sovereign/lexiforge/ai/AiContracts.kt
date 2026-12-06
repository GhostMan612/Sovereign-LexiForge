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

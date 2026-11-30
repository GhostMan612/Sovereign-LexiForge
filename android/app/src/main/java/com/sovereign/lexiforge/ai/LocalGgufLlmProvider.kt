package com.sovereign.lexiforge.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Real on-device llama.cpp inference. Detects GGUF models under filesDir/models/
 * and drives the native engine with Moto G-friendly defaults.
 */
class LocalGgufLlmProvider(
    private val context: Context,
    private val onBusyChange: (Boolean) -> Unit = {},
    private val nCtx: Int = DEFAULT_N_CTX,
    private val nThreads: Int = DEFAULT_N_THREADS,
) : LlmProvider {
    override val providerName: String = "On-Board GGUF (llama.cpp)"

    private val modelDir = File(context.filesDir, "models")

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    fun detectedModels(): List<String> =
        modelDir.takeIf { it.isDirectory }
            ?.listFiles()
            ?.filter { it.isFile && it.extension.equals("gguf", ignoreCase = true) }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()

    fun modelInfo(): List<Pair<String, Long>> =
        modelDir.takeIf { it.isDirectory }
            ?.listFiles()
            ?.filter { it.isFile && it.extension.equals("gguf", ignoreCase = true) }
            ?.map { it.name to it.length() }
            ?.sortedBy { it.first }
            ?: emptyList()

    override suspend fun complete(
        prompt: String,
        toolContextJson: String,
        tools: List<ToolSpec>,
    ): LlmResponse = withContext(Dispatchers.Default) {
        val models = detectedModels()
        if (models.isEmpty()) {
            return@withContext LlmResponse(content = "No GGUF model found in filesDir/models/.")
        }
        if (!nativeAvailable) {
            return@withContext LlmResponse(content = "Model ${models.first()} found, but liblexiforge_llama.so is not available for this ABI.")
        }

        _isLoading.value = true
        onBusyChange(true)
        try {
            val chatml = buildChatmlPrompt(prompt, toolContextJson, tools)
            val raw = nativeComplete(
                File(modelDir, models.first()).absolutePath,
                chatml,
                nCtx,
                nThreads,
                DEFAULT_MAX_TOKENS,
            )
            parseGenerated(raw)
        } finally {
            _isLoading.value = false
            onBusyChange(false)
        }
    }

    override fun close() {
        if (nativeAvailable) runCatching { nativeClose() }
    }

    companion object {
        const val DEFAULT_N_CTX = 2048
        const val DEFAULT_N_THREADS = 4
        const val DEFAULT_MAX_TOKENS = 256

        private const val SYSTEM_PROMPT =
            "You are LexiForge, an offline-first linguistic assistant. " +
                "Call tools for definitions, rhymes, ontology and etymology. " +
                "Emit tool calls as <tool_call>{\"name\":\"tool\",\"arguments\":{...}}</tool_call>. " +
                "Never invent roots or rhymes. Keep replies to 1-3 vivid sentences."

        /** ChatML prompt with compact JSON tool schemas and grounded tool context. */
        fun buildChatmlPrompt(prompt: String, toolContextJson: String, tools: List<ToolSpec>): String {
            val schemas = tools.joinToString(", ") { spec ->
                "{\"name\":\"${spec.name.replace("\"", "\\\"")}\"," +
                    "\"description\":\"${spec.description.replace("\"", "\\\"")}\"," +
                    "\"parameters\":${spec.parametersJson}}"
            }
            return buildString {
                append("<|im_start|>system\n")
                append(SYSTEM_PROMPT)
                append("\nTools: [$schemas]\nTool context: ")
                append(toolContextJson.ifBlank { "{}" })
                append("<|im_end|>\n")
                append("<|im_start|>user\n")
                append(prompt)
                append("<|im_end|>\n")
                append("<|im_start|>assistant\n")
            }
        }

        private val TOOL_CALL = Regex(
            """<tool_call>\s*(\{.*?\})\s*</tool_call>""",
            RegexOption.DOT_MATCHES_ALL,
        )

        /** Splits <tool_call>{json}</tool_call> blocks from the spoken reply. */
        fun parseGenerated(raw: String): LlmResponse {
            val calls = mutableListOf<ToolCall>()
            TOOL_CALL.findAll(raw).forEach { match ->
                val callObject = runCatching { JSONObject(match.groupValues[1]) }.getOrNull() ?: return@forEach
                val name = callObject.optString("name")
                if (name.isBlank()) return@forEach
                val arguments = mutableMapOf<String, String>()
                val args = runCatching { JSONObject(callObject.optString("arguments", "{}")) }.getOrNull()
                args?.keys()?.forEach { key -> arguments[key] = args.get(key).toString() }
                calls += ToolCall(name, arguments)
            }
            return LlmResponse(
                content = TOOL_CALL.replace(raw, "").trim(),
                toolCalls = calls,
            )
        }

        private val nativeAvailable: Boolean = runCatching {
            System.loadLibrary("lexiforge_llama")
            true
        }.getOrDefault(false)

        @JvmStatic
        private external fun nativeComplete(
            modelPath: String,
            prompt: String,
            nCtx: Int,
            nThreads: Int,
            maxTokens: Int,
        ): String

        @JvmStatic
        private external fun nativeClose()
    }
}

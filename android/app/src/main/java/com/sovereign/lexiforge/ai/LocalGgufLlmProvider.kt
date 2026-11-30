package com.sovereign.lexiforge.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * On-board inference hook. Detects GGUF models under filesDir/models/ and
 * exposes a JNI bridge that is ready to link when the llama.cpp .so is dropped in.
 * Until native code is present it degrades to a clear status message.
 */
class LocalGgufLlmProvider(private val context: Context) : LlmProvider {
    override val providerName: String = "On-Board GGUF"

    private val modelDir = File(context.filesDir, "models")

    fun detectedModels(): List<String> =
        modelDir.takeIf { it.isDirectory }
            ?.listFiles()
            ?.filter { it.isFile && it.extension.equals("gguf", ignoreCase = true) }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()

    override suspend fun complete(
        prompt: String,
        toolContextJson: String,
        tools: List<ToolSpec>,
    ): LlmResponse = withContext(Dispatchers.IO) {
        val models = detectedModels()
        if (models.isEmpty()) {
            return@withContext LlmResponse(content = "No GGUF model found in filesDir/models/. Add a Q4_K_M .gguf to enable on-board AI.")
        }
        if (!nativeAvailable) {
            return@withContext LlmResponse(content = "Detected ${models.first()} but the llama.cpp native library (liblexiforge_llama.so) is not linked yet.")
        }
        runCatching {
            val toolsJson = JSONArray().apply {
                tools.forEach { spec ->
                    put(
                        JSONObject()
                            .put("name", spec.name)
                            .put("description", spec.description)
                            .put("parameters", JSONObject(spec.parametersJson)),
                    )
                }
            }.toString()
            nativeComplete(File(modelDir, models.first()).absolutePath, prompt, toolContextJson, toolsJson)
        }.fold(
            onSuccess = { raw -> parseBridgeResponse(raw) },
            onFailure = { error -> LlmResponse(content = "On-board inference failed: ${error.message}") },
        )
    }

    private fun parseBridgeResponse(raw: String): LlmResponse = runCatching {
        val root = JSONObject(raw)
        val content = root.optString("content")
        val calls = mutableListOf<ToolCall>()
        root.optJSONArray("tool_calls")?.let { array ->
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val args = mutableMapOf<String, String>()
                JSONObject(item.optString("arguments", "{}")).let { obj ->
                    obj.keys().forEach { key -> args[key] = obj.get(key).toString() }
                }
                calls += ToolCall(item.optString("name"), args)
            }
        }
        LlmResponse(content, calls)
    }.getOrDefault(LlmResponse(content = raw))

    private companion object {
        private var nativeAvailable: Boolean = runCatching {
            System.loadLibrary("lexiforge_llama")
            true
        }.getOrDefault(false)

        @JvmStatic
        private external fun nativeComplete(
            modelPath: String,
            prompt: String,
            toolContextJson: String,
            toolsJson: String,
        ): String
    }
}

package com.sovereign.lexiforge.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * OpenAI-compatible chat-completions client. Works with Ollama's OpenAI endpoint
 * (default http://10.0.2.2:11450/v1 from the emulator) or any cloud provider.
 *
 * The API key is optional and must be injected at runtime — never commit one.
 */
class OpenAiCompatibleLlmProvider(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val model: String = DEFAULT_MODEL,
    private val apiKey: String = "",
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(90, TimeUnit.SECONDS)
        .build(),
) : LlmProvider {
    override val providerName: String = "OpenAI-Compatible ($model)"

    override suspend fun complete(
        prompt: String,
        toolContextJson: String,
        tools: List<ToolSpec>,
    ): LlmResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(chatCompletionsUrl())
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .post(buildRequestBody(prompt, toolContextJson, tools).toRequestBody(JSON_MEDIA_TYPE))
            .build()
        client.newCall(request).execute().use { response ->
            val payload = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("LLM HTTP ${response.code}: ${payload.take(300)}")
            parseResponse(payload)
        }
    }

    private fun chatCompletionsUrl(): String =
        if (baseUrl.endsWith("/chat/completions")) baseUrl
        else baseUrl.trimEnd('/') + "/chat/completions"

    private fun buildRequestBody(prompt: String, toolContextJson: String, tools: List<ToolSpec>): String {
        val messages = JSONArray()
        messages.put(
            JSONObject()
                .put("role", "system")
                .put("content", SYSTEM_PROMPT + "\n\nGrounded tool context:\n" + toolContextJson),
        )
        messages.put(JSONObject().put("role", "user").put("content", prompt))

        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.2)
        if (tools.isNotEmpty()) {
            val definitions = JSONArray()
            tools.forEach { spec ->
                val function = JSONObject()
                    .put("name", spec.name)
                    .put("description", spec.description)
                    .put("parameters", JSONObject(spec.parametersJson))
                definitions.put(JSONObject().put("type", "function").put("function", function))
            }
            body.put("tools", definitions)
        }
        return body.toString()
    }

    private fun parseResponse(payload: String): LlmResponse {
        val choices = JSONObject(payload).optJSONArray("choices") ?: return LlmResponse()
        if (choices.length() == 0) return LlmResponse()
        val message = choices.getJSONObject(0).optJSONObject("message") ?: return LlmResponse()

        val calls = mutableListOf<ToolCall>()
        message.optJSONArray("tool_calls")?.let { array ->
            for (index in 0 until array.length()) {
                val function = array.getJSONObject(index).optJSONObject("function") ?: continue
                val name = function.optString("name")
                if (name.isBlank()) continue
                val arguments = runCatching {
                    JSONObject(function.optString("arguments", "{}"))
                }.getOrNull() ?: JSONObject()
                val args = mutableMapOf<String, String>()
                arguments.keys().forEach { key -> args[key] = arguments.get(key).toString() }
                calls += ToolCall(name, args)
            }
        }
        return LlmResponse(content = message.optString("content"), toolCalls = calls)
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json".toMediaType()
        const val DEFAULT_BASE_URL = "http://10.0.2.2:11450/v1"
        const val DEFAULT_MODEL = "llama3.2:3b"
        const val SYSTEM_PROMPT =
            "You are LexiForge, an offline-first linguistic and songwriting assistant. " +
                "Always call the provided tools for definitions, rhymes, ontology and etymology. " +
                "Never invent roots or rhymes. Keep spoken replies to 1-3 vivid, natural sentences."
    }
}

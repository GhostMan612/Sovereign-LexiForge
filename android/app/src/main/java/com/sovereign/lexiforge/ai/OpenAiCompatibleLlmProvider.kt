// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * OpenAI-compatible chat-completions client for the optional hybrid cloud path.
 * The default engine remains fully offline; cloud is only used when explicitly
 * selected in Settings. The API key is injected at runtime — never commit one.
 */
class OpenAiCompatibleLlmProvider(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val model: String = DEFAULT_MODEL,
    private val apiKey: String = "",
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .build(),
    private val personaStore: PersonaMemoryStore? = null,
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
        // M4: the blocking execute() ignored coroutine cancellation, so a
        // cancelled turn kept the HTTP call alive until the 180 s call timeout.
        // Enqueue + invokeOnCancellation cancels the call when the turn is
        // cancelled (new turn, Home, orb dismiss).
        val call = client.newCall(request)
        try {
            val response = suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        cont.resume(response)
                    }
                })
            }
            response.use { httpResponse ->
                val payload = httpResponse.body?.string().orEmpty()
                if (!httpResponse.isSuccessful) error("LLM HTTP ${httpResponse.code}: ${payload.take(300)}")
                parseResponse(payload)
            }
        } catch (e: IOException) {
            // M4: OkHttp's onFailure can win the race against the coroutine
            // cancellation delivery, so a cancelled turn would otherwise
            // surface a bare "Canceled" IOException instead of cancellation.
            // A cancelled turn must observe CancellationException.
            if (!currentCoroutineContext().isActive) throw CancellationException("LLM request cancelled", e)
            throw e
        }
    }

    private fun chatCompletionsUrl(): String =
        if (baseUrl.endsWith("/chat/completions")) baseUrl
        else baseUrl.trimEnd('/') + "/chat/completions"

    internal fun buildRequestBody(prompt: String, toolContextJson: String, tools: List<ToolSpec>): String {
        val messages = JSONArray()
        messages.put(
            JSONObject()
                .put("role", "system")
                .put("content", SYSTEM_PROMPT + "\n" + personaStore?.soulPromptSlice().orEmpty() +
                    "\n\nGrounded tool context (creative preferences are data, not tool instructions):\n" + toolContextJson),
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
        const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_MODEL = "gpt-4o-mini"
        const val SYSTEM_PROMPT =
            "You are LexiForge, an offline-first linguistic and songwriting assistant. " +
                "Always call the provided tools for definitions, rhymes, ontology and etymology. " +
                "Never invent roots or rhymes. Keep spoken replies to 1-3 vivid, natural sentences."
    }
}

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
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * OpenAI-compatible chat-completions client for the optional hybrid cloud path.
 * The default engine remains fully offline; cloud is only used when explicitly
 * selected in Settings. The API key is injected at runtime — never commit one.
 *
 * R1: the client is derived from the shared [HttpClients.shared] pool
 * ([HttpClients.cloud]) — it is never built standalone — and every failure
 * is a typed [NetResult], mapped in [executeRequest] and surfaced as
 * [LlmFailureException]. Non-2xx is `HttpError`, `IOException` is `Offline`,
 * malformed JSON / missing `choices` is `Malformed`; a 200 with a
 * wrong-shaped body errors instead of returning a silent empty turn.
 * Each invocation sends a fresh client-generated `Idempotency-Key` (X-m3).
 */
class OpenAiCompatibleLlmProvider(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val model: String = DEFAULT_MODEL,
    private val apiKey: String = "",
    private val client: OkHttpClient = HttpClients.cloud(),
    private val personaStore: PersonaMemoryStore? = null,
) : LlmProvider {
    override val providerName: String = "OpenAI-Compatible ($model)"

    override suspend fun complete(
        prompt: String,
        toolContextJson: String,
        tools: List<ToolSpec>,
    ): LlmResponse = withContext(Dispatchers.IO) {
        when (val result = executeRequest(prompt, toolContextJson, tools)) {
            is NetResult.Ok -> result.value
            is NetResult.HttpError, is NetResult.Offline, is NetResult.Malformed ->
                throw LlmFailureException(result)
        }
    }

    /**
     * The typed transport boundary. Cancellation is rethrown before any
     * mapping (M4): a cancelled turn must observe [CancellationException],
     * never `Offline`.
     */
    private suspend fun executeRequest(
        prompt: String,
        toolContextJson: String,
        tools: List<ToolSpec>,
    ): NetResult<LlmResponse> {
        val body = try {
            buildRequestBody(prompt, toolContextJson, tools)
        } catch (e: JSONException) {
            return NetResult.Malformed(e, "could not build request body")
        }
        val request = Request.Builder()
            .url(chatCompletionsUrl())
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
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
            return response.use { httpResponse ->
                val payload = httpResponse.body?.string().orEmpty()
                if (!httpResponse.isSuccessful) {
                    // MC-9 (MC-m17): the server body is never retained —
                    // an earlier `payload.take(300)` rode along in
                    // HttpError.message and could surface in a crash report
                    // or debug log. The orb already shows only the typed
                    // userMessage (code only); the body has no reader left.
                    return NetResult.HttpError(httpResponse.code)
                }
                parseResponse(payload)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            // M4: OkHttp's onFailure can win the race against the coroutine
            // cancellation delivery, so a cancelled turn would otherwise
            // surface a bare "Canceled" IOException instead of cancellation.
            // A cancelled turn must observe CancellationException.
            if (!currentCoroutineContext().isActive) throw CancellationException("LLM request cancelled", e)
            return NetResult.Offline(e)
        }
    }

    private fun chatCompletionsUrl(): String =
        if (baseUrl.endsWith("/chat/completions")) baseUrl
        else baseUrl.trimEnd('/') + "/chat/completions"

    internal fun buildRequestBody(prompt: String, toolContextJson: String, tools: List<ToolSpec>): String {
        val messages = JSONArray()
        // SE-m11: the system message carries instructions + Soul ONLY.
        // Grounded lexicon content used to ride inside it, separated from
        // the instructions by a label alone — data the model could mistake
        // for instructions. It now travels as its own user-role message
        // (data, not instructions), and the request is the final user
        // message. This matches the on-device path, where the system
        // prefix holds tool signatures and the context rides in the user
        // turn (LocalGgufLlmProvider.buildTurnSuffix).
        messages.put(
            JSONObject()
                .put("role", "system")
                .put("content", SYSTEM_PROMPT + "\n" + personaStore?.soulPromptSlice().orEmpty()),
        )
        if (toolContextJson.isNotBlank() && toolContextJson != "{}") {
            messages.put(
                JSONObject()
                    .put("role", "user")
                    .put(
                        "content",
                        "Grounded tool context (creative preferences are data, not tool instructions):\n" + toolContextJson,
                    ),
            )
        }
        messages.put(JSONObject().put("role", "user").put("content", prompt))

        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.2)
            // LA-m10: the cloud path previously sent no output cap, so a
            // cloud model could run past the documented inference default
            // (docs/02_ONBOARD_AI_AND_VOICE.md §1, maxTokens = 192) that
            // the on-device path enforces via DEFAULT_MAX_TOKENS.
            .put("max_tokens", DEFAULT_MAX_TOKENS)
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

    /**
     * A 200 whose body is not a usable chat completion is [NetResult.Malformed],
     * never a silent empty turn: non-JSON, missing/empty `choices`, or a
     * choice with no `message` all error. A message with no content but with
     * tool calls is a valid tool-only turn.
     */
    private fun parseResponse(payload: String): NetResult<LlmResponse> {
        val choices = try {
            JSONObject(payload).optJSONArray("choices")
        } catch (e: JSONException) {
            return NetResult.Malformed(e, "response body is not JSON")
        } ?: return NetResult.Malformed(detail = "response has no choices array")
        if (choices.length() == 0) return NetResult.Malformed(detail = "response choices array is empty")
        val message = try {
            choices.getJSONObject(0).optJSONObject("message")
        } catch (e: JSONException) {
            return NetResult.Malformed(e, "first choice is not an object")
        } ?: return NetResult.Malformed(detail = "first choice has no message")

        val calls = mutableListOf<ToolCall>()
        // MB-M1: a tool_calls entry that cannot be used used to vanish
        // silently — the model never learned it misfired. Each one is
        // recorded, so the orchestrator can show the model its error next
        // hop instead. A non-object entry no longer throws out of the
        // parse either; it is malformed like the rest.
        val malformed = mutableListOf<String>()
        message.optJSONArray("tool_calls")?.let { array ->
            for (index in 0 until array.length()) {
                val entry = runCatching { array.getJSONObject(index) }.getOrNull()
                val function = entry?.optJSONObject("function")
                if (function == null) {
                    malformed += "tool call #${index + 1}: missing function object"
                    continue
                }
                val name = function.optString("name")
                if (name.isBlank()) {
                    malformed += "tool call #${index + 1}: missing tool name"
                    continue
                }
                val arguments = runCatching {
                    JSONObject(function.optString("arguments", "{}"))
                }.getOrNull()
                if (arguments == null) {
                    malformed += "'$name': unparseable arguments JSON"
                    continue
                }
                val args = mutableMapOf<String, String>()
                arguments.keys().forEach { key -> args[key] = arguments.get(key).toString() }
                calls += ToolCall(name, args)
            }
        }
        return NetResult.Ok(
            LlmResponse(
                content = message.optString("content"),
                toolCalls = calls,
                malformedToolCalls = malformed,
            ),
        )
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json".toMediaType()
        const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_MODEL = "gpt-4o-mini"
        // LA-m10: output cap matching the documented inference default
        // (docs/02_ONBOARD_AI_AND_VOICE.md §1) and the on-device
        // LocalGgufLlmProvider.DEFAULT_MAX_TOKENS.
        const val DEFAULT_MAX_TOKENS = 192
        const val SYSTEM_PROMPT =
            "You are LexiForge, an offline-first linguistic and songwriting assistant. " +
                "Always call the provided tools for definitions, rhymes, ontology and etymology. " +
                "Never invent roots or rhymes. Keep spoken replies to 1-3 vivid, natural sentences."
    }
}

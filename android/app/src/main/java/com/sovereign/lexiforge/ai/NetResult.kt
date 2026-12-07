package com.sovereign.lexiforge.ai

/**
 * Typed result of a network call (R1 — closes X-M4).
 *
 * Network errors are typed at the transport boundary instead of leaking as
 * [IllegalStateException] (non-2xx via Kotlin's `error()`), uncaught
 * `org.json.JSONException` (malformed bodies), or a bare `IOException`:
 * - [HttpError]: the server answered with a non-2xx status.
 * - [Offline]: the request never reached the server (connectivity / DNS /
 *   TLS / refused). A cancelled turn is never mapped here — coroutine
 *   cancellation is rethrown before any mapping, so M4 cancel semantics
 *   are untouched.
 * - [Malformed]: the server answered 2xx but the body is not a usable
 *   chat-completion payload (not JSON, or no `choices` / no `message`) —
 *   a 200 with a wrong-shaped body is an error, never a silent empty turn.
 *
 * This is the cloud-transport taxonomy only. The on-device GGUF provider
 * keeps throwing its own domain exceptions ([OnDeviceAiException]) — a
 * missing model is not a network error and must not be squeezed into one
 * of these variants. Callers that need to surface a failure to the UI use
 * [LlmFailureException], which carries the [NetResult] to the orb.
 */
sealed interface NetResult<out T> {
    data class Ok<T>(val value: T) : NetResult<T>
    // MC-9 (MC-m17): code only — no server body is retained. An earlier
    // `HttpError(code, payload.take(300))` carried 300 chars of server
    // body in the exception; the UI never showed it (userMessage is
    // typed), but nothing should retain it at all.
    data class HttpError(val code: Int) : NetResult<Nothing>
    data class Offline(val cause: Throwable? = null) : NetResult<Nothing>
    data class Malformed(val cause: Throwable? = null, val detail: String = "") : NetResult<Nothing>
}

/**
 * Typed transport failure thrown from [LlmProvider.complete] when the cloud
 * provider's [NetResult] is not [NetResult.Ok]. The orchestrator does not
 * catch it — it propagates to [AiVoiceViewModel], which renders
 * [NetResult.userMessage] into the orb instead of a raw `LLM HTTP …` dump.
 */
class LlmFailureException(val failure: NetResult<Nothing>) : Exception(failure.userMessage)

/** User-facing message for a transport failure: typed, never a raw dump. */
val NetResult<Nothing>.userMessage: String
    get() = when (this) {
        is NetResult.HttpError -> when (code) {
            401 -> "Your cloud key was rejected. Check it in Settings."
            429, 503 -> "The cloud service is busy. Try again in a moment."
            else -> "The cloud service returned an error (HTTP $code). Try again."
        }
        is NetResult.Offline -> "You're offline. Check your connection and try again."
        is NetResult.Malformed -> "The cloud service sent an unexpected reply. Try again."
        is NetResult.Ok -> error("Ok is not a failure")
    }

/**
 * True when the failure's fix lives in Settings: a rejected cloud key
 * (401) shows the orb's "Open Settings" action. No Authenticator / refresh
 * flow exists — the key is a static user-entered string, so the fix is
 * surfacing, not refreshing (X-m1).
 */
val NetResult<Nothing>.opensSettings: Boolean
    get() = this is NetResult.HttpError && code == 401

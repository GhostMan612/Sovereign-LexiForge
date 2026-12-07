package com.sovereign.lexiforge.ai

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * The one shared OkHttpClient (R1 — closes X-M3).
 *
 * Pack 4 §4.4 prescribes one client per app; the repo had three
 * independently built clients, each with its own connection pool, and the
 * cloud client was rebuilt on every Settings Apply — discarding established
 * keep-alive connections and paying a fresh TLS handshake on the next cloud
 * turn. There is exactly one `OkHttpClient.Builder()` in main source, here;
 * every call site derives its client from [shared] via `newBuilder()`,
 * which shares the dispatcher's executor and the connection pool, so a
 * Settings Apply rebuilds the *provider*, never the pool. Timeouts live on
 * the derived clients, not on the shared instance.
 */
object HttpClients {
    /** The single shared instance: one connection pool for the whole app. */
    val shared: OkHttpClient by lazy { OkHttpClient.Builder().build() }

    /** Cloud chat-completions client: 30 s connect, 120 s read/write, 180 s call. */
    fun cloud(shared: OkHttpClient = HttpClients.shared): OkHttpClient =
        shared.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .build()

    /** Lexicon download client: 30 s connect, 60 s read. No callTimeout — a 138/323 MB download must not die on a single slow stall (see R6 / P3 for the resume half). */
    fun lexicon(shared: OkHttpClient = HttpClients.shared): OkHttpClient =
        shared.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

    /** GGUF model download client: 30 s connect, 120 s read. */
    fun model(shared: OkHttpClient = HttpClients.shared): OkHttpClient =
        shared.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
}

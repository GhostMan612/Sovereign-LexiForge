// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// W1 (REA auto-copy — adapted from Wikipedia Android, Apache-2.0,
// wikimedia/apps-android-wikipedia @ 5e9511d,
// dataclient/okhttp/OfflineCacheInterceptor.kt,
// offline/db/OfflineObject.kt, offline/db/OfflineObjectDao.kt):
// an OkHttp interceptor that tee-writes cacheable responses to disk
// while they stream to the caller and serves them back as synthetic
// responses when the network fails. Only the interceptor shape and the
// `.0`/`.1` metadata/content file pair transfer — the rest is
// LexiForge's own, and it differs from Wikipedia in three deliberate
// ways:
//
// 1. Integrity: Wikipedia trusts a cached object from its URL + Room
//    row and never verifies content. LexiForge does not: the SHA-256
//    of the tee-written bytes is computed incrementally during the
//    write, stored in the `.0` metadata file, and re-verified before
//    any offline serve. A mismatch deletes the entry and the original
//    network error is rethrown (fail closed, never serve corrupt bytes).
// 2. File naming: Wikipedia hashes with MD5. LexiForge hashes with
//    SHA-256 (same rule otherwise — images hash the URL alone so one
//    image is shared across languages, everything else hashes
//    "$lang:$url").
// 3. Index: Wikipedia's index is Room (`OfflineObject` + DAO). This
//    PR ships the file-backed index only ([FileOfflineCacheStore] —
//    the `.0` files ARE the index, looked up by the same hash), so
//    the interceptor is testable on the JVM with no Android. The
//    Room-backed index (W2) implements the same [OfflineCacheStore]
//    contract and replaces this store in production; the interceptor
//    never knows which one it has.
//
// Wiring: the interceptor is deliberately NOT attached to the lexicon
// or model download clients — those go through the P4 resumable
// engine, which already owns Range resume + streaming SHA-256 +
// install. It lives on its own client, [HttpClients.cachedAssets],
// used by [com.sovereign.lexiforge.data.lexicon.LexiconRepository.fetchDossierAsset]
// for small dossier assets (pronunciation audio, etymology-map
// images). LexiForge has no remote dossier-asset fetcher today, so
// this lands as the reusable transport + the Repository seam, not as
// a change to any existing fetch path.

// W2 (REA auto-copy — Wikipedia refcounted offline blobs, Apache-2.0):
// [OfflineCacheEntry] gains a `title` (the dossier lemma from
// `X-Offline-Title`) so the Room store can link a cached object to
// the word that saved it; [OfflineCacheStore] itself is unchanged —
// the Room implementation lives in
// `data/lexicon/RoomOfflineCacheStore.kt` and the file store stays as
// the JVM-testable fallback.
package com.sovereign.lexiforge.ai

import kotlinx.coroutines.runBlocking
import okhttp3.CertificatePinner
import okhttp3.ConnectionSpec
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import okio.sink
import okio.source
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.security.MessageDigest
import java.util.Locale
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
    /**
     * Product User-Agent (T1-8 / OE-m9). Sent on every request that does
     * not already carry one; the download engine's per-request token
     * ([com.sovereign.lexiforge.ai.download.ResumableDownloadEngine.DEFAULT_USER_AGENT])
     * is preserved. Must track `versionName` in android/app/build.gradle.kts.
     */
    const val USER_AGENT = "Sovereign-LexiForge-ETL/0.2.0-alpha"

    /**
     * T1-1 (LX-1 / SE-m1): SPKI pins for the two TLS hosts the app talks
     * to — huggingface.co (all three GGUF tiers, resolve/main) and
     * api.openai.com (cloud chat completions). Pins are the issuing
     * *intermediates*, not the leaves: leaves rotate (90 days for
     * OpenAI, ~6 months for HF) and an intermediate pin survives a leaf
     * rotation, while a leaf pin would go stale on the next renewal.
     *
     * Verified live 8 Dec 2026 from Certificate Transparency
     * (CertSpotter + crt.sh), each intermediate fetched from its leaf's
     * AIA CA-Issuers URL with its SHA-256 SPKI computed locally; the
     * computation was cross-checked 8/8 against CertSpotter's
     * independent pubkey_sha256 values. Direct `openssl s_client`
     * verification was impossible from this VM (egress MITMs TLS and
     * direct TCP/443 is blocked) — re-verify from a non-MITM network
     * before release. Fail-closed: an unpinned chain throws
     * SSLPeerUnverifiedException ("Certificate pinning failure!").
     *
     * huggingface.co serves leaves under two Amazon intermediates, so
     * both are pinned. api.openai.com (Cloudflare edge) serves leaves
     * under four live intermediates — two CAs (Let's Encrypt, Google
     * Trust Services) x RSA/ECDSA — so all four are pinned; pinning
     * only two would be a coin-flip on which edge cert is served. A
     * re-issue under a *new* intermediate fails closed until the pins
     * are refreshed — that is the intended cost of pinning, and it is
     * loud (handshake failure), never silent.
     */
    private val certificatePinner: CertificatePinner = CertificatePinner.Builder()
        .add(
            "huggingface.co",
            // Amazon RSA 2048 M01.
            "sha256/DxH4tt40L+eduF6szpY6TONlxhZhBd+pJ9wbHlQ2fuw=",
            // Amazon RSA 2048 M04.
            "sha256/G9LNNAql897egYsabashkzUCTEJkWBzgoEtk8X/678c=",
        )
        .add(
            "api.openai.com",
            // Let's Encrypt YR2 (RSA leaf).
            "sha256/nWN7PSep5XDQdge5zK24CnCRXHr3KvzhKEGxsdqCX9E=",
            // Let's Encrypt YE2 (ECDSA leaf).
            "sha256/s/tdAOmUzd8syaTuqfgGvFcn6DzA5Cmb+Vby1ST+U3Y=",
            // Google Trust Services WR1 (RSA leaf).
            "sha256/yDu9og255NN5GEf+Bwa9rTrqFQ0EydZ0r1FCh9TdAW4=",
            // Google Trust Services WE1 (ECDSA leaf).
            "sha256/kIdp6NNEd8wsugYyyIYFsi1ylMCED3hZbSR8ZFsa/A4=",
        )
        .build()

    /**
     * T1-8 (OE-m9): adds [USER_AGENT] when the request carries no
     * User-Agent yet. Application interceptor on [shared], so every
     * derived client inherits it via `newBuilder()`.
     */
    private val userAgentInterceptor = Interceptor { chain ->
        val request = chain.request()
        if (request.header("User-Agent") == null) {
            chain.proceed(
                request.newBuilder().header("User-Agent", USER_AGENT).build(),
            )
        } else {
            chain.proceed(request)
        }
    }

    /**
     * The single shared instance: one connection pool for the whole app.
     *
     * T1-1: TLS is restricted to [ConnectionSpec.MODERN_TLS] (TLS 1.2+
     * with modern ciphers; no SSLv3/TLS 1.0/1.1, no RC4/3DES) and the
     * hosts above are certificate-pinned. [ConnectionSpec.CLEARTEXT]
     * stays in the list only so JVM unit tests can drive derived clients
     * against plain-HTTP MockWebServer; on-device cleartext is already
     * impossible — the manifest sets `usesCleartextTraffic="false"` and
     * the network security config forbids it with no exceptions — so
     * this does not open a cleartext path in production.
     */
    val shared: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
            .certificatePinner(certificatePinner)
            .addInterceptor(userAgentInterceptor)
            .build()
    }

    /**
     * Cloud chat-completions client: 30 s connect, 120 s read/write, 180 s call.
     *
     * OE-m11: redirects are NOT followed. The baseUrl is user-set and
     * https-gated (SettingsSheet), but this client POSTs the API key and
     * the full prompt body — a silently followed redirect could carry
     * that body to a URL the user never chose (a 307/308 preserves
     * method + body; OkHttp strips Authorization on a scheme/host
     * change, but the body is not stripped). A redirect now surfaces
     * as the 3xx to the provider, which maps non-2xx to HttpError —
     * the user re-points baseUrl at the final URL instead. The
     * lexicon/model download clients keep the defaults: downloads
     * legitimately redirect (e.g. releases -> object storage).
     */
    fun cloud(shared: OkHttpClient = HttpClients.shared): OkHttpClient =
        shared.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

    /** Lexicon download client: 30 s connect, 60 s read. No callTimeout — a 138/323 MB download must not die on a single slow stall (see R6 / P3 for the resume half). */
    fun lexicon(shared: OkHttpClient = HttpClients.shared): OkHttpClient =
        shared.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

    /**
     * GGUF model download client: 30 s connect, 120 s read, 30 min call.
     * The callTimeout is a backstop far above the engine's 120 s stall
     * give-up (`DownloadRetryPolicy.GIVE_UP_AFTER_MS`): a genuinely stalled
     * transfer is retried by the engine long before this fires, so the cap
     * only bounds a pathological call that keeps delivering bytes too slowly
     * for the stall detector yet never finishes (grill decision 12 Dec —
     * unlike [lexicon], whose no-callTimeout rationale stands for the
     * 323 MB tier). A fired call timeout surfaces as an IOException →
     * transient retry from the `.part`, never a corrupted install (SHA gate).
     */
    fun model(shared: OkHttpClient = HttpClients.shared): OkHttpClient =
        shared.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(1800, TimeUnit.SECONDS)
            .build()

    /**
     * W1: dossier-asset client with the offline-cache interceptor.
     * 30 s connect, 60 s read — dossier assets are small, so unlike
     * [lexicon] this client keeps a read timeout. The [store] owns the
     * cache directory and the index; see [OfflineCacheInterceptor].
     */
    fun cachedAssets(
        store: OfflineCacheStore,
        shared: OkHttpClient = HttpClients.shared,
    ): OkHttpClient =
        shared.newBuilder()
            .addInterceptor(OfflineCacheInterceptor(store))
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
}

/**
 * W1: file naming for cached offline objects (Wikipedia's
 * `getObjectFileName`, re-hashed with SHA-256 — see the file header).
 * Images hash the URL alone so one image is shared across languages;
 * everything else hashes "$lang:$url".
 */
object OfflineCacheNaming {
    fun fileName(url: String, lang: String, mimeType: String): String {
        val key = if (mimeType.startsWith("image")) url else "$lang:$url"
        return sha256Hex(key)
    }

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }
}

/** W1: one cached offline object — a URL's metadata + content file pair. */
data class OfflineCacheEntry(
    val url: String,
    val lang: String,
    /** Base path of the pair, without the `.0` (metadata) / `.1` (content) suffix. */
    val path: String,
    /** SHA-256 of the content file, computed at tee-write time. */
    val sha256: String,
    /**
     * W2: the dossier lemma that saved this object (`X-Offline-Title`).
     * The Room store resolves it to a word id and links the object to
     * that word's refcount; the file store ignores it.
     */
    val title: String = "",
)

/**
 * W1: the index behind [OfflineCacheInterceptor]. The interceptor writes
 * the `.0`/`.1` files itself; the store answers "is this URL cached, and
 * where" and owns deletion. [FileOfflineCacheStore] answers from the
 * files alone; W2's Room store answers from its `OfflineObject` table.
 * All functions are suspend so the Room implementation can use suspend
 * DAO calls; the file implementation does blocking I/O directly.
 */
interface OfflineCacheStore {
    /** Directory holding the `.0`/`.1` pairs. */
    val cacheDir: File

    /** Base path (no suffix) for a URL, from [OfflineCacheNaming]. */
    fun pathFor(url: String, lang: String, mimeType: String): File =
        File(cacheDir, OfflineCacheNaming.fileName(url, lang, mimeType))

    /** The cached entry for an exact (url, lang), or null. */
    suspend fun find(url: String, lang: String): OfflineCacheEntry?

    /**
     * Index [entry] after the interceptor has written its files.
     * The file store is a no-op here (the files ARE the index) beyond
     * verifying the pair exists; the Room store inserts/updates the row.
     */
    suspend fun save(entry: OfflineCacheEntry)

    /** Delete the entry's index row (if any) and both files; never throws. */
    suspend fun delete(entry: OfflineCacheEntry)

    /**
     * Commons-thumbnail fallback (Wikipedia's `OfflineObjectDao.findObject`
     * fallback, adapted): the cached object whose URL contains [fileName],
     * so a different thumbnail resolution still hits the cache. Null when
     * nothing matches.
     */
    suspend fun searchByFileName(fileName: String): OfflineCacheEntry?
}

/**
 * W1: the `.0` metadata file beside each cached `.1` content file.
 * Layout (Wikipedia's, plus a SHA-256 line — see the file header):
 * url, method, protocol, code, message, sha256, then one
 * `name: value` header line per response header.
 */
data class OfflineCacheMetadata(
    val url: String,
    val method: String,
    val protocol: String,
    val code: Int,
    val message: String,
    val sha256: String,
    val headers: List<Pair<String, String>>,
)

/** W1: read/write of the `.0` metadata file. Pure file I/O, no Android. */
object OfflineCacheFiles {
    fun writeMetadata(base: File, request: Request, response: Response, sha256: String) {
        OutputStreamWriter(File("$base.0").outputStream()).use { writer ->
            writer.write(request.url.toString() + "\n")
            writer.write(request.method + "\n")
            writer.write(response.protocol.toString() + "\n")
            writer.write(response.code.toString() + "\n")
            writer.write(response.message + "\n")
            writer.write(sha256 + "\n")
            response.headers.names().forEach { header ->
                writer.write(header + ": " + response.header(header) + "\n")
            }
            writer.flush()
        }
    }

    fun readMetadata(base: File): OfflineCacheMetadata? {
        return try {
            BufferedReader(InputStreamReader(FileInputStream(File("$base.0")))).use { reader ->
                val url = reader.readLine() ?: return null
                val method = reader.readLine() ?: return null
                val protocol = reader.readLine() ?: return null
                val code = reader.readLine()?.toIntOrNull() ?: return null
                val message = reader.readLine() ?: ""
                val sha256 = reader.readLine() ?: return null
                val headers = mutableListOf<Pair<String, String>>()
                while (true) {
                    val line = reader.readLine() ?: break
                    val pos = line.indexOf(":")
                    if (pos < 0) break
                    headers += line.substring(0, pos).trim() to line.substring(pos + 1).trim()
                }
                OfflineCacheMetadata(url, method, protocol, code, message, sha256, headers)
            }
        } catch (_: IOException) {
            null
        }
    }

    fun deletePair(base: File) {
        runCatching { File("$base.0").delete() }
        runCatching { File("$base.1").delete() }
    }
}

/**
 * W1: file-backed [OfflineCacheStore] — the `.0` files ARE the index.
 * `find` computes the expected path from the URL (the hash encodes the
 * language for non-images, so no scan is needed); the Commons-thumb
 * fallback scans the `.0` files for a matching URL fragment. No
 * refcounting here — that is W2's Room store, which implements the
 * same contract.
 */
class FileOfflineCacheStore(override val cacheDir: File) : OfflineCacheStore {
    override suspend fun find(url: String, lang: String): OfflineCacheEntry? {
        // Direct path first (the hash already encodes lang for non-images).
        readEntry(url, lang)?.let { return it }
        // Commons-thumb fallback: another resolution of the same image.
        if (url.contains("/commons/thumb/")) {
            val parts = url.split("/")
            if (parts.size > 2) {
                val fileName = parts[parts.size - 2].replace("'", "%27")
                searchByFileName(fileName)?.let { return it }
            }
        }
        return null
    }

    private fun readEntry(url: String, lang: String): OfflineCacheEntry? {
        val base = pathFor(url, lang, contentTypeOf(url))
        val metadataFile = File("$base.0")
        val contentsFile = File("$base.1")
        if (!metadataFile.exists() || !contentsFile.exists()) return null
        val metadata = OfflineCacheFiles.readMetadata(base) ?: return null
        // The hash is the lookup key: a metadata file whose URL disagrees
        // with the request is a collision, never a hit.
        if (metadata.url != url) return null
        return OfflineCacheEntry(url = url, lang = lang, path = base.absolutePath, sha256 = metadata.sha256)
    }

    override suspend fun save(entry: OfflineCacheEntry) {
        // The files are the index: nothing further to record. A missing
        // pair here means the tee-write never completed — fail loudly
        // rather than indexing a phantom entry.
        require(File(entry.path + ".0").exists() && File(entry.path + ".1").exists()) {
            "Cannot index offline object with missing files: ${entry.path}"
        }
    }

    override suspend fun delete(entry: OfflineCacheEntry) {
        OfflineCacheFiles.deletePair(File(entry.path))
    }

    override suspend fun searchByFileName(fileName: String): OfflineCacheEntry? {
        val dir = cacheDir.listFiles() ?: return null
        for (metadataFile in dir) {
            if (!metadataFile.isFile || !metadataFile.name.endsWith(".0")) continue
            val base = File(metadataFile.absolutePath.removeSuffix(".0"))
            val metadata = OfflineCacheFiles.readMetadata(base) ?: continue
            if (!File("$base.1").exists()) continue
            if (metadata.url.contains(fileName)) {
                return OfflineCacheEntry(
                    url = metadata.url,
                    lang = "",
                    path = base.absolutePath,
                    sha256 = metadata.sha256,
                )
            }
        }
        return null
    }

    /**
     * The file store cannot know the response's Content-Type before it
     * is fetched, so the lookup guesses from the URL extension: image
     * extensions take the URL-only hash, everything else the
     * lang-encoded hash. A wrong guess only costs the direct-path hit —
     * the Commons-thumb filename scan still runs for `/commons/thumb/`
     * URLs. The Room store (W2) is the indexed path and does not have
     * this limitation.
     */
    private fun contentTypeOf(url: String): String {
        val lower = url.lowercase(Locale.ROOT)
        return if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".png") || lower.endsWith(".gif") ||
            lower.endsWith(".webp") || lower.endsWith(".svg")
        ) {
            "image/*"
        } else {
            "*/*"
        }
    }
}

/**
 * W1: offline cache as an OkHttp interceptor (Wikipedia's
 * `OfflineCacheInterceptor`, Apache-2.0 — tee-write + synthetic offline
 * responses, adapted as described in the file header).
 *
 * A request is cacheable when it is a GET carrying
 * `X-Offline-Save: save` ([shouldSave]). Cacheable network responses
 * are tee-written to `<cacheDir>/<sha256>.1` (content) with their
 * headers in `<cacheDir>/<sha256>.0` (metadata) while they stream to
 * the caller, and registered with the [store] once the body completes.
 * When the network fails, the request is served from the store instead,
 * with the `X-Offline-Save: save` header re-attached so the caller
 * knows the response came from the offline cache — and with its
 * SHA-256 re-verified first (see the file header: Wikipedia does not
 * verify; LexiForge does, and a mismatch fails closed).
 *
 * `X-Offline-Title` is accepted and forwarded untouched: W2's Room
 * store reads it to link a cached object to the dossier word that
 * saved it. This interceptor does not interpret it.
 */
class OfflineCacheInterceptor(private val store: OfflineCacheStore) : Interceptor {

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        var lang = request.header(LANG_HEADER)

        // Attempt to read from the network.
        try {
            val response = chain.proceed(request)
            // Is this response worthy of caching offline?
            return if (response.isSuccessful && response.networkResponse != null &&
                shouldSave(request) && !lang.isNullOrEmpty()
            ) {
                // Cache (or re-cache) the response, overwriting any previous version.
                getCacheWritingResponse(request, response, lang)
            } else {
                response
            }
        } catch (networkException: IOException) {
            // The network call failed: see if we can load this content
            // from offline storage.
            val url = request.url.toString()
            if (lang.isNullOrEmpty()) {
                // ...unless we're looking for an image from Commons, in
                // which case we'll try to match it by URL only.
                lang = if (url.contains("/commons/")) "" else throw networkException
            }
            val entry = runBlocking { store.find(url, lang) }
                ?: throw networkException
            return serveFromCache(request, entry, networkException)
        }
    }

    /**
     * Serves a cached entry as a synthetic response. The stored SHA-256
     * is re-verified against the content file first: a mismatch deletes
     * the entry and the original network error is rethrown — corrupt
     * cache bytes are never served.
     */
    private fun serveFromCache(
        request: Request,
        entry: OfflineCacheEntry,
        networkException: IOException,
    ): Response {
        val base = File(entry.path)
        val metadata = OfflineCacheFiles.readMetadata(base) ?: throw networkException
        // No URL-equality check here: the Commons-thumb fallback
        // legitimately serves a different-resolution URL than the one
        // requested, and the entry's SHA-256 (verified below) is the
        // integrity guarantee, not the URL.
        val contentsFile = File(entry.path + ".1")
        if (!contentsFile.exists()) throw networkException
        if (metadata.sha256.isBlank() || OfflineCacheNaming.sha256Hex(contentsFile) != metadata.sha256) {
            runBlocking { store.delete(entry) }
            throw networkException
        }
        val builder = Response.Builder().request(request).protocol(Protocol.HTTP_2)
        val headers = Headers.Builder()
        var contentType = "*/*"
        for ((name, value) in metadata.headers) {
            try {
                // OkHttp accepts non-ASCII header values from the network,
                // so the saved values may contain them, but it rejects them
                // when added through the regular methods.
                headers.addUnsafeNonAscii(name, value)
            } catch (_: IllegalArgumentException) {
                continue
            }
            if (name.equals("content-type", true)) contentType = value
        }
        builder.headers(headers.build())
        builder.code(metadata.code)
        builder.message(metadata.message.ifEmpty { "OK" })
        // Since we're returning this response manually, tell the network
        // library not to cache it.
        builder.header("Cache-Control", "no-cache")
        // And tack on the Save header, so the recipient knows that this
        // response came from offline cache.
        builder.header(SAVE_HEADER, SAVE_HEADER_SAVE)
        builder.body(CachedResponseBody(contentsFile, contentType))
        return builder.build()
    }

    private fun getCacheWritingResponse(
        request: Request,
        response: Response,
        lang: String,
    ): Response {
        val contentType = response.header("Content-Type", "*/*")!!
        val contentLength = response.header("Content-Length", "-1")!!.toLong()
        // A successful response with no body has nothing to cache.
        val body = response.body ?: return response
        val cacheDir = store.cacheDir
        cacheDir.mkdirs()
        val filePath = store.pathFor(request.url.toString(), lang, contentType).absolutePath
        val contentsFile = File("$filePath.1")
        val sink = try {
            contentsFile.sink().buffer()
        } catch (_: IOException) {
            return response
        }
        val entry = OfflineCacheEntry(
            url = request.url.toString(),
            lang = lang,
            path = filePath,
            sha256 = "",
            title = request.header(TITLE_HEADER).orEmpty(),
        )
        val cacheWritingSource = CacheWritingSource(body.source(), sink, entry, request, response)
        return response.newBuilder()
            .body(CacheWritingResponseBody(cacheWritingSource, contentType, contentLength))
            .build()
    }

    private inner class CacheWritingSource(
        private val source: BufferedSource,
        private val cacheSink: BufferedSink,
        private val entry: OfflineCacheEntry,
        private val request: Request,
        private val response: Response,
    ) : Source {
        private var cacheRequestClosed = false
        private var failed = false
        private var registered = false
        private val digest = MessageDigest.getInstance("SHA-256")

        @Throws(IOException::class)
        override fun read(sink: Buffer, byteCount: Long): Long {
            val bytesRead: Long
            try {
                bytesRead = source.read(sink, byteCount)
            } catch (e: IOException) {
                failed = true
                if (!cacheRequestClosed) {
                    cacheRequestClosed = true
                    // Failed to write a complete cache response.
                }
                throw e
            }
            if (bytesRead == -1L) {
                if (!cacheRequestClosed) {
                    cacheRequestClosed = true
                    // The cache response is complete!
                    cacheSink.close()
                    if (!failed) {
                        val sha256 = digest.digest()
                            .joinToString("") { "%02x".format(Locale.ROOT, it) }
                        runCatching {
                            OfflineCacheFiles.writeMetadata(
                                File(entry.path), request, response, sha256,
                            )
                        }.onFailure {
                            OfflineCacheFiles.deletePair(File(entry.path))
                            return -1
                        }
                        runBlocking {
                            runCatching {
                                store.save(entry.copy(sha256 = sha256))
                            }.onSuccess {
                                registered = true
                            }.onFailure {
                                OfflineCacheFiles.deletePair(File(entry.path))
                            }
                        }
                    }
                }
                return -1
            }
            sink.copyTo(cacheSink.buffer, sink.size - bytesRead, bytesRead)
            // Digest exactly the bytes just tee-written: the tail of the
            // cache buffer holds them (snapshot shares segments, no copy
            // of the whole buffer).
            val tail = cacheSink.buffer.snapshot()
            val count = bytesRead.toInt()
            if (count > 0 && tail.size >= count) {
                digest.update(tail.substring(tail.size - count).toByteArray())
            }
            cacheSink.emitCompleteSegments()
            return bytesRead
        }

        override fun timeout(): Timeout {
            failed = true
            return source.timeout()
        }

        @Throws(IOException::class)
        override fun close() {
            if (!cacheRequestClosed) {
                cacheRequestClosed = true
                runCatching { cacheSink.close() }
            }
            runCatching { source.close() }
            // A body that never completed (early close, error, timeout)
            // must not leave a partial .1 file behind with no metadata.
            if (failed || !registered) {
                runBlocking { runCatching { store.delete(entry) } }
            }
        }
    }

    private inner class CacheWritingResponseBody(
        private val source: Source,
        private val contentType: String?,
        private val contentLength: Long,
    ) : ResponseBody() {
        override fun contentType(): MediaType? = contentType?.toMediaTypeOrNull()
        override fun contentLength(): Long = contentLength
        override fun source(): BufferedSource = source.buffer()
    }

    private inner class CachedResponseBody(
        private val file: File,
        private val contentType: String?,
    ) : ResponseBody() {
        override fun contentType(): MediaType? = contentType?.toMediaTypeOrNull()
        override fun contentLength(): Long = -1
        override fun source(): BufferedSource = file.source().buffer()
    }

    companion object {
        const val LANG_HEADER = "X-Offline-Lang"
        const val TITLE_HEADER = "X-Offline-Title"
        const val SAVE_HEADER = "X-Offline-Save"
        const val SAVE_HEADER_SAVE = "save"
        const val OFFLINE_PATH = "offline_files"

        fun shouldSave(request: Request): Boolean {
            return "GET" == request.method && SAVE_HEADER_SAVE == request.header(SAVE_HEADER)
        }
    }
}

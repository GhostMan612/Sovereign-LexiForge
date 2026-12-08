// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

object DownloadIntegrity {
    private const val GGUF_HEADER_BYTES = 24

    /**
     * MC-8 (MC-m12): default expanded-size cap for [inflate] / [gunzipFile].
     * The pre-gunzip SHA pin verifies the COMPRESSED bytes, not the
     * expanded size — a zip bomb with a pinned SHA would otherwise fill
     * the disk. 2 GiB is far above any real lexicon (the FULL tier's
     * compressed payload is ~323 MB and its free-space gate is 1200 MB);
     * callers with a tighter bound pass their own cap.
     */
    const val DEFAULT_MAX_EXPANDED_BYTES = 2L * 1024 * 1024 * 1024
    private val GGUF_MAGIC = byteArrayOf(0x47, 0x47, 0x55, 0x46) // "GGUF"

    /**
     * Q5 (REA auto-copy): QuickDic's zip-slip guard
     * (rdoeffinger/Dictionary, Apache-2.0 —
     * DictionaryManagerActivity.unzipInstall, which notes that
     * ZipInputStream has no traversal protection of its own). QuickDic
     * accepts only flat entry names matching
     * `[a-zA-Z0-9._-]+\.quickdic` (Java `Pattern.matches`, a full match);
     * this is the same shape, parameterised by file extension for a
     * future pack format. A name with a `/` or `\`, a `..` segment, an
     * absolute path, or the wrong extension is unsafe: extracted
     * verbatim it would write outside the install directory.
     *
     * LexiForge has no zip install path yet (no zip/Zip usage anywhere in
     * the tree) — this lands as the reusable guard + tests, so a future
     * pack format starts safe instead of bolting the check on afterwards.
     * The extension is given without the dot (e.g. `"quickdic"`); the
     * match is case-sensitive, like QuickDic's.
     */
    fun isSafeArchiveEntryName(entryName: String, extension: String): Boolean {
        require(extension.isNotBlank()) { "Archive entry extension must not be blank" }
        return safeArchiveEntryRegex(extension).matches(entryName)
    }

    /** Throws [IllegalArgumentException] naming the entry when it is not safe. */
    fun requireSafeArchiveEntryName(entryName: String, extension: String) {
        require(isSafeArchiveEntryName(entryName, extension)) {
            "Unsafe archive entry name: \"$entryName\" (expected a flat name ending in .$extension)"
        }
    }

    /** Validates a whole listing before anything is extracted; fails on the first unsafe entry. */
    fun requireSafeArchiveEntryNames(entryNames: Iterable<String>, extension: String) {
        for (name in entryNames) requireSafeArchiveEntryName(name, extension)
    }

    private val safeArchiveEntryRegexes = ConcurrentHashMap<String, Regex>()

    private fun safeArchiveEntryRegex(extension: String): Regex =
        safeArchiveEntryRegexes.getOrPut(extension) {
            Regex("^[a-zA-Z0-9._-]+\\.${Regex.escape(extension)}$")
        }

    fun requireLength(actual: Long, expected: Long) {
        require(expected > 0L) { "Expected download byte size must be positive, got $expected" }
        require(actual == expected) { "Incomplete download: $actual bytes, expected $expected" }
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

    fun requireSha256(file: File, expectedHex: String) {
        val normalized = expectedHex.trim().lowercase(Locale.ROOT)
        require(normalized.length == 64) { "Invalid expected SHA-256 digest" }
        val actual = sha256Hex(file)
        require(actual == normalized) {
            "SHA-256 mismatch for ${file.name}: expected $normalized, got $actual"
        }
    }

    /**
     * Incremental SHA-256 accumulator. Feed bytes as they are written so a
     * download can be verified without a second full-file re-read (SW-k3:
     * the GGUF path used to re-stream up to 2.1 GB through [requireSha256]
     * after the write loop). [requireSha256] remains for callers that only
     * have a finished file (e.g. the lexicon path).
     */
    class StreamingSha256 {
        private val digest = MessageDigest.getInstance("SHA-256")

        fun update(bytes: ByteArray, offset: Int, length: Int) {
            digest.update(bytes, offset, length)
        }

        /** Finalises the digest; the accumulator must not be reused afterwards. */
        fun hexDigest(): String =
            digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }

        fun requireHex(expectedHex: String) {
            val normalized = expectedHex.trim().lowercase(Locale.ROOT)
            require(normalized.length == 64) { "Invalid expected SHA-256 digest" }
            val actual = hexDigest()
            require(actual == normalized) {
                "SHA-256 mismatch: expected $normalized, got $actual"
            }
        }
    }

    fun validateGguf(file: File, expected: Long) {
        requireLength(file.length(), expected)
        val header = ByteArray(GGUF_HEADER_BYTES)
        val read = file.inputStream().use { input ->
            var offset = 0
            while (offset < header.size) {
                val n = input.read(header, offset, header.size - offset)
                if (n < 0) break
                offset += n
            }
            offset
        }
        require(read == GGUF_HEADER_BYTES) { "Invalid GGUF model header: truncated ($read bytes)" }
        require(header.copyOfRange(0, 4).contentEquals(GGUF_MAGIC)) {
            "Invalid GGUF model header: bad magic"
        }
        val buffer = ByteBuffer.wrap(header, 4, GGUF_HEADER_BYTES - 4).order(ByteOrder.LITTLE_ENDIAN)
        val version = buffer.int
        val tensorCount = buffer.long
        val kvCount = buffer.long
        require(version == 2 || version == 3) { "Unsupported GGUF version: $version" }
        require(tensorCount > 0L) { "Invalid GGUF model header: zero tensors" }
        require(kvCount > 0L) { "Invalid GGUF model header: zero metadata KV entries" }
    }

    /**
     * Decompress an already-verified .gz file to disk, reporting
     * compressed-byte progress. [maxExpandedBytes] (MC-8, MC-m12) caps
     * the expanded size: a bomb is aborted mid-stream and its partial
     * output deleted, never after the fact.
     */
    fun gunzipFile(
        compressedFile: File,
        destination: File,
        onProgress: (Float) -> Unit = {},
        checkActive: () -> Unit = {},
        maxExpandedBytes: Long = DEFAULT_MAX_EXPANDED_BYTES,
    ) {
        val total = compressedFile.length()
        require(total > 0L) { "Compressed archive is empty: ${compressedFile.name}" }
        compressedFile.inputStream().use { raw ->
            inflate(raw, destination, total, onProgress, checkActive, maxExpandedBytes)
        }
    }

    /** Count the compressed stream, not the expanded SQLite output. */
    fun inflate(
        input: InputStream,
        destination: File,
        expected: Long,
        onProgress: (Float) -> Unit,
        checkActive: () -> Unit = {},
        maxExpandedBytes: Long = DEFAULT_MAX_EXPANDED_BYTES,
    ) {
        var compressed = 0L
        val counted = object : InputStream() {
            override fun read(): Int = input.read().also { if (it >= 0) record(1) }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                input.read(buffer, offset, length).also { if (it > 0) record(it) }
            private fun record(count: Int) {
                checkActive()
                compressed += count
                if (expected > 0L) onProgress((compressed.toFloat() / expected).coerceIn(0f, 0.99f))
            }
            override fun close() = input.close()
        }
        var expanded = 0L
        var capBreached = false
        try {
            GZIPInputStream(counted).use { gzip ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkActive()
                        val read = gzip.read(buffer)
                        if (read < 0) break
                        expanded += read
                        // MC-8 (MC-m12): the SHA pin covers the compressed
                        // bytes only, so the cap is enforced mid-stream —
                        // a bomb is aborted as soon as it crosses the cap,
                        // not after it has already filled the disk.
                        if (expanded > maxExpandedBytes) {
                            capBreached = true
                            throw IllegalArgumentException(
                                "Expanded archive exceeds the $maxExpandedBytes-byte cap " +
                                    "($expanded bytes written)",
                            )
                        }
                        output.write(buffer, 0, read)
                    }
                    output.fd.sync()
                }
            }
        } finally {
            // A cap breach must not leave the partial bomb on disk.
            if (capBreached) destination.delete()
        }
        requireLength(compressed, expected)
    }
}

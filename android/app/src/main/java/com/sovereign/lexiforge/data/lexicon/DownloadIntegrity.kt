package com.sovereign.lexiforge.data.lexicon

import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream

object DownloadIntegrity {
    fun requireLength(actual: Long, expected: Long) {
        require(expected < 0 || actual == expected) { "Incomplete download: $actual bytes, expected $expected" }
    }

    fun validateGguf(file: File, expected: Long) {
        requireLength(file.length(), expected)
        val header = ByteArray(4)
        val read = file.inputStream().use { it.read(header) }
        require(read == 4 && header.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))) {
            "Invalid GGUF model header"
        }
    }

    /** Count the compressed HTTP stream, not the expanded SQLite output. */
    fun inflate(
        input: InputStream,
        destination: File,
        expected: Long,
        onProgress: (Float) -> Unit,
        checkActive: () -> Unit = {},
    ) {
        var compressed = 0L
        val counted = object : InputStream() {
            override fun read(): Int = input.read().also { if (it >= 0) record(1) }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                input.read(buffer, offset, length).also { if (it > 0) record(it) }
            private fun record(count: Int) {
                checkActive()
                compressed += count
                if (expected > 0) onProgress((compressed.toFloat() / expected).coerceIn(0f, 0.99f))
            }
            override fun close() = input.close()
        }
        GZIPInputStream(counted).use { gzip ->
            destination.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    checkActive()
                    val read = gzip.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
                output.fd.sync()
            }
        }
        requireLength(compressed, expected)
    }
}

package com.sovereign.lexiforge.data.lexicon

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class DownloadIntegrityTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `GGUF requires header and declared length`() {
        val file = temporary.newFile().apply { writeBytes("GGUFpayload".toByteArray()) }
        DownloadIntegrity.validateGguf(file, 11)
        assertThrows(IllegalArgumentException::class.java) { DownloadIntegrity.validateGguf(file, 12) }
        file.writeText("HTMLpayload")
        assertThrows(IllegalArgumentException::class.java) { DownloadIntegrity.validateGguf(file, -1) }
        file.writeText("GG")
        assertThrows(IllegalArgumentException::class.java) { DownloadIntegrity.validateGguf(file, -1) }
    }

    @Test fun `gzip progress uses compressed bytes and reserves completion for validation`() {
        val plain = ByteArray(500_000) { 42 }
        val encoded = ByteArrayOutputStream().apply { GZIPOutputStream(this).use { it.write(plain) } }.toByteArray()
        val progress = mutableListOf<Float>()
        val output = temporary.newFile()
        DownloadIntegrity.inflate(encoded.inputStream(), output, encoded.size.toLong(), { progress += it })
        assertArrayEquals(plain, output.readBytes())
        assertTrue(progress.isNotEmpty())
        assertTrue(progress.zipWithNext().all { it.first <= it.second })
        assertEquals(0.99f, progress.last(), 0.001f)
        assertTrue(progress.all { it < 1f })
    }

    @Test fun `gzip rejects content length mismatch`() {
        val encoded = ByteArrayOutputStream().apply { GZIPOutputStream(this).use { it.write(ByteArray(100)) } }.toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            DownloadIntegrity.inflate(encoded.inputStream(), temporary.newFile(), encoded.size + 1L, {})
        }
    }

    @Test fun `gzip rejects corruption before install`() {
        assertThrows(java.io.IOException::class.java) {
            DownloadIntegrity.inflate("not gzip".byteInputStream(), temporary.newFile(), -1, {})
        }
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class DownloadIntegrityTest {
    @get:Rule val temporary = TemporaryFolder()

    companion object {
        fun ggufBytes(
            magic: ByteArray = byteArrayOf(0x47, 0x47, 0x55, 0x46),
            version: Int = 3,
            tensorCount: Long = 12L,
            kvCount: Long = 24L,
            extraBytes: Int = 16,
        ): ByteArray = ByteBuffer.allocate(24 + extraBytes)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(magic)
            .putInt(version)
            .putLong(tensorCount)
            .putLong(kvCount)
            .apply { repeat(extraBytes) { put(0x2A) } }
            .array()
    }

    @Test fun `GGUF validates magic, version 2 or 3, non-zero counts, and exact positive length`() {
        val v3 = temporary.newFile("v3.gguf").apply { writeBytes(ggufBytes(version = 3)) }
        DownloadIntegrity.validateGguf(v3, v3.length())

        val v2 = temporary.newFile("v2.gguf").apply { writeBytes(ggufBytes(version = 2)) }
        DownloadIntegrity.validateGguf(v2, v2.length())

        // Wrong or non-positive expected length must fail.
        assertThrows(IllegalArgumentException::class.java) { DownloadIntegrity.validateGguf(v3, v3.length() + 1) }
        assertThrows(IllegalArgumentException::class.java) { DownloadIntegrity.validateGguf(v3, -1L) }
        assertThrows(IllegalArgumentException::class.java) { DownloadIntegrity.validateGguf(v3, 0L) }

        // Bad magic, truncated header, unsupported version, or zero tensor/KV counts must fail.
        val badMagic = temporary.newFile("html.gguf").apply { writeBytes(ggufBytes(magic = "HTML".toByteArray())) }
        assertThrows(IllegalArgumentException::class.java) { DownloadIntegrity.validateGguf(badMagic, badMagic.length()) }

        val truncated = temporary.newFile("short.gguf").apply { writeBytes("GGUFpayload".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { DownloadIntegrity.validateGguf(truncated, truncated.length()) }

        val badVersion = temporary.newFile("v1.gguf").apply { writeBytes(ggufBytes(version = 1)) }
        assertThrows(IllegalArgumentException::class.java) { DownloadIntegrity.validateGguf(badVersion, badVersion.length()) }

        val zeroTensors = temporary.newFile("notensors.gguf").apply { writeBytes(ggufBytes(tensorCount = 0L)) }
        assertThrows(IllegalArgumentException::class.java) { DownloadIntegrity.validateGguf(zeroTensors, zeroTensors.length()) }

        val zeroKv = temporary.newFile("nokv.gguf").apply { writeBytes(ggufBytes(kvCount = 0L)) }
        assertThrows(IllegalArgumentException::class.java) { DownloadIntegrity.validateGguf(zeroKv, zeroKv.length()) }
    }

    @Test fun `sha256 check accepts matching digest and rejects mismatch`() {
        val file = temporary.newFile("payload.bin").apply { writeText("lexiforge") }
        val digest = DownloadIntegrity.sha256Hex(file)
        assertEquals(64, digest.length)
        DownloadIntegrity.requireSha256(file, digest.uppercase())
        assertThrows(IllegalArgumentException::class.java) {
            DownloadIntegrity.requireSha256(file, "0".repeat(64))
        }
    }

    @Test fun `streaming SHA-256 equals whole-file hash across chunk boundaries`() {
        val payload = ByteArray(200_000) { (it * 31 % 251).toByte() }
        val file = temporary.newFile("payload.bin").apply { writeBytes(payload) }

        // Feed in growing chunks so the digest crosses buffer boundaries.
        val streamed = DownloadIntegrity.StreamingSha256()
        var offset = 0
        var chunk = 1
        while (offset < payload.size) {
            val length = minOf(chunk, payload.size - offset)
            streamed.update(payload, offset, length)
            offset += length
            chunk = chunk * 2 + 1
        }
        assertEquals(DownloadIntegrity.sha256Hex(file), streamed.hexDigest())

        // Empty input hashes to the well-known SHA-256 of nothing.
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            DownloadIntegrity.StreamingSha256().hexDigest(),
        )

        // requireHex accepts a matching digest (case-insensitive) and rejects a mismatch.
        val matching = DownloadIntegrity.StreamingSha256().apply { update(payload, 0, payload.size) }
        matching.requireHex(DownloadIntegrity.sha256Hex(file).uppercase())
        val mismatched = DownloadIntegrity.StreamingSha256().apply { update(payload, 0, payload.size) }
        assertThrows(IllegalArgumentException::class.java) { mismatched.requireHex("0".repeat(64)) }
        val invalid = DownloadIntegrity.StreamingSha256()
        assertThrows(IllegalArgumentException::class.java) { invalid.requireHex("abc") }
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

    @Test fun `gzip enforces the expanded-size cap and leaves no partial file`() {
        val plain = ByteArray(500_000) { 42 }
        val encoded = ByteArrayOutputStream().apply { GZIPOutputStream(this).use { it.write(plain) } }.toByteArray()
        val output = temporary.newFile()
        assertThrows(IllegalArgumentException::class.java) {
            DownloadIntegrity.inflate(encoded.inputStream(), output, encoded.size.toLong(), {}, maxExpandedBytes = 1000L)
        }
        assertFalse(output.exists())
    }

    @Test fun `gzip allows output exactly at the expanded-size cap`() {
        val plain = ByteArray(500_000) { 42 }
        val encoded = ByteArrayOutputStream().apply { GZIPOutputStream(this).use { it.write(plain) } }.toByteArray()
        val output = temporary.newFile()
        DownloadIntegrity.inflate(encoded.inputStream(), output, encoded.size.toLong(), {}, maxExpandedBytes = 500_000L)
        assertArrayEquals(plain, output.readBytes())
    }

    @Test fun `gzip rejects content length mismatch and absent expected length`() {
        val encoded = ByteArrayOutputStream().apply { GZIPOutputStream(this).use { it.write(ByteArray(100)) } }.toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            DownloadIntegrity.inflate(encoded.inputStream(), temporary.newFile(), encoded.size + 1L, {})
        }
        assertThrows(IllegalArgumentException::class.java) {
            DownloadIntegrity.inflate(encoded.inputStream(), temporary.newFile(), -1L, {})
        }
    }

    @Test fun `gzip rejects corruption before install`() {
        assertThrows(java.io.IOException::class.java) {
            DownloadIntegrity.inflate("not gzip".byteInputStream(), temporary.newFile(), 8L, {})
        }
    }

    // Q5: QuickDic's zip-slip guard (DictionaryManagerActivity.unzipInstall,
    // Pattern.matches("[a-zA-Z0-9._-]+\\.quickdic")) — flat names only, so a
    // zip entry can never write outside the install directory.
    @Test fun `zip-slip guard accepts flat quickdic names and rejects traversal`() {
        assertTrue(DownloadIntegrity.isSafeArchiveEntryName("en-fr.quickdic", "quickdic"))
        assertTrue(DownloadIntegrity.isSafeArchiveEntryName("a-b_c.d.quickdic", "quickdic"))
        assertTrue(DownloadIntegrity.isSafeArchiveEntryName("x.quickdic", "quickdic"))
        val unsafe = listOf(
            "../evil.quickdic", // parent traversal
            "sub/dir.quickdic", // nested directory
            "a/b.quickdic",
            "..\\evil.quickdic", // Windows separator
            "/abs.quickdic", // absolute path
            "evil.zip", // wrong extension
            ".quickdic", // no stem
            "a b.quickdic", // space is not in QuickDic's class
            "",
            "noext",
            "dict.QUICKDIC", // case-sensitive, like QuickDic's regex
        )
        for (name in unsafe) {
            assertFalse("expected unsafe: $name", DownloadIntegrity.isSafeArchiveEntryName(name, "quickdic"))
            assertThrows(IllegalArgumentException::class.java) {
                DownloadIntegrity.requireSafeArchiveEntryName(name, "quickdic")
            }
        }
        DownloadIntegrity.requireSafeArchiveEntryName("en-fr.quickdic", "quickdic")
    }

    @Test fun `zip-slip guard validates a whole listing and is parameterised by extension`() {
        DownloadIntegrity.requireSafeArchiveEntryNames(
            listOf("a.quickdic", "b-c_d.quickdic"),
            "quickdic",
        )
        assertThrows(IllegalArgumentException::class.java) {
            DownloadIntegrity.requireSafeArchiveEntryNames(
                listOf("a.quickdic", "../evil.quickdic"),
                "quickdic",
            )
        }
        // The extension is a parameter, not baked in.
        assertTrue(DownloadIntegrity.isSafeArchiveEntryName("pack.zip", "zip"))
        assertFalse(DownloadIntegrity.isSafeArchiveEntryName("pack.quickdic", "zip"))
        assertThrows(IllegalArgumentException::class.java) {
            DownloadIntegrity.requireSafeArchiveEntryName("pack.quickdic", "")
        }
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Synthetic GGUF headers only — no real model bytes, no device. Exercises
 * the v2/v3 string-length difference, the KV walk, the tensor param count,
 * and the failure modes for hostile or corrupt files in the untrusted
 * shared folder.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class GgufHeaderParserTest {

    /** Little-endian writer for synthetic GGUF headers. */
    private class LeWriter {
        private val out = ByteArrayOutputStream()

        fun u32(value: Int): LeWriter {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
            return this
        }

        fun u64(value: Long): LeWriter {
            for (shift in 0..56 step 8) out.write(((value ushr shift) and 0xFF).toInt())
            return this
        }

        fun bytes(data: ByteArray): LeWriter {
            out.write(data)
            return this
        }

        /** v3 strings carry a u64 length; v2 strings a u32 length. */
        fun string(value: String, version: Int): LeWriter {
            val data = value.toByteArray(Charsets.UTF_8)
            if (version == 3) u64(data.size.toLong()) else u32(data.size)
            out.write(data)
            return this
        }

        fun kvString(key: String, value: String, version: Int): LeWriter {
            string(key, version)
            u32(8) // TYPE_STRING
            string(value, version)
            return this
        }

        fun kvU32(key: String, value: Int, version: Int): LeWriter {
            string(key, version)
            u32(4) // TYPE_UINT32
            u32(value)
            return this
        }

        fun tensor(name: String, dims: LongArray, version: Int): LeWriter {
            string(name, version)
            u32(dims.size)
            dims.forEach { u64(it) }
            u32(0) // tensor type
            u64(0L) // tensor offset
            return this
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private fun validHeader(version: Int, fileType: Int = 15): ByteArray =
        LeWriter()
            .bytes(byteArrayOf(0x47, 0x47, 0x55, 0x46)) // "GGUF"
            .u32(version)
            .u64(2L) // tensor_count
            .u64(3L) // metadata_kv_count
            .kvString("general.name", "Qwen2.5-0.5B", version)
            .kvString("general.architecture", "qwen2", version)
            .kvU32("general.file_type", fileType, version)
            .tensor("blk.0.attn_q.weight", longArrayOf(512, 512), version)
            .tensor("blk.0.attn_k.weight", longArrayOf(512), version)
            .toByteArray()

    @Test
    fun `valid v3 header parses name arch quant and param count`() {
        val result = GgufHeaderParser.parse(ByteArrayInputStream(validHeader(3)))
        assertTrue(result is GgufHeaderParser.Result.Parsed)
        val info = (result as GgufHeaderParser.Result.Parsed).info
        assertEquals("Qwen2.5-0.5B", info.name)
        assertEquals("qwen2", info.architecture)
        assertEquals(15, info.fileType)
        assertEquals("Q4_K_M", info.quantLabel)
        assertEquals(262_144L + 512L, info.params)
        assertEquals(2L, info.tensorCount)
        assertEquals(3L, info.metadataKvCount)
        assertEquals(3, info.version)
    }

    @Test
    fun `valid v2 header parses with u32 string lengths`() {
        val result = GgufHeaderParser.parse(ByteArrayInputStream(validHeader(2)))
        assertTrue(result is GgufHeaderParser.Result.Parsed)
        val info = (result as GgufHeaderParser.Result.Parsed).info
        assertEquals("Qwen2.5-0.5B", info.name)
        assertEquals("Q4_K_M", info.quantLabel)
        assertEquals(262_144L + 512L, info.params)
        assertEquals(2, info.version)
    }

    @Test
    fun `bad magic is unparseable`() {
        val bytes = validHeader(3).copyOf().also { it[0] = 0x58 } // 'X'
        val result = GgufHeaderParser.parse(ByteArrayInputStream(bytes))
        assertTrue(result is GgufHeaderParser.Result.Unparseable)
        assertTrue((result as GgufHeaderParser.Result.Unparseable).reason.contains("magic"))
    }

    @Test
    fun `version 1 is unparseable`() {
        val bytes = LeWriter()
            .bytes(byteArrayOf(0x47, 0x47, 0x55, 0x46))
            .u32(1)
            .u64(1L).u64(0L)
            .toByteArray()
        val result = GgufHeaderParser.parse(ByteArrayInputStream(bytes))
        assertTrue(result is GgufHeaderParser.Result.Unparseable)
        assertTrue((result as GgufHeaderParser.Result.Unparseable).reason.contains("version"))
    }

    @Test
    fun `truncated header is unparseable`() {
        val bytes = validHeader(3)
        val result = GgufHeaderParser.parse(ByteArrayInputStream(bytes.copyOf(bytes.size / 2)))
        assertTrue(result is GgufHeaderParser.Result.Unparseable)
    }

    @Test
    fun `zero tensors is unparseable`() {
        val bytes = LeWriter()
            .bytes(byteArrayOf(0x47, 0x47, 0x55, 0x46))
            .u32(3)
            .u64(0L).u64(0L)
            .toByteArray()
        val result = GgufHeaderParser.parse(ByteArrayInputStream(bytes))
        assertTrue(result is GgufHeaderParser.Result.Unparseable)
    }

    @Test
    fun `unknown file type yields a type label not a crash`() {
        val result = GgufHeaderParser.parse(ByteArrayInputStream(validHeader(3, fileType = 99)))
        assertTrue(result is GgufHeaderParser.Result.Parsed)
        assertEquals("type 99", (result as GgufHeaderParser.Result.Parsed).info.quantLabel)
    }

    @Test
    fun `quant label and bits per weight spot checks`() {
        assertEquals("Q4_K_M", GgufHeaderParser.quantLabel(15))
        assertEquals("F32", GgufHeaderParser.quantLabel(0))
        assertEquals("type 99", GgufHeaderParser.quantLabel(99))
        assertEquals(4.85, GgufHeaderParser.bitsPerWeight(15), 0.001)
        assertEquals(32.0, GgufHeaderParser.bitsPerWeight(0), 0.001)
        assertEquals(4.5, GgufHeaderParser.bitsPerWeight(99), 0.001)
    }
}

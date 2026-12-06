// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure GGUF header parser (shared-store spec §5). Reads only the header —
 * never the tensor data — from an [InputStream], with hard caps so a hostile
 * file in the untrusted shared folder cannot force an unbounded read or
 * allocation. No Android framework types: fully JVM-unit-testable.
 *
 * Layout (GGUF v2/v3, all little-endian): magic "GGUF", version u32 (2 or 3),
 * tensor_count u64, metadata_kv_count u64, then KV pairs (key string,
 * value_type u32, value), then one tensor info per tensor (name string,
 * n_dimensions u32, dimensions u64[], type u32, offset u64). In v2 strings
 * carry a u32 length; in v3 a u64 length.
 */
object GgufHeaderParser {
    data class HeaderInfo(
        val name: String?,
        val architecture: String?,
        val fileType: Int?,
        val quantLabel: String?,
        /** Total parameter count (sum of tensor element counts), or null when the tensor walk was unavailable. */
        val params: Long?,
        val tensorCount: Long,
        val metadataKvCount: Long,
        val version: Int,
    )

    sealed interface Result {
        data class Parsed(val info: HeaderInfo) : Result
        data class Unparseable(val reason: String) : Result
    }

    // Hard caps: a real model header is far below these; anything past them
    // is a hostile or corrupt file, not a model.
    private const val MAX_HEADER_BYTES = 16L * 1024 * 1024
    private const val MAX_STRING_BYTES = 1024 * 1024
    private const val MAX_KV_COUNT = 100_000L
    private const val MAX_TENSOR_COUNT = 1_000_000L
    private const val MAX_DIMENSIONS = 16

    // GGUF metadata value types (gguf_metadata_value_type).
    private const val TYPE_UINT8 = 0
    private const val TYPE_INT8 = 1
    private const val TYPE_UINT16 = 2
    private const val TYPE_INT16 = 3
    private const val TYPE_UINT32 = 4
    private const val TYPE_INT32 = 5
    private const val TYPE_FLOAT32 = 6
    private const val TYPE_BOOL = 7
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9
    private const val TYPE_UINT64 = 10
    private const val TYPE_INT64 = 11
    private const val TYPE_FLOAT64 = 12

    fun parse(input: InputStream): Result {
        val reader = LeReader(input)
        return try {
            val magic = reader.readBytes(4)
            if (!magic.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))) {
                return Result.Unparseable("bad magic")
            }
            val version = reader.readU32().toInt()
            if (version != 2 && version != 3) {
                return Result.Unparseable("unsupported GGUF version: $version")
            }
            val tensorCount = reader.readU64()
            val kvCount = reader.readU64()
            if (tensorCount <= 0L || tensorCount > MAX_TENSOR_COUNT) {
                return Result.Unparseable("invalid tensor count: $tensorCount")
            }
            if (kvCount < 0L || kvCount > MAX_KV_COUNT) {
                return Result.Unparseable("invalid metadata KV count: $kvCount")
            }
            var name: String? = null
            var architecture: String? = null
            var fileType: Int? = null
            repeat(kvCount.toInt()) {
                val key = reader.readString(version)
                val valueType = reader.readU32().toInt()
                when (key) {
                    "general.name" -> name = reader.readValueAsString(valueType, version)
                    "general.architecture" -> architecture = reader.readValueAsString(valueType, version)
                    "general.file_type" -> fileType = reader.readValueAsU32(valueType, version)
                    else -> reader.skipValue(valueType, version)
                }
            }
            var params = 0L
            repeat(tensorCount.toInt()) {
                reader.readString(version) // tensor name
                val nDims = reader.readU32().toInt()
                if (nDims < 0 || nDims > MAX_DIMENSIONS) {
                    return Result.Unparseable("invalid tensor dimension count: $nDims")
                }
                var elements = 1L
                repeat(nDims) {
                    val dim = reader.readU64()
                    if (dim <= 0L) return Result.Unparseable("invalid tensor dimension: $dim")
                    elements = saturatingMul(elements, dim)
                }
                params = saturatingAdd(params, elements)
                reader.readU32() // tensor type
                reader.readU64() // tensor offset
            }
            Result.Parsed(
                HeaderInfo(
                    name = name,
                    architecture = architecture,
                    fileType = fileType,
                    quantLabel = fileType?.let { quantLabel(it) },
                    params = params,
                    tensorCount = tensorCount,
                    metadataKvCount = kvCount,
                    version = version,
                ),
            )
        } catch (e: EOFException) {
            Result.Unparseable("truncated header: ${e.message}")
        } catch (e: IllegalArgumentException) {
            Result.Unparseable(e.message ?: "invalid header")
        }
    }

    /** Short quant label for a GGUF `general.file_type` value (unknown → "type <n>"). */
    fun quantLabel(fileType: Int): String = when (fileType) {
        0 -> "F32"
        1 -> "F16"
        2 -> "Q4_0"
        3 -> "Q4_1"
        4 -> "Q4_1"
        5 -> "Q4_2"
        6 -> "Q4_3"
        7 -> "Q8_0"
        8 -> "Q5_0"
        9 -> "Q5_1"
        10 -> "Q2_K"
        11 -> "Q3_K_S"
        12 -> "Q3_K_M"
        13 -> "Q3_K_L"
        14 -> "Q4_K_S"
        15 -> "Q4_K_M"
        16 -> "Q5_K_S"
        17 -> "Q5_K_M"
        18 -> "Q6_K"
        19 -> "IQ2_XXS"
        20 -> "IQ2_XS"
        21 -> "Q2_K_S"
        22 -> "IQ3_XXS"
        23 -> "IQ1_S"
        24 -> "IQ4_NL"
        25 -> "IQ3_S"
        26 -> "IQ2_S"
        27 -> "IQ4_XS"
        28 -> "IQ1_M"
        29 -> "BF16"
        30 -> "Q4_0"
        31 -> "Q4_0"
        32 -> "Q4_0"
        else -> "type $fileType"
    }

    /** Approximate bits per weight for a GGUF file type; unknown types assume Q4-ish 4.5. */
    fun bitsPerWeight(fileType: Int): Double = when (fileType) {
        0 -> 32.0
        1, 29 -> 16.0
        2, 3, 4, 5, 6, 24, 30, 31, 32 -> 4.5
        7 -> 8.5
        8, 9 -> 5.54
        10 -> 3.35
        11, 12, 13 -> 3.91
        14, 15 -> 4.85
        16, 17 -> 5.54
        18 -> 6.56
        19 -> 2.06
        20 -> 2.31
        21 -> 2.96
        22 -> 3.06
        23 -> 1.56
        25 -> 3.44
        26 -> 2.5
        27 -> 4.25
        28 -> 1.75
        else -> 4.5
    }

    private fun saturatingMul(a: Long, b: Long): Long {
        if (a == 0L || b == 0L) return 0L
        if (a > Long.MAX_VALUE / b) return Long.MAX_VALUE
        return a * b
    }

    private fun saturatingAdd(a: Long, b: Long): Long {
        if (a > Long.MAX_VALUE - b) return Long.MAX_VALUE
        return a + b
    }

    /** Little-endian reader with a total-bytes budget. */
    private class LeReader(private val input: InputStream) {
        private var bytesRead = 0L

        private fun readByte(): Int {
            if (bytesRead >= MAX_HEADER_BYTES) {
                throw IllegalArgumentException("header exceeds $MAX_HEADER_BYTES bytes")
            }
            val b = input.read()
            if (b < 0) throw EOFException("unexpected end of stream at $bytesRead bytes")
            bytesRead++
            return b
        }

        fun readBytes(count: Int): ByteArray {
            require(count >= 0) { "negative read: $count" }
            val out = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val b = readByte()
                out[offset++] = b.toByte()
            }
            return out
        }

        private fun readU32Bytes(): ByteArray = readBytes(4)

        fun readU32(): Long {
            val b = ByteBuffer.wrap(readU32Bytes()).order(ByteOrder.LITTLE_ENDIAN)
            return b.int.toLong() and 0xFFFFFFFFL
        }

        fun readU64(): Long {
            val b = ByteBuffer.wrap(readBytes(8)).order(ByteOrder.LITTLE_ENDIAN)
            return b.long
        }

        private fun readI64(): Long = readU64()

        fun readString(version: Int): String {
            val length = if (version == 2) readU32() else readU64()
            if (length < 0L || length > MAX_STRING_BYTES) {
                throw IllegalArgumentException("string length out of range: $length")
            }
            return readBytes(length.toInt()).toString(Charsets.UTF_8)
        }

        private fun scalarSize(valueType: Int): Int = when (valueType) {
            TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1
            TYPE_UINT16, TYPE_INT16 -> 2
            TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4
            TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8
            else -> throw IllegalArgumentException("unknown GGUF value type: $valueType")
        }

        fun skipValue(valueType: Int, version: Int) {
            when (valueType) {
                TYPE_STRING -> {
                    val length = readStringLength(version)
                    skipFully(length)
                }
                TYPE_ARRAY -> {
                    val elemType = readU32().toInt()
                    val count = readU64()
                    if (count < 0L || count > MAX_KV_COUNT) {
                        throw IllegalArgumentException("array count out of range: $count")
                    }
                    if (elemType == TYPE_STRING) {
                        repeat(count.toInt()) { readString(version) }
                    } else {
                        val size = scalarSize(elemType)
                        val total = saturatingMul(count, size.toLong())
                        if (total > MAX_HEADER_BYTES) {
                            throw IllegalArgumentException("array exceeds header budget: $total bytes")
                        }
                        skipFully(total)
                    }
                }
                else -> skipFully(scalarSize(valueType).toLong())
            }
        }

        private fun readStringLength(version: Int): Long {
            val length = if (version == 2) readU32() else readU64()
            if (length < 0L || length > MAX_STRING_BYTES) {
                throw IllegalArgumentException("string length out of range: $length")
            }
            return length
        }

        private fun skipFully(count: Long) {
            var remaining = count
            val scratch = ByteArray(8192)
            while (remaining > 0) {
                val want = minOf(remaining, scratch.size.toLong()).toInt()
                var offset = 0
                while (offset < want) {
                    val b = readByte()
                    scratch[offset++] = b.toByte()
                }
                remaining -= want
            }
        }

        /** Reads the value as a string when it is one; otherwise skips it and returns null. */
        fun readValueAsString(valueType: Int, version: Int): String? {
            if (valueType != TYPE_STRING) {
                skipValue(valueType, version)
                return null
            }
            return readString(version)
        }

        /** Reads the value as a u32 when it is one; otherwise skips it and returns null. */
        fun readValueAsU32(valueType: Int, version: Int): Int? {
            if (valueType != TYPE_UINT32) {
                skipValue(valueType, version)
                return null
            }
            return readU32().toInt()
        }
    }
}

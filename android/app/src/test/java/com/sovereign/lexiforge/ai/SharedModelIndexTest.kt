// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * models.json index: lenient parse (never throws on hostile input), merge
 * keyed by SHA-256 last-writer-wins, upsert, markVerified, round-trip.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class SharedModelIndexTest {

    private val shaA = "a".repeat(64)
    private val shaB = "b".repeat(64)
    private val shaC = "c".repeat(64)

    private fun entry(file: String, sha: String, name: String? = null, verifiedAt: String? = null) =
        SharedModelEntry(
            file = file,
            name = name,
            sourceUrl = null,
            sha256 = sha,
            paramsB = 0.5,
            quant = "Q4_K_M",
            bytes = 491_400_032L,
            addedBy = "com.sovereign.lexiforge",
            addedAt = "2026-12-06T00:00:00Z",
            verifiedAt = verifiedAt,
        )

    @Test
    fun `serialize then parse round-trips entries`() {
        val index = SharedModelIndex(
            version = 1,
            updatedAt = "2026-12-06T00:00:00Z",
            updatedBy = "com.sovereign.lexiforge",
            models = listOf(
                entry("qwen2.5-0.5b-instruct-q4_k_m.gguf", shaA, "LITE"),
                entry("qwen2.5-1.5b-instruct-q4_k_m.gguf", shaB, "BALANCED"),
            ),
        )
        val parsed = SharedModelIndex.parse(SharedModelIndex.serialize(index))
        assertEquals(2, parsed.models.size)
        assertEquals(index.models, parsed.models)
    }

    @Test
    fun `malformed JSON yields an empty index never an exception`() {
        val parsed = SharedModelIndex.parse("{not json")
        assertTrue(parsed.models.isEmpty())
        assertEquals(SharedModelIndex.CURRENT_VERSION, parsed.version)
    }

    @Test
    fun `empty text yields an empty index`() {
        assertTrue(SharedModelIndex.parse("").models.isEmpty())
    }

    @Test
    fun `entry without a sha256 is dropped`() {
        val parsed = SharedModelIndex.parse(
            """{"version":1,"models":[{"file":"a.gguf","name":"A"}]}""",
        )
        assertTrue(parsed.models.isEmpty())
    }

    @Test
    fun `entry with a short sha256 is dropped`() {
        val parsed = SharedModelIndex.parse(
            """{"version":1,"models":[{"file":"a.gguf","sha256":"abc123"}]}""",
        )
        assertTrue(parsed.models.isEmpty())
    }

    @Test
    fun `entry whose file is a path is dropped`() {
        val parsed = SharedModelIndex.parse(
            """{"version":1,"models":[{"file":"../evil.gguf","sha256":"$shaA"}]}""",
        )
        assertTrue(parsed.models.isEmpty())
    }

    @Test
    fun `unknown fields are ignored and uppercase sha is lowercased`() {
        val parsed = SharedModelIndex.parse(
            """{"version":1,"models":[{"file":"a.gguf","sha256":"${"A".repeat(64)}","mystery_field":42}]}""",
        )
        assertEquals(1, parsed.models.size)
        assertEquals(shaA, parsed.models.single().sha256)
    }

    @Test
    fun `merge is keyed by sha256 last-writer-wins`() {
        val base = SharedModelIndex(1, null, null, listOf(entry("a.gguf", shaA, "old"), entry("b.gguf", shaB)))
        val incoming = SharedModelIndex(1, null, null, listOf(entry("a2.gguf", shaA, "new"), entry("c.gguf", shaC)))
        val merged = SharedModelIndex.merge(base, incoming, "com.sovereign.lexiforge")
        assertEquals(3, merged.models.size)
        val bySha = merged.models.associateBy { it.sha256 }
        assertEquals("a2.gguf", bySha[shaA]?.file)
        assertEquals("new", bySha[shaA]?.name)
        assertEquals("b.gguf", bySha[shaB]?.file)
        assertEquals("c.gguf", bySha[shaC]?.file)
    }

    @Test
    fun `upsert replaces by sha and adds new entries`() {
        val base = SharedModelIndex(1, null, null, listOf(entry("a.gguf", shaA)))
        val replaced = SharedModelIndex.upsert(base, entry("a.gguf", shaA, "renamed"), "app")
        assertEquals(1, replaced.models.size)
        assertEquals("renamed", replaced.models.single().name)
        val added = SharedModelIndex.upsert(replaced, entry("b.gguf", shaB), "app")
        assertEquals(2, added.models.size)
    }

    @Test
    fun `markVerified sets verifiedAt only for the matching file and sha`() {
        val base = SharedModelIndex(1, null, null, listOf(entry("a.gguf", shaA), entry("b.gguf", shaB)))
        val marked = SharedModelIndex.markVerified(base, "a.gguf", shaA, "app")
        assertTrue(marked.models.first { it.file == "a.gguf" }.verifiedAt != null)
        assertNull(marked.models.first { it.file == "b.gguf" }.verifiedAt)
        // Wrong sha: no entry is marked.
        val wrong = SharedModelIndex.markVerified(base, "a.gguf", shaB, "app")
        assertTrue(wrong.models.all { it.verifiedAt == null })
    }
}

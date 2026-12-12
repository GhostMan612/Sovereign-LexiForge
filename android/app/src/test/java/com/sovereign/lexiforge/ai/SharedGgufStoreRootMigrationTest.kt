// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Root-folder migration candidate selection (Glenn's 6 Dec root call,
 * reverted the same day): which listed file names are GGUF files not
 * already moved. Pure — no Android calls — so it runs on the JVM. The
 * SAF enumeration + copy + verify loop only runs on a device (see
 * docs/shared-gguf-store-device-checks.md D10).
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class SharedGgufStoreRootMigrationTest {

    @Test
    fun `gguf files are candidates, others are not`() {
        val names = listOf(
            "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "models.json",
            "notes.txt",
            "partial.gguf.tmp",
            "README",
        )
        assertEquals(
            listOf("qwen2.5-0.5b-instruct-q4_k_m.gguf"),
            SharedGgufStore.selectRootMigrationCandidates(names) { false },
        )
    }

    @Test
    fun `gguf extension matches case-insensitively`() {
        val names = listOf("model.GGUF", "other.Gguf", "plain.gguf")
        assertEquals(
            listOf("model.GGUF", "other.Gguf", "plain.gguf"),
            SharedGgufStore.selectRootMigrationCandidates(names) { false },
        )
    }

    @Test
    fun `already-moved files are excluded`() {
        val names = listOf("a.gguf", "b.gguf", "c.gguf")
        assertEquals(
            listOf("a.gguf", "c.gguf"),
            SharedGgufStore.selectRootMigrationCandidates(names) { it == "b.gguf" },
        )
    }

    @Test
    fun `candidates are sorted by name`() {
        val names = listOf("z.gguf", "a.gguf", "m.gguf")
        assertEquals(
            listOf("a.gguf", "m.gguf", "z.gguf"),
            SharedGgufStore.selectRootMigrationCandidates(names) { false },
        )
    }

    @Test
    fun `empty input selects nothing`() {
        assertTrue(
            SharedGgufStore.selectRootMigrationCandidates(emptyList()) { false }.isEmpty(),
        )
    }

    @Test
    fun `a name ending in gguf is a candidate even when it is not a file`() {
        // The pure selection only sees names; the migration itself checks
        // DocumentFile.isFile per candidate and records it as failed.
        assertEquals(
            listOf("folder.gguf"),
            SharedGgufStore.selectRootMigrationCandidates(listOf("folder.gguf")) { false },
        )
    }
}

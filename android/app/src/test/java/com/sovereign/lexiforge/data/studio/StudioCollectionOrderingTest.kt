// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W4 — Wikipedia reading-list ordering, adapted to Studio collections
 * (`StudioCollectionSort` / `StudioCollectionSummary`). Pure JVM: sorting
 * and accent stripping are plain Kotlin, no Room, no Robolectric.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class StudioCollectionOrderingTest {

    private fun summary(id: Long, title: String, mtime: Long, isDefault: Boolean = false) =
        StudioCollectionSummary(
            mapId = MapId(id),
            title = title,
            mtime = mtime,
            atime = mtime,
            isDefault = isDefault,
        )

    @Test
    fun `stripAccents folds Latin diacritics and leaves ASCII alone`() {
        assertEquals("Emile Zola", StudioCollectionSort.stripAccents("Émile Zola"))
        assertEquals("Senor", StudioCollectionSort.stripAccents("Señor"))
        assertEquals("uber", StudioCollectionSort.stripAccents("über"))
        assertEquals("banana", StudioCollectionSort.stripAccents("banana"))
    }

    @Test
    fun `name ascending is accent-insensitive and case-insensitive`() {
        val lists = mutableListOf(
            summary(1, "banana", 1000),
            summary(2, "Émile", 1000),
            summary(3, "apple", 1000),
        )
        StudioCollectionSort.sort(lists, StudioCollectionSort.SORT_BY_NAME_ASC)
        // "apple" < "banana" < "Emile" (É stripped, case ignored).
        assertEquals(listOf(3L, 1L, 2L), lists.map { it.mapId.value })
    }

    @Test
    fun `name descending reverses the accent-insensitive order`() {
        val lists = mutableListOf(
            summary(1, "banana", 1000),
            summary(2, "Émile", 1000),
            summary(3, "apple", 1000),
        )
        StudioCollectionSort.sort(lists, StudioCollectionSort.SORT_BY_NAME_DESC)
        assertEquals(listOf(2L, 1L, 3L), lists.map { it.mapId.value })
    }

    @Test
    fun `recent ascending is newest first, Wikipedia semantics`() {
        val lists = mutableListOf(
            summary(1, "old", 1000),
            summary(2, "new", 3000),
            summary(3, "mid", 2000),
        )
        StudioCollectionSort.sort(lists, StudioCollectionSort.SORT_BY_RECENT_ASC)
        assertEquals(listOf(2L, 3L, 1L), lists.map { it.mapId.value })
    }

    @Test
    fun `recent descending is oldest first, Wikipedia semantics`() {
        val lists = mutableListOf(
            summary(1, "old", 1000),
            summary(2, "new", 3000),
            summary(3, "mid", 2000),
        )
        StudioCollectionSort.sort(lists, StudioCollectionSort.SORT_BY_RECENT_DESC)
        assertEquals(listOf(1L, 3L, 2L), lists.map { it.mapId.value })
    }

    @Test
    fun `default collection stays on top in every sort mode`() {
        val lists = mutableListOf(
            summary(1, "zebra", 3000),
            summary(2, "LexiForge Studio", 1000, isDefault = true),
            summary(3, "apple", 2000),
        )
        for (mode in 0..3) {
            StudioCollectionSort.sort(lists, mode)
            assertEquals(MapId(2), lists.first().mapId)
        }
    }

    @Test
    fun `unknown sort mode throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            StudioCollectionSort.sort(mutableListOf(summary(1, "x", 1)), 99)
        }
    }

    @Test
    fun `touch moves atime only`() {
        val touched = summary(1, "Émile", 1000).touch()
        assertTrue(touched.atime > 1000)
        assertEquals(1000L, touched.mtime)
        assertEquals("Émile", touched.title)
    }

    @Test
    fun `fromMap marks only the exact default title as default`() {
        val def = StudioCollectionSummary.fromMap(
            MindMapEntity(id = MapId(1), title = "LexiForge Studio", updatedAt = 5000),
        )
        assertTrue(def.isDefault)
        assertEquals(5000L, def.mtime)
        assertEquals(5000L, def.atime)
        assertFalse(
            StudioCollectionSummary.fromMap(
                MindMapEntity(id = MapId(2), title = "LexiForge Studio 2", updatedAt = 5000),
            ).isDefault,
        )
    }
}

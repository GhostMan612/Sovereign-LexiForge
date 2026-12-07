// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S1 (audit #5) — the real-Room DAO suite (QA-M2, qa-m5, qa-m13).
 *
 * Runs in `testDebugUnitTest` on the JVM under Robolectric, on the config
 * the TQ-P1 spike proved (docs/qa/jvm-room-spike.md — PASS at Room 2.8.5,
 * Robolectric 4.14.1, PR #86; the Room 2.7 upgrade decision the spike doc
 * once posed is moot — 2.8.5 landed via #74 for KSP compat). No
 * instrumented runner and no S9 emulator leg are needed for these tests.
 * The hand-written FakeStudioDao in StudioDaoPinTest.kt still covers the
 * fake-based dedupe leg; this suite exercises the real SQL: the
 * @Transaction paths (pinWord, setBpm, replaceLyrics, deleteNodeWithEdges),
 * the Upsert-not-REPLACE map save, the seed-promotion rule (SW-l10), and
 * the observe* Flows.
 *
 * `@Config(sdk = [34])` matches the spike test: the tests exercise
 * Room/SQLite, not framework behaviour.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioDaoJvmTest {
    private lateinit var db: StudioDatabase
    private lateinit var dao: StudioDao

    @Before
    fun openInMemoryDb() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            StudioDatabase::class.java,
        ).build()
        dao = db.studioDao()
    }

    @After
    fun closeDb() {
        db.close()
    }

    @Test
    fun `ensureMap creates a default-titled map when missing`() = runBlocking {
        val map = dao.ensureMap(1)
        assertEquals(1L, map.id)
        assertEquals("LexiForge Studio", map.title)
        assertNotNull(dao.getMap(1))
        Unit
    }

    @Test
    fun `ensureMap returns the existing map unchanged`() = runBlocking {
        dao.upsertMap(MindMapEntity(id = 2, title = "Kept"))
        assertEquals("Kept", dao.ensureMap(2).title)
        Unit
    }

    @Test
    fun `setBpm creates a missing map with bpm clamped to 180`() = runBlocking {
        dao.setBpm(3, 999)
        assertEquals(180, dao.getMap(3)?.bpm)
        Unit
    }

    @Test
    fun `setBpm clamps a low bpm to 60 on an existing map`() = runBlocking {
        dao.upsertMap(MindMapEntity(id = 4, title = "Bpm"))
        dao.setBpm(4, 10)
        assertEquals(60, dao.getMap(4)?.bpm)
        Unit
    }

    @Test
    fun `updateBpm writes the bpm directly`() = runBlocking {
        dao.upsertMap(MindMapEntity(id = 5, title = "Direct"))
        dao.updateBpm(5, 120)
        assertEquals(120, dao.getMap(5)?.bpm)
        Unit
    }

    @Test
    fun `first pinWord becomes the seed at the fixed centre position`() = runBlocking {
        dao.pinWord(6, "vigilant")
        val seed = dao.getSeedNode(6)
        assertNotNull(seed)
        assertEquals("vigilant", seed!!.label)
        assertEquals("seed", seed.nodeType)
        assertEquals(360f, seed.x)
        assertEquals(440f, seed.y)
        Unit
    }

    @Test
    fun `second pinWord is a branch node with a seed edge`() = runBlocking {
        dao.pinWord(7, "vigilant")
        dao.pinWord(7, "watchful")
        val seed = dao.getSeedNode(7)!!
        val branch = dao.getNodeByLabel(7, "watchful")!!
        assertEquals("rhyme", branch.nodeType)
        val edge = dao.getEdge(7, seed.id, branch.id)
        assertNotNull(edge)
        assertEquals("rhyme", edge!!.edgeType)
        assertEquals("watchful", edge.label)
        Unit
    }

    @Test
    fun `pinWord is idempotent for the same word`() = runBlocking {
        dao.pinWord(8, "vigilant")
        dao.pinWord(8, "Vigilant ")
        val nodes = dao.observeNodes(8).first()
        assertEquals(1, nodes.count { it.label == "vigilant" })
        assertEquals(1, nodes.size)
        Unit
    }

    @Test
    fun `pinWord rejects a blank word`() = runBlocking {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { dao.pinWord(9, "   ") }
        }
        Unit
    }

    @Test
    fun `pinWord honours a custom branch type`() = runBlocking {
        dao.pinWord(10, "vigilant")
        dao.pinWord(10, "alert", branchType = "synonym")
        assertEquals("synonym", dao.getNodeByLabel(10, "alert")?.nodeType)
        Unit
    }

    @Test
    fun `upsertMap re-save never cascades away nodes and edges`() = runBlocking {
        dao.pinWord(11, "vigilant")
        dao.pinWord(11, "watchful")
        dao.upsertMap(MindMapEntity(id = 11, title = "Renamed"))
        assertEquals("Renamed", dao.getMap(11)?.title)
        assertEquals(2, dao.observeNodes(11).first().size)
        assertEquals(1, dao.observeEdges(11).first().size)
        Unit
    }

    @Test
    fun `replaceLyrics replaces the old lines and orders by lineOrder`() = runBlocking {
        dao.replaceLyrics(
            12,
            listOf(
                LyricLineEntity(mapId = 12, lineOrder = 2, text = "second"),
                LyricLineEntity(mapId = 12, lineOrder = 1, text = "first"),
            ),
        )
        dao.replaceLyrics(
            12,
            listOf(LyricLineEntity(mapId = 12, lineOrder = 1, text = "only")),
        )
        val lines = dao.observeLyrics(12).first()
        assertEquals(listOf("only"), lines.map { it.text })
        Unit
    }

    @Test
    fun `replaceLyrics creates a missing map`() = runBlocking {
        dao.replaceLyrics(
            13,
            listOf(LyricLineEntity(mapId = 13, lineOrder = 1, text = "line")),
        )
        assertNotNull(dao.getMap(13))
        assertEquals(1, dao.observeLyrics(13).first().size)
        Unit
    }

    @Test
    fun `getMap returns null for a missing map`() = runBlocking {
        assertNull(dao.getMap(999))
        Unit
    }

    @Test
    fun `observeNodes edges and lyrics emit the current rows`() = runBlocking {
        dao.pinWord(14, "vigilant")
        dao.pinWord(14, "watchful")
        dao.replaceLyrics(
            14,
            listOf(LyricLineEntity(mapId = 14, lineOrder = 1, text = "line")),
        )
        assertEquals(2, dao.observeNodes(14).first().size)
        assertEquals(1, dao.observeEdges(14).first().size)
        assertEquals(1, dao.observeLyrics(14).first().size)
        Unit
    }

    @Test
    fun `updateNodePosition moves the node`() = runBlocking {
        dao.pinWord(15, "vigilant")
        val seed = dao.getSeedNode(15)!!
        dao.updateNodePosition(seed.id, 11f, 22f)
        val moved = dao.getNodeById(seed.id)!!
        assertEquals(11f, moved.x)
        assertEquals(22f, moved.y)
        Unit
    }

    @Test
    fun `deleting a branch node removes its edges`() = runBlocking {
        dao.pinWord(16, "vigilant")
        dao.pinWord(16, "watchful")
        val branch = dao.getNodeByLabel(16, "watchful")!!
        dao.deleteNodeWithEdges(branch.id)
        assertNull(dao.getNodeById(branch.id))
        assertTrue(dao.observeEdges(16).first().isEmpty())
        assertNotNull(dao.getSeedNode(16))
        Unit
    }

    @Test
    fun `deleting the seed promotes the oldest remaining node`() = runBlocking {
        dao.pinWord(17, "alpha")
        dao.pinWord(17, "beta")
        dao.pinWord(17, "gamma")
        val seed = dao.getSeedNode(17)!!
        dao.deleteNodeWithEdges(seed.id)
        val promoted = dao.getSeedNode(17)
        assertNotNull(promoted)
        assertEquals("beta", promoted!!.label)
        assertTrue(dao.observeEdges(17).first().none { it.srcNodeId == seed.id || it.dstNodeId == seed.id })
        Unit
    }

    @Test
    fun `deleting the last node leaves the map seedless and the next pin reseeds`() = runBlocking {
        dao.pinWord(18, "alpha")
        val seed = dao.getSeedNode(18)!!
        dao.deleteNodeWithEdges(seed.id)
        assertNull(dao.getSeedNode(18))
        dao.pinWord(18, "beta")
        val reseeded = dao.getSeedNode(18)
        assertNotNull(reseeded)
        assertEquals("beta", reseeded!!.label)
        assertEquals("seed", reseeded.nodeType)
        Unit
    }

    @Test
    fun `getOldestNode and promoteToSeed work directly`() = runBlocking {
        // Nodes FK to mind_maps: the parent map must exist first (the
        // pinWord tests get it for free; direct upsertNode does not).
        dao.upsertMap(MindMapEntity(id = 19, title = "Direct"))
        val first = dao.upsertNode(MapNodeEntity(mapId = 19, label = "one", x = 0f, y = 0f, nodeType = "rhyme"))
        dao.upsertNode(MapNodeEntity(mapId = 19, label = "two", x = 0f, y = 0f, nodeType = "rhyme"))
        assertEquals(first, dao.getOldestNode(19)?.id)
        dao.promoteToSeed(first)
        assertEquals("one", dao.getSeedNode(19)?.label)
        Unit
    }

    @Test
    fun `getNodeById returns null for a missing node`() = runBlocking {
        assertNull(dao.getNodeById(999))
        Unit
    }
}

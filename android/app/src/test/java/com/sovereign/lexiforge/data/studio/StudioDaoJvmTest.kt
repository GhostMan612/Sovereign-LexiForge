// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val map = dao.ensureMap(MapId(1))
        assertEquals(MapId(1), map.id)
        assertEquals("LexiForge Studio", map.title)
        assertNotNull(dao.getMap(MapId(1)))
        Unit
    }

    @Test
    fun `ensureMap returns the existing map unchanged`() = runBlocking {
        dao.upsertMap(MindMapEntity(id = MapId(2), title = "Kept"))
        assertEquals("Kept", dao.ensureMap(MapId(2)).title)
        Unit
    }

    @Test
    fun `setBpm creates a missing map with bpm clamped to 180`() = runBlocking {
        dao.setBpm(MapId(3), 999)
        assertEquals(180, dao.getMap(MapId(3))?.bpm)
        Unit
    }

    @Test
    fun `setBpm clamps a low bpm to 60 on an existing map`() = runBlocking {
        dao.upsertMap(MindMapEntity(id = MapId(4), title = "Bpm"))
        dao.setBpm(MapId(4), 10)
        assertEquals(60, dao.getMap(MapId(4))?.bpm)
        Unit
    }

    @Test
    fun `updateBpm writes the bpm directly`() = runBlocking {
        dao.upsertMap(MindMapEntity(id = MapId(5), title = "Direct"))
        dao.updateBpm(MapId(5), 120)
        assertEquals(120, dao.getMap(MapId(5))?.bpm)
        Unit
    }

    @Test
    fun `first pinWord becomes the seed at the fixed centre position`() = runBlocking {
        dao.pinWord(MapId(6), "vigilant")
        val seed = dao.getSeedNode(MapId(6))
        assertNotNull(seed)
        assertEquals("vigilant", seed!!.label)
        assertEquals("seed", seed.nodeType)
        assertEquals(360f, seed.x)
        assertEquals(440f, seed.y)
        Unit
    }

    @Test
    fun `second pinWord is a branch node with a seed edge`() = runBlocking {
        dao.pinWord(MapId(7), "vigilant")
        dao.pinWord(MapId(7), "watchful")
        val seed = dao.getSeedNode(MapId(7))!!
        val branch = dao.getNodeByLabel(MapId(7), "watchful")!!
        assertEquals("rhyme", branch.nodeType)
        val edge = dao.getEdge(MapId(7), seed.id, branch.id)
        assertNotNull(edge)
        assertEquals("rhyme", edge!!.edgeType)
        assertEquals("watchful", edge.label)
        Unit
    }

    @Test
    fun `pinWord is idempotent for the same word`() = runBlocking {
        dao.pinWord(MapId(8), "vigilant")
        dao.pinWord(MapId(8), "Vigilant ")
        val nodes = dao.observeNodes(MapId(8)).first()
        assertEquals(1, nodes.count { it.label == "vigilant" })
        assertEquals(1, nodes.size)
        Unit
    }

    @Test
    fun `pinWord rejects a blank word`() = runBlocking {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { dao.pinWord(MapId(9), "   ") }
        }
        Unit
    }

    @Test
    fun `pinWord honours a custom branch type`() = runBlocking {
        dao.pinWord(MapId(10), "vigilant")
        dao.pinWord(MapId(10), "alert", branchType = "synonym")
        assertEquals("synonym", dao.getNodeByLabel(MapId(10), "alert")?.nodeType)
        Unit
    }

    @Test
    fun `upsertMap re-save never cascades away nodes and edges`() = runBlocking {
        dao.pinWord(MapId(11), "vigilant")
        dao.pinWord(MapId(11), "watchful")
        dao.upsertMap(MindMapEntity(id = MapId(11), title = "Renamed"))
        assertEquals("Renamed", dao.getMap(MapId(11))?.title)
        assertEquals(2, dao.observeNodes(MapId(11)).first().size)
        assertEquals(1, dao.observeEdges(MapId(11)).first().size)
        Unit
    }

    @Test
    fun `replaceLyrics replaces the old lines and orders by lineOrder`() = runBlocking {
        dao.replaceLyrics(MapId(12),
            listOf(
                LyricLineEntity(mapId = MapId(12), lineOrder = 2, text = "second"),
                LyricLineEntity(mapId = MapId(12), lineOrder = 1, text = "first"),
            ),
        )
        dao.replaceLyrics(MapId(12),
            listOf(LyricLineEntity(mapId = MapId(12), lineOrder = 1, text = "only")),
        )
        val lines = dao.observeLyrics(MapId(12)).first()
        assertEquals(listOf("only"), lines.map { it.text })
        Unit
    }

    @Test
    fun `replaceLyrics creates a missing map`() = runBlocking {
        dao.replaceLyrics(MapId(13),
            listOf(LyricLineEntity(mapId = MapId(13), lineOrder = 1, text = "line")),
        )
        assertNotNull(dao.getMap(MapId(13)))
        assertEquals(1, dao.observeLyrics(MapId(13)).first().size)
        Unit
    }

    @Test
    fun `getMap returns null for a missing map`() = runBlocking {
        assertNull(dao.getMap(MapId(999)))
        Unit
    }

    @Test
    fun `observeNodes edges and lyrics emit the current rows`() = runBlocking {
        dao.pinWord(MapId(14), "vigilant")
        dao.pinWord(MapId(14), "watchful")
        dao.replaceLyrics(MapId(14),
            listOf(LyricLineEntity(mapId = MapId(14), lineOrder = 1, text = "line")),
        )
        assertEquals(2, dao.observeNodes(MapId(14)).first().size)
        assertEquals(1, dao.observeEdges(MapId(14)).first().size)
        assertEquals(1, dao.observeLyrics(MapId(14)).first().size)
        Unit
    }

    @Test
    fun `updateNodePosition moves the node`() = runBlocking {
        dao.pinWord(MapId(15), "vigilant")
        val seed = dao.getSeedNode(MapId(15))!!
        dao.updateNodePosition(seed.id, 11f, 22f)
        val moved = dao.getNodeById(seed.id)!!
        assertEquals(11f, moved.x)
        assertEquals(22f, moved.y)
        Unit
    }

    @Test
    fun `deleting a branch node removes its edges`() = runBlocking {
        dao.pinWord(MapId(16), "vigilant")
        dao.pinWord(MapId(16), "watchful")
        val branch = dao.getNodeByLabel(MapId(16), "watchful")!!
        dao.deleteNodeWithEdges(branch.id)
        assertNull(dao.getNodeById(branch.id))
        assertTrue(dao.observeEdges(MapId(16)).first().isEmpty())
        assertNotNull(dao.getSeedNode(MapId(16)))
        Unit
    }

    @Test
    fun `deleting the seed promotes the oldest remaining node`() = runBlocking {
        dao.pinWord(MapId(17), "alpha")
        dao.pinWord(MapId(17), "beta")
        dao.pinWord(MapId(17), "gamma")
        val seed = dao.getSeedNode(MapId(17))!!
        dao.deleteNodeWithEdges(seed.id)
        val promoted = dao.getSeedNode(MapId(17))
        assertNotNull(promoted)
        assertEquals("beta", promoted!!.label)
        assertTrue(dao.observeEdges(MapId(17)).first().none { it.srcNodeId == seed.id || it.dstNodeId == seed.id })
        Unit
    }

    @Test
    fun `deleting the last node leaves the map seedless and the next pin reseeds`() = runBlocking {
        dao.pinWord(MapId(18), "alpha")
        val seed = dao.getSeedNode(MapId(18))!!
        dao.deleteNodeWithEdges(seed.id)
        assertNull(dao.getSeedNode(MapId(18)))
        dao.pinWord(MapId(18), "beta")
        val reseeded = dao.getSeedNode(MapId(18))
        assertNotNull(reseeded)
        assertEquals("beta", reseeded!!.label)
        assertEquals("seed", reseeded.nodeType)
        Unit
    }

    @Test
    fun `getOldestNode and promoteToSeed work directly`() = runBlocking {
        // Nodes FK to mind_maps: the parent map must exist first (the
        // pinWord tests get it for free; direct upsertNode does not).
        dao.upsertMap(MindMapEntity(id = MapId(19), title = "Direct"))
        val first = dao.upsertNode(MapNodeEntity(mapId = MapId(19), label = "one", x = 0f, y = 0f, nodeType = "rhyme"))
        dao.upsertNode(MapNodeEntity(mapId = MapId(19), label = "two", x = 0f, y = 0f, nodeType = "rhyme"))
        assertEquals(MapNodeId(first), dao.getOldestNode(MapId(19))?.id)
        dao.promoteToSeed(MapNodeId(first))
        assertEquals("one", dao.getSeedNode(MapId(19))?.label)
        Unit
    }

    @Test
    fun `getNodeById returns null for a missing node`() = runBlocking {
        assertNull(dao.getNodeById(MapNodeId(999)))
        Unit
    }

    @Test
    fun `deleteMap removes the map and cascades its nodes edges and lyrics`() = runBlocking {
        dao.ensureMap(MapId(21))
        dao.pinWord(MapId(21), "cordial")
        dao.replaceLyrics(
            MapId(21),
            listOf(LyricLineEntity(mapId = MapId(21), lineOrder = 0, text = "line")),
        )
        assertTrue(dao.observeNodes(MapId(21)).first().isNotEmpty())
        dao.deleteMap(MapId(21))
        assertNull(dao.getMap(MapId(21)))
        assertTrue(dao.observeNodes(MapId(21)).first().isEmpty())
        assertTrue(dao.observeEdges(MapId(21)).first().isEmpty())
        assertTrue(dao.observeLyrics(MapId(21)).first().isEmpty())
        Unit
    }

    @Test
    fun `getAllMaps lists every map in id order`() = runBlocking {
        dao.upsertMap(MindMapEntity(id = MapId(3), title = "Third"))
        dao.upsertMap(MindMapEntity(id = MapId(1), title = "First"))
        dao.upsertMap(MindMapEntity(id = MapId(2), title = "Second"))
        assertEquals(
            listOf(MapId(1), MapId(2), MapId(3)),
            dao.getAllMaps().map { it.id },
        )
        Unit
    }

    @Test
    fun `map-scoped edge delete searches the mapId index instead of scanning`() {
        // SQ-m5: the bare OR-delete SCANs map_edges (only Index("mapId")
        // exists); the scoped delete must SEARCH that index. Seed a
        // realistic table first (50 maps x 40 edges) + ANALYZE: on a
        // small table the planner may scan either way, so the plan is
        // only meaningful with rows present. Never assume explicit ids:
        // insert with autoincrement ids and read them back, so the seed
        // cannot collide with rows other tests left behind. All seed
        // values are interpolated literals, never bind args: execSQL
        // with bind args throws SQLiteConstraintException under
        // Robolectric here (two runs proved it), while query() binds
        // fine — so this test binds nothing at all.
        val sqlite = db.openHelper.writableDatabase
        fun count(table: String): Long {
            sqlite.query("SELECT COUNT(*) FROM $table", arrayOf<Any?>()).use { c ->
                c.moveToFirst()
                return c.getLong(0)
            }
        }
        println("SQ-m5 pre-seed counts: maps=${count("mind_maps")} nodes=${count("map_nodes")} edges=${count("map_edges")}")
        repeat(50) {
            sqlite.execSQL("INSERT INTO mind_maps (title, mode, updatedAt) VALUES ('m', 'song', 0)")
        }
        val mapIds = mutableListOf<Long>()
        sqlite.query("SELECT id FROM mind_maps ORDER BY id", arrayOf<Any?>()).use { c ->
            while (c.moveToNext()) mapIds.add(c.getLong(0))
        }
        for (mapId in mapIds) {
            repeat(20) { n ->
                sqlite.execSQL("INSERT INTO map_nodes (mapId, label, x, y, nodeType) VALUES ($mapId, 'w$mapId-$n', 0, 0, 'rhyme')")
            }
        }
        val nodeIdsByMap = mapIds.associateWith { mid ->
            mutableListOf<Long>().also { list ->
                sqlite.query("SELECT id FROM map_nodes WHERE mapId = $mid ORDER BY id", arrayOf<Any?>()).use { c ->
                    while (c.moveToNext()) list.add(c.getLong(0))
                }
            }
        }
        for ((mapId, nodeIds) in nodeIdsByMap) {
            for (i in 0 until 40) {
                val src = nodeIds[i % nodeIds.size]
                val dst = nodeIds[(i + 1) % nodeIds.size]
                sqlite.execSQL("INSERT INTO map_edges (mapId, srcNodeId, dstNodeId) VALUES ($mapId, $src, $dst)")
            }
        }
        sqlite.execSQL("ANALYZE")
        val probeMap = mapIds.first()
        val probeNode = nodeIdsByMap.getValue(probeMap).first()
        sqlite.query(
            "EXPLAIN QUERY PLAN DELETE FROM map_edges WHERE mapId = $probeMap AND (srcNodeId = $probeNode OR dstNodeId = $probeNode)",
            arrayOf<Any?>(),
        ).use { cursor ->
            val plan = buildString {
                while (cursor.moveToNext()) append(cursor.getString(3)).append('\n')
            }
            println("SQ-m5 plan:\n$plan")
            assertTrue("expected SEARCH via mapId index, got:\n$plan", plan.contains("SEARCH map_edges USING INDEX"))
            assertFalse("expected no table scan, got:\n$plan", plan.contains("SCAN map_edges"))
        }
        Unit
    }

    @Test
    fun `deleting a node removes only its own map's edges`() = runBlocking {
        dao.pinWord(MapId(22), "alpha")
        dao.pinWord(MapId(22), "beta")
        dao.pinWord(MapId(23), "gamma")
        dao.pinWord(MapId(23), "delta")
        val beta = dao.getNodeByLabel(MapId(22), "beta")!!
        dao.deleteNodeWithEdges(beta.id)
        assertTrue(dao.observeEdges(MapId(22)).first().isEmpty())
        assertEquals(1, dao.observeEdges(MapId(23)).first().size)
        Unit
    }
}

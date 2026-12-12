// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio
import org.junit.runner.RunWith

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** In-memory fake exercising the DAO's default transactional pin logic (dedupe). */
private class FakeStudioDao : StudioDao {
    val maps = mutableListOf<MindMapEntity>()
    val nodes = mutableListOf<MapNodeEntity>()
    val edges = mutableListOf<MapEdgeEntity>()
    val lyrics = mutableListOf<LyricLineEntity>()
    private var nextNodeId = 1L
    private var nextEdgeId = 1L
    private var nextLyricId = 1L

    override suspend fun updateBpm(mapId: MapId, bpm: Int) = Unit
    override suspend fun getMap(mapId: MapId): MindMapEntity? = maps.firstOrNull { it.id == mapId }
    // W3 purge step: mirror the Room FK cascade in the fake.
    override suspend fun deleteMap(mapId: MapId) {
        maps.removeAll { it.id == mapId }
        nodes.removeAll { it.mapId == mapId }
        edges.removeAll { it.mapId == mapId }
        lyrics.removeAll { it.mapId == mapId }
    }
    // W4: enumerate collections in id order, like the Room query.
    override suspend fun getAllMaps(): List<MindMapEntity> = maps.sortedBy { it.id.value }
    override suspend fun upsertMap(map: MindMapEntity) {
        maps.removeAll { it.id == map.id }
        maps += map
    }
    override suspend fun getSeedNode(mapId: MapId): MapNodeEntity? =
        nodes.filter { it.mapId == mapId && it.nodeType == "seed" }.minByOrNull { it.id.value }
    override suspend fun getNodeByLabel(mapId: MapId, label: String): MapNodeEntity? =
        nodes.filter { it.mapId == mapId && it.label == label }.minByOrNull { it.id.value }
    override suspend fun getEdge(mapId: MapId, srcNodeId: MapNodeId, dstNodeId: MapNodeId): MapEdgeEntity? =
        edges.firstOrNull { it.mapId == mapId && it.srcNodeId == srcNodeId && it.dstNodeId == dstNodeId }
    override fun observeNodes(mapId: MapId): Flow<List<MapNodeEntity>> =
        MutableStateFlow(nodes.filter { it.mapId == mapId })
    override suspend fun upsertNode(node: MapNodeEntity): Long {
        val id = if (node.id == MapNodeId(0)) MapNodeId(nextNodeId++) else node.id
        nodes.removeAll { it.id == id }
        nodes += node.copy(id = id)
        return id.value
    }
    override fun observeEdges(mapId: MapId): Flow<List<MapEdgeEntity>> =
        MutableStateFlow(edges.filter { it.mapId == mapId })
    override suspend fun upsertEdge(edge: MapEdgeEntity): Long {
        val id = if (edge.id == 0L) nextEdgeId++ else edge.id
        edges.removeAll { it.id == id }
        edges += edge.copy(id = id)
        return id
    }
    override fun observeLyrics(mapId: MapId): Flow<List<LyricLineEntity>> =
        MutableStateFlow(lyrics.filter { it.mapId == mapId })
    override suspend fun upsertLyricLine(line: LyricLineEntity): Long {
        val id = if (line.id == 0L) nextLyricId++ else line.id
        lyrics.removeAll { it.id == id }
        lyrics += line.copy(id = id)
        return id
    }
    override suspend fun clearLyrics(mapId: MapId) { lyrics.removeAll { it.mapId == mapId } }
    override suspend fun getNodeById(nodeId: MapNodeId): MapNodeEntity? =
        nodes.firstOrNull { it.id == nodeId }
    override suspend fun getOldestNode(mapId: MapId): MapNodeEntity? =
        nodes.filter { it.mapId == mapId }.minByOrNull { it.id.value }
    override suspend fun promoteToSeed(nodeId: MapNodeId) {
        nodes.replaceAll { if (it.id == nodeId) it.copy(nodeType = "seed") else it }
    }
    override suspend fun updateNodePosition(nodeId: MapNodeId, x: Float, y: Float) = Unit
    override suspend fun deleteEdgesForNode(nodeId: MapNodeId) {
        edges.removeAll { it.srcNodeId == nodeId || it.dstNodeId == nodeId }
    }
    // SQ-m5: map-scoped delete, mirroring the Room query.
    override suspend fun deleteEdgesForNodeInMap(mapId: MapId, nodeId: MapNodeId) {
        edges.removeAll { it.mapId == mapId && (it.srcNodeId == nodeId || it.dstNodeId == nodeId) }
    }
    override suspend fun deleteNode(nodeId: MapNodeId) { nodes.removeAll { it.id == nodeId } }
}

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class StudioDaoPinTest {
    @Test fun `pinning the same word twice creates one node and one seed edge`() = runBlocking {
        val dao = FakeStudioDao()
        dao.pinWord(MapId(1), "Cordial")
        dao.pinWord(MapId(1), "cordial")
        dao.pinWord(MapId(1), "Fragile", "synonym")
        dao.pinWord(MapId(1), "fragile", "synonym")

        assertEquals(listOf("cordial", "fragile"), dao.nodes.map { it.label })
        assertEquals(1, dao.edges.count { it.dstNodeId == dao.nodes.first { n -> n.label == "fragile" }.id })
        assertEquals("seed", dao.nodes.first { it.label == "cordial" }.nodeType)
        Unit
    }

    @Test fun `NFD and NFC pins of the same word dedupe onto one node`() = runBlocking {
        val dao = FakeStudioDao()
        dao.pinWord(MapId(1), "café")
        dao.pinWord(MapId(1), "café")

        assertEquals(listOf("café"), dao.nodes.map { it.label })
        Unit
    }

    // SW-l10: deleting the seed must not leave a seedless map.
    @Test fun `deleting the seed promotes the oldest remaining node to seed`() = runBlocking {
        val dao = FakeStudioDao()
        dao.pinWord(MapId(1), "cordial")
        dao.pinWord(MapId(1), "fragile", "synonym")
        dao.pinWord(MapId(1), "warm", "synonym")
        val seed = dao.getSeedNode(MapId(1))!!
        assertEquals("cordial", seed.label)

        dao.deleteNodeWithEdges(seed.id)

        assertEquals("fragile", dao.getSeedNode(MapId(1))?.label)
        assertEquals("seed", dao.nodes.first { it.label == "fragile" }.nodeType)
        assertEquals("synonym", dao.nodes.first { it.label == "warm" }.nodeType)
        Unit
    }

    @Test fun `after seed promotion the next pin is a branch with a seed edge, not a centre node`() = runBlocking {
        val dao = FakeStudioDao()
        dao.pinWord(MapId(1), "cordial")
        dao.pinWord(MapId(1), "fragile", "synonym")
        dao.deleteNodeWithEdges(dao.getSeedNode(MapId(1))!!.id)

        dao.pinWord(MapId(1), "brave", "rhyme")

        val brave = dao.nodes.first { it.label == "brave" }
        assertEquals("rhyme", brave.nodeType)
        val seed = dao.getSeedNode(MapId(1))!!
        assertEquals("fragile", seed.label)
        assertEquals(1, dao.edges.count { it.srcNodeId == seed.id && it.dstNodeId == brave.id })
        Unit
    }

    @Test fun `deleting a non-seed node leaves the seed untouched`() = runBlocking {
        val dao = FakeStudioDao()
        dao.pinWord(MapId(1), "cordial")
        dao.pinWord(MapId(1), "fragile", "synonym")
        dao.deleteNodeWithEdges(dao.nodes.first { it.label == "fragile" }.id)

        assertEquals("cordial", dao.getSeedNode(MapId(1))?.label)
        assertEquals(listOf("cordial"), dao.nodes.map { it.label })
        Unit
    }

    @Test fun `deleting the only node leaves an empty map that re-seeds on the next pin`() = runBlocking {
        val dao = FakeStudioDao()
        dao.pinWord(MapId(1), "cordial")
        dao.deleteNodeWithEdges(dao.getSeedNode(MapId(1))!!.id)

        assertEquals(null, dao.getSeedNode(MapId(1)))
        dao.pinWord(MapId(1), "fragile", "synonym")
        assertEquals("seed", dao.nodes.first { it.label == "fragile" }.nodeType)
        assertEquals(360f, dao.nodes.first { it.label == "fragile" }.x)
        assertEquals(440f, dao.nodes.first { it.label == "fragile" }.y)
        Unit
    }
}

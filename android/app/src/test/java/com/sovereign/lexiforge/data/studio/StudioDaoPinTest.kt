package com.sovereign.lexiforge.data.studio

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

    override suspend fun updateBpm(mapId: Long, bpm: Int) = Unit
    override suspend fun getMap(mapId: Long): MindMapEntity? = maps.firstOrNull { it.id == mapId }
    override suspend fun upsertMap(map: MindMapEntity) {
        maps.removeAll { it.id == map.id }
        maps += map
    }
    override suspend fun getSeedNode(mapId: Long): MapNodeEntity? =
        nodes.filter { it.mapId == mapId && it.nodeType == "seed" }.minByOrNull { it.id }
    override suspend fun getNodeByLabel(mapId: Long, label: String): MapNodeEntity? =
        nodes.filter { it.mapId == mapId && it.label == label }.minByOrNull { it.id }
    override suspend fun getEdge(mapId: Long, srcNodeId: Long, dstNodeId: Long): MapEdgeEntity? =
        edges.firstOrNull { it.mapId == mapId && it.srcNodeId == srcNodeId && it.dstNodeId == dstNodeId }
    override fun observeNodes(mapId: Long): Flow<List<MapNodeEntity>> =
        MutableStateFlow(nodes.filter { it.mapId == mapId })
    override suspend fun upsertNode(node: MapNodeEntity): Long {
        val id = if (node.id == 0L) nextNodeId++ else node.id
        nodes.removeAll { it.id == id }
        nodes += node.copy(id = id)
        return id
    }
    override fun observeEdges(mapId: Long): Flow<List<MapEdgeEntity>> =
        MutableStateFlow(edges.filter { it.mapId == mapId })
    override suspend fun upsertEdge(edge: MapEdgeEntity): Long {
        val id = if (edge.id == 0L) nextEdgeId++ else edge.id
        edges.removeAll { it.id == id }
        edges += edge.copy(id = id)
        return id
    }
    override fun observeLyrics(mapId: Long): Flow<List<LyricLineEntity>> =
        MutableStateFlow(lyrics.filter { it.mapId == mapId })
    override suspend fun upsertLyricLine(line: LyricLineEntity): Long {
        val id = if (line.id == 0L) nextLyricId++ else line.id
        lyrics.removeAll { it.id == id }
        lyrics += line.copy(id = id)
        return id
    }
    override suspend fun clearLyrics(mapId: Long) { lyrics.removeAll { it.mapId == mapId } }
    override suspend fun updateNodePosition(nodeId: Long, x: Float, y: Float) = Unit
    override suspend fun deleteEdgesForNode(nodeId: Long) {
        edges.removeAll { it.srcNodeId == nodeId || it.dstNodeId == nodeId }
    }
    override suspend fun deleteNode(nodeId: Long) { nodes.removeAll { it.id == nodeId } }
}

class StudioDaoPinTest {
    @Test fun `pinning the same word twice creates one node and one seed edge`() = runBlocking {
        val dao = FakeStudioDao()
        dao.pinWord(1, "Cordial")
        dao.pinWord(1, "cordial")
        dao.pinWord(1, "Fragile", "synonym")
        dao.pinWord(1, "fragile", "synonym")

        assertEquals(listOf("cordial", "fragile"), dao.nodes.map { it.label })
        assertEquals(1, dao.edges.count { it.dstNodeId == dao.nodes.first { n -> n.label == "fragile" }.id })
        assertEquals("seed", dao.nodes.first { it.label == "cordial" }.nodeType)
        Unit
    }
}

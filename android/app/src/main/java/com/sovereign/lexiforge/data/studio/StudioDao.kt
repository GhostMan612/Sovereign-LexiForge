// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.Transaction
import java.util.Locale
import kotlinx.coroutines.flow.Flow

@Dao
interface StudioDao {
    @Transaction
    suspend fun ensureMap(mapId: Long): MindMapEntity {
        return getMap(mapId) ?: MindMapEntity(id = mapId, title = "LexiForge Studio").also { upsertMap(it) }
    }

    @Transaction
    suspend fun setBpm(mapId: Long, bpm: Int) {
        if (getMap(mapId) == null) {
            upsertMap(MindMapEntity(id = mapId, title = "LexiForge Studio", bpm = bpm.coerceIn(60, 180)))
        } else {
            updateBpm(mapId, bpm.coerceIn(60, 180))
        }
    }

    @Query("UPDATE mind_maps SET bpm = :bpm WHERE id = :mapId")
    suspend fun updateBpm(mapId: Long, bpm: Int)

    /** Room serializes transactions, so concurrent tool/UI pins cannot create two seeds. */
    @Transaction
    suspend fun pinWord(mapId: Long, word: String, branchType: String = "rhyme") {
        val label = word.trim().lowercase(Locale.ROOT)
        require(label.isNotBlank()) { "Cannot pin an empty word" }
        if (getMap(mapId) == null) upsertMap(MindMapEntity(id = mapId, title = "LexiForge Studio"))
        val seed = getSeedNode(mapId)
        // Idempotent pin: re-pinning an existing word selects/keeps its node
        // (and ensures its seed edge) instead of piling up duplicates.
        val existing = getNodeByLabel(mapId, label)
        if (existing != null) {
            if (seed != null && seed.id != existing.id &&
                getEdge(mapId, seed.id, existing.id) == null
            ) {
                upsertEdge(
                    MapEdgeEntity(mapId = mapId, srcNodeId = seed.id, dstNodeId = existing.id, edgeType = branchType, label = label),
                )
            }
            return
        }
        val id = upsertNode(
            MapNodeEntity(
                mapId = mapId, label = label,
                x = if (seed == null) 360f else (120..600).random().toFloat(),
                y = if (seed == null) 440f else (180..700).random().toFloat(),
                nodeType = if (seed == null) "seed" else branchType,
            ),
        )
        if (seed != null) upsertEdge(
            MapEdgeEntity(mapId = mapId, srcNodeId = seed.id, dstNodeId = id, edgeType = branchType, label = label),
        )
    }

    @Transaction
    suspend fun replaceLyrics(mapId: Long, lines: List<LyricLineEntity>) {
        if (getMap(mapId) == null) upsertMap(MindMapEntity(id = mapId, title = "LexiForge Studio"))
        clearLyrics(mapId)
        lines.forEach { upsertLyricLine(it) }
    }

    @Query("SELECT * FROM mind_maps WHERE id = :mapId")
    suspend fun getMap(mapId: Long): MindMapEntity?

    // Upsert (not REPLACE) so re-saving a map never cascades away its nodes, edges and lyrics.
    @Upsert
    suspend fun upsertMap(map: MindMapEntity)

    @Query("SELECT * FROM map_nodes WHERE mapId = :mapId AND nodeType = 'seed' ORDER BY id ASC LIMIT 1")
    suspend fun getSeedNode(mapId: Long): MapNodeEntity?

    @Query("SELECT * FROM map_nodes WHERE mapId = :mapId AND label = :label ORDER BY id ASC LIMIT 1")
    suspend fun getNodeByLabel(mapId: Long, label: String): MapNodeEntity?

    @Query("SELECT * FROM map_edges WHERE mapId = :mapId AND srcNodeId = :srcNodeId AND dstNodeId = :dstNodeId LIMIT 1")
    suspend fun getEdge(mapId: Long, srcNodeId: Long, dstNodeId: Long): MapEdgeEntity?

    @Query("SELECT * FROM map_nodes WHERE mapId = :mapId")
    fun observeNodes(mapId: Long): Flow<List<MapNodeEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNode(node: MapNodeEntity): Long

    @Query("SELECT * FROM map_edges WHERE mapId = :mapId")
    fun observeEdges(mapId: Long): Flow<List<MapEdgeEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEdge(edge: MapEdgeEntity): Long

    @Query("SELECT * FROM lyric_lines WHERE mapId = :mapId ORDER BY lineOrder ASC")
    fun observeLyrics(mapId: Long): Flow<List<LyricLineEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLyricLine(line: LyricLineEntity): Long

    @Query("DELETE FROM lyric_lines WHERE mapId = :mapId")
    suspend fun clearLyrics(mapId: Long)

    @Query("UPDATE map_nodes SET x = :x, y = :y WHERE id = :nodeId")
    suspend fun updateNodePosition(nodeId: Long, x: Float, y: Float)

    @Transaction
    suspend fun deleteNodeWithEdges(nodeId: Long) {
        // SW-l10: deleting the seed must not leave a seedless map. Promote
        // the oldest remaining node to "seed" in the same transaction, so
        // the next pin is a normal branch with a seed edge — never a
        // mis-typed centre node. Deleting the last node leaves the map
        // empty, and the next pin becomes the seed again (pinWord).
        val node = getNodeById(nodeId)
        deleteEdgesForNode(nodeId)
        deleteNode(nodeId)
        if (node?.nodeType == "seed") {
            getOldestNode(node.mapId)?.let { promoteToSeed(it.id) }
        }
    }

    @Query("SELECT * FROM map_nodes WHERE id = :nodeId")
    suspend fun getNodeById(nodeId: Long): MapNodeEntity?

    @Query("SELECT * FROM map_nodes WHERE mapId = :mapId ORDER BY id ASC LIMIT 1")
    suspend fun getOldestNode(mapId: Long): MapNodeEntity?

    @Query("UPDATE map_nodes SET nodeType = 'seed' WHERE id = :nodeId")
    suspend fun promoteToSeed(nodeId: Long)

    @Query("DELETE FROM map_edges WHERE srcNodeId = :nodeId OR dstNodeId = :nodeId")
    suspend fun deleteEdgesForNode(nodeId: Long)

    @Query("DELETE FROM map_nodes WHERE id = :nodeId")
    suspend fun deleteNode(nodeId: Long)
}

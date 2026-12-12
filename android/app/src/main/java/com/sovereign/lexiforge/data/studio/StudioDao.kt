// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.Transaction
import java.text.Normalizer
import java.time.Clock
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlin.random.Random

@Dao
interface StudioDao {
    @Transaction
    suspend fun ensureMap(mapId: MapId, clock: Clock = Clock.systemUTC()): MindMapEntity {
        return getMap(mapId) ?: MindMapEntity(id = mapId, title = "LexiForge Studio", updatedAt = clock.millis()).also { upsertMap(it) }
    }

    @Transaction
    suspend fun setBpm(mapId: MapId, bpm: Int, clock: Clock = Clock.systemUTC()) {
        if (getMap(mapId) == null) {
            upsertMap(MindMapEntity(id = mapId, title = "LexiForge Studio", bpm = bpm.coerceIn(60, 180), updatedAt = clock.millis()))
        } else {
            updateBpm(mapId, bpm.coerceIn(60, 180))
        }
    }

    @Query("UPDATE mind_maps SET bpm = :bpm WHERE id = :mapId")
    suspend fun updateBpm(mapId: MapId, bpm: Int)

    /** Room serializes transactions, so concurrent tool/UI pins cannot create two seeds. */
    @Transaction
    suspend fun pinWord(
        mapId: MapId,
        word: String,
        branchType: String = "rhyme",
        random: Random = Random.Default,
        clock: Clock = Clock.systemUTC(),
    ) {
        // NFC-compose before lowercasing: a decomposed (NFD) pin of the same
        // word must dedupe onto the composed node, not create a twin.
        val label = Normalizer.normalize(word.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)
        require(label.isNotBlank()) { "Cannot pin an empty word" }
        if (getMap(mapId) == null) upsertMap(MindMapEntity(id = mapId, title = "LexiForge Studio", updatedAt = clock.millis()))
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
        val id = MapNodeId(upsertNode(
            MapNodeEntity(
                mapId = mapId, label = label,
                x = if (seed == null) 360f else random.nextInt(120, 601).toFloat(),
                y = if (seed == null) 440f else random.nextInt(180, 701).toFloat(),
                nodeType = if (seed == null) "seed" else branchType,
            ),
        ))
        if (seed != null) upsertEdge(
            MapEdgeEntity(mapId = mapId, srcNodeId = seed.id, dstNodeId = id, edgeType = branchType, label = label),
        )
    }

    @Transaction
    suspend fun replaceLyrics(mapId: MapId, lines: List<LyricLineEntity>, clock: Clock = Clock.systemUTC()) {
        if (getMap(mapId) == null) upsertMap(MindMapEntity(id = mapId, title = "LexiForge Studio", updatedAt = clock.millis()))
        clearLyrics(mapId)
        lines.forEach { upsertLyricLine(it) }
    }

    @Query("SELECT * FROM mind_maps WHERE id = :mapId")
    suspend fun getMap(mapId: MapId): MindMapEntity?

    /**
     * W3 purge step: deletes a collection queued for deletion. The
     * `ON DELETE CASCADE` foreign keys on map_nodes / map_edges / lyric_lines
     * remove the word set with the map row, mirroring Wikipedia's
     * `purgeDeletedPages()` (which deletes QUEUE_FOR_DELETE rows).
     */
    @Query("DELETE FROM mind_maps WHERE id = :mapId")
    suspend fun deleteMap(mapId: MapId)

    /** W4: enumerate every collection, for the Studio list ordering. */
    @Query("SELECT * FROM mind_maps ORDER BY id ASC")
    suspend fun getAllMaps(): List<MindMapEntity>

    // Upsert (not REPLACE) so re-saving a map never cascades away its nodes, edges and lyrics.
    @Upsert
    suspend fun upsertMap(map: MindMapEntity)

    @Query("SELECT * FROM map_nodes WHERE mapId = :mapId AND nodeType = 'seed' ORDER BY id ASC LIMIT 1")
    suspend fun getSeedNode(mapId: MapId): MapNodeEntity?

    @Query("SELECT * FROM map_nodes WHERE mapId = :mapId AND label = :label ORDER BY id ASC LIMIT 1")
    suspend fun getNodeByLabel(mapId: MapId, label: String): MapNodeEntity?

    @Query("SELECT * FROM map_edges WHERE mapId = :mapId AND srcNodeId = :srcNodeId AND dstNodeId = :dstNodeId LIMIT 1")
    suspend fun getEdge(mapId: MapId, srcNodeId: MapNodeId, dstNodeId: MapNodeId): MapEdgeEntity?

    @Query("SELECT * FROM map_nodes WHERE mapId = :mapId")
    fun observeNodes(mapId: MapId): Flow<List<MapNodeEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNode(node: MapNodeEntity): Long

    @Query("SELECT * FROM map_edges WHERE mapId = :mapId")
    fun observeEdges(mapId: MapId): Flow<List<MapEdgeEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEdge(edge: MapEdgeEntity): Long

    @Query("SELECT * FROM lyric_lines WHERE mapId = :mapId ORDER BY lineOrder ASC")
    fun observeLyrics(mapId: MapId): Flow<List<LyricLineEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLyricLine(line: LyricLineEntity): Long

    @Query("DELETE FROM lyric_lines WHERE mapId = :mapId")
    suspend fun clearLyrics(mapId: MapId)

    @Query("UPDATE map_nodes SET x = :x, y = :y WHERE id = :nodeId")
    suspend fun updateNodePosition(nodeId: MapNodeId, x: Float, y: Float)

    @Transaction
    suspend fun deleteNodeWithEdges(nodeId: MapNodeId) {
        // SW-l10: deleting the seed must not leave a seedless map. Promote
        // the oldest remaining node to "seed" in the same transaction, so
        // the next pin is a normal branch with a seed edge — never a
        // mis-typed centre node. Deleting the last node leaves the map
        // empty, and the next pin becomes the seed again (pinWord).
        val node = getNodeById(nodeId)
        // SQ-m5: scope the edge delete to the node's own map so the planner
        // uses the mapId index (SEARCH) instead of scanning map_edges.
        // The unscoped delete survives only for the orphan sweep below
        // (node == null: the row is gone, so its map is unknown).
        if (node != null) deleteEdgesForNodeInMap(node.mapId, nodeId)
        else deleteEdgesForNode(nodeId)
        deleteNode(nodeId)
        if (node?.nodeType == "seed") {
            getOldestNode(node.mapId)?.let { promoteToSeed(it.id) }
        }
    }

    @Query("SELECT * FROM map_nodes WHERE id = :nodeId")
    suspend fun getNodeById(nodeId: MapNodeId): MapNodeEntity?

    @Query("SELECT * FROM map_nodes WHERE mapId = :mapId ORDER BY id ASC LIMIT 1")
    suspend fun getOldestNode(mapId: MapId): MapNodeEntity?

    @Query("UPDATE map_nodes SET nodeType = 'seed' WHERE id = :nodeId")
    suspend fun promoteToSeed(nodeId: MapNodeId)

    /**
     * SQ-m5: the map-scoped edge delete. The bare OR-delete
     * ([deleteEdgesForNode]) has no usable index — map_edges carries only
     * `Index("mapId")`, so `srcNodeId = ? OR dstNodeId = ?` scans the whole
     * table. Adding `mapId = ?` lets the planner SEARCH the mapId index
     * and filter the OR on that map's edges only. No new index is added:
     * an index on src/dst would be a Room schema change at version 1 with
     * no migration path (D3-gated), and the scoped delete already narrows
     * to one map's edges. A node belongs to exactly one map, so scoping
     * deletes exactly the same rows the unscoped delete would — verified
     * by the plan + scoping tests in StudioDaoJvmTest.
     */
    @Query("DELETE FROM map_edges WHERE mapId = :mapId AND (srcNodeId = :nodeId OR dstNodeId = :nodeId)")
    suspend fun deleteEdgesForNodeInMap(mapId: MapId, nodeId: MapNodeId)

    @Query("DELETE FROM map_edges WHERE srcNodeId = :nodeId OR dstNodeId = :nodeId")
    suspend fun deleteEdgesForNode(nodeId: MapNodeId)

    @Query("DELETE FROM map_nodes WHERE id = :nodeId")
    suspend fun deleteNode(nodeId: MapNodeId)
}

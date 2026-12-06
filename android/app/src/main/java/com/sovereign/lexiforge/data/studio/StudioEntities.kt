// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "mind_maps")
data class MindMapEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val mode: String = "song", // "poem", "song", "study"
    val bpm: Int? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "map_nodes",
    foreignKeys = [ForeignKey(entity = MindMapEntity::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("mapId")],
)
data class MapNodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mapId: Long,
    val wordId: Long? = null,
    val label: String,
    val x: Float,
    val y: Float,
    val nodeType: String = "seed", // seed, rhyme, slant, synonym, root, imagery
    val colorHex: String = "#F2C14E",
    val note: String? = null,
)

@Entity(
    tableName = "map_edges",
    foreignKeys = [ForeignKey(entity = MindMapEntity::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("mapId")],
)
data class MapEdgeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mapId: Long,
    val srcNodeId: Long,
    val dstNodeId: Long,
    val edgeType: String = "rhyme",
    val label: String? = null,
)

@Entity(
    tableName = "lyric_lines",
    foreignKeys = [ForeignKey(entity = MindMapEntity::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("mapId")],
)
data class LyricLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mapId: Long,
    val lineOrder: Int,
    val text: String,
    val syllableCount: Int = 0,
    val rhymeGroup: String? = null,
)

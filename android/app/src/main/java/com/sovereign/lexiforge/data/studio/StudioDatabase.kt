// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [MindMapEntity::class, MapNodeEntity::class, MapEdgeEntity::class, LyricLineEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class StudioDatabase : RoomDatabase() {
    abstract fun studioDao(): StudioDao

    companion object {
        @Volatile private var instance: StudioDatabase? = null

        fun getInstance(context: Context): StudioDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    StudioDatabase::class.java,
                    "studio.db",
                ).build().also { instance = it }
            }
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [MindMapEntity::class, MapNodeEntity::class, MapEdgeEntity::class, LyricLineEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class StudioDatabase : RoomDatabase() {
    abstract fun studioDao(): StudioDao

    companion object {
        @Volatile private var instance: StudioDatabase? = null

        /**
         * SQ-P1: the 5-PRAGMA block for studio.db (SQL handbook Pack 9 Room row,
         * proven in-tree by IndiOSINT's SovereignDatabase.kt:496). Applied in
         * [studioCallback]'s onOpen so it holds on every open, whatever Room's
         * defaults do on a future upgrade. Effective values before this change
         * rode on Room 2.6.1 defaults (inferred, never asserted): journal_mode
         * WAL via AUTOMATIC, FKs ON, busy_timeout 0 (fail immediately on lock
         * contention), synchronous FULL, cache ~2000 pages.
         *
         * Do NOT copy this block onto the lexicon open path: the shipped
         * read-only asset is DELETE-by-design with its own validation gate.
         * Kept as a list so the JVM test can execute the exact shipped
         * statements against real SQLite (Room itself cannot open on the JVM
         * at Room 2.6.1 — see docs/qa/jvm-room-spike.md).
         */
        val PRAGMA_STATEMENTS: List<String> = listOf(
            "PRAGMA journal_mode = WAL",
            "PRAGMA synchronous = NORMAL",
            "PRAGMA foreign_keys = ON",
            "PRAGMA busy_timeout = 5000",
            "PRAGMA cache_size = -64000",
        )

        /**
         * The Room callback applying [PRAGMA_STATEMENTS]. Shared by the
         * production builder and the JVM tests so the two cannot drift apart.
         * K6 shares this callback: the migration half (exportSchema, schema
         * JSON, Migration objects) lives on the same builder, not a second one.
         */
        fun studioCallback(): RoomDatabase.Callback = object : RoomDatabase.Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                PRAGMA_STATEMENTS.forEach { db.execSQL(it) }
            }
        }

        fun getInstance(context: Context): StudioDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    StudioDatabase::class.java,
                    "studio.db",
                ).addCallback(studioCallback()).build().also { instance = it }
            }
    }
}

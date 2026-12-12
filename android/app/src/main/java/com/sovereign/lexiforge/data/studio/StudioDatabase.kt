// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.sovereign.lexiforge.BuildConfig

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
         * statements against real SQLite — and so the Robolectric real-Room
         * suite (S1, StudioDaoJvmTest.kt; spike verdict PASS at Room 2.8.5,
         * docs/qa/jvm-room-spike.md) can assert them through a real
         * in-memory Room DB. The pre-spike note that Room cannot open on
         * the JVM is superseded by that verdict.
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
                // Every PRAGMA setter returns a row (the new value), and the
                // framework SQLite driver rejects result-returning statements
                // via execSQL ("Queries can be performed using SQLiteDatabase
                // query or rawQuery methods only") — crashed every launch on
                // device while Robolectric/JVM shadows accepted execSQL.
                // query() executes the pragma and returns its result row.
                PRAGMA_STATEMENTS.forEach { statement ->
                    db.query(statement).use { cursor -> cursor.moveToFirst() }
                }
            }
        }

        fun getInstance(context: Context): StudioDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    StudioDatabase::class.java,
                    "studio.db",
                ).addCallback(studioCallback())
                    // PF-2 (PF-m11): debug-only Room query logging. Room's
                    // QueryCallback carries SQL but no timing, so this is a
                    // query-shape log (SQL only — bind args can hold user
                    // lyric text and are never logged), not a slow-query
                    // gate; the timed gate for the lexicon lives in
                    // LexiconRepository.timedRead.
                    .apply {
                        if (BuildConfig.DEBUG) {
                            setQueryCallback(
                                { sql, _ -> Log.d("StudioQueries", sql) },
                                ContextCompat.getMainExecutor(context.applicationContext),
                            )
                        }
                    }
                    .build().also { instance = it }
            }
    }
}

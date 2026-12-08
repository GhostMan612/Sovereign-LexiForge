// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): adapted from PocketPal AI's download package
// (github.com/a-ghorbani/pocketpal-ai @ f83a909, MIT License,
// Copyright (c) 2024 Asghar Ghorbani) — DownloadDatabase.kt.
// LexiForge starts at version 1 (fresh database, no migrations to carry);
// exportSchema = false, matching PocketPal — no schema JSON is committed.

package com.sovereign.lexiforge.ai.download

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [DownloadRecord::class],
    version = 1,
    exportSchema = false,
)
abstract class DownloadDatabase : RoomDatabase() {
    abstract fun downloadRecordDao(): DownloadRecordDao

    companion object {
        private const val DATABASE_NAME = "downloads.db"

        @Volatile
        private var INSTANCE: DownloadDatabase? = null

        fun getInstance(context: Context): DownloadDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DownloadDatabase::class.java,
                    DATABASE_NAME,
                ).build().also { INSTANCE = it }
            }
        }
    }
}

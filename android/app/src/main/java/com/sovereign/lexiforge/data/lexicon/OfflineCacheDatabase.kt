// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// W2 (REA auto-copy — Wikipedia refcounted offline blobs, Apache-2.0):
// the Room database behind the offline dossier-asset cache. Fresh
// database, version 1 — there is no existing Room database in the
// lexicon package to bump (`LexiconDatabase.kt` is a raw-SQLite
// interface over the read-only bundled lexicon file, not Room), so
// there is no migration to carry. This follows the P4 precedent
// (`ai/download/DownloadDatabase.kt`: "LexiForge starts at version 1
// (fresh database, no migrations to carry); exportSchema = false").
//
// Migration discipline: any future version bump MUST add a
// `Migration` object and a migration test (see the studio migration
// policy, docs/decisions/studio-room-migration-infra-d3.md) — never
// `fallbackToDestructiveMigration`, which would silently drop the
// refcount index and orphan cached files on disk. The tested path for
// v1 is schema creation + the DAO round-trip in
// `OfflineCacheDatabaseTest` (in-memory Room under Robolectric).

package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [OfflineObject::class],
    version = 1,
    exportSchema = false,
)
abstract class OfflineCacheDatabase : RoomDatabase() {
    abstract fun offlineObjectDao(): OfflineObjectDao

    companion object {
        private const val DATABASE_NAME = "offline_cache.db"

        @Volatile
        private var INSTANCE: OfflineCacheDatabase? = null

        fun getInstance(context: Context): OfflineCacheDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    OfflineCacheDatabase::class.java,
                    DATABASE_NAME,
                ).build().also { INSTANCE = it }
            }
        }
    }
}

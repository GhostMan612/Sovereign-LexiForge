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
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File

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
         *
         * When [dbFile] is given (production only), a successful open also
         * discards the plaintext SE-M3 backup: the encrypted file has just
         * proven it opens with the key, so the rollback copy is no longer
         * needed. A failed open never reaches onOpen, so the backup survives
         * exactly the failures where it is still useful.
         */
        fun studioCallback(dbFile: File? = null): RoomDatabase.Callback = object : RoomDatabase.Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                dbFile?.let { StudioDatabaseCrypto.discardPlaintextBackup(it) }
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
                instance ?: open(context.applicationContext).also { instance = it }
            }

        /**
         * True when studio.db could not be keyed and this process runs on the in-memory
         * fallback. The encrypted file is left untouched in that case; a future UI can
         * offer "start fresh" from this flag.
         */
        @Volatile
        var keyUnavailable: Boolean = false
            private set

        /**
         * SE-M3: opens studio.db through SQLCipher. On the first launch after this
         * feature lands, an existing plaintext database is exported into an encrypted
         * one (same Room schema, version 1) before Room opens it. The key is a random
         * 256-bit value wrapped by Android Keystore; it never exists in plaintext on
         * disk. See docs/decisions/se-m3-key-custody-design.md.
         */
        private fun open(context: Context): StudioDatabase {
            // The SQLCipher native core must be loaded before any SQLCipher class touches a
            // file. On the JVM (Robolectric unit tests instantiate the real Application)
            // there is no native library: fall through to the same fail-closed in-memory
            // path as a lost key. On device the AAR always ships it, so a failure there is
            // a packaging bug and is logged as an error, never a silent plaintext DB.
            if (runCatching { System.loadLibrary("sqlcipher") }.isFailure) {
                keyUnavailable = true
                Log.e(TAG, "SQLCipher native library unavailable; running on an in-memory database. The encrypted studio.db is untouched.")
                return Room.inMemoryDatabaseBuilder(context, StudioDatabase::class.java)
                    .addCallback(studioCallback())
                    .build()
            }
            val dbFile = context.getDatabasePath(DB_NAME)
            val keyManager = StudioDatabaseKeyManager(
                storage = FileWrappedKeyStorage(File(context.filesDir, KEY_FILE)),
                wrapper = AndroidKeystoreKeyWrapper(),
            )
            val plan = keyManager.plan(studioDbFileState(dbFile))
            if (plan !is StudioKeyPlan.Ready) {
                // Fail closed, never crash-loop: the unreadable encrypted file stays untouched
                // and this session runs on a non-persistent database. Writes are lost at exit,
                // so the next launch with a working key sees the original data again.
                keyUnavailable = true
                Log.e(TAG, "studio.db encryption key is unavailable; running on an in-memory database. The encrypted studio.db is untouched.")
                return Room.inMemoryDatabaseBuilder(context, StudioDatabase::class.java)
                    .addCallback(studioCallback())
                    .build()
            }
            var encrypted = !plan.migratePlaintext
            if (plan.migratePlaintext) {
                encrypted = try {
                    StudioDatabaseCrypto.migrateToEncrypted(dbFile, plan.key)
                    Log.i(TAG, "studio.db migrated to encrypted storage")
                    true
                } catch (e: Exception) {
                    // The swap is atomic, so the plaintext database is intact. Keep the app
                    // usable (the pre-encryption status quo) and retry on the next launch
                    // rather than locking the user out of their own maps and lyrics.
                    Log.e(TAG, "studio.db encryption migration failed; opening the plaintext database", e)
                    false
                }
            }
            val builder = Room.databaseBuilder(
                context.applicationContext,
                StudioDatabase::class.java,
                DB_NAME,
            ).addCallback(studioCallback(dbFile))
            if (encrypted) {
                builder.openHelperFactory(SupportOpenHelperFactory(rawKeyPassphrase(plan.key)))
            }
            return builder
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
                .build()
        }

        private const val DB_NAME = "studio.db"

        /** Wrapped key blob, app-private. Never the key itself. */
        private const val KEY_FILE = "secrets/studio-db-key.bin"

        private const val TAG = "StudioDatabase"
    }
}

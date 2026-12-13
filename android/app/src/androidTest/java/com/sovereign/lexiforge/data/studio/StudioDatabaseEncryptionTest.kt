// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

/**
 * SE-M3 on-device proof: the real SQLCipher library, the real Keystore wrapper, and a real
 * Room database migrating from plaintext to encrypted with its rows intact.
 *
 * Runs only against a scratch database name - never studio.db itself - so it cannot touch
 * user data. connectedAndroidTest uninstalls the app afterwards, which is why it must never
 * be pointed at a phone whose app data matters.
 */
@RunWith(AndroidJUnit4::class)
class StudioDatabaseEncryptionTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var dbFile: File
    private val key = ByteArray(32) { (it + 1).toByte() }

    @Before
    fun setUp() {
        System.loadLibrary("sqlcipher")
        dbFile = context.getDatabasePath(DB_NAME)
        dbFile.parentFile?.mkdirs()
        deleteAll()
    }

    @After
    fun tearDown() {
        deleteAll()
    }

    private fun deleteAll() {
        listOf("", "-wal", "-shm", "-journal", StudioDatabaseCrypto.PLAINTEXT_BACKUP_SUFFIX, ".enc.tmp").forEach {
            File(dbFile.path + it).delete()
        }
    }

    @Test
    fun plaintextRoomDatabaseMigratesAndKeepsItsRows(): Unit = runBlocking {
            // 1. A plaintext Room database holding real user content.
        val plainDb = Room.databaseBuilder(context, StudioDatabase::class.java, DB_NAME)
            .addCallback(StudioDatabase.studioCallback())
            .build()
        try {
            plainDb.studioDao().ensureMap(MapId(1))
            plainDb.studioDao().pinWord(MapId(1), "lexiforge")
        } finally {
            plainDb.close()
        }

        // 2. The production migration.
        StudioDatabaseCrypto.migrateToEncrypted(dbFile, key)

        // 3. The file no longer carries the SQLite header.
        val header = ByteArray(16)
        dbFile.inputStream().use { it.read(header) }
        assertFalse(header.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)))

        // 4. Room opens it through the production factory, and the rows are intact.
        val encryptedDb = Room.databaseBuilder(context, StudioDatabase::class.java, DB_NAME)
            .openHelperFactory(SupportOpenHelperFactory(rawKeyPassphrase(key)))
            .addCallback(StudioDatabase.studioCallback(dbFile))
            .build()
        try {
            val nodes = encryptedDb.studioDao().observeNodes(MapId(1)).first()
            assertEquals(listOf("lexiforge"), nodes.map { it.label })
        } finally {
            encryptedDb.close()
        }

        // 5. The plaintext backup is discarded after the successful encrypted open.
        assertFalse(File(dbFile.path + StudioDatabaseCrypto.PLAINTEXT_BACKUP_SUFFIX).exists())

        // 6. Without the key the file is not a database to a stock SQLite driver.
        assertThrows(Exception::class.java) {
            android.database.sqlite.SQLiteDatabase.openDatabase(
                dbFile.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
            ).use { db ->
                db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
            }
        }

        // 7. A wrong key fails too.
        assertThrows(Exception::class.java) {
            net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(
                dbFile.path, rawKeyPassphrase(ByteArray(32) { 9 }), null,
                net.zetetic.database.sqlcipher.SQLiteDatabase.OPEN_READONLY, null,
            ).use { db ->
                db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
            }
        }
    }

    @Test
    fun keystoreWrapperRoundTripsTheKey() {
        val alias = "lexiforge.studio-test-key.v1"
        val wrapper = AndroidKeystoreKeyWrapper(alias)
        try {
            val wrapped = wrapper.wrap(key)
            assertArrayEquals(key, wrapper.unwrap(wrapped))
        } finally {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        }
    }

    private companion object {
        const val DB_NAME = "studio-encryption-test.db"
    }
}

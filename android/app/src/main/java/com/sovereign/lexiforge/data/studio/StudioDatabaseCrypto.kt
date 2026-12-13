// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * SE-M3 file transformation: turns a plaintext `studio.db` into a SQLCipher database without
 * touching the Room schema (version stays 1 - this is a file format change, not a migration).
 *
 * Order matters: the plaintext database is opened through SQLCipher with no key (SQLCipher
 * then behaves as stock SQLite), its WAL is checkpointed, and the logical contents are
 * exported with `sqlcipher_export` into a fresh attached encrypted database. The encrypted
 * file is verified (integrity check, `user_version`, object count) before an atomic swap; the
 * plaintext original is kept as `<name>.plain.bak` until one successful encrypted open
 * ([discardPlaintextBackup], called from Room's onOpen).
 */
object StudioDatabaseCrypto {
    const val PLAINTEXT_BACKUP_SUFFIX = ".plain.bak"

    private const val ENCRYPTED_TMP_SUFFIX = ".enc.tmp"

    /**
     * Exports [dbFile] into an encrypted copy keyed by [key] and swaps it into place.
     * Throws (leaving the plaintext database intact) on any verification failure.
     */
    fun migrateToEncrypted(dbFile: File, key: ByteArray) {
        check(dbFile.isFile) { "no plaintext studio.db to migrate" }
        val dir = dbFile.parentFile ?: throw IOException("studio.db has no parent directory")
        val encryptedTmp = File(dir, dbFile.name + ENCRYPTED_TMP_SUFFIX)
        deleteWithSidecars(encryptedTmp)

        var userVersion = 0L
        var objectCount = 0L
        // No key: SQLCipher behaves as standard SQLite, so this both reads the plaintext DB
        // and recovers any committed-but-not-checkpointed WAL content. CREATE_IF_NECESSARY
        // is required for the ATTACH below: the attached file does not exist yet and the
        // ATTACH inherits the main connection's open flags.
        val plain = SQLiteDatabase.openDatabase(
            dbFile.absolutePath, null as String?, null,
            SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY, null,
        )
        try {
            plain.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            userVersion = plain.rawQuery("PRAGMA user_version", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            }
            objectCount = plain.rawQuery("SELECT count(*) FROM sqlite_master", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            }
            // The raw x'hex' form is recognized by SQLCipher's key derivation for attached
            // databases too (same code path as PRAGMA key), so no PBKDF2 runs here either.
            val keyLiteral = rawKeyPassphrase(key).toString(Charsets.US_ASCII)
            plain.execSQL("ATTACH DATABASE ${sqlLiteral(encryptedTmp.absolutePath)} AS encrypted KEY ${sqlLiteral(keyLiteral)}")
            plain.rawQuery("SELECT sqlcipher_export('encrypted')", null).use { it.moveToFirst() }
            // sqlcipher_export copies schema and data; user_version is the Room schema
            // version and is set explicitly so Room's identity check cannot be skipped.
            plain.execSQL("PRAGMA encrypted.user_version = $userVersion")
            plain.execSQL("DETACH DATABASE encrypted")
        } finally {
            plain.close()
        }
        deleteWithSidecars(File(encryptedTmp.path + "-wal"))
        deleteWithSidecars(File(encryptedTmp.path + "-shm"))
        deleteWithSidecars(File(encryptedTmp.path + "-journal"))

        verifyEncrypted(encryptedTmp, key, userVersion, objectCount)

        val backup = File(dir, dbFile.name + PLAINTEXT_BACKUP_SUFFIX)
        deleteWithSidecars(backup)
        Files.move(dbFile.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
        try {
            Files.move(encryptedTmp.toPath(), dbFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            Files.move(backup.toPath(), dbFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            throw e
        } finally {
            // The plaintext sidecars are stale after the swap; the checkpoint above already
            // folded their content into the main file.
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
        }
    }

    /** Deletes the kept plaintext backup after the encrypted database opened successfully. */
    fun discardPlaintextBackup(dbFile: File) {
        deleteWithSidecars(File(dbFile.parentFile, dbFile.name + PLAINTEXT_BACKUP_SUFFIX))
    }

    private fun verifyEncrypted(file: File, key: ByteArray, expectedVersion: Long, expectedObjects: Long) {
        val encrypted = SQLiteDatabase.openDatabase(file.absolutePath, rawKeyPassphrase(key), null, SQLiteDatabase.OPEN_READONLY, null)
        try {
            val integrity = encrypted.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)
            }
            val version = encrypted.rawQuery("PRAGMA user_version", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else -1L
            }
            val objects = encrypted.rawQuery("SELECT count(*) FROM sqlite_master", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else -1L
            }
            check(integrity) { "encrypted studio.db failed integrity_check" }
            check(version == expectedVersion) { "encrypted studio.db user_version $version != $expectedVersion" }
            check(objects == expectedObjects) { "encrypted studio.db object count $objects != $expectedObjects" }
        } finally {
            encrypted.close()
        }
    }

    private fun sqlLiteral(value: String): String = "'" + value.replace("'", "''") + "'"

    private fun deleteWithSidecars(file: File) {
        file.delete()
        File(file.path + "-wal").delete()
        File(file.path + "-shm").delete()
        File(file.path + "-journal").delete()
    }
}

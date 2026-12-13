// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM wrapped key blob: the IV and the ciphertext. The key itself never touches disk. */
class WrappedKey(val iv: ByteArray, val ciphertext: ByteArray)

/**
 * Wraps and unwraps the studio database key with platform-held key material. The Android
 * implementation is [AndroidKeystoreKeyWrapper]; JVM tests substitute an in-memory one.
 */
interface KeyWrapper {
    fun wrap(plaintext: ByteArray): WrappedKey

    /** Throws when the wrapping key is gone or invalidated. Callers must fail closed. */
    fun unwrap(wrapped: WrappedKey): ByteArray

    /**
     * Forgets the wrapping key. Only called when no encrypted data can depend on it (no
     * wrapped key is stored, or the database is not encrypted), so a dead alias cannot
     * brick the app forever. Implementations must never call this while a key may be needed.
     */
    fun discardKeyMaterial() {}
}

/** Persistence for the wrapped studio key. */
interface WrappedKeyStorage {
    /** The stored blob, or null when nothing is stored. Throws when a blob exists but is unreadable. */
    fun read(): WrappedKey?

    fun write(wrapped: WrappedKey)

    fun delete()
}

/**
 * App-private file storage for the wrapped key (SE-M3 design §2 option A: "store the wrapped
 * blob in app-private files"). A malformed file throws rather than reading as absent: treating
 * it as absent would generate a new key beside an unreadable encrypted database.
 */
class FileWrappedKeyStorage(private val file: File) : WrappedKeyStorage {
    override fun read(): WrappedKey? {
        if (!file.exists()) return null
        try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                val magic = ByteArray(MAGIC.size)
                input.readFully(magic)
                check(magic.contentEquals(MAGIC)) { "wrapped studio key has an unknown format" }
                val ivLength = input.readUnsignedByte()
                check(ivLength in 1..MAX_IV_BYTES) { "wrapped studio key has an invalid IV length" }
                val iv = ByteArray(ivLength).also(input::readFully)
                val ciphertext = input.readBytes()
                check(ciphertext.isNotEmpty()) { "wrapped studio key is empty" }
                return WrappedKey(iv, ciphertext)
            }
        } catch (e: java.io.IOException) {
            // A truncated/corrupt file must not read as "no key": that would generate a new
            // key beside an unreadable encrypted database.
            throw IllegalStateException("wrapped studio key is unreadable", e)
        }
    }

    override fun write(wrapped: WrappedKey) {
        check(wrapped.iv.size in 1..MAX_IV_BYTES) { "invalid IV length" }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { out ->
            out.write(MAGIC)
            out.writeByte(wrapped.iv.size)
            out.write(wrapped.iv)
            out.write(wrapped.ciphertext)
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    override fun delete() {
        file.delete()
    }

    private companion object {
        val MAGIC = byteArrayOf('L'.code.toByte(), 'K'.code.toByte(), 'S'.code.toByte(), 1)
        const val MAX_IV_BYTES = 32
    }
}

/**
 * Android Keystore AES-256-GCM wrapper (SE-M3 design §2 option A). Unlike
 * [com.sovereign.lexiforge.ai.KeystoreApiKeyStore], an invalidated alias is NOT self-healed:
 * deleting the alias would destroy the only way to unwrap the database key. Failures surface
 * to [StudioDatabaseKeyManager] as [StudioKeyPlan.Unavailable].
 */
class AndroidKeystoreKeyWrapper(private val alias: String = ALIAS) : KeyWrapper {
    override fun wrap(plaintext: ByteArray): WrappedKey {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return WrappedKey(cipher.iv, cipher.doFinal(plaintext))
    }

    override fun unwrap(wrapped: WrappedKey): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
            .apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, wrapped.iv)) }
        return cipher.doFinal(wrapped.ciphertext)
    }

    override fun discardKeyMaterial() {
        // Only reached when no encrypted database can depend on this alias; a dead alias
        // would otherwise make every future key generation fail.
        runCatching {
            KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(alias)
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    // The DB key must be usable without a screen lock: studio.db opens at
                    // startup, before any user interaction.
                    .setUserAuthenticationRequired(false)
                    .build(),
            )
        }.generateKey()
    }

    companion object {
        const val ALIAS = "lexiforge.studio-db-key.v1"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

/** What is on disk for studio.db, decided by the file header alone. */
enum class StudioDbFileState {
    /** No database (or an empty one): Room will create it. */
    ABSENT,

    /** A readable stock-SQLite database: the pre-encryption format, to be migrated. */
    PLAINTEXT,

    /** Anything else, including a leftover WAL with no main file: only a key can open it. */
    ENCRYPTED,
}

/**
 * Reads the first bytes of [dbFile] to tell plaintext from encrypted. A SQLCipher database
 * (default settings) has an encrypted header, so the stock "SQLite format 3" magic means
 * plaintext. A non-empty `-wal` with a missing main file counts as ENCRYPTED: the WAL may
 * hold the only copy of committed data, so nothing may be regenerated over it.
 */
fun studioDbFileState(dbFile: File): StudioDbFileState {
    val wal = File(dbFile.path + "-wal")
    if (!dbFile.exists() || dbFile.length() == 0L) {
        return if (wal.exists() && wal.length() > 0L) StudioDbFileState.ENCRYPTED else StudioDbFileState.ABSENT
    }
    val header = ByteArray(SQLITE_HEADER.size)
    val read = dbFile.inputStream().use { it.read(header) }
    return if (read == SQLITE_HEADER.size && header.contentEquals(SQLITE_HEADER)) {
        StudioDbFileState.PLAINTEXT
    } else {
        StudioDbFileState.ENCRYPTED
    }
}

private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

/** The decision for one launch, from the file state and the custody state. */
sealed interface StudioKeyPlan {
    /**
     * A usable key. [migratePlaintext] when the existing database is still plaintext and
     * must be exported into an encrypted file before Room opens. [created] when this launch
     * generated and persisted the key.
     */
    data class Ready(val key: ByteArray, val migratePlaintext: Boolean, val created: Boolean) : StudioKeyPlan

    /**
     * The database is encrypted but its key cannot be recovered. Never regenerate in this
     * state: that would strand the existing data beside an empty database.
     */
    data object Unavailable : StudioKeyPlan
}

/**
 * SE-M3 key lifecycle (design §3), pure enough to unit-test every transition:
 *
 * - wrapped key present + unwrap works -> use it (migrate if the DB is plaintext);
 * - wrapped key present + unwrap fails + DB encrypted -> [StudioKeyPlan.Unavailable];
 * - wrapped key present + unwrap fails + DB absent/plaintext -> replace the key (nothing
 *   encrypted depends on it, so no data can be lost);
 * - no wrapped key + DB encrypted -> [StudioKeyPlan.Unavailable];
 * - no wrapped key + DB absent/plaintext -> generate, wrap, persist, and migrate if needed.
 */
class StudioDatabaseKeyManager(
    private val storage: WrappedKeyStorage,
    private val wrapper: KeyWrapper,
    private val random: SecureRandom = SecureRandom(),
) {
    fun plan(dbState: StudioDbFileState): StudioKeyPlan {
        val wrapped = try {
            storage.read()
        } catch (e: Exception) {
            return StudioKeyPlan.Unavailable
        }
        if (wrapped != null) {
            val key = try {
                wrapper.unwrap(wrapped)
            } catch (e: Exception) {
                if (dbState == StudioDbFileState.ENCRYPTED) return StudioKeyPlan.Unavailable
                return newKey(dbState, resetWrapper = true)
            }
            return StudioKeyPlan.Ready(key, migratePlaintext = dbState == StudioDbFileState.PLAINTEXT, created = false)
        }
        if (dbState == StudioDbFileState.ENCRYPTED) return StudioKeyPlan.Unavailable
        return newKey(dbState, resetWrapper = false)
    }

    private fun newKey(dbState: StudioDbFileState, resetWrapper: Boolean): StudioKeyPlan {
        return try {
            if (resetWrapper) wrapper.discardKeyMaterial()
            storage.delete()
            val key = ByteArray(KEY_BYTES).also(random::nextBytes)
            storage.write(wrapper.wrap(key))
            StudioKeyPlan.Ready(key, migratePlaintext = dbState == StudioDbFileState.PLAINTEXT, created = true)
        } catch (e: Exception) {
            StudioKeyPlan.Unavailable
        }
    }

    companion object {
        const val KEY_BYTES = 32
    }
}

/**
 * The SQLCipher key specifier for a 32-byte key: `x'<hex>'`. SQLCipher recognizes exactly this
 * form as a raw key and skips PBKDF2 entirely (256k iterations otherwise, on every open and on
 * the migration ATTACH). A bare 32-byte array is NOT raw - it is hashed as a passphrase.
 */
fun rawKeyPassphrase(key: ByteArray): ByteArray {
    require(key.isNotEmpty()) { "empty key" }
    val hex = key.joinToString("") { "%02x".format(it) }
    return "x'$hex'".toByteArray(Charsets.US_ASCII)
}

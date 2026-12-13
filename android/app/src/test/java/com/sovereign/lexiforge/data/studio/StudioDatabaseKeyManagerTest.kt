// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * SE-M3 key custody state machine: every transition from
 * docs/decisions/se-m3-key-custody-design.md §3, with the Keystore replaced by an in-memory
 * wrapper (the real Android Keystore does not exist on the JVM).
 */
class StudioDatabaseKeyManagerTest {
    @get:Rule val temporary = TemporaryFolder()

    private class FakeWrapper(var available: Boolean = true) : KeyWrapper {
        override fun wrap(plaintext: ByteArray): WrappedKey {
            check(available) { "keystore unavailable" }
            return WrappedKey(ByteArray(12) { 7 }, ByteArray(plaintext.size) { (plaintext[it].toInt() xor 0x5A).toByte() })
        }

        override fun unwrap(wrapped: WrappedKey): ByteArray {
            check(available) { "keystore key invalidated" }
            return ByteArray(wrapped.ciphertext.size) { (wrapped.ciphertext[it].toInt() xor 0x5A).toByte() }
        }

        override fun discardKeyMaterial() {
            available = true
        }
    }

    private class MemoryStorage(var stored: WrappedKey? = null, var unreadable: Boolean = false) : WrappedKeyStorage {
        override fun read(): WrappedKey? {
            check(!unreadable) { "wrapped key file is malformed" }
            return stored
        }

        override fun write(wrapped: WrappedKey) {
            stored = wrapped
        }

        override fun delete() {
            stored = null
        }
    }

    private fun manager(
        storage: WrappedKeyStorage,
        wrapper: KeyWrapper = FakeWrapper(),
        random: java.security.SecureRandom = java.security.SecureRandom(),
    ) = StudioDatabaseKeyManager(storage, wrapper, random)

    @Test
    fun `absent database generates and persists a key`() {
        val storage = MemoryStorage()
        val plan = manager(storage).plan(StudioDbFileState.ABSENT)
        assertTrue(plan is StudioKeyPlan.Ready)
        plan as StudioKeyPlan.Ready
        assertTrue(plan.created)
        assertEquals(false, plan.migratePlaintext)
        assertNotNull(storage.stored)
        // The persisted blob wraps exactly the key handed out.
        assertArrayEquals(plan.key, FakeWrapper().unwrap(storage.stored!!))
    }

    @Test
    fun `plaintext database without a stored key generates a key and requests migration`() {
        val storage = MemoryStorage()
        val plan = manager(storage).plan(StudioDbFileState.PLAINTEXT)
        assertTrue(plan is StudioKeyPlan.Ready)
        plan as StudioKeyPlan.Ready
        assertTrue(plan.created)
        assertTrue(plan.migratePlaintext)
    }

    @Test
    fun `plaintext database with a stored key reuses it and requests migration`() {
        val storage = MemoryStorage()
        val first = manager(storage).plan(StudioDbFileState.ABSENT) as StudioKeyPlan.Ready
        val second = manager(storage).plan(StudioDbFileState.PLAINTEXT) as StudioKeyPlan.Ready
        assertEquals(false, second.created)
        assertTrue(second.migratePlaintext)
        assertArrayEquals(first.key, second.key)
    }

    @Test
    fun `encrypted database with a stored key opens it without migration`() {
        val storage = MemoryStorage()
        val first = manager(storage).plan(StudioDbFileState.ABSENT) as StudioKeyPlan.Ready
        val second = manager(storage).plan(StudioDbFileState.ENCRYPTED) as StudioKeyPlan.Ready
        assertEquals(false, second.migratePlaintext)
        assertArrayEquals(first.key, second.key)
    }

    @Test
    fun `encrypted database without a stored key is unavailable and generates nothing`() {
        val storage = MemoryStorage()
        assertEquals(StudioKeyPlan.Unavailable, manager(storage).plan(StudioDbFileState.ENCRYPTED))
        assertNull(storage.stored)
    }

    @Test
    fun `encrypted database with an invalidated key is unavailable and keeps the blob`() {
        val storage = MemoryStorage()
        manager(storage).plan(StudioDbFileState.ABSENT)
        val blob = storage.stored
        val plan = manager(storage, FakeWrapper(available = false)).plan(StudioDbFileState.ENCRYPTED)
        assertEquals(StudioKeyPlan.Unavailable, plan)
        assertEquals(blob, storage.stored)
    }

    @Test
    fun `absent database with an invalidated key replaces it`() {
        val storage = MemoryStorage()
        manager(storage).plan(StudioDbFileState.ABSENT)
        val plan = manager(storage, FakeWrapper(available = false)).plan(StudioDbFileState.ABSENT)
        // Nothing encrypted exists, so the dead key is replaced instead of bricking the app.
        assertTrue(plan is StudioKeyPlan.Ready)
        assertTrue((plan as StudioKeyPlan.Ready).created)
        assertNotNull(storage.stored)
    }

    @Test
    fun `plaintext database with an invalidated key replaces it`() {
        val storage = MemoryStorage()
        manager(storage).plan(StudioDbFileState.ABSENT)
        val plan = manager(storage, FakeWrapper(available = false)).plan(StudioDbFileState.PLAINTEXT)
        assertTrue(plan is StudioKeyPlan.Ready)
        assertTrue((plan as StudioKeyPlan.Ready).migratePlaintext)
    }

    @Test
    fun `malformed wrapped key is unavailable, never treated as absent`() {
        val storage = MemoryStorage(unreadable = true)
        assertEquals(StudioKeyPlan.Unavailable, manager(storage).plan(StudioDbFileState.ABSENT))
        assertNull(storage.stored)
    }

    @Test
    fun `raw key passphrase uses the SQLCipher x-hex form`() {
        val passphrase = rawKeyPassphrase(byteArrayOf(0x00, 0xAB.toByte(), 0x01))
        assertArrayEquals("x'00ab01'".toByteArray(Charsets.US_ASCII), passphrase)
    }

    @Test
    fun `file state is decided by the SQLite header`() {
        val plain = temporary.newFile("plain.db").apply {
            writeBytes("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII) + ByteArray(100))
        }
        assertEquals(StudioDbFileState.PLAINTEXT, studioDbFileState(plain))

        val encrypted = temporary.newFile("encrypted.db").apply { writeBytes(ByteArray(116) { 0x42 }) }
        assertEquals(StudioDbFileState.ENCRYPTED, studioDbFileState(encrypted))

        assertEquals(StudioDbFileState.ABSENT, studioDbFileState(File(temporary.root, "missing.db")))

        val empty = temporary.newFile("empty.db")
        assertEquals(StudioDbFileState.ABSENT, studioDbFileState(empty))

        // A leftover WAL may hold the only copy of committed data: never call that absent.
        File(empty.path + "-wal").writeBytes(ByteArray(32) { 1 })
        assertEquals(StudioDbFileState.ENCRYPTED, studioDbFileState(empty))
    }

    @Test
    fun `file storage round-trips and refuses a corrupt blob`() {
        val file = File(temporary.root, "secrets/studio-db-key.bin")
        val storage = FileWrappedKeyStorage(file)
        assertNull(storage.read())
        storage.write(WrappedKey(ByteArray(12) { 3 }, ByteArray(32) { 9 }))
        val read = storage.read()!!
        assertArrayEquals(ByteArray(12) { 3 }, read.iv)
        assertArrayEquals(ByteArray(32) { 9 }, read.ciphertext)
        storage.delete()
        assertNull(storage.read())

        file.parentFile?.mkdirs()
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertThrows(IllegalStateException::class.java) { storage.read() }
    }
}

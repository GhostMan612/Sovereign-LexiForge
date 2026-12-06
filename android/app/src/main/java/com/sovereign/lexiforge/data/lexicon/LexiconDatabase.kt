// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_FULLMUTEX
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import java.io.Closeable
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Small read-only query boundary shared by the bundled lexicon and JVM fixtures, never Room. */
interface LexiconDatabase : Closeable {
    val isOpen: Boolean
    fun rawQuery(sql: String, arguments: Array<String>?): LexiconCursor
}

/** Synchronous cursor: callers must use/close it on the querying thread. */
interface LexiconCursor : Closeable {
    fun moveToFirst(): Boolean
    fun moveToNext(): Boolean
    fun getString(index: Int): String?
    fun getLong(index: Int): Long
    fun getInt(index: Int): Int
    fun isNull(index: Int): Boolean
}

/**
 * AndroidX's native SQLite, compiled with FTS5 independently of the OEM image.
 * The reentrant lock spans each cursor's lifetime: nested reads on the same
 * thread work, while other readers cannot interleave use/close of this connection.
 */
internal class BundledLexiconDatabase internal constructor(
    private val connection: SQLiteConnection,
) : LexiconDatabase {
    private val lock = ReentrantLock()
    @Volatile override var isOpen: Boolean = true
        private set

    override fun rawQuery(sql: String, arguments: Array<String>?): LexiconCursor {
        lock.lock()
        try {
            check(isOpen) { "Lexicon connection is closed" }
            val statement = connection.prepare(sql)
            try {
                arguments?.forEachIndexed { index, value -> statement.bindText(index + 1, value) }
            } catch (error: Throwable) {
                runCatching { statement.close() }
                throw error
            }
            return BundledLexiconCursor(statement) { lock.unlock() }
        } catch (error: Throwable) {
            lock.unlock()
            throw error
        }
    }

    override fun close() = lock.withLock {
        if (isOpen) {
            try {
                connection.close()
            } finally {
                isOpen = false
            }
        }
    }

    companion object {
        fun openReadOnly(file: File): LexiconDatabase = BundledLexiconDatabase(
            BundledSQLiteDriver().open(file.absolutePath, SQLITE_OPEN_READONLY or SQLITE_OPEN_FULLMUTEX),
        )
    }
}

private class BundledLexiconCursor(
    private val statement: SQLiteStatement,
    private val release: () -> Unit,
) : LexiconCursor {
    private var closed = false

    override fun moveToFirst(): Boolean {
        statement.reset()
        return statement.step()
    }

    override fun moveToNext(): Boolean = statement.step()
    override fun getString(index: Int): String? = if (statement.isNull(index)) null else statement.getText(index)
    override fun getLong(index: Int): Long = statement.getLong(index)
    override fun getInt(index: Int): Int = statement.getLong(index).toInt()
    override fun isNull(index: Int): Boolean = statement.isNull(index)

    override fun close() {
        if (closed) return
        closed = true
        try {
            statement.close()
        } finally {
            release()
        }
    }
}

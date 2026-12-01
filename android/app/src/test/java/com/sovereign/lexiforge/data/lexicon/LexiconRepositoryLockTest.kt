package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import io.mockk.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class LexiconRepositoryLockTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `invalidate waits for a query cursor to finish`() {
        temporary.newFile("lexicon.db")
        val context = mockk<Context>()
        val database = mockk<SQLiteDatabase>(relaxed = true)
        val cursor = mockk<Cursor>(relaxed = true)
        val reading = CountDownLatch(1)
        val finishReading = CountDownLatch(1)
        val invalidating = CountDownLatch(1)
        every { context.filesDir } returns temporary.root
        every { database.isOpen } returns true
        every { database.rawQuery(any(), any()) } returns cursor
        every { cursor.moveToNext() } answers {
            reading.countDown()
            check(finishReading.await(5, TimeUnit.SECONDS))
            false
        }
        mockkStatic(SQLiteDatabase::class)
        every { SQLiteDatabase.openDatabase(any<String>(), any(), any<Int>()) } returns database
        val executor = Executors.newFixedThreadPool(2)
        try {
            val repository = LexiconRepository(context)
            val query = executor.submit { repository.readMeta() }
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            val close = executor.submit { invalidating.countDown(); repository.invalidate() }
            assertTrue(invalidating.await(5, TimeUnit.SECONDS))
            assertThrows(TimeoutException::class.java) { close.get(100, TimeUnit.MILLISECONDS) }
            verify(exactly = 0) { database.close() }
            finishReading.countDown()
            query.get(5, TimeUnit.SECONDS)
            close.get(5, TimeUnit.SECONDS)
            verify(exactly = 1) { cursor.close() }
            verify(exactly = 1) { database.close() }
        } finally {
            finishReading.countDown()
            executor.shutdownNow()
            unmockkStatic(SQLiteDatabase::class)
        }
    }
}

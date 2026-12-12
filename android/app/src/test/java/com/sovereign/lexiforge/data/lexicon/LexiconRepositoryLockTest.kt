// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import android.content.Context
import io.mockk.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryLockTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `invalidate waits for a query cursor to finish`() {
        temporary.newFile("lexicon.db")
        val context = mockk<Context>()
        val database = mockk<LexiconDatabase>(relaxed = true)
        val cursor = mockk<LexiconCursor>(relaxed = true)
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
        val executor = Executors.newFixedThreadPool(2)
        try {
            val repository = LexiconRepository(context) { database }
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
        }
    }
}

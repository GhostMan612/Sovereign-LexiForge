// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge
import org.junit.runner.RunWith

import com.sovereign.lexiforge.ai.LlmProvider
import com.sovereign.lexiforge.ai.LlmResponse
import com.sovereign.lexiforge.ai.ToolSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class ProviderSwapperTest {
    private class FakeProvider(
        override val providerName: String,
        private val onClose: () -> Unit = {},
    ) : LlmProvider {
        override suspend fun complete(prompt: String, toolContextJson: String, tools: List<ToolSpec>): LlmResponse =
            LlmResponse()
        override fun close() = onClose()
    }

    @Test fun `swap returns immediately while the retired provider close blocks`() {
        val closeStarted = CountDownLatch(1)
        val releaseClose = CountDownLatch(1)
        val closeFinished = CountDownLatch(1)
        val retired = FakeProvider("old") {
            closeStarted.countDown()
            releaseClose.await(10, TimeUnit.SECONDS)
            closeFinished.countDown()
        }
        val swapper = ProviderSwapper(CoroutineScope(SupervisorJob() + Dispatchers.IO))
        swapper.swapTo(retired)

        val next = FakeProvider("new")
        val startedAt = System.nanoTime()
        swapper.swapTo(next)
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000

        assertSame(next, swapper.active)
        assertTrue("swapTo blocked for ${elapsedMs}ms on the retiring close", elapsedMs < 2_000)
        assertTrue(closeStarted.await(5, TimeUnit.SECONDS))
        releaseClose.countDown()
        assertTrue(closeFinished.await(5, TimeUnit.SECONDS))
    }

    // SW-j8: the synchronous teardown close runs before returning, so it
    // cannot be dropped by the scope cancellation that follows it.
    @Test fun `closeActiveSync closes before returning`() {
        var closed = false
        val provider = FakeProvider("old") { closed = true }
        val swapper = ProviderSwapper(CoroutineScope(SupervisorJob() + Dispatchers.IO))
        swapper.swapTo(provider)
        swapper.closeActiveSync()
        assertTrue(closed)
        assertNull(swapper.active)
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge
import org.junit.runner.RunWith

import app.cash.turbine.test
import com.sovereign.lexiforge.ai.NavigationEvent
import com.sovereign.lexiforge.ai.NavigationTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R7 (L-m2 / L-P2 acceptance): the navigation-event bus proves its shape
 * with Turbine — buffered while the collector is down, checked emit,
 * at-most-once delivery.
 *
 * These tests are also the record of why the bus is a Channel, not the
 * SharedFlow the first attempt used: the SharedFlow version failed
 * `emitted with no collector is delivered` (`awaitItem` timed out — a
 * replay-0 SharedFlow drops no-collector emissions) and the drop-count
 * test (CI run 47744248339, 2 failures).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class NavigationEventBusTest {

    @Test fun `emit delivers the event to a subscriber`() = runTest {
        val bus = NavigationEventBus()
        bus.events.test {
            assertTrue(bus.emit("cordial", NavigationTarget.DOSSIER))
            assertEquals(
                NavigationEvent("cordial", NavigationTarget.DOSSIER),
                awaitItem(),
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test fun `an event emitted with no collector is delivered to the next subscriber`() = runTest {
        val bus = NavigationEventBus()
        assertTrue(bus.emit("cordial", NavigationTarget.DOSSIER))
        bus.events.test {
            assertEquals(
                NavigationEvent("cordial", NavigationTarget.DOSSIER),
                awaitItem(),
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test fun `emit past the 64-slot buffer returns false and counts the drop`() = runTest {
        val bus = NavigationEventBus()
        repeat(64) { assertTrue(bus.emit("word$it", NavigationTarget.DOSSIER)) }
        assertFalse(bus.emit("melancholy", NavigationTarget.ROOT_MAP))
        assertEquals(1, bus.droppedCount)
    }

    @Test fun `after a buffered event is consumed emit succeeds again`() = runTest {
        val bus = NavigationEventBus()
        repeat(64) { assertTrue(bus.emit("word$it", NavigationTarget.DOSSIER)) }
        bus.events.test {
            assertEquals(
                NavigationEvent("word0", NavigationTarget.DOSSIER),
                awaitItem(),
            )
            assertTrue(bus.emit("melancholy", NavigationTarget.ROOT_MAP))
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(0, bus.droppedCount)
    }

    @Test fun `a consumed event is never replayed to a new subscriber`() = runTest {
        val bus = NavigationEventBus()
        bus.events.test {
            assertTrue(bus.emit("cordial", NavigationTarget.DOSSIER))
            assertEquals(
                NavigationEvent("cordial", NavigationTarget.DOSSIER),
                awaitItem(),
            )
            cancelAndIgnoreRemainingEvents()
        }
        bus.events.test {
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }
}

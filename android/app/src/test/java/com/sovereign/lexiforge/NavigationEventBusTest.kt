// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge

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
 * with Turbine — one slot, checked emit, at-most-once delivery.
 */
@OptIn(ExperimentalCoroutinesApi::class)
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

    @Test fun `second emit with no collector returns false and counts the drop`() = runTest {
        val bus = NavigationEventBus()
        assertTrue(bus.emit("cordial", NavigationTarget.DOSSIER))
        assertFalse(bus.emit("melancholy", NavigationTarget.ROOT_MAP))
        assertEquals(1, bus.droppedCount)
    }

    @Test fun `after the buffered event is consumed emit succeeds again`() = runTest {
        val bus = NavigationEventBus()
        assertTrue(bus.emit("cordial", NavigationTarget.DOSSIER))
        bus.events.test {
            assertEquals(
                NavigationEvent("cordial", NavigationTarget.DOSSIER),
                awaitItem(),
            )
            assertTrue(bus.emit("melancholy", NavigationTarget.ROOT_MAP))
            assertEquals(
                NavigationEvent("melancholy", NavigationTarget.ROOT_MAP),
                awaitItem(),
            )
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

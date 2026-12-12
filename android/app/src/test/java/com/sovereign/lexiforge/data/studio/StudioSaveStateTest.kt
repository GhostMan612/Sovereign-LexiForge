// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W3 — Wikipedia reading-list status state machine, adapted to Studio
 * collections (`StudioCollectionSaveState`). Pure JVM: the machine is plain
 * Kotlin, no Room, no Robolectric.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class StudioSaveStateTest {

    @Test
    fun `status constants keep Wikipedia ReadingListPage values`() {
        assertEquals(0L, StudioSaveStatus.QUEUE_FOR_SAVE)
        assertEquals(1L, StudioSaveStatus.SAVED)
        assertEquals(2L, StudioSaveStatus.QUEUE_FOR_DELETE)
        assertEquals(3L, StudioSaveStatus.QUEUE_FOR_FORCED_SAVE)
    }

    @Test
    fun `new state defaults to queued for save, offline, saving`() {
        val state = StudioCollectionSaveState(mapId = MapId(1))
        assertEquals(StudioSaveStatus.QUEUE_FOR_SAVE, state.status)
        assertTrue(state.offline)
        assertTrue(state.saving)
        assertFalse(state.isSaved)
        assertEquals(state.mtime, state.atime)
    }

    @Test
    fun `saving is derived from offline and status, never stored`() {
        // Saving exactly while offline and queued (save or forced save).
        assertTrue(StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.QUEUE_FOR_SAVE).saving)
        assertTrue(StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.QUEUE_FOR_FORCED_SAVE).saving)
        assertFalse(StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.SAVED).saving)
        assertFalse(StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.QUEUE_FOR_DELETE).saving)
        // Offline flag gates it: a queued save that is not offline is not saving.
        assertFalse(
            StudioCollectionSaveState(MapId(1), offline = false, status = StudioSaveStatus.QUEUE_FOR_SAVE).saving,
        )
    }

    @Test
    fun `isSaved only when offline and saved`() {
        assertTrue(StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.SAVED).isSaved)
        assertFalse(StudioCollectionSaveState(MapId(1), offline = false, status = StudioSaveStatus.SAVED).isSaved)
        assertFalse(
            StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.QUEUE_FOR_FORCED_SAVE).isSaved,
        )
    }

    @Test
    fun `queue then markSaved completes a save`() {
        val saved = StudioCollectionSaveState(MapId(1))
            .queueForSave()
            .markSaved()
        assertEquals(StudioSaveStatus.SAVED, saved.status)
        assertTrue(saved.isSaved)
        assertFalse(saved.saving)
    }

    @Test
    fun `forced save completes back to saved`() {
        val saved = StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.SAVED)
            .queueForForcedSave()
        assertEquals(StudioSaveStatus.QUEUE_FOR_FORCED_SAVE, saved.status)
        assertTrue(saved.saving)
        assertEquals(StudioSaveStatus.SAVED, saved.markSaved().status)
    }

    @Test
    fun `markSaved only from a queued save`() {
        assertThrows(IllegalArgumentException::class.java) {
            StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.SAVED).markSaved()
        }
        assertThrows(IllegalArgumentException::class.java) {
            StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.QUEUE_FOR_DELETE).markSaved()
        }
    }

    @Test
    fun `queueForSave is refused while pending deletion`() {
        assertThrows(IllegalArgumentException::class.java) {
            StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.QUEUE_FOR_DELETE).queueForSave()
        }
    }

    @Test
    fun `queueForForcedSave needs a saved or save-pending collection`() {
        assertThrows(IllegalArgumentException::class.java) {
            StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.QUEUE_FOR_DELETE)
                .queueForForcedSave()
        }
    }

    @Test
    fun `any state can be queued for deletion`() {
        for (status in listOf(
            StudioSaveStatus.QUEUE_FOR_SAVE,
            StudioSaveStatus.SAVED,
            StudioSaveStatus.QUEUE_FOR_FORCED_SAVE,
        )) {
            val deleted = StudioCollectionSaveState(MapId(1), status = status).queueForDelete()
            assertEquals(StudioSaveStatus.QUEUE_FOR_DELETE, deleted.status)
            assertTrue(deleted.isQueuedForDelete)
            assertFalse(deleted.saving)
        }
    }

    @Test
    fun `setOffline gates saving and isSaved without touching status`() {
        val state = StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.SAVED)
            .setOffline(false)
        assertEquals(StudioSaveStatus.SAVED, state.status)
        assertFalse(state.isSaved)
        assertFalse(state.saving)
        assertTrue(state.copy(offline = true).isSaved)
    }

    @Test
    fun `transitions do not mutate the original state`() {
        val original = StudioCollectionSaveState(MapId(1), status = StudioSaveStatus.SAVED)
        original.queueForForcedSave()
        assertEquals(StudioSaveStatus.SAVED, original.status)
    }
}

package com.sovereign.lexiforge.data.studio

import com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TQ-P1 — JVM-inMemory Room spike (gates S1's costing and BU-P5's DB gates).
 *
 * Premise under test (audit #5 plan S1): "Room 2.7 supports JVM
 * `inMemoryDatabaseBuilder` with sqlite-jdbc". The repo pinned Room 2.6.1
 * at spike time, not 2.7, and no spike, scratch test, or doc in the repo
 * attempts a JVM in-memory Room build — so this test is the experiment,
 * not a formality. Rebasing PR #86 onto main kept main's Room 2.8.5 pin
 * (the 2.6.1 pin in the original spike was dropped, not carried); the
 * test exercises Room/SQLite through a Robolectric Context, not a
 * version-specific path.
 *
 * Working config (see docs/qa/jvm-room-spike.md for the recorded verdict):
 * Room 2.8.5 (main's pin at rebase; originally spiked at 2.6.1, CI run
 * 47698981390) + Robolectric 4.14.1, which provides the Context that
 * `inMemoryDatabaseBuilder` requires (Room 2.6.1 has no Context-free JVM
 * entry point), alongside the already-present sqlite-jdbc test dep. If this
 * test goes green in CI, S1 is a JVM suite; if it fails, S1 goes
 * instrumented and needs the S9 emulator leg.
 *
 * `@Config(sdk = [34])`: the test exercises Room/SQLite, not framework
 * behaviour, so it pins the SDK Robolectric 4.14.1 is exercised against
 * here instead of depending on the repo's compileSdk 35.
 */
@Config(sdk = [34])
@RunWith(RobolectricTestRunner::class)
class StudioRoomJvmSpikeTest {
    private lateinit var db: StudioDatabase
    private lateinit var dao: StudioDao

    @Before
    fun openInMemoryDb() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            StudioDatabase::class.java,
        ).build()
        dao = db.studioDao()
    }

    @After
    fun closeDb() {
        db.close()
    }

    @Test
    fun `in-memory Room DB round-trips a DAO write and read on the JVM`() = runBlocking {
        val mapId = MapId(1)
        dao.upsertMap(MindMapEntity(id = mapId, title = "Spike"))
        val loaded = dao.getMap(mapId)
        assertNotNull(loaded)
        assertEquals("Spike", loaded!!.title)
        Unit
    }

    @Test
    fun `pinWord runs its real-SQL transaction path on the JVM`() = runBlocking {
        dao.pinWord(MapId(1), "vigilant")
        val seed = dao.getSeedNode(MapId(1))
        assertNotNull(seed)
        assertEquals("vigilant", seed!!.label)
        assertEquals("seed", seed.nodeType)
        Unit
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import androidx.room.Room
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.random.Random

/**
 * S12 (audit #5) — determinism: the Studio DAO takes its clock and its
 * randomness as injected defaults, so a test can replay an exact run.
 *
 * `pinWord` coordinates used to come from `(120..600).random()` /
 * `(180..700).random()` (Kotlin's default Random) and every map the DAO
 * creates stamped `updatedAt` from `System.currentTimeMillis()` at the
 * construction site. Both are still the production defaults — no call
 * site changes — but a test can now pass `Random(seed)` and
 * `Clock.fixed(...)` and assert exact coordinates and exact timestamps.
 * The entity default `System.currentTimeMillis()` remains only for direct
 * `MindMapEntity(...)` construction outside the DAO; every DAO-created
 * map goes through `clock.millis()`.
 *
 * Same Robolectric config as StudioDaoJvmTest (`@Config(sdk = [34])`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioDeterminismTest {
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

    private fun freshDao(): Pair<StudioDatabase, StudioDao> {
        val fresh = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            StudioDatabase::class.java,
        ).build()
        return fresh to fresh.studioDao()
    }

    @Test
    fun `pinWord with a seeded Random replays the same branch coordinates`() = runBlocking {
        dao.pinWord(MapId(1), "alpha", random = Random(42))
        dao.pinWord(MapId(1), "beta", random = Random(42))
        val first = dao.getNodeByLabel(MapId(1), "beta")!!

        val (db2, dao2) = freshDao()
        try {
            dao2.pinWord(MapId(1), "alpha", random = Random(42))
            dao2.pinWord(MapId(1), "beta", random = Random(42))
            val second = dao2.getNodeByLabel(MapId(1), "beta")!!
            assertEquals(first.x, second.x, 0f)
            assertEquals(first.y, second.y, 0f)
        } finally {
            db2.close()
        }
        Unit
    }

    @Test
    fun `pinWord branch coordinates stay in the layout band with the default Random`() = runBlocking {
        dao.pinWord(MapId(2), "alpha")
        dao.pinWord(MapId(2), "beta")
        val branch = dao.getNodeByLabel(MapId(2), "beta")!!
        assertTrue(branch.x in 120f..600f)
        assertTrue(branch.y in 180f..700f)
        Unit
    }

    @Test
    fun `ensureMap with a fixed Clock stamps updatedAt from the clock`() = runBlocking {
        val fixed = Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC)
        val map = dao.ensureMap(MapId(3), clock = fixed)
        assertEquals(1_700_000_000_000L, map.updatedAt)
        assertEquals(1_700_000_000_000L, dao.getMap(MapId(3))?.updatedAt)
        Unit
    }

    @Test
    fun `setBpm with a fixed Clock stamps a created map from the clock`() = runBlocking {
        val fixed = Clock.fixed(Instant.ofEpochMilli(1_700_000_000_001L), ZoneOffset.UTC)
        dao.setBpm(MapId(4), 120, clock = fixed)
        assertEquals(1_700_000_000_001L, dao.getMap(MapId(4))?.updatedAt)
        Unit
    }

    @Test
    fun `pinWord with a fixed Clock stamps the created map from the clock`() = runBlocking {
        val fixed = Clock.fixed(Instant.ofEpochMilli(1_700_000_000_002L), ZoneOffset.UTC)
        dao.pinWord(MapId(5), "vigilant", clock = fixed)
        assertEquals(1_700_000_000_002L, dao.getMap(MapId(5))?.updatedAt)
        Unit
    }

    @Test
    fun `replaceLyrics with a fixed Clock stamps a created map from the clock`() = runBlocking {
        val fixed = Clock.fixed(Instant.ofEpochMilli(1_700_000_000_003L), ZoneOffset.UTC)
        dao.replaceLyrics(MapId(6),
            listOf(LyricLineEntity(mapId = MapId(6), lineOrder = 1, text = "line")),
            clock = fixed,
        )
        assertEquals(1_700_000_000_003L, dao.getMap(MapId(6))?.updatedAt)
        Unit
    }
}

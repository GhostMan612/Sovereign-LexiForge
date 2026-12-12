// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * L3 (backlinks, DQ2): the real Room SQL round-trip for the user-edge
 * and backlink-filter DAO — edge insert/read/delete, filter
 * upsert/read/observe/delete, persistence across a new DAO instance
 * (criterion 9), and no leakage between words. Robolectric +
 * in-memory Room, the same shape as OfflineCacheDatabaseTest.
 */
@Config(sdk = [34])
@RunWith(RobolectricTestRunner::class)
class UserLexiconDatabaseTest {

    private lateinit var db: UserLexiconDatabase
    private lateinit var dao: UserLexiconDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            UserLexiconDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = db.userLexiconDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun edge(
        srcWordId: Long,
        dstWordId: Long,
        srcLemma: String = "cordially",
        dstLemma: String = "cordial",
        relType: String = "LINK",
    ) = UserEdge(
        srcWordId = srcWordId,
        dstWordId = dstWordId,
        srcLemma = srcLemma,
        dstLemma = dstLemma,
        relType = relType,
        createdAt = 1_000L,
    )

    private fun filter(
        wordLemma: String,
        include: List<String> = emptyList(),
        exclude: List<String> = emptyList(),
    ) = BacklinkFilter(
        wordLemma = wordLemma,
        includeLemmas = joinLemmaList(include),
        excludeLemmas = joinLemmaList(exclude),
        updatedAt = 2_000L,
    )

    @Test
    fun `edge insert read delete round-trip`() = runBlocking {
        dao.insertEdge(edge(srcWordId = 12, dstWordId = 1))

        val forTarget = dao.getEdgesForTarget(1)
        assertEquals(1, forTarget.size)
        assertEquals(12L, forTarget.single().srcWordId)
        assertEquals(1L, forTarget.single().dstWordId)
        assertEquals("cordially", forTarget.single().srcLemma)
        assertEquals("cordial", forTarget.single().dstLemma)
        assertEquals("LINK", forTarget.single().relType)
        assertEquals(1, dao.getAllEdges().size)

        // Re-inserting the same (src, dst, relType) is a no-op (IGNORE):
        // converting the same mention twice never duplicates the row.
        assertEquals(-1L, dao.insertEdge(edge(srcWordId = 12, dstWordId = 1)))
        assertEquals(1, dao.getAllEdges().size)

        dao.deleteEdge(forTarget.single())
        assertTrue(dao.getEdgesForTarget(1).isEmpty())
        assertTrue(dao.getAllEdges().isEmpty())
    }

    @Test
    fun `edges for one target do not leak to another`() = runBlocking {
        dao.insertEdge(edge(srcWordId = 12, dstWordId = 1))
        dao.insertEdge(edge(srcWordId = 4, dstWordId = 1))
        dao.insertEdge(edge(srcWordId = 12, dstWordId = 2, dstLemma = "warm"))

        assertEquals(setOf(12L, 4L), dao.getEdgesForTarget(1).map { it.srcWordId }.toSet())
        assertEquals(listOf(12L), dao.getEdgesForTarget(2).map { it.srcWordId })
        assertTrue(dao.getEdgesForTarget(99).isEmpty())
        assertEquals(3, dao.getAllEdges().size)
    }

    @Test
    fun `filter upsert read observe delete round-trip`() = runBlocking {
        assertNull(dao.getFilter("cordial"))
        assertNull(dao.observeFilter("cordial").first())

        dao.upsertFilter(filter("cordial", include = listOf("heart"), exclude = listOf("core")))
        val got = dao.getFilter("cordial")
        assertEquals(listOf("heart"), splitLemmaList(got?.includeLemmas.orEmpty()))
        assertEquals(listOf("core"), splitLemmaList(got?.excludeLemmas.orEmpty()))
        assertEquals(listOf("heart"), splitLemmaList(dao.observeFilter("cordial").first()?.includeLemmas.orEmpty()))

        // Upserting the same wordLemma replaces the lists (REPLACE).
        dao.upsertFilter(filter("cordial", include = listOf("heart", "core")))
        assertEquals(
            listOf("heart", "core"),
            splitLemmaList(dao.getFilter("cordial")?.includeLemmas.orEmpty()),
        )
        assertEquals(emptyList<String>(), splitLemmaList(dao.getFilter("cordial")?.excludeLemmas.orEmpty()))

        dao.deleteFilter("cordial")
        assertNull(dao.getFilter("cordial"))
        assertNull(dao.observeFilter("cordial").first())
    }

    @Test
    fun `filter persists across a new DAO instance and does not leak to other words`() = runBlocking {
        // Criterion 9: the filter survives an app restart (a fresh DAO
        // over the same database) and is keyed per word.
        dao.upsertFilter(filter("cordial", include = listOf("heart")))

        val freshDao = db.userLexiconDao()
        assertEquals(
            listOf("heart"),
            splitLemmaList(freshDao.getFilter("cordial")?.includeLemmas.orEmpty()),
        )
        assertEquals(
            listOf("heart"),
            splitLemmaList(freshDao.observeFilter("cordial").first()?.includeLemmas.orEmpty()),
        )
        assertNull(freshDao.getFilter("warm"))
        assertNull(freshDao.observeFilter("warm").first())

        dao.upsertFilter(filter("warm", exclude = listOf("core")))
        assertEquals(
            listOf("core"),
            splitLemmaList(freshDao.getFilter("warm")?.excludeLemmas.orEmpty()),
        )
        // The first word's filter is untouched by the second word's write.
        assertEquals(
            listOf("heart"),
            splitLemmaList(freshDao.getFilter("cordial")?.includeLemmas.orEmpty()),
        )
    }

    @Test
    fun `lemma list join split round-trip`() {
        assertEquals("", joinLemmaList(emptyList()))
        assertEquals(emptyList<String>(), splitLemmaList(""))
        assertEquals(
            listOf("heart", "core"),
            splitLemmaList(joinLemmaList(listOf("heart", "core"))),
        )
    }
}

package com.sovereign.lexiforge.data.studio

import android.content.Context
import androidx.room.Room
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.sql.DriverManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SQ-P1 verification + TQ-P1 spike, one file.
 *
 * SQ-P1: the shipped [StudioDatabase.PRAGMA_STATEMENTS] must hold on a real
 * SQLite file database. Room itself cannot open on the JVM at Room 2.6.1
 * (see the TQ-P1 spike below and docs/qa/jvm-room-spike.md), so the pragma
 * *values* are verified here by executing the exact shipped statements
 * through sqlite-jdbc; the Room *wiring* (addCallback on the production
 * builder) is compile-verified by CI, and the effective values on a real
 * device are a Moto G check (open studio.db, read the three PRAGMAs).
 *
 * TQ-P1 spike: does `Room.inMemoryDatabaseBuilder` run on the JVM with the
 * repo's Room 2.6.1 + sqlite-jdbc? The audit's premise was Room 2.7
 * ("Room 2.7 supports JVM inMemoryDatabaseBuilder with sqlite-jdbc"); the
 * repo pins 2.6.1, and a pre-spike API check of the 2.6.1 AAR found
 * `Builder.setDriver` ABSENT (no SQLiteDriver references at all in
 * room-runtime 2.6.1) while `Builder.openHelperFactory` and
 * `Room.inMemoryDatabaseBuilder(context, klass)` ARE present — so the only
 * in-2.6.1 JVM path is the default framework factory, which wraps
 * android.database stubs. These tests are the empirical answer: if they go
 * red in CI, S1's 19 DAO tests need the instrumented runner (or a Room 2.7
 * upgrade decision) — see the spike doc.
 */
class StudioDatabasePragmaTest {

    private val dbs = mutableListOf<StudioDatabase>()

    @After
    fun closeDbs() {
        dbs.forEach { runCatching { it.close() } }
        dbs.clear()
    }

    // ---- SQ-P1: shipped pragma statements hold on real SQLite (via JDBC) ----

    @Test
    fun pragmaStatementsHoldOnARealSqliteFile() {
        val file = File.createTempFile("studio-pragma", ".db")
        try {
            Class.forName("org.sqlite.JDBC")
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { conn ->
                conn.createStatement().use { st ->
                    StudioDatabase.PRAGMA_STATEMENTS.forEach { st.execute(it) }
                    assertEquals("wal", textPragma(st, "PRAGMA journal_mode"))
                    assertEquals(1, intPragma(st, "PRAGMA synchronous")) // NORMAL = 1
                    assertEquals(1, intPragma(st, "PRAGMA foreign_keys"))
                    assertEquals(5000, intPragma(st, "PRAGMA busy_timeout"))
                    assertEquals(-64000, intPragma(st, "PRAGMA cache_size")) // -64000 KiB
                }
            }
        } finally {
            file.delete()
        }
    }

    // ---- TQ-P1 spike: JVM in-memory Room on 2.6.1 ----

    @Test
    fun spikeInMemoryRoomOpensOnJvm() {
        val db = Room.inMemoryDatabaseBuilder(mockContext(), StudioDatabase::class.java)
            .addCallback(StudioDatabase.studioCallback())
            .build()
        dbs += db
        // If we got here, Room opened on the JVM. The in-memory journal mode
        // is "memory" by construction, so WAL is asserted on the file DB
        // above, not here; busy_timeout / foreign_keys are per-connection
        // and ARE assertable in-memory.
        db.openHelper.writableDatabase.query("PRAGMA busy_timeout").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(5000, cursor.getInt(0))
        }
        db.openHelper.writableDatabase.query("PRAGMA foreign_keys").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
    }

    @Test
    fun spikeInMemoryRoomDaoRoundTrip() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(mockContext(), StudioDatabase::class.java)
            .addCallback(StudioDatabase.studioCallback())
            .build()
        dbs += db
        val dao = db.studioDao()
        dao.pinWord(1L, "melancholy")
        val seed = dao.getSeedNode(1L)
        assertNotNull("pinWord on an empty map must create a seed node", seed)
        assertEquals("melancholy", seed!!.label)
        assertEquals("seed", seed.nodeType)
    }

    // ---- helpers ----

    private fun mockContext(): Context {
        val ctx = mockk<Context>(relaxed = true)
        every { ctx.applicationContext } returns ctx
        return ctx
    }

    private fun intPragma(st: java.sql.Statement, sql: String): Int {
        st.executeQuery(sql).use { rs ->
            assertTrue("$sql returned no rows", rs.next())
            return rs.getInt(1)
        }
    }

    private fun textPragma(st: java.sql.Statement, sql: String): String {
        st.executeQuery(sql).use { rs ->
            assertTrue("$sql returned no rows", rs.next())
            return rs.getString(1)
        }
    }
}

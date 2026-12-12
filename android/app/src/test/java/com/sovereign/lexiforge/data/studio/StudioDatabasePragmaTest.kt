package com.sovereign.lexiforge.data.studio

import com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner
import org.junit.runner.RunWith
import java.io.File
import java.sql.DriverManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SQ-P1 verification: the shipped [StudioDatabase.PRAGMA_STATEMENTS] hold on
 * a real SQLite file database.
 *
 * Room itself cannot open on the JVM at Room 2.6.1 — the TQ-P1 spike
 * (docs/qa/jvm-room-spike.md) proved it in CI (run 47698543512, 2 failures:
 * `Looper` stub + NPE on the query path), so the pragma *values* are verified
 * here by executing the exact shipped statements through sqlite-jdbc. The
 * Room *wiring* (addCallback on the production builder) is compile-verified
 * by CI, and the effective values on a real device are a Moto G check (open
 * studio.db, read the PRAGMAs) after merge.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class StudioDatabasePragmaTest {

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

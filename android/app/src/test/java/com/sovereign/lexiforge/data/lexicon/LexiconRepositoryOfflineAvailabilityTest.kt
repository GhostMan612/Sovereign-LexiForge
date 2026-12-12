// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.sql.DriverManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * W8 (REA auto-copy — Wikipedia offline-availability predicate,
 * Apache-2.0): the predicate truth table over a real lexicon —
 * online OR installed, with a fail-closed guard when the lookup
 * itself fails. JDBC harness copied from DossierViewModelTest; the
 * schema is the minimal set [LexiconRepository.lookupDossier] reads
 * (words, senses, morphemes, word_morphemes, doublet_pairs).
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryOfflineAvailabilityTest {

    @get:Rule val temporary = TemporaryFolder()

    private fun jdbcSqliteOpener(): (File) -> LexiconDatabase = { file ->
        val connection = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
        var open = true
        val db = mockk<LexiconDatabase>(relaxed = true)
        every { db.isOpen } answers { open }
        every { db.close() } answers {
            open = false
            connection.close()
        }
        every { db.rawQuery(any(), any()) } answers {
            val sql = firstArg<String>()
            val args = secondArg<Array<String>?>()
            val rows = mutableListOf<Array<Any?>>()
            connection.prepareStatement(sql).use { stmt ->
                args?.forEachIndexed { idx, value -> stmt.setString(idx + 1, value) }
                stmt.executeQuery().use { rs ->
                    val cols = rs.metaData.columnCount
                    while (rs.next()) {
                        rows += Array(cols) { i -> rs.getObject(i + 1) }
                    }
                }
            }
            materializedCursor(rows)
        }
        db
    }

    private fun materializedCursor(rows: List<Array<Any?>>): LexiconCursor {
        var index = -1
        val cursor = mockk<LexiconCursor>(relaxed = true)
        every { cursor.moveToFirst() } answers {
            if (rows.isEmpty()) false else {
                index = 0
                true
            }
        }
        every { cursor.moveToNext() } answers {
            if (index + 1 < rows.size) {
                index += 1
                true
            } else {
                false
            }
        }
        every { cursor.getString(any()) } answers { rows[index][firstArg()]?.toString() }
        every { cursor.getLong(any()) } answers { (rows[index][firstArg()] as Number).toLong() }
        every { cursor.getInt(any()) } answers { (rows[index][firstArg()] as Number).toInt() }
        every { cursor.isNull(any()) } answers { rows[index][firstArg()] == null }
        return cursor
    }

    private fun buildRepository(): LexiconRepository {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("CREATE TABLE words (id INTEGER PRIMARY KEY, lemma TEXT NOT NULL, lemma_lower TEXT NOT NULL, pos TEXT NOT NULL, ipa TEXT, syllable_text TEXT, syllable_count INTEGER, stress_pattern TEXT, freq_rank INTEGER NOT NULL DEFAULT 80000, first_era TEXT, etymology_summary TEXT, UNIQUE(lemma_lower, pos))")
                st.execute("CREATE TABLE senses (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), sense_order INTEGER NOT NULL, definition TEXT NOT NULL, tags TEXT, example TEXT)")
                st.execute("CREATE TABLE morphemes (id INTEGER PRIMARY KEY, form TEXT NOT NULL, kind TEXT NOT NULL, origin_lang TEXT, meaning TEXT, UNIQUE(form, kind))")
                st.execute("CREATE TABLE word_morphemes (word_id INTEGER NOT NULL REFERENCES words(id), morpheme_id INTEGER NOT NULL REFERENCES morphemes(id), position INTEGER NOT NULL, PRIMARY KEY (word_id, morpheme_id, position))")
                st.execute("CREATE TABLE doublet_pairs (word_id_a INTEGER NOT NULL REFERENCES words(id), word_id_b INTEGER NOT NULL REFERENCES words(id), shared_root_hint TEXT, PRIMARY KEY (word_id_a, word_id_b))")
                st.execute("INSERT INTO words VALUES (1, 'cordial', 'cordial', 'adj', '/ˈkɔːr.dʒəl/', 'cor·dial', 2, '10', 100, '14c Latin', 'From Latin cor (heart).')")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (1, 0, 'Warm and friendly.')")
            }
        }
        // Local first: an unqualified `filesDir` inside the apply block
        // would resolve to the mock Context's own property (see W1).
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        return LexiconRepository(context, jdbcSqliteOpener())
    }

    @Test
    fun `offline and installed is available`() {
        assertTrue(buildRepository().isAvailableOffline("cordial", isOnline = false))
    }

    @Test
    fun `offline and missing is not available`() {
        assertFalse(buildRepository().isAvailableOffline("nope", isOnline = false))
    }

    @Test
    fun `online and missing is available`() {
        assertTrue(buildRepository().isAvailableOffline("nope", isOnline = true))
    }

    @Test
    fun `online and installed is available`() {
        assertTrue(buildRepository().isAvailableOffline("cordial", isOnline = true))
    }

    @Test
    fun `lookup is case-insensitive`() {
        assertTrue(buildRepository().isAvailableOffline("Cordial", isOnline = false))
    }

    @Test
    fun `a failed lookup reads as not available, never a throw`() {
        // An empty lexicon.db (no tables at all): the lookup throws and
        // the predicate must fail closed.
        val filesDir = temporary.newFolder()
        File(filesDir, "lexicon.db").createNewFile()
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val repo = LexiconRepository(context, jdbcSqliteOpener())
        assertFalse(repo.isAvailableOffline("cordial", isOnline = false))
    }
}

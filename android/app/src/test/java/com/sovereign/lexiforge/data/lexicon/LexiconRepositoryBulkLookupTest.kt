// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.sql.DriverManager
import java.util.Locale

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryBulkLookupTest {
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

    private fun buildRepo(populate: (java.sql.Statement) -> Unit): LexiconRepository {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("CREATE TABLE db_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
                st.execute("CREATE TABLE words (id INTEGER PRIMARY KEY, lemma TEXT NOT NULL, lemma_lower TEXT NOT NULL, pos TEXT NOT NULL, ipa TEXT, syllable_text TEXT, syllable_count INTEGER, stress_pattern TEXT, freq_rank INTEGER NOT NULL DEFAULT 80000, first_era TEXT, etymology_summary TEXT, UNIQUE(lemma_lower, pos))")
                st.execute("CREATE TABLE senses (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), sense_order INTEGER NOT NULL, definition TEXT NOT NULL, tags TEXT, example TEXT, UNIQUE(word_id, sense_order))")
                st.execute("CREATE TABLE phonetics (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), pron_variant INTEGER NOT NULL DEFAULT 0, arpabet TEXT NOT NULL, rhyme_key_primary TEXT NOT NULL, rhyme_key_tail TEXT NOT NULL, vowel_skeleton TEXT NOT NULL, tail_vowels TEXT NOT NULL, consonant_tail TEXT NOT NULL, onset TEXT NOT NULL, UNIQUE(word_id, pron_variant))")
                st.execute("CREATE TABLE ontology_edges (src_word_id INTEGER NOT NULL REFERENCES words(id), dst_word_id INTEGER NOT NULL REFERENCES words(id), rel_type TEXT NOT NULL, source TEXT NOT NULL, PRIMARY KEY (src_word_id, dst_word_id, rel_type))")
                st.execute("CREATE TABLE etymology_nodes (id INTEGER PRIMARY KEY, lang_code TEXT NOT NULL, era_label TEXT NOT NULL DEFAULT 'Historical', lemma TEXT NOT NULL, gloss TEXT, word_id INTEGER REFERENCES words(id), UNIQUE(lang_code, lemma))")
                st.execute("CREATE TABLE etymology_edges (child_id INTEGER NOT NULL REFERENCES etymology_nodes(id), parent_id INTEGER NOT NULL REFERENCES etymology_nodes(id), rel_type TEXT NOT NULL, PRIMARY KEY (child_id, parent_id, rel_type))")
                st.execute("CREATE TABLE morphemes (id INTEGER PRIMARY KEY, form TEXT NOT NULL, kind TEXT NOT NULL, origin_lang TEXT, meaning TEXT, UNIQUE(form, kind))")
                st.execute("CREATE TABLE word_morphemes (word_id INTEGER NOT NULL REFERENCES words(id), morpheme_id INTEGER NOT NULL REFERENCES morphemes(id), position INTEGER NOT NULL, PRIMARY KEY (word_id, morpheme_id, position))")
                st.execute("CREATE TABLE doublet_pairs (word_id_a INTEGER NOT NULL REFERENCES words(id), word_id_b INTEGER NOT NULL REFERENCES words(id), shared_root_hint TEXT, PRIMARY KEY (word_id_a, word_id_b))")
                st.execute("CREATE TABLE pie_roots (id INTEGER PRIMARY KEY, root_lemma TEXT NOT NULL UNIQUE, core_meaning TEXT NOT NULL, notes TEXT, etym_node_id INTEGER REFERENCES etymology_nodes(id))")
                st.execute("CREATE VIRTUAL TABLE lexicon_fts USING fts5(word_id UNINDEXED, lemma, definitions, tokenize = 'porter unicode61')")
                populate(st)
            }
        }
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        return LexiconRepository(context, jdbcSqliteOpener())
    }


    @Test fun `lookupSyllableCounts returns one row per distinct word in a single query`() {
        val repo = buildRepo { st ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (1, 'melancholy', 'melancholy', 'noun', 4, '1020', 46099)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (2, 'petrichor', 'petrichor', 'noun', 3, '100', 50000)")
        }
        val counts = repo.lookupSyllableCounts(listOf("melancholy", "petrichor", "melancholy", "MELANCHOLY", "absent"))
        assertEquals(mapOf("melancholy" to 4, "petrichor" to 3), counts)
    }

    @Test fun `lookupSyllableCounts prefers the lowercase lemma over a capitalized twin`() {
        val repo = buildRepo { st ->
            // Capitalized Holly has the LOWER freq_rank: the lowercase twin must still win.
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (10, 'Holly', 'holly', 'name', 3, '10', 35000)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (11, 'holly', 'holly', 'noun', 2, '10', 41200)")
        }
        assertEquals(mapOf("holly" to 2), repo.lookupSyllableCounts(listOf("holly")))
    }

    @Test fun `lookupSyllableCounts maps a NULL syllable_count to null instead of dropping the word`() {
        val repo = buildRepo { st ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (1, 'mystery', 'mystery', 'noun', NULL, NULL, 60000)")
        }
        val counts = repo.lookupSyllableCounts(listOf("mystery"))
        assertTrue(counts.containsKey("mystery"))
        assertNull(counts["mystery"])
    }

    @Test fun `lookupSyllableCounts returns empty for empty or blank-only input`() {
        val repo = buildRepo { _ -> }
        assertEquals(emptyMap<String, Int?>(), repo.lookupSyllableCounts(emptyList()))
        assertEquals(emptyMap<String, Int?>(), repo.lookupSyllableCounts(listOf("   ", "")))
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.sql.DriverManager

/**
 * Covers the M10/m26 validation gates in [LexiconRepository.validateOpenDatabase]:
 * `pie_roots` presence + row integrity, FTS population, and syllable coverage.
 * Thresholds under test: FTS rows >= 90% of words, syllable coverage >= 85% of
 * words with phonetics (the ETL's own documented target, build_lexicon.py:387).
 * Uses the same JDBC-backed lexicon query boundary as LexiconRepositoryDedupeTest.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryValidationTest {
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

    /**
     * Builds a small but valid shipped-shaped DB: 10 words, every word with a
     * sense, a phonetics row, syllable_text, and an FTS row; one pie_roots row
     * linked to a glossed ine-pro node. [mutate] breaks exactly one invariant.
     */
    private fun buildDb(
        includePieRootsTable: Boolean = true,
        mutate: (java.sql.Statement) -> Unit = {},
    ): LexiconDatabase {
        val dbFile = File(temporary.newFolder(), "lexicon.db")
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
                if (includePieRootsTable) {
                    st.execute("CREATE TABLE pie_roots (id INTEGER PRIMARY KEY, root_lemma TEXT NOT NULL UNIQUE, core_meaning TEXT NOT NULL, notes TEXT, etym_node_id INTEGER REFERENCES etymology_nodes(id))")
                }
                st.execute("CREATE VIRTUAL TABLE lexicon_fts USING fts5(word_id UNINDEXED, lemma, definitions, tokenize = 'porter unicode61')")
                st.execute("INSERT INTO db_meta VALUES ('schema_version', '2')")
                st.execute("INSERT INTO db_meta VALUES ('word_count', '10')")
                for (i in 1..10) {
                    st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, freq_rank) VALUES ($i, 'word$i', 'word$i', 'noun', 'word·$i', ${i * 1000})")
                    st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES ($i, 0, 'Sense of word$i.')")
                    st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES ($i, 0, 'W ER1 D', 'ER D', 'D', 'ER', 'ER', 'D', 'W')")
                    st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES ($i, 'word$i', 'Sense of word$i.')")
                }
                st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (100, 'ine-pro', 'Proto-Indo-European', '*weg-', 'to be awake', NULL)")
                if (includePieRootsTable) {
                    st.execute("INSERT INTO pie_roots (root_lemma, core_meaning, etym_node_id) VALUES ('*weg-', 'to be awake', 100)")
                }
                mutate(st)
            }
        }
        return jdbcSqliteOpener()(dbFile)
    }

    @Test fun `valid shipped-shaped DB passes validation`() {
        buildDb().use { LexiconRepository.validateOpenDatabase(it) }
    }

    @Test fun `WAL-mode DB fails validation`() {
        // m24: a WAL-mode DB must never be installed or served, because the
        // .bak rollback moves only the main file and would silently drop
        // uncheckpointed -wal data.
        buildDb(mutate = { it.execute("PRAGMA journal_mode=WAL") }).use { db ->
            assertThrows(IllegalStateException::class.java) {
                LexiconRepository.validateOpenDatabase(db)
            }
        }
    }

    @Test fun `missing pie_roots table fails validation`() {
        buildDb(includePieRootsTable = false).use { db ->
            assertThrows(IllegalStateException::class.java) {
                LexiconRepository.validateOpenDatabase(db)
            }
        }
    }

    @Test fun `empty pie_roots fails validation`() {
        buildDb(mutate = { it.execute("DELETE FROM pie_roots") }).use { db ->
            assertThrows(IllegalStateException::class.java) {
                LexiconRepository.validateOpenDatabase(db)
            }
        }
    }

    @Test fun `pie_roots row with NULL etym_node_id fails validation`() {
        buildDb(mutate = { it.execute("UPDATE pie_roots SET etym_node_id = NULL") }).use { db ->
            assertThrows(IllegalStateException::class.java) {
                LexiconRepository.validateOpenDatabase(db)
            }
        }
    }

    @Test fun `pie_roots row with blank core_meaning fails validation`() {
        buildDb(mutate = { it.execute("UPDATE pie_roots SET core_meaning = '  '") }).use { db ->
            assertThrows(IllegalStateException::class.java) {
                LexiconRepository.validateOpenDatabase(db)
            }
        }
    }

    @Test fun `empty FTS index fails validation`() {
        buildDb(mutate = { it.execute("DELETE FROM lexicon_fts") }).use { db ->
            assertThrows(IllegalStateException::class.java) {
                LexiconRepository.validateOpenDatabase(db)
            }
        }
    }

    @Test fun `FTS at half of words fails validation`() {
        buildDb(mutate = { it.execute("DELETE FROM lexicon_fts WHERE word_id > 5") }).use { db ->
            assertThrows(IllegalStateException::class.java) {
                LexiconRepository.validateOpenDatabase(db)
            }
        }
    }

    @Test fun `FTS at exactly 90 percent of words passes validation`() {
        buildDb(mutate = { it.execute("DELETE FROM lexicon_fts WHERE word_id = 10") }).use { db ->
            LexiconRepository.validateOpenDatabase(db)
        }
    }

    @Test fun `syllable coverage at 80 percent fails validation`() {
        buildDb(mutate = {
            it.execute("UPDATE words SET syllable_text = NULL WHERE id IN (9, 10)")
        }).use { db ->
            assertThrows(IllegalStateException::class.java) {
                LexiconRepository.validateOpenDatabase(db)
            }
        }
    }

    @Test fun `no phonetics rows fails validation`() {
        buildDb(mutate = { it.execute("DELETE FROM phonetics") }).use { db ->
            assertThrows(IllegalStateException::class.java) {
                LexiconRepository.validateOpenDatabase(db)
            }
        }
    }
}

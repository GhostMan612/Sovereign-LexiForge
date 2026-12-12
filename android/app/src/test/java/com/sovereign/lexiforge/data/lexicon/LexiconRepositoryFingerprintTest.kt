// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.sql.DriverManager

/**
 * Killing tests for the SW-K3/SW-j11 column-fingerprint guards (SW-k2) in
 * [LexiconRepository.validateOpenDatabase].
 *
 * The fingerprint is a SUBSET check (SW-P3): every column in
 * [LexiconRepository.REQUIRED_COLUMNS] must be present, but extra columns are
 * tolerated by design so a future ETL column addition cannot brick installs.
 * These tests pin both halves of that contract:
 *
 * - a renamed or dropped *queried* column still fails validation (the
 *   renamed/dropped-column catch is preserved);
 * - an ADDED column passes validation (the new forward-compat behaviour);
 * - the starter-seed classifier still treats the 68-word bundled seed as a
 *   starter seed and a full lexicon as not one.
 *
 * Uses the same JDBC-backed lexicon query boundary as
 * LexiconRepositoryValidationTest. The DB shape is built from DDL (not
 * `ALTER TABLE ... RENAME/DROP COLUMN`) so the tests do not depend on the
 * SQLite version bundled in sqlite-jdbc supporting those statements.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryFingerprintTest {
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

    private val defaultWordsDdl =
        "CREATE TABLE words (id INTEGER PRIMARY KEY, lemma TEXT NOT NULL, " +
            "lemma_lower TEXT NOT NULL, pos TEXT NOT NULL, ipa TEXT, syllable_text TEXT, " +
            "syllable_count INTEGER, stress_pattern TEXT, " +
            "freq_rank INTEGER NOT NULL DEFAULT 80000, first_era TEXT, etymology_summary TEXT, UNIQUE(lemma_lower, pos))"

    /**
     * Builds a small but valid shipped-shaped DB: 10 words, every word with a
     * sense, a phonetics row, syllable_text, and an FTS row; one pie_roots row
     * linked to a glossed ine-pro node. [wordsDdl] replaces the `words` table
     * definition so a test can rename, drop, or add a column.
     */
    private fun buildDb(wordsDdl: String = defaultWordsDdl): LexiconDatabase {
        val dbFile = File(temporary.newFolder(), "lexicon.db")
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("CREATE TABLE db_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
                st.execute(wordsDdl)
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
                st.execute("INSERT INTO db_meta VALUES ('schema_version', '2')")
                st.execute("INSERT INTO db_meta VALUES ('word_count', '10')")
                for (i in 1..10) {
                    // freq_rank is deliberately not named here: it takes its
                    // DEFAULT 80000, so the same insert works when a test
                    // renames or drops that column in the DDL.
                    st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text) VALUES ($i, 'word$i', 'word$i', 'noun', 'word·$i')")
                    st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES ($i, 0, 'Sense of word$i.')")
                    st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES ($i, 0, 'W ER1 D', 'ER D', 'D', 'ER', 'ER', 'D', 'W')")
                    st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES ($i, 'word$i', 'Sense of word$i.')")
                }
                st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (100, 'ine-pro', 'Proto-Indo-European', '*weg-', 'to be awake', NULL)")
                st.execute("INSERT INTO pie_roots (root_lemma, core_meaning, etym_node_id) VALUES ('*weg-', 'to be awake', 100)")
            }
        }
        return jdbcSqliteOpener()(dbFile)
    }

    @Test fun `added column on words passes validation`() {
        // SW-K3/SW-j11, new behaviour: an ETL column addition must not brick
        // installs. The extra column here is OE-P7's folded-lemma blocking-key
        // column shape — the exact trigger the subset check exists for.
        // The column goes before the table-level UNIQUE(lemma_lower, pos):
        // removeSuffix(")") would strip the UNIQUE constraint's own closing
        // paren instead of the table's (S7 fixture fix).
        val ddl = defaultWordsDdl.replace(
            ", UNIQUE(lemma_lower, pos))",
            ", blocking_key TEXT, UNIQUE(lemma_lower, pos))",
        )
        buildDb(wordsDdl = ddl).use { LexiconRepository.validateOpenDatabase(it) }
    }

    @Test fun `renamed queried column fails validation`() {
        // SW-k2: renaming a queried column must still be caught — the column
        // the app queries (`freq_rank`) is gone even though the table has the
        // same number of columns, so an exact-equality check is not needed to
        // catch it; the subset check reports it as missing.
        val ddl = defaultWordsDdl.replace("freq_rank", "frequency_rank")
        buildDb(wordsDdl = ddl).use { db ->
            val error = assertThrows(IllegalStateException::class.java) {
                LexiconRepository.validateOpenDatabase(db)
            }
            assertTrue(error.message.orEmpty().contains("missing required columns"))
            assertTrue(error.message.orEmpty().contains("freq_rank"))
        }
    }

    @Test fun `dropped queried column fails validation`() {
        val ddl = defaultWordsDdl.replace(
            "freq_rank INTEGER NOT NULL DEFAULT 80000, ",
            "",
        )
        buildDb(wordsDdl = ddl).use { db ->
            val error = assertThrows(IllegalStateException::class.java) {
                LexiconRepository.validateOpenDatabase(db)
            }
            assertTrue(error.message.orEmpty().contains("missing required columns"))
            assertTrue(error.message.orEmpty().contains("freq_rank"))
        }
    }

    @Test fun `68-word bundled seed is classified as a starter seed`() {
        // SW-k2: the bundled seed ships 68 words (test_seed_db.py pins the
        // count); the classifier boundary is STARTER_SEED_MAX_WORDS = 999.
        assertTrue(LexiconRepository.isStarterSeedWordCount(68L))
        assertTrue(LexiconRepository.isStarterSeedWordCount(LexiconRepository.STARTER_SEED_MAX_WORDS))
        assertFalse(LexiconRepository.isStarterSeedWordCount(LexiconRepository.STARTER_SEED_MAX_WORDS + 1))
        assertFalse(LexiconRepository.isStarterSeedWordCount(175679L))
        assertFalse(LexiconRepository.isStarterSeedWordCount(null))
        assertFalse(LexiconRepository.isStarterSeedWordCount(0L))
        assertEquals(999L, LexiconRepository.STARTER_SEED_MAX_WORDS)
    }
}

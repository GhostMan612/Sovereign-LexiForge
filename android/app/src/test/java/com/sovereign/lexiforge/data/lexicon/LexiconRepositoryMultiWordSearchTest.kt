// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.sql.DriverManager
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Q4 (REA pass 2, QuickDic cheapest-token-first multi-word search):
 * rarest-token planning, TITLE > ORDERED > BAG_OF_WORDS bucketing,
 * zero-row short-circuit, stopwords, interruption, and the LIKE fallback.
 *
 * Fixture (words + FTS rows; no senses rows, so any hit that needs
 * definitions text proves the FTS5 path ran — the LIKE fallback has no
 * definitions to match against here):
 * - sorrow (1): "deep sadness and grief"
 * - sorrowful (2): "full of sorrow and sadness"
 * - sadness (3): "sadness sorrow combined"
 * - melancholy (4): "a deep sadness"
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryMultiWordSearchTest {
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

    private fun buildRepo(
        withFts: Boolean = true,
        populate: (java.sql.Statement) -> Unit,
    ): LexiconRepository {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("CREATE TABLE db_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
                st.execute("CREATE TABLE words (id INTEGER PRIMARY KEY, lemma TEXT NOT NULL, lemma_lower TEXT NOT NULL, pos TEXT NOT NULL, ipa TEXT, syllable_text TEXT, syllable_count INTEGER, stress_pattern TEXT, freq_rank INTEGER NOT NULL DEFAULT 80000, first_era TEXT, etymology_summary TEXT, UNIQUE(lemma_lower, pos))")
                st.execute("CREATE TABLE senses (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), sense_order INTEGER NOT NULL, definition TEXT NOT NULL, tags TEXT, example TEXT)")
                st.execute("CREATE TABLE phonetics (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), pron_variant INTEGER NOT NULL DEFAULT 0, arpabet TEXT NOT NULL, rhyme_key_primary TEXT NOT NULL, rhyme_key_tail TEXT NOT NULL, vowel_skeleton TEXT NOT NULL, tail_vowels TEXT NOT NULL, consonant_tail TEXT NOT NULL, onset TEXT NOT NULL)")
                st.execute("CREATE TABLE ontology_edges (src_word_id INTEGER NOT NULL REFERENCES words(id), dst_word_id INTEGER NOT NULL REFERENCES words(id), rel_type TEXT NOT NULL, source TEXT NOT NULL, PRIMARY KEY (src_word_id, dst_word_id, rel_type))")
                st.execute("CREATE TABLE etymology_nodes (id INTEGER PRIMARY KEY, lang_code TEXT NOT NULL, era_label TEXT NOT NULL DEFAULT 'Historical', lemma TEXT NOT NULL, gloss TEXT, word_id INTEGER REFERENCES words(id), UNIQUE(lang_code, lemma))")
                st.execute("CREATE TABLE etymology_edges (child_id INTEGER NOT NULL REFERENCES etymology_nodes(id), parent_id INTEGER NOT NULL REFERENCES etymology_nodes(id), rel_type TEXT NOT NULL, PRIMARY KEY (child_id, parent_id, rel_type))")
                st.execute("CREATE TABLE morphemes (id INTEGER PRIMARY KEY, form TEXT NOT NULL, kind TEXT NOT NULL, origin_lang TEXT, meaning TEXT, UNIQUE(form, kind))")
                st.execute("CREATE TABLE word_morphemes (word_id INTEGER NOT NULL REFERENCES words(id), morpheme_id INTEGER NOT NULL REFERENCES morphemes(id), position INTEGER NOT NULL, PRIMARY KEY (word_id, morpheme_id, position))")
                st.execute("CREATE TABLE doublet_pairs (word_id_a INTEGER NOT NULL REFERENCES words(id), word_id_b INTEGER NOT NULL REFERENCES words(id), shared_root_hint TEXT, PRIMARY KEY (word_id_a, word_id_b))")
                st.execute("CREATE TABLE pie_roots (id INTEGER PRIMARY KEY, root_lemma TEXT NOT NULL UNIQUE, core_meaning TEXT NOT NULL, notes TEXT, etym_node_id INTEGER REFERENCES etymology_nodes(id))")
                if (withFts) {
                    st.execute("CREATE VIRTUAL TABLE lexicon_fts USING fts5(word_id UNINDEXED, lemma, definitions, tokenize = 'porter unicode61')")
                }
                populate(st)
            }
        }
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        return LexiconRepository(context, jdbcSqliteOpener())
    }

    private fun seedStandard(st: java.sql.Statement) {
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'sorrow', 'sorrow', 'noun', 1000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (2, 'sorrowful', 'sorrowful', 'adj', 2000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (3, 'sadness', 'sadness', 'noun', 3000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (4, 'melancholy', 'melancholy', 'noun', 4000)")
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (1, 'sorrow', 'deep sadness and grief')")
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (2, 'sorrowful', 'full of sorrow and sadness')")
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (3, 'sadness', 'sadness sorrow combined')")
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (4, 'melancholy', 'a deep sadness')")
    }

    @Test fun `single-token query returns the exact headword as TITLE and the longer prefix twin as ORDERED`() {
        val repo = buildRepo { st -> seedStandard(st) }
        val hits = repo.searchMultiWord("sorrow")
        assertEquals(
            listOf(
                MultiWordHit(WordId(1), "sorrow", MultiWordMatchType.TITLE),
                MultiWordHit(WordId(2), "sorrowful", MultiWordMatchType.ORDERED),
            ),
            hits,
        )
    }

    @Test fun `multi-word query buckets ORDERED when the tokens appear in order in the definitions`() {
        val repo = buildRepo { st -> seedStandard(st) }
        // Rarest token is sadness (1 prefix row vs sorrow's 2); the scan
        // prefix is sadness, and sadness's definitions hold "sadness
        // sorrow" in order.
        assertEquals(
            listOf(MultiWordHit(WordId(3), "sadness", MultiWordMatchType.ORDERED)),
            repo.searchMultiWord("sadness sorrow"),
        )
    }

    @Test fun `same tokens in the other order bucket BAG_OF_WORDS`() {
        val repo = buildRepo { st -> seedStandard(st) }
        // Same rarest prefix (sadness), same candidate, but "sorrow" does
        // not precede "sadness" in its text, so the ordered pattern fails
        // while both tokens are present.
        assertEquals(
            listOf(MultiWordHit(WordId(3), "sadness", MultiWordMatchType.BAG_OF_WORDS)),
            repo.searchMultiWord("sorrow sadness"),
        )
    }

    @Test fun `zero-row token short-circuits to empty without scanning`() {
        val repo = buildRepo { st -> seedStandard(st) }
        assertTrue(repo.searchMultiWord("sorrow zzznope").isEmpty())
    }

    @Test fun `stopwords are dropped and case is ignored`() {
        val repo = buildRepo { st -> seedStandard(st) }
        assertEquals(
            listOf(MultiWordHit(WordId(3), "sadness", MultiWordMatchType.BAG_OF_WORDS)),
            repo.searchMultiWord("SORROW and Sadness"),
        )
    }

    @Test fun `limit truncates after bucket ordering`() {
        val repo = buildRepo { st -> seedStandard(st) }
        assertEquals(
            listOf(MultiWordHit(WordId(1), "sorrow", MultiWordMatchType.TITLE)),
            repo.searchMultiWord("sorrow", limit = 1),
        )
    }

    @Test fun `blank queries, non-positive limits, and interruption return empty`() {
        val repo = buildRepo { st -> seedStandard(st) }
        assertTrue(repo.searchMultiWord("").isEmpty())
        assertTrue(repo.searchMultiWord("   ").isEmpty())
        assertTrue(repo.searchMultiWord("sorrow", limit = 0).isEmpty())
        assertTrue(repo.searchMultiWord("sorrow", limit = -1).isEmpty())
        assertTrue(repo.searchMultiWord("sorrow", interrupted = AtomicBoolean(true)).isEmpty())
        assertTrue(repo.searchMultiWord("sadness sorrow", interrupted = AtomicBoolean(true)).isEmpty())
    }

    @Test fun `repeated search returns identical results (memoized prefix counts)`() {
        val repo = buildRepo { st -> seedStandard(st) }
        val first = repo.searchMultiWord("sadness sorrow")
        val second = repo.searchMultiWord("sadness sorrow")
        assertEquals(first, second)
        assertEquals(
            listOf(MultiWordHit(WordId(3), "sadness", MultiWordMatchType.ORDERED)),
            second,
        )
    }

    @Test fun `LIKE fallback finds the same ORDERED hit when the FTS table is absent`() {
        val repo = buildRepo(withFts = false) { st ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'sorrow', 'sorrow', 'noun', 1000)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (2, 'sorrowful', 'sorrowful', 'adj', 2000)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (3, 'sadness', 'sadness', 'noun', 3000)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (4, 'melancholy', 'melancholy', 'noun', 4000)")
            st.execute("INSERT INTO senses (id, word_id, sense_order, definition) VALUES (1, 1, 0, 'deep sadness and grief')")
            st.execute("INSERT INTO senses (id, word_id, sense_order, definition) VALUES (2, 2, 0, 'full of sorrow and sadness')")
            st.execute("INSERT INTO senses (id, word_id, sense_order, definition) VALUES (3, 3, 0, 'sadness sorrow combined')")
            st.execute("INSERT INTO senses (id, word_id, sense_order, definition) VALUES (4, 4, 0, 'a deep sadness')")
        }
        assertEquals(
            listOf(MultiWordHit(WordId(3), "sadness", MultiWordMatchType.ORDERED)),
            repo.searchMultiWord("sadness sorrow"),
        )
        assertEquals(
            listOf(
                MultiWordHit(WordId(1), "sorrow", MultiWordMatchType.TITLE),
                MultiWordHit(WordId(2), "sorrowful", MultiWordMatchType.ORDERED),
            ),
            repo.searchMultiWord("sorrow"),
        )
    }
}

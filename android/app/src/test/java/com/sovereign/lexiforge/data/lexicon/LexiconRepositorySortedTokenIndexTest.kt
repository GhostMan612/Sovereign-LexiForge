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
 * Q3 (REA pass 2, QuickDic sorted-token index): `findExact` binary
 * search, insertion-point search with dash-insensitive compare,
 * neighbour-probe robustness for broken sort order, wind-back to the
 * first equal token, forward scan for the exact original token, and
 * interruption via `AtomicBoolean`.
 *
 * Fixture words (id — lemma — note):
 * 1 melancholy, 2 sadness, 3 sorrow, 4 sorrowful, 5 well-known,
 * 6 wellknown, 7 café, 8 cafe, 9 Holly, 10 holly (lowercase twin of 9;
 * DISTINCT lemma_lower collapses the pair to one "holly" token).
 * Sorted token order: cafe, café, holly, melancholy, sadness, sorrow,
 * sorrowful, well-known, wellknown.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositorySortedTokenIndexTest {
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
                st.execute("CREATE TABLE senses (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), sense_order INTEGER NOT NULL, definition TEXT NOT NULL, tags TEXT, example TEXT)")
                st.execute("CREATE TABLE phonetics (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), pron_variant INTEGER NOT NULL DEFAULT 0, arpabet TEXT NOT NULL, rhyme_key_primary TEXT NOT NULL, rhyme_key_tail TEXT NOT NULL, vowel_skeleton TEXT NOT NULL, tail_vowels TEXT NOT NULL, consonant_tail TEXT NOT NULL, onset TEXT NOT NULL)")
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

    private fun seedStandard(st: java.sql.Statement) {
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'melancholy', 'melancholy', 'noun', 4000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (2, 'sadness', 'sadness', 'noun', 3000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (3, 'sorrow', 'sorrow', 'noun', 1000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (4, 'sorrowful', 'sorrowful', 'adj', 2000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (5, 'well-known', 'well-known', 'adj', 5000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (6, 'wellknown', 'wellknown', 'noun', 6000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (7, 'café', 'café', 'noun', 7000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (8, 'cafe', 'cafe', 'noun', 8000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (9, 'Holly', 'holly', 'name', 35000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (10, 'holly', 'holly', 'noun', 41200)")
    }

    private fun indexOf(vararg tokens: String): SortedTokenIndex =
        SortedTokenIndex(
            tokens.map { SortedTokenEntry(it, it) },
            LexiconRepository.NORMALIZER_RULES,
        )

    @Test fun `findExact finds a present token and misses an absent one`() {
        val repo = buildRepo { st -> seedStandard(st) }
        val index = repo.tokenIndex()
        assertEquals("sorrow", index.findExact("sorrow")?.token)
        assertNull(index.findExact("absent"))
    }

    @Test fun `findExact normalizes case and accents before comparing`() {
        val repo = buildRepo { st -> seedStandard(st) }
        val index = repo.tokenIndex()
        assertEquals("sorrow", index.findExact("SORROW")?.token)
        // café and cafe share the normalized form "cafe"; either entry is
        // an exact normalized match.
        assertEquals("cafe", index.findExact("CAFÉ")?.normalizedToken)
    }

    @Test fun `insertion point lands on the nearest headword`() {
        val repo = buildRepo { st -> seedStandard(st) }
        val index = repo.tokenIndex()
        assertEquals("sorrow", index.findInsertionPoint("sorrov")?.token)
        assertEquals("melancholy", index.findInsertionPoint("melanchol")?.token)
        // Past the end: the last entry.
        assertEquals("wellknown", index.findInsertionPoint("zzz")?.token)
    }

    @Test fun `dash-insensitive compare treats well-known and wellknown as neighbours`() {
        val repo = buildRepo { st -> seedStandard(st) }
        val index = repo.tokenIndex()
        assertEquals("well-known", index.findExact("well-known")?.token)
        assertEquals("wellknown", index.findInsertionPoint("wellknown")?.token)
        // Dash-insensitive equality, dashed form first on the tiebreak.
        assertTrue(SortedTokenIndex.compareTokens("well-known", "wellknown") < 0)
        assertEquals(0, SortedTokenIndex.compareWithoutDash("well-known", "wellknown"))
    }

    @Test fun `wind-back returns the first of a run of equal normalized tokens`() {
        val repo = buildRepo { st -> seedStandard(st) }
        val index = repo.tokenIndex()
        // café and cafe both normalize to "cafe"; the insertion point is
        // the first of the run.
        assertEquals("cafe", index.findInsertionPoint("cafe")?.token)
    }

    @Test fun `neighbour probe rescues the insertion point when sort order is broken`() {
        // "zebra" sits before "apricot"/"blueberry", so a naive binary
        // search for "cherry" lands on "banana"; the mid+1/mid+2 probe
        // sees both successors are below the token and jumps the bound.
        val broken = indexOf("apple", "banana", "zebra", "apricot", "blueberry")
        assertEquals("blueberry", broken.findInsertionPoint("cherry")?.token)
    }

    @Test fun `fix-up moves to the previous entry only when it matches longer`() {
        val index = indexOf("apple", "apricot", "banana")
        // "applf" shares 4 chars with "apple" but only 2 with "apricot".
        assertEquals("apple", index.findInsertionPoint("applf")?.token)
        // "apric" shares 5 with "apricot" and only 2 with "apple": no move.
        assertEquals("apricot", index.findInsertionPoint("apric")?.token)
    }

    @Test fun `interruption yields null and -1`() {
        val repo = buildRepo { st -> seedStandard(st) }
        val index = repo.tokenIndex()
        assertNull(index.findInsertionPoint("sorrow", AtomicBoolean(true)))
        assertEquals(-1, index.findInsertionPointIndex("sorrow", AtomicBoolean(true)))
        assertNull(repo.lookupToken("sorrow", AtomicBoolean(true)))
    }

    @Test fun `lookupToken returns Exact, Nearest, and NotFound`() {
        val repo = buildRepo { st -> seedStandard(st) }
        assertEquals(TokenLookup.Exact(WordId(3), "sorrow"), repo.lookupToken("sorrow"))
        assertEquals(TokenLookup.Nearest("sorrow"), repo.lookupToken("sorrov"))
        assertEquals(TokenLookup.Nearest("wellknown"), repo.lookupToken("zzz"))
        assertEquals(TokenLookup.NotFound, repo.lookupToken(""))
        assertEquals(TokenLookup.NotFound, repo.lookupToken("   "))
    }

    @Test fun `lookupToken on an empty lexicon is NotFound, not an error`() {
        val repo = buildRepo { _ -> }
        assertEquals(TokenLookup.NotFound, repo.lookupToken("sorrow"))
    }

    @Test fun `normalizer rules default to the built-in descriptor and honor a stored row`() {
        val plain = buildRepo { st -> seedStandard(st) }
        assertEquals(LexiconRepository.NORMALIZER_RULES, plain.tokenIndex().normalizerRules)
        val stored = buildRepo { st ->
            seedStandard(st)
            st.execute("INSERT INTO db_meta (key, value) VALUES ('normalizer_rules', 'custom-rules')")
        }
        assertEquals("custom-rules", stored.tokenIndex().normalizerRules)
    }

    @Test fun `token snapshot dedupes the Holly twin and keeps the lowercase lemma first`() {
        val repo = buildRepo { st -> seedStandard(st) }
        val tokens = repo.tokenIndex().entries.map { it.token }
        assertEquals(
            listOf("cafe", "café", "holly", "melancholy", "sadness", "sorrow", "sorrowful", "well-known", "wellknown"),
            tokens,
        )
        assertEquals(TokenLookup.Exact(WordId(10), "holly"), repo.lookupToken("holly"))
    }
}

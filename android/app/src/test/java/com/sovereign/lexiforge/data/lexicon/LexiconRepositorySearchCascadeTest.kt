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
 * W7 (REA pass 2, Wikipedia local-first search cascade): fan-out
 * (exact lemma + LIKE net, top-1 each) → prefix → full-text top-up
 * while under the batch size → cross-language counts only on a total
 * miss; dedup by normalized lemma; typed result kinds.
 *
 * Fixture words (id — lemma — FTS definitions / senses definition):
 * 1 sorrow — "deep sadness and grief"
 * 2 sorrowful — "full of sorrow and sadness"
 * 3 sadness — "sadness sorrow combined"
 * 4 melancholy — "a deep sadness"
 * 7 café, 8 cafe, 9 Holly, 10 holly (lowercase twin of 9).
 * Etymology nodes: la "cor", la "cordis", grc "kardia", en "sorrow".
 *
 * The FTS fixture carries FTS definitions but the LIKE-fallback
 * fixture carries the same text in `senses`, so each path is pinned by
 * the store it actually reads.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositorySearchCascadeTest {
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

    private fun seedWords(st: java.sql.Statement) {
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'sorrow', 'sorrow', 'noun', 1000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (2, 'sorrowful', 'sorrowful', 'adj', 2000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (3, 'sadness', 'sadness', 'noun', 3000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (4, 'melancholy', 'melancholy', 'noun', 4000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (7, 'café', 'café', 'noun', 7000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (8, 'cafe', 'cafe', 'noun', 8000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (9, 'Holly', 'holly', 'name', 35000)")
        st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (10, 'holly', 'holly', 'noun', 41200)")
        st.execute("INSERT INTO etymology_nodes (id, lang_code, lemma, word_id) VALUES (1, 'la', 'cor', NULL)")
        st.execute("INSERT INTO etymology_nodes (id, lang_code, lemma, word_id) VALUES (2, 'la', 'cordis', NULL)")
        st.execute("INSERT INTO etymology_nodes (id, lang_code, lemma, word_id) VALUES (3, 'grc', 'kardia', NULL)")
        st.execute("INSERT INTO etymology_nodes (id, lang_code, lemma, word_id) VALUES (4, 'en', 'sorrow', 1)")
    }

    private fun seedFts(st: java.sql.Statement) {
        seedWords(st)
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (1, 'sorrow', 'deep sadness and grief')")
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (2, 'sorrowful', 'full of sorrow and sadness')")
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (3, 'sadness', 'sadness sorrow combined')")
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (4, 'melancholy', 'a deep sadness')")
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (7, 'café', '')")
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (8, 'cafe', '')")
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (9, 'Holly', '')")
        st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (10, 'holly', '')")
    }

    private fun seedSenses(st: java.sql.Statement) {
        seedWords(st)
        st.execute("INSERT INTO senses (id, word_id, sense_order, definition) VALUES (1, 1, 0, 'deep sadness and grief')")
        st.execute("INSERT INTO senses (id, word_id, sense_order, definition) VALUES (2, 2, 0, 'full of sorrow and sadness')")
        st.execute("INSERT INTO senses (id, word_id, sense_order, definition) VALUES (3, 3, 0, 'sadness sorrow combined')")
        st.execute("INSERT INTO senses (id, word_id, sense_order, definition) VALUES (4, 4, 0, 'a deep sadness')")
    }

    @Test fun `exact lemma fans out first, then prefix, then full-text top-up`() {
        val repo = buildRepo { st -> seedFts(st) }
        val out = repo.searchCascade("sorrow")
        assertEquals(
            listOf(
                CascadeHit(WordId(1), "sorrow", CascadeResultKind.EXACT),
                CascadeHit(WordId(2), "sorrowful", CascadeResultKind.PREFIX),
                CascadeHit(WordId(3), "sadness", CascadeResultKind.FULL_TEXT),
            ),
            out.results,
        )
        assertTrue(out.countsPerLanguageCode.isEmpty())
    }

    @Test fun `prefix-only query returns prefix hits and no full-text when the term matches nothing else`() {
        val repo = buildRepo { st -> seedFts(st) }
        val out = repo.searchCascade("sorr")
        assertEquals(
            listOf(
                CascadeHit(WordId(1), "sorrow", CascadeResultKind.PREFIX),
                CascadeHit(WordId(2), "sorrowful", CascadeResultKind.PREFIX),
            ),
            out.results,
        )
        assertTrue(out.countsPerLanguageCode.isEmpty())
    }

    @Test fun `full-text tops up only the remaining batch slots`() {
        val repo = buildRepo { st -> seedFts(st) }
        // Fan-out seeds sadness (PREFIX); prefix adds nothing new; the
        // full-text stage fills the remaining 2 slots, rank-ordered.
        val out = repo.searchCascade("sad", batchSize = 3)
        assertEquals(
            listOf(
                CascadeHit(WordId(3), "sadness", CascadeResultKind.PREFIX),
                CascadeHit(WordId(1), "sorrow", CascadeResultKind.FULL_TEXT),
                CascadeHit(WordId(2), "sorrowful", CascadeResultKind.FULL_TEXT),
            ),
            out.results,
        )
    }

    @Test fun `batch size of one returns only the exact fan-out hit`() {
        val repo = buildRepo { st -> seedFts(st) }
        val out = repo.searchCascade("sorrow", batchSize = 1)
        assertEquals(
            listOf(CascadeHit(WordId(1), "sorrow", CascadeResultKind.EXACT)),
            out.results,
        )
    }

    @Test fun `total miss returns cross-language counts and no results`() {
        val repo = buildRepo { st -> seedFts(st) }
        val out = repo.searchCascade("cor")
        assertTrue(out.results.isEmpty())
        assertEquals(listOf("la" to 2), out.countsPerLanguageCode)
        val greek = repo.searchCascade("kard")
        assertTrue(greek.results.isEmpty())
        assertEquals(listOf("grc" to 1), greek.countsPerLanguageCode)
    }

    @Test fun `capitalized twin dedupes to one exact hit, lowercase preferred`() {
        val repo = buildRepo { st -> seedFts(st) }
        val out = repo.searchCascade("holly")
        assertEquals(
            listOf(CascadeHit(WordId(10), "holly", CascadeResultKind.EXACT)),
            out.results,
        )
    }

    @Test fun `accented and plain twins dedupe to one exact hit by normalized lemma`() {
        val repo = buildRepo { st -> seedFts(st) }
        val out = repo.searchCascade("cafe")
        assertEquals(1, out.results.size)
        assertEquals(CascadeResultKind.EXACT, out.results[0].kind)
        // Q3's findExact binary search lands on the café twin for this
        // fixture (the index sorts the twins 'cafe' < 'café' by the raw
        // token tiebreak, and the search midpoint is the second twin),
        // so the exact hit is café; the plain twin dedupes away by
        // normalized lemma (both normalize to 'cafe') — it never
        // surfaces as a second hit, not even via the prefix or
        // full-text stages, which both match it in FTS5.
        assertEquals(CascadeHit(WordId(7), "café", CascadeResultKind.EXACT), out.results[0])
    }

    @Test fun `NFD query returns the composed headword as TITLE`() {
        // Decomposed (NFD) input must compose before the lemma_lower equality
        // probe, or the TITLE hit silently downgrades to a scan hit.
        val repo = buildRepo { st -> seedFts(st) }
        val hits = repo.searchMultiWord("café")
        assertEquals(
            listOf(
                MultiWordHit(WordId(7), "café", MultiWordMatchType.TITLE),
                MultiWordHit(WordId(8), "cafe", MultiWordMatchType.ORDERED),
            ),
            hits,
        )
    }

    @Test fun `single-character query skips the fan-out but still prefix-searches`() {
        val repo = buildRepo { st -> seedFts(st) }
        val out = repo.searchCascade("s", batchSize = 3)
        assertEquals(
            listOf(
                CascadeHit(WordId(1), "sorrow", CascadeResultKind.PREFIX),
                CascadeHit(WordId(2), "sorrowful", CascadeResultKind.PREFIX),
                CascadeHit(WordId(3), "sadness", CascadeResultKind.PREFIX),
            ),
            out.results,
        )
    }

    @Test fun `blank queries and non-positive batch sizes return empty`() {
        val repo = buildRepo { st -> seedFts(st) }
        assertEquals(CascadeResults(emptyList(), emptyList()), repo.searchCascade(""))
        assertEquals(CascadeResults(emptyList(), emptyList()), repo.searchCascade("   "))
        assertEquals(CascadeResults(emptyList(), emptyList()), repo.searchCascade("sorrow", batchSize = 0))
        assertEquals(CascadeResults(emptyList(), emptyList()), repo.searchCascade("sorrow", batchSize = -1))
        assertEquals(CascadeResults(emptyList(), emptyList()), repo.searchCascade("sorrow", interrupted = AtomicBoolean(true)))
    }

    @Test fun `LIKE fallback reproduces the cascade when the FTS table is absent`() {
        val repo = buildRepo(withFts = false) { st -> seedSenses(st) }
        val out = repo.searchCascade("sorr")
        assertEquals(
            listOf(
                CascadeHit(WordId(1), "sorrow", CascadeResultKind.PREFIX),
                CascadeHit(WordId(2), "sorrowful", CascadeResultKind.PREFIX),
                CascadeHit(WordId(3), "sadness", CascadeResultKind.FULL_TEXT),
            ),
            out.results,
        )
        assertTrue(out.countsPerLanguageCode.isEmpty())
        val miss = repo.searchCascade("cor")
        assertTrue(miss.results.isEmpty())
        assertEquals(listOf("la" to 2), miss.countsPerLanguageCode)
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.sql.DriverManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * S3: JVM boundary-matrix pack for [LexiconRepository] inputs. The harness
 * is the [DossierViewModelTest] JDBC pattern (real SQLite file, mocked
 * [LexiconDatabase] delegating to it) with the schema subset these methods
 * touch, plus phonetics rows so [findRhymes] has something to match and
 * empty etymology tables so [traceEtymology]/[findRootCousins] run.
 *
 * Every expectation was read off the implementation:
 *
 * - [lookupDossier] lowercases but does not trim, and binds the lemma, so
 *   "CORDIAL" finds cordial, " cordial " finds nothing, and a
 *   SQL-injection string returns null with the table intact;
 * - [lookupSyllableCounts] returns early on empty/blank-only input and
 *   chunks at [LexiconRepository.MAX_BULK_LOOKUP_WORDS] (500), so 601
 *   distinct words still resolve the one known word;
 * - [findRhymes] guards `limit <= 0` up front (0 and -1 return nothing —
 *   never SQLite's "no limit") and clamps positive limits to
 *   [LexiconRepository.MAX_RHYME_LIMIT], and a syllable count no
 *   word has returns nothing;
 * - [reverseSearch] guards `limit <= 0` and blank queries up front, and
 *   its FTS path finds the sense text;
 * - [wordOfTheDay] indexes with `Math.floorMod`, so [Long.MIN_VALUE],
 *   -1, and [Long.MAX_VALUE] all pick a valid candidate instead of
 *   crashing on a negative index;
 * - [traceEtymology]/[findRootCousins]/[getOntology] return empty lists
 *   for unknown or negative ids, and [findRootCousins] guards
 *   `limit <= 0` up front.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryBoundaryTest {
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
                st.execute("CREATE TABLE db_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
                st.execute("CREATE TABLE words (id INTEGER PRIMARY KEY, lemma TEXT NOT NULL, lemma_lower TEXT NOT NULL, pos TEXT NOT NULL, ipa TEXT, syllable_text TEXT, syllable_count INTEGER, stress_pattern TEXT, freq_rank INTEGER NOT NULL DEFAULT 80000, first_era TEXT, etymology_summary TEXT, UNIQUE(lemma_lower, pos))")
                st.execute("CREATE TABLE senses (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), sense_order INTEGER NOT NULL, definition TEXT NOT NULL, tags TEXT, example TEXT, UNIQUE(word_id, sense_order))")
                st.execute("CREATE TABLE phonetics (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), pron_variant INTEGER NOT NULL DEFAULT 0, arpabet TEXT NOT NULL, rhyme_key_primary TEXT NOT NULL, rhyme_key_tail TEXT NOT NULL, vowel_skeleton TEXT NOT NULL, tail_vowels TEXT NOT NULL, consonant_tail TEXT NOT NULL, onset TEXT NOT NULL, UNIQUE(word_id, pron_variant))")
                st.execute("CREATE TABLE ontology_edges (src_word_id INTEGER NOT NULL REFERENCES words(id), dst_word_id INTEGER NOT NULL REFERENCES words(id), rel_type TEXT NOT NULL, source TEXT NOT NULL, PRIMARY KEY (src_word_id, dst_word_id, rel_type))")
                st.execute("CREATE TABLE morphemes (id INTEGER PRIMARY KEY, form TEXT NOT NULL, kind TEXT NOT NULL, origin_lang TEXT, meaning TEXT, UNIQUE(form, kind))")
                st.execute("CREATE TABLE word_morphemes (word_id INTEGER NOT NULL REFERENCES words(id), morpheme_id INTEGER NOT NULL REFERENCES morphemes(id), position INTEGER NOT NULL, PRIMARY KEY (word_id, morpheme_id, position))")
                st.execute("CREATE TABLE doublet_pairs (word_id_a INTEGER NOT NULL REFERENCES words(id), word_id_b INTEGER NOT NULL REFERENCES words(id), shared_root_hint TEXT, PRIMARY KEY (word_id_a, word_id_b))")
                st.execute("CREATE TABLE pie_roots (id INTEGER PRIMARY KEY, root_lemma TEXT NOT NULL UNIQUE, core_meaning TEXT NOT NULL, notes TEXT, etym_node_id INTEGER REFERENCES etymology_nodes(id))")
                st.execute("CREATE TABLE etymology_nodes (id INTEGER PRIMARY KEY, lang_code TEXT NOT NULL, era_label TEXT NOT NULL DEFAULT 'Historical', lemma TEXT NOT NULL, gloss TEXT, word_id INTEGER REFERENCES words(id), UNIQUE(lang_code, lemma))")
                st.execute("CREATE TABLE etymology_edges (child_id INTEGER NOT NULL REFERENCES etymology_nodes(id), parent_id INTEGER NOT NULL REFERENCES etymology_nodes(id), rel_type TEXT NOT NULL, PRIMARY KEY (child_id, parent_id, rel_type))")
                st.execute("CREATE VIRTUAL TABLE lexicon_fts USING fts5(word_id UNINDEXED, lemma, definitions, tokenize = 'porter unicode61')")
                st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (1, 'cordial', 'Warm and friendly.')")
                st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (2, 'fragile', 'Easily broken or damaged.')")
                st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (6, 'petrichor', 'The scent of rain on dry earth.')")
                // B03 (MC-M8 offset + OE-m3 NFC): 'balmy' shares the 'warm'
                // token with 'cordial' so reverseSearch pages across two
                // lemmas; 'café' is the NFC/NFD probe. Both carry NULL
                // syllable_text/etymology_summary so the wordOfTheDay pool
                // below is unchanged.
                st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (7, 'balmy', 'Warm and mild.')")
                st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (8, 'café', 'A coffeehouse.')")

                st.execute("INSERT INTO words VALUES (1, 'cordial', 'cordial', 'adj', '/ˈkɔːr.dʒəl/', 'cor·dial', 2, '10', 100, '14c Latin', 'From Latin cor (heart).')")
                st.execute("INSERT INTO words VALUES (2, 'fragile', 'fragile', 'adj', '/ˈfrædʒ.əl/', 'frag·ile', 2, '10', 200, '16c Latin', 'From Latin fragilis (easily broken).')")
                st.execute("INSERT INTO words VALUES (3, 'vigilant', 'vigilant', 'adj', '/ˈvɪdʒ.ɪ.lənt/', 'vig·i·lant', 3, '100', 300, '15c Latin', 'From Latin vigilare (to keep watch).')")
                st.execute("INSERT INTO words VALUES (6, 'petrichor', 'petrichor', 'noun', '/ˈpɛt.rɪ.kɔːr/', 'pe·tri·chor', 3, '100', 60, '20c English', NULL)")
                st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, syllable_count, freq_rank, first_era, etymology_summary) VALUES (7, 'balmy', 'balmy', 'adj', NULL, NULL, 150, NULL, NULL)")
                st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, syllable_count, freq_rank, first_era, etymology_summary) VALUES (8, 'café', 'café', 'noun', NULL, NULL, 250, NULL, NULL)")
                // Same tail key, different primary: cordial/fragile rhyme at TAIL tier.
                st.execute("INSERT INTO phonetics VALUES (1, 1, 0, 'AO R JH AH L', 'OR JH AH L', 'JH AH L', 'AO AH', 'AH', 'L', 'AO R')")
                st.execute("INSERT INTO phonetics VALUES (2, 2, 0, 'AE JH AH L', 'AE JH AH L', 'JH AH L', 'AE AH', 'AH', 'L', '')")
                st.execute("INSERT INTO db_meta VALUES ('word_count', '6')")
                st.execute("INSERT INTO db_meta VALUES ('schema_version', '2')")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (1, 0, 'Warm and friendly.')")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (2, 0, 'Easily broken or damaged.')")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (6, 0, 'The scent of rain on dry earth.')")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (7, 0, 'Warm and mild.')")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (8, 0, 'A coffeehouse.')")
            }
        }
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        return LexiconRepository(context, jdbcSqliteOpener())
    }

    private fun withRepo(block: (LexiconRepository) -> Unit) {
        val repo = buildRepository()
        try {
            block(repo)
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `lookupDossier is case-insensitive, does not trim, and binds the lemma`() = withRepo { repo ->
        assertEquals("cordial", repo.lookupDossier("CORDIAL")?.lemma)
        assertEquals("cordial", repo.lookupDossier("Cordial")?.lemma)
        assertNull(repo.lookupDossier(" cordial "))
        assertNull(repo.lookupDossier(""))
        assertNull(repo.lookupDossier("   "))
        assertNull(repo.lookupDossier("cordial'; DROP TABLE words;--"))
        // The injection string was a bound parameter, not SQL: the table
        // and its rows survive, and the same lookup still works after it.
        assertEquals("cordial", repo.lookupDossier("cordial")?.lemma)
        assertEquals("fragile", repo.lookupDossier("fragile")?.lemma)
    }

    @Test fun `lookupSyllableCounts handles empty, blank, duplicate, and over-chunk input`() = withRepo { repo ->
        assertTrue(repo.lookupSyllableCounts(emptyList()).isEmpty())
        assertTrue(repo.lookupSyllableCounts(listOf("", "   ")).isEmpty())
        val mixed = repo.lookupSyllableCounts(listOf("CORDIAL", "cordial", "fragile", "missing"))
        assertEquals(setOf("cordial", "fragile"), mixed.keys)
        assertEquals(2, mixed["cordial"])
        assertEquals(2, mixed["fragile"])
        assertTrue("missing" !in mixed)
        // 601 distinct words crosses the 500-word chunk boundary; the one
        // known word still resolves and nothing crashes on the chunking.
        val overChunk = (1..600).map { "word$it" } + "cordial"
        val chunked = repo.lookupSyllableCounts(overChunk)
        assertEquals(mapOf("cordial" to 2), chunked)
    }

    @Test fun `findRhymes limit 0 and negative are empty, huge limits clamp, unknown syllables are empty`() = withRepo { repo ->
        val rhymes = repo.findRhymes("cordial")
        assertEquals(listOf("fragile"), rhymes.map { it.lemma })
        assertEquals(RhymeTier.TAIL, rhymes.single().tier)
        assertTrue(repo.findRhymes("cordial", limit = 0).isEmpty())
        assertTrue(repo.findRhymes("cordial", limit = -1).isEmpty())
        assertEquals(listOf("fragile"), repo.findRhymes("cordial", limit = Int.MAX_VALUE).map { it.lemma })
        assertTrue(repo.findRhymes("cordial", syllables = 99).isEmpty())
        assertEquals(listOf("fragile"), repo.findRhymes("cordial", syllables = 2).map { it.lemma })
        assertTrue(repo.findRhymes("nonexistent").isEmpty())
        assertTrue(repo.findRhymes("").isEmpty())
    }

    @Test fun `reverseSearch guards empty queries and non-positive limits`() = withRepo { repo ->
        assertTrue(repo.reverseSearch("").isEmpty())
        assertTrue(repo.reverseSearch("   ").isEmpty())
        assertTrue(repo.reverseSearch("scent of rain", limit = 0).isEmpty())
        assertTrue(repo.reverseSearch("scent of rain", limit = -3).isEmpty())
        val warm = repo.reverseSearch("warm")
        assertTrue(warm.any { it.second == "cordial" })
        val rain = repo.reverseSearch("scent of rain")
        assertTrue(rain.any { it.second == "petrichor" })
    }

    @Test fun `reverseSearch offset pages the rank-ordered results (MC-M8)`() = withRepo { repo ->
        // "warm" ranks cordial (freq 100) ahead of balmy (freq 150).
        assertEquals(listOf("cordial"), repo.reverseSearch("warm", limit = 1).map { it.second })
        assertEquals(listOf("balmy"), repo.reverseSearch("warm", limit = 1, offset = 1).map { it.second })
        val all = repo.reverseSearch("warm")
        assertEquals(listOf("cordial", "balmy"), all.map { it.second })
        assertEquals(all, repo.reverseSearch("warm", limit = 10, offset = 0))
        assertTrue(repo.reverseSearch("warm", offset = 2).isEmpty())
        assertEquals(all, repo.reverseSearch("warm", offset = -1))
    }

    @Test fun `reverseSearch treats FTS5 operators as literals (TQ-m10)`() = withRepo { repo ->
        // "OR" as typed would return both rows under OR semantics; quoted
        // it is ANDed with the other tokens, so nothing has both.
        assertTrue(repo.reverseSearch("petrichor OR cordial").isEmpty())
        // NEAR is a literal token here, not an operator: no definition has it.
        assertTrue(repo.reverseSearch("warm NEAR friendly").isEmpty())
        // "war*" would prefix-expand to the "Warm ..." rows if the `*`
        // survived quoting; stripped, "war" matches no term.
        assertTrue(repo.reverseSearch("war*").isEmpty())
        // "^mild" would anchor to the column start if the `^` survived;
        // stripped, "mild" matches balmy.
        assertEquals(listOf("balmy"), repo.reverseSearch("^mild").map { it.second })
        // Stripping is a no-op for exact terms: "warm*" behaves as "warm".
        assertEquals(listOf("cordial", "balmy"), repo.reverseSearch("warm*").map { it.second })
        // The table survives the operator strings, and ordinary search still works.
        assertTrue(repo.reverseSearch("warm").any { it.second == "cordial" })
    }

    @Test fun `lookupDossier finds a lemma typed in decomposed NFD form (OE-m3)`() = withRepo { repo ->
        assertEquals("café", repo.lookupDossier("café")?.lemma)
        // "café" in NFD: 'e' + U+0301 combining acute — the stored
        // lemma_lower is NFC, so without composition this lookup misses.
        assertEquals("café", repo.lookupDossier("cafe\u0301")?.lemma)
        assertEquals("café", repo.lookupDossier("CAFÉ")?.lemma)
    }

    @Test fun `wordOfTheDay handles extreme epoch days via floorMod`() = withRepo { repo ->
        val pool = setOf("cordial", "fragile", "vigilant")
        assertTrue(repo.wordOfTheDay(Long.MIN_VALUE) in pool)
        assertTrue(repo.wordOfTheDay(-1L) in pool)
        assertTrue(repo.wordOfTheDay(Long.MAX_VALUE) in pool)
        assertTrue(repo.wordOfTheDay(20_001L) in pool)
    }

    @Test fun `etymology and ontology lookups return empty for unknown or negative ids`() = withRepo { repo ->
        assertTrue(repo.traceEtymology(WordId(-1)).isEmpty())
        assertTrue(repo.traceEtymology(WordId(Long.MAX_VALUE)).isEmpty())
        assertTrue(repo.findRootCousins(EtymologyNodeId(-1)).isEmpty())
        assertTrue(repo.findRootCousins(EtymologyNodeId(1), limit = 0).isEmpty())
        assertTrue(repo.findRootCousins(EtymologyNodeId(1), limit = -1).isEmpty())
        assertTrue(repo.getOntology(WordId(-1), "SYN").isEmpty())
        assertTrue(repo.getOntology(WordId(1), "SYN").isEmpty())
        assertTrue(repo.getOntology(WordId(1), "BOGUS").isEmpty())
    }
}

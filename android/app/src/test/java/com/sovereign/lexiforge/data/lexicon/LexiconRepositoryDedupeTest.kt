// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon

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

class LexiconRepositoryDedupeTest {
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

    @Test fun `findRhymes dedupes multi-POS and mixed-case lemmas preferring tier then lowercase then freq_rank`() {
        val repo = buildRepo { st ->
            // Seed word: melancholy (primary='EH L AH N K AA L IY', tail='AA L IY', tail_vowels='AA IY')
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (1, 'melancholy', 'melancholy', 'noun', 4, '1020', 46099)")
            st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES (1, 0, 'M EH1 L AH0 N K AA2 L IY0', 'EH L AH N K AA L IY', 'AA L IY', 'EH AH AA IY', 'AA IY', '', 'M')")

            // PERFECT tier rhyme (beats all TAIL rhymes even if higher freq_rank)
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (2, 'unmelancholy', 'unmelancholy', 'adj', 5, '01020', 70000)")
            st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES (2, 0, 'AH0 N M EH1 L AH0 N K AA2 L IY0', 'EH L AH N K AA L IY', 'AA L IY', 'AH EH AH AA IY', 'AA IY', '', '')")

            // Capitalized Holly has LOWER freq_rank (35000) and smaller id (10) than lowercase holly (41200, id 11):
            // lowercase 'holly' must still win at equal TAIL tier.
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (10, 'Holly', 'holly', 'name', 2, '10', 35000)")
            st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES (10, 0, 'HH AA1 L IY0', 'AA L IY', 'AA L IY', 'AA IY', 'AA IY', '', 'HH')")

            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (11, 'holly', 'holly', 'noun', 2, '10', 41200)")
            st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES (11, 0, 'HH AA1 L IY0', 'AA L IY', 'AA L IY', 'AA IY', 'AA IY', '', 'HH')")

            // Multi-POS molly (noun + verb) plus capitalized Molly -> must appear exactly once as lowercase 'molly' (id 20).
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (20, 'molly', 'molly', 'noun', 2, '10', 41300)")
            st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES (20, 0, 'M AA1 L IY0', 'AA L IY', 'AA L IY', 'AA IY', 'AA IY', '', 'M')")

            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (21, 'molly', 'molly', 'verb', 2, '10', 41300)")
            st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES (21, 0, 'M AA1 L IY0', 'AA L IY', 'AA L IY', 'AA IY', 'AA IY', '', 'M')")

            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (22, 'Molly', 'molly', 'name', 2, '10', 41300)")
            st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES (22, 0, 'M AA1 L IY0', 'AA L IY', 'AA L IY', 'AA IY', 'AA IY', '', 'M')")

            // Proper-noun-only Ali (TAIL tier) -> survives after lowercase TAIL words, ahead of SLANT words.
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (30, 'Ali', 'ali', 'name', 2, '10', 36900)")
            st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES (30, 0, 'AA1 L IY0', 'AA L IY', 'AA L IY', 'AA IY', 'AA IY', '', '')")

            // SLANT tier lowercase word
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES (40, 'body', 'body', 'noun', 2, '10', 12000)")
            st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES (40, 0, 'B AA1 D IY0', 'AA D IY', 'AA D IY', 'AA IY', 'AA IY', '', 'B')")
        }

        val rhymes = repo.findRhymes("melancholy", limit = 20)
        val lemmas = rhymes.map { it.lemma }
        val lowerSet = lemmas.map { it.lowercase(Locale.ROOT) }.toSet()

        assertEquals("Every lemma_lower must appear at most once: $lemmas", lowerSet.size, lemmas.size)
        assertEquals(listOf("unmelancholy", "holly", "molly", "Ali", "body"), lemmas)
        assertEquals(WordId(11), rhymes.first { it.lemma == "holly" }.wordId)
        assertEquals(WordId(20), rhymes.first { it.lemma == "molly" }.wordId)
        assertEquals(RhymeTier.PERFECT, rhymes[0].tier)
        assertEquals(RhymeTier.TAIL, rhymes[1].tier)
        assertEquals(RhymeTier.TAIL, rhymes[3].tier)
        assertEquals(RhymeTier.SLANT, rhymes[4].tier)
        repo.invalidate()
    }

    @Test fun `getOntology, reverseSearch, and findRootCousins dedupe by lemma_lower preferring lowercase`() {
        val repo = buildRepo { st ->
            // Source word + ontology neighbors (Sorrow name + sorrow noun + sorrow verb)
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'melancholy', 'melancholy', 'noun', 46099)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (2, 'Sorrow', 'sorrow', 'name', 1000)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (3, 'sorrow', 'sorrow', 'noun', 1100)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (4, 'sorrow', 'sorrow', 'verb', 1100)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (5, 'sadness', 'sadness', 'noun', 1800)")
            st.execute("INSERT INTO ontology_edges VALUES (1, 2, 'SYN', 'wikt')")
            st.execute("INSERT INTO ontology_edges VALUES (1, 3, 'SYN', 'wikt')")
            st.execute("INSERT INTO ontology_edges VALUES (1, 4, 'SYN', 'wikt')")
            st.execute("INSERT INTO ontology_edges VALUES (1, 5, 'SYN', 'wikt')")

            // Reverse search duplicates: capitalized Holly + lowercase holly noun + verb
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (10, 'Holly', 'holly', 'name', 35000)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (11, 'holly', 'holly', 'noun', 41200)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (12, 'holly', 'holly', 'verb', 41200)")
            st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (10, 'Holly', 'Prickly evergreen shrub with red berries.')")
            st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (11, 'holly', 'Prickly evergreen shrub with red berries.')")
            st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (12, 'holly', 'To decorate with prickly evergreen shrub.')")

            // Root cousins duplicates: Cordial (capitalized) + cordial (lowercase) under PIE *ker
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (20, 'Cordial', 'cordial', 'name', 2000)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (21, 'cordial', 'cordial', 'adj', 3400)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (100, 'ine-pro', 'Proto-Indo-European', '*ker', 'heart', NULL)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (101, 'en', 'Modern English', 'Cordial', NULL, 20)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (102, 'en', 'Modern English', 'cordial', NULL, 21)")
            st.execute("INSERT INTO etymology_edges VALUES (101, 100, 'der')")
            st.execute("INSERT INTO etymology_edges VALUES (102, 100, 'der')")
        }

        val synonyms = repo.getOntology(WordId(1), "SYN")
        assertEquals(listOf("sorrow", "sadness"), synonyms.map { it.lemma })
        assertEquals(WordId(3), synonyms.first().wordId)

        val ftsHits = repo.reverseSearch("prickly evergreen shrub", limit = 10)
        assertEquals(listOf(WordId(11) to "holly"), ftsHits)

        val cousins = repo.findRootCousins(EtymologyNodeId(100))
        assertEquals(listOf("cordial"), cousins.map { it.lemma })
        assertEquals(WordId(21), cousins.single().wordId)

        repo.invalidate()
    }

    @Test fun `lookupDossier keeps NFKC-distinct lemmas distinct (OE-m5)`() {
        // OE-m5: lookup normalisation is NFC + lowercase only
        // (normalizeLookupLemma) — NFKC is NOT adopted. The ligature
        // "ﬁsh" (U+FB01) and plain "fish" are distinct lemmas and must
        // keep resolving to their own rows; adopting NFKC would merge
        // them (the audit reports 43 such live collision pairs), so
        // adoption stays Glenn's call and this test pins the current
        // behaviour.
        val repo = buildRepo { st ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'ﬁsh', 'ﬁsh', 'noun', 100)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (2, 'fish', 'fish', 'noun', 200)")
        }
        assertEquals(WordId(1), repo.lookupDossier("ﬁsh")?.id)
        assertEquals(WordId(2), repo.lookupDossier("fish")?.id)
        repo.invalidate()
    }

    @Test fun `lookupDossier doublets resolve in both directions (PF-m9)`() {
        val repo = buildRepo { st ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'fragile', 'fragile', 'adj', 100)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (2, 'frail', 'frail', 'adj', 200)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (3, 'guard', 'guard', 'noun', 300)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (4, 'ward', 'ward', 'noun', 400)")
            // Each pair is stored once, a-arm only.
            st.execute("INSERT INTO doublet_pairs VALUES (1, 2, 'fragilis')")
            st.execute("INSERT INTO doublet_pairs VALUES (3, 4, NULL)")
        }

        // The UNION ALL rewrite serves the a-arm from the PK and the b-arm
        // from the covering-index scan, where the OR-branch scanned both.
        assertEquals(listOf("frail"), repo.lookupDossier("fragile")?.doublets)
        assertEquals(listOf("fragile"), repo.lookupDossier("frail")?.doublets)
        assertEquals(listOf("ward"), repo.lookupDossier("guard")?.doublets)
        assertEquals(listOf("guard"), repo.lookupDossier("ward")?.doublets)

        repo.invalidate()
    }

    @Test fun `findRootCousins limit truncates in SQL after dedup, default bounds at 100`() {
        val repo = buildRepo { st ->
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (200, 'ine-pro', 'Proto-Indo-European', '*ker', 'heart', NULL)")
            val lemmas = listOf("alpha" to 1000, "bravo" to 2000, "charlie" to 3000, "delta" to 4000, "echo" to 5000)
            lemmas.forEachIndexed { index, (lemma, rank) ->
                val wordId = 30L + index
                val nodeId = 201L + index
                st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES ($wordId, '$lemma', '$lemma', 'noun', $rank)")
                st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES ($nodeId, 'en', 'Modern English', '$lemma', NULL, $wordId)")
                st.execute("INSERT INTO etymology_edges VALUES ($nodeId, 200, 'der')")
            }
        }

        val all = repo.findRootCousins(EtymologyNodeId(200))
        assertEquals(listOf("alpha", "bravo", "charlie", "delta", "echo"), all.map { it.lemma })
        // PF-2 (PF-M15): LIMIT is applied after GROUP BY / ORDER BY, so the
        // limited call returns exactly the first N rows of the unbounded one.
        assertEquals(all.take(2), repo.findRootCousins(EtymologyNodeId(200), limit = 2))
        assertEquals(all.take(1), repo.findRootCousins(EtymologyNodeId(200), limit = 1))
        assertEquals(emptyList<EtymologyNode>(), repo.findRootCousins(EtymologyNodeId(200), limit = 0))

        repo.invalidate()
    }

    @Test fun `slow-query tripwire fires for hot queries over the threshold`() {
        val repo = buildRepo { st ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'melancholy', 'melancholy', 'noun', 46099)")
        }
        // Threshold 0 makes the seam deterministic: every timed query fires,
        // so the test asserts the wiring, not wall-clock slowness.
        val seen = mutableListOf<Pair<String, Long>>()
        repo.slowQueryThresholdMs = 0L
        repo.onSlowQuery = { label, elapsedMs -> seen += label to elapsedMs }
        repo.wordOfTheDay()
        assertEquals(listOf("wordOfTheDay"), seen.map { it.first })
        assertTrue(seen.single().second >= 0L)

        // Default threshold: the tiny fixture query stays silent.
        seen.clear()
        repo.slowQueryThresholdMs = LexiconRepository.SLOW_QUERY_THRESHOLD_MS
        repo.wordOfTheDay()
        assertTrue(seen.isEmpty())

        repo.invalidate()
    }

    @Test fun `traceEtymology returns the ancestor chain keyed by depth with glosses and no word node`() {
        val repo = buildRepo { st ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'melancholy', 'melancholy', 'noun', 46099)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (100, 'en', 'Modern English', 'melancholy', NULL, 1)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (101, 'enm', 'Middle English', 'melancolie', 'black bile', NULL)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (102, 'fro', 'Old French', 'melancolie', NULL, NULL)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (103, 'grc', 'Ancient Greek', 'melankholia', 'black bile', NULL)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (104, 'ine-pro', 'Proto-Indo-European', '*mel-', 'black, dark', NULL)")
            st.execute("INSERT INTO etymology_edges VALUES (100, 101, 'der')")
            st.execute("INSERT INTO etymology_edges VALUES (101, 102, 'der')")
            st.execute("INSERT INTO etymology_edges VALUES (102, 103, 'der')")
            st.execute("INSERT INTO etymology_edges VALUES (103, 104, 'der')")
        }

        val chain = repo.traceEtymology(WordId(1))
        assertEquals(4, chain.size)
        // The recursive CTE has no ORDER BY, so key on depth instead of asserting row order.
        val byDepth = chain.associateBy { it.depth }
        assertEquals(listOf(101L, 102L, 103L, 104L).map { EtymologyNodeId(it) }, (1..4).map { byDepth.getValue(it).id })
        assertEquals(listOf("melancolie", "melancolie", "melankholia", "*mel-"), (1..4).map { byDepth.getValue(it).lemma })
        assertEquals(listOf("enm", "fro", "grc", "ine-pro"), (1..4).map { byDepth.getValue(it).langCode })
        assertEquals("der", byDepth.getValue(1).relType)
        assertEquals("black bile", byDepth.getValue(1).gloss)
        assertNull(byDepth.getValue(2).gloss)
        assertEquals("black, dark", byDepth.getValue(4).gloss)
        assertTrue(chain.all { it.wordId == null })
        assertTrue(chain.none { it.id == EtymologyNodeId(100) })

        assertEquals(emptyList<EtymologyNode>(), repo.traceEtymology(WordId(999)))
        repo.invalidate()
    }

    @Test fun `traceEtymology caps the lineage at depth 10`() {
        val repo = buildRepo { st ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'deep', 'deep', 'noun', 100)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (100, 'en', 'Modern English', 'deep', NULL, 1)")
            for (i in 1..12) {
                st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (${100 + i}, 'x', 'Era $i', 'node$i', NULL, NULL)")
                st.execute("INSERT INTO etymology_edges VALUES (${99 + i}, ${100 + i}, 'der')")
            }
        }

        val chain = repo.traceEtymology(WordId(1))
        assertEquals(10, chain.size)
        assertEquals((1..10).toSet(), chain.map { it.depth }.toSet())
        assertEquals((101L..110L).map(::EtymologyNodeId).toSet(), chain.map { it.id }.toSet())
        repo.invalidate()
    }

    @Test fun `traceEtymology returns an 8-hop lineage the book depth of 3 would truncate`() {
        // KG-P1: maxDepth stays 10, not the book's < 3 — etymology chains run
        // word -> ... -> PIE. An 8-hop chain must survive intact.
        val repo = buildRepo { st ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'deep', 'deep', 'noun', 100)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (100, 'en', 'Modern English', 'deep', NULL, 1)")
            for (i in 1..8) {
                st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (${100 + i}, 'x', 'Era $i', 'node$i', NULL, NULL)")
                st.execute("INSERT INTO etymology_edges VALUES (${99 + i}, ${100 + i}, 'der')")
            }
        }

        val chain = repo.traceEtymology(WordId(1))
        assertEquals(8, chain.size)
        assertEquals((1..8).toSet(), chain.map { it.depth }.toSet())
        assertEquals((101L..108L).map(::EtymologyNodeId).toSet(), chain.map { it.id }.toSet())
        repo.invalidate()
    }

    @Test fun `cyclic etymology edges terminate with each node once in both CTEs`() {
        // KG-P1: a -> b -> a must not re-walk. traceEtymology walks up from
        // the word node; findRootCousins walks down from the root node.
        val repo = buildRepo { st ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'loop', 'loop', 'noun', 100)")
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (2, 'loopy', 'loopy', 'noun', 200)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (100, 'en', 'Modern English', 'loop', NULL, 1)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (101, 'x', 'Era', 'node101', NULL, NULL)")
            st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (102, 'en', 'Modern English', 'loopy', NULL, 2)")
            // Cycle: 100 -> 101 -> 102 -> 100.
            st.execute("INSERT INTO etymology_edges VALUES (100, 101, 'der')")
            st.execute("INSERT INTO etymology_edges VALUES (101, 102, 'der')")
            st.execute("INSERT INTO etymology_edges VALUES (102, 100, 'der')")
        }

        val chain = repo.traceEtymology(WordId(1))
        // The guard blocks the re-walk to 100: 101 @ depth 1, 102 @ depth 2,
        // and the (102 -> 100) edge is refused because 100 is already in path.
        assertEquals(listOf(101L, 102L).map { EtymologyNodeId(it) }, chain.sortedBy { it.depth }.map { it.id })
        assertEquals(2, chain.map { it.id }.toSet().size)

        // Downward from the root of the same cycle: 102 carries word 2, 101
        // carries no word (excluded); the (100 -> 101) step is refused
        // because 100 is already in path, so 101's wordless node is the end.
        val cousins = repo.findRootCousins(EtymologyNodeId(100))
        assertEquals(listOf(EtymologyNodeId(102)), cousins.map { it.id })
        assertEquals(setOf(WordId(2)), cousins.map { it.wordId }.toSet())
        assertEquals(1, cousins.size)
        assertEquals(listOf("loopy"), cousins.map { it.lemma })

        // The limit applies after dedup: 1 row max, no matter the cycle.
        assertEquals(1, repo.findRootCousins(EtymologyNodeId(100), limit = 1).size)
        repo.invalidate()
    }

    // P7: invalidate() bumps the generation exactly when it discards
    // cached state — once after a query opened the handle, and not again
    // for a second invalidate() with nothing cached (the SettingsSheet
    // post-Done call after replaceDatabase already dropped the handle).
    @Test fun `invalidate bumps generation once per discarded handle`() {
        val repo = buildRepo { }
        assertEquals(0L, repo.generation.value)
        repo.invalidate()
        assertEquals(0L, repo.generation.value)
        repo.getOntology(WordId(1), "SYN")
        repo.invalidate()
        assertEquals(1L, repo.generation.value)
        repo.invalidate()
        assertEquals(1L, repo.generation.value)
    }
}

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.sql.DriverManager
import java.sql.Statement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * L3 (backlinks): JVM tests for [LexiconRepository]'s backlink
 * queries. The harness is the [LexiconRepositoryBoundaryTest] JDBC
 * pattern (real SQLite file, mocked [LexiconDatabase] delegating to
 * it), seeded with [LexiconTestFixtures] builders.
 *
 * Fixture (word ids):
 * - 1 cordial (adj) — the target word W. 6 cordial (noun) — same
 *   lemma, other POS. 2 warm, 3 hearty, 5 amiable link to W by
 *   ontology (SYN / HYPER+SYN / SYN); 7 genial links to the noun
 *   spelling (SYN -> 6), i.e. to W only via alias expansion.
 * - 4 friendly and 12 cordially mention "cordial" in their
 *   definitions without linking to it (unlinked mentions); 5 amiable
 *   and 18 cordialness mention it AND link to it (linked only).
 * - Self-edges: 1 -> 1 (SYN) and 6 -> 1 (SYN, same-lemma id) — both
 *   must stay out of the backlink list.
 * - Etymology: node 20 (cordial, word 1) <- node 23 (cordialness,
 *   word 18, 'der'); node 21 (cordially, word 12) -> node 22 (heart,
 *   word 13, 'inh'), so 12's ancestor is 13. Ontology: 13 -> 14
 *   (DERIVED) and 14 -> 12 (DERIVED) close the cycle 12 -> 13 -> 14
 *   -> 12. Doublets: (1, 15 cardiac) and (16 frail, 17 fragile).
 *
 * Acceptance criteria covered here: 1 (exact set, no self),
 * 2 (SYN alias), 3 (unlinked/linked disjointness), 5 (include /
 * exclude semantics, pure function + query), 6 (ancestor
 * inheritance), 7 (A -> B -> C exclusion-pruning), 10 (timing on a
 * larger fixture lexicon). Criteria 4, 8 and 9 live in the ViewModel
 * and Room tests; criterion 11 is inspection (the backlink SQL in
 * [LexiconRepository] contains no `lexicon_fts` / MATCH — backlinks
 * are an inverse join, never a text scan).
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryBacklinksTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun openJdbcDatabase(file: File): LexiconDatabase {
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
        return db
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

    /** The schema subset the backlink queries touch (same DDL as LexiconRepositoryBoundaryTest). */
    private fun createLexiconSchema(st: Statement) {
        st.execute("CREATE TABLE db_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        st.execute("CREATE TABLE words (id INTEGER PRIMARY KEY, lemma TEXT NOT NULL, lemma_lower TEXT NOT NULL, pos TEXT NOT NULL, ipa TEXT, syllable_text TEXT, syllable_count INTEGER, stress_pattern TEXT, freq_rank INTEGER NOT NULL DEFAULT 80000, first_era TEXT, etymology_summary TEXT, UNIQUE(lemma_lower, pos))")
        st.execute("CREATE TABLE senses (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), sense_order INTEGER NOT NULL, definition TEXT NOT NULL, tags TEXT, example TEXT)")
        st.execute("CREATE TABLE phonetics (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), pron_variant INTEGER NOT NULL DEFAULT 0, arpabet TEXT NOT NULL, rhyme_key_primary TEXT NOT NULL, rhyme_key_tail TEXT NOT NULL, vowel_skeleton TEXT NOT NULL, tail_vowels TEXT NOT NULL, consonant_tail TEXT NOT NULL, onset TEXT NOT NULL)")
        st.execute("CREATE TABLE ontology_edges (src_word_id INTEGER NOT NULL REFERENCES words(id), dst_word_id INTEGER NOT NULL REFERENCES words(id), rel_type TEXT NOT NULL, source TEXT NOT NULL, PRIMARY KEY (src_word_id, dst_word_id, rel_type))")
        st.execute("CREATE TABLE morphemes (id INTEGER PRIMARY KEY, form TEXT NOT NULL, kind TEXT NOT NULL, origin_lang TEXT, meaning TEXT, UNIQUE(form, kind))")
        st.execute("CREATE TABLE word_morphemes (word_id INTEGER NOT NULL REFERENCES words(id), morpheme_id INTEGER NOT NULL REFERENCES morphemes(id), position INTEGER NOT NULL, PRIMARY KEY (word_id, morpheme_id, position))")
        st.execute("CREATE TABLE doublet_pairs (word_id_a INTEGER NOT NULL REFERENCES words(id), word_id_b INTEGER NOT NULL REFERENCES words(id), shared_root_hint TEXT, PRIMARY KEY (word_id_a, word_id_b))")
        st.execute("CREATE TABLE pie_roots (id INTEGER PRIMARY KEY, root_lemma TEXT NOT NULL UNIQUE, core_meaning TEXT NOT NULL, notes TEXT, etym_node_id INTEGER REFERENCES etymology_nodes(id))")
        st.execute("CREATE TABLE etymology_nodes (id INTEGER PRIMARY KEY, lang_code TEXT NOT NULL, era_label TEXT NOT NULL DEFAULT 'Historical', lemma TEXT NOT NULL, gloss TEXT, word_id INTEGER REFERENCES words(id), UNIQUE(lang_code, lemma))")
        st.execute("CREATE TABLE etymology_edges (child_id INTEGER NOT NULL REFERENCES etymology_nodes(id), parent_id INTEGER NOT NULL REFERENCES etymology_nodes(id), rel_type TEXT NOT NULL, PRIMARY KEY (child_id, parent_id, rel_type))")
        st.execute("CREATE VIRTUAL TABLE lexicon_fts USING fts5(word_id UNINDEXED, lemma, definitions, tokenize = 'porter unicode61')")
    }

    private fun seedBacklinksFixture(st: Statement) {
        makeWord(st, 1, "cordial", "adj", 100)
        makeWord(st, 2, "warm", "adj", 200)
        makeWord(st, 3, "hearty", "adj", 300)
        makeWord(st, 4, "friendly", "adj", 400)
        makeWord(st, 5, "amiable", "adj", 500)
        makeWord(st, 6, "cordial", "noun", 150)
        makeWord(st, 7, "genial", "adj", 600)
        makeWord(st, 12, "cordially", "adv", 700)
        makeWord(st, 13, "heart", "noun", 800)
        makeWord(st, 14, "core", "noun", 900)
        makeWord(st, 15, "cardiac", "adj", 1000)
        makeWord(st, 16, "frail", "adj", 1100)
        makeWord(st, 17, "fragile", "adj", 1200)
        makeWord(st, 18, "cordialness", "noun", 1300)

        makeFtsEntry(st, 1, "cordial", "Warm and friendly.")
        makeFtsEntry(st, 2, "warm", "Having a pleasant temperature.")
        makeFtsEntry(st, 3, "hearty", "Warm and enthusiastic.")
        makeFtsEntry(st, 4, "friendly", "Showing cordial kindness to others.")
        makeFtsEntry(st, 5, "amiable", "Having a cordial and pleasant manner.")
        makeFtsEntry(st, 6, "cordial", "A heartfelt liqueur.")
        makeFtsEntry(st, 7, "genial", "Friendly and cheerful.")
        makeFtsEntry(st, 12, "cordially", "In a cordial manner.")
        makeFtsEntry(st, 13, "heart", "The organ that pumps blood.")
        makeFtsEntry(st, 14, "core", "The central part.")
        makeFtsEntry(st, 15, "cardiac", "Relating to the heart.")
        makeFtsEntry(st, 16, "frail", "Easily broken.")
        makeFtsEntry(st, 17, "fragile", "Easily broken or damaged.")
        makeFtsEntry(st, 18, "cordialness", "The quality of being cordial.")

        // Self-edges: the word referring to itself, directly and via its
        // other-POS spelling. Neither may appear as a backlink referrer.
        makeOntologyEdge(st, 1, 1, "SYN")
        makeOntologyEdge(st, 6, 1, "SYN")
        makeOntologyEdge(st, 2, 1, "SYN")
        // Hearty links twice (HYPER + SYN): edgeCount 2, and the
        // rel_type tie (1-1) breaks to HYPER alphabetically.
        makeOntologyEdge(st, 3, 1, "HYPER")
        makeOntologyEdge(st, 3, 1, "SYN")
        makeOntologyEdge(st, 5, 1, "SYN")
        // Genial links to the noun spelling only: a backlink to W
        // purely through alias expansion.
        makeOntologyEdge(st, 7, 6, "SYN")
        makeOntologyEdge(st, 13, 14, "DERIVED")
        makeOntologyEdge(st, 14, 12, "DERIVED")

        makeEtymologyNode(st, 20, "en", "Modern", "cordial", "Of the heart.", 1)
        makeEtymologyNode(st, 21, "en", "Modern", "cordially", null, 12)
        makeEtymologyNode(st, 22, "en", "Modern", "heart", null, 13)
        makeEtymologyNode(st, 23, "en", "Modern", "cordialness", null, 18)
        makeEtymologyEdge(st, 21, 22, "inh")
        makeEtymologyEdge(st, 23, 20, "der")

        makeDoubletPair(st, 1, 15, null)
        makeDoubletPair(st, 16, 17, "frag-")

        st.execute("INSERT INTO db_meta VALUES ('word_count', '14')")
        st.execute("INSERT INTO db_meta VALUES ('schema_version', '2')")
    }

    private fun buildRepository(): LexiconRepository {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                createLexiconSchema(st)
                seedBacklinksFixture(st)
            }
        }
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        return LexiconRepository(context) { file -> openJdbcDatabase(file) }
    }

    /**
     * A larger fixture lexicon for the criterion-10 timing test: word 1
     * ('anchor') with 799 SYN referrers. Seeded in one transaction so
     * the fixture build itself stays fast.
     */
    private fun buildLargeRepository(wordCount: Int = 800): LexiconRepository {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
            conn.autoCommit = false
            conn.createStatement().use { st ->
                createLexiconSchema(st)
                makeWord(st, 1, "anchor", "adj", 100)
                makeFtsEntry(st, 1, "anchor", "A fixed point.")
                for (i in 2..wordCount) {
                    makeWord(st, i, "word$i", "adj", 100 + i)
                    makeFtsEntry(st, i, "word$i", "Definition number $i.")
                    makeOntologyEdge(st, i, 1, "SYN")
                }
                st.execute("INSERT INTO db_meta VALUES ('word_count', '$wordCount')")
                st.execute("INSERT INTO db_meta VALUES ('schema_version', '2')")
            }
            conn.commit()
        }
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        return LexiconRepository(context) { file -> openJdbcDatabase(file) }
    }

    private fun withRepo(block: (LexiconRepository) -> Unit) {
        val repo = buildRepository()
        try {
            block(repo)
        } finally {
            repo.invalidate()
        }
    }

    private fun withLargeRepo(block: (LexiconRepository) -> Unit) {
        val repo = buildLargeRepository()
        try {
            block(repo)
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `resolveBacklinkTargetIds expands same-lemma ids and SYN neighbours`() = withRepo { repo ->
        assertEquals(
            setOf(WordId(1), WordId(2), WordId(3), WordId(5), WordId(6)),
            repo.resolveBacklinkTargetIds(WordId(1)),
        )
        // The noun spelling resolves through its own SYN neighbourhood:
        // same-lemma {1, 6} plus genial, which links to it.
        assertEquals(
            setOf(WordId(1), WordId(6), WordId(7)),
            repo.resolveBacklinkTargetIds(WordId(6)),
        )
        assertTrue(repo.resolveBacklinkTargetIds(WordId(9999)).isEmpty())
    }

    @Test fun `getBacklinks lists exactly the referrers with no self and no same-lemma id`() = withRepo { repo ->
        // Criterion 1: exactly the six referrers — ontology (warm,
        // hearty, amiable), alias-target (genial -> noun spelling),
        // etymology (cordialness, child of cordial's node), doublet
        // (cardiac). The self-edge (1 -> 1) and the same-lemma edge
        // (6 -> 1) are excluded. Ordered by edgeCount DESC, lemma ASC.
        assertEquals(
            listOf(
                BacklinkReferrer(WordId(3), "hearty", "HYPER", 2),
                BacklinkReferrer(WordId(5), "amiable", "SYN", 1),
                BacklinkReferrer(WordId(15), "cardiac", "DOUBLET", 1),
                BacklinkReferrer(WordId(18), "cordialness", "der", 1),
                BacklinkReferrer(WordId(7), "genial", "SYN", 1),
                BacklinkReferrer(WordId(2), "warm", "SYN", 1),
            ),
            repo.getBacklinks(WordId(1)),
        )
        // A word with no incoming edges has no backlinks.
        assertTrue(repo.getBacklinks(WordId(4)).isEmpty())
    }

    @Test fun `getBacklinks honours excludedWordIds`() = withRepo { repo ->
        val withoutWarm = repo.getBacklinks(WordId(1), excludedWordIds = setOf(WordId(2)))
        assertEquals(5, withoutWarm.size)
        assertTrue(withoutWarm.none { it.wordId == WordId(2) })
        val withoutHearty = repo.getBacklinks(WordId(1), excludedWordIds = setOf(WordId(3)))
        assertEquals(5, withoutHearty.size)
        assertTrue(withoutHearty.none { it.wordId == WordId(3) })
    }

    @Test fun `getBacklinkCount counts distinct referrers`() = withRepo { repo ->
        assertEquals(6, repo.getBacklinkCount(WordId(1)))
        assertEquals(1, repo.getBacklinkCount(WordId(12)))
        assertEquals(0, repo.getBacklinkCount(WordId(4)))
        assertEquals(0, repo.getBacklinkCount(WordId(9999)))
    }

    @Test fun `getUnlinkedMentions lists only plain-text mentions and stays disjoint from backlinks`() = withRepo { repo ->
        // Criterion 3: 'friendly' and 'cordially' mention "cordial" in
        // prose without linking to it. 'amiable' and 'cordialness'
        // mention it too, but they already link (ontology / etymology)
        // so they are backlinks, never mentions.
        val mentions = repo.getUnlinkedMentions(WordId(1), "cordial")
        assertEquals(setOf(WordId(4), WordId(12)), mentions.map { it.sourceWordId }.toSet())
        assertEquals(setOf("friendly", "cordially"), mentions.map { it.sourceLemma }.toSet())
        assertTrue(mentions.all { it.snippet.contains("<b>cordial</b>") })
        val backlinkIds = repo.getBacklinks(WordId(1)).map { it.wordId }.toSet()
        assertTrue(mentions.none { it.sourceWordId in backlinkIds })
        // The FTS match is case-insensitive: the same set for an
        // uppercase lemma.
        assertEquals(
            mentions.map { it.sourceWordId }.toSet(),
            repo.getUnlinkedMentions(WordId(1), "CORDIAL").map { it.sourceWordId }.toSet(),
        )
    }

    @Test fun `getUnlinkedMentions honours excludedWordIds and blank lemmas`() = withRepo { repo ->
        val withoutFriendly = repo.getUnlinkedMentions(
            WordId(1), "cordial", excludedWordIds = setOf(WordId(4)),
        )
        assertEquals(listOf(WordId(12)), withoutFriendly.map { it.sourceWordId })
        assertTrue(
            repo.getUnlinkedMentions(
                WordId(1), "cordial", excludedWordIds = setOf(WordId(4), WordId(12)),
            ).isEmpty(),
        )
        assertTrue(repo.getUnlinkedMentions(WordId(1), "").isEmpty())
        assertTrue(repo.getUnlinkedMentions(WordId(1), "   ").isEmpty())
    }

    @Test fun `matchesBacklinkFilter include is AND and exclude is NONE`() {
        // Criterion 5, pure function, no database.
        val refs = setOf(WordId(13), WordId(14))
        assertTrue(matchesBacklinkFilter(refs, include = setOf(WordId(13)), exclude = emptySet()))
        assertTrue(matchesBacklinkFilter(refs, include = setOf(WordId(13), WordId(14)), exclude = emptySet()))
        assertFalse(matchesBacklinkFilter(refs, include = setOf(WordId(13), WordId(99)), exclude = emptySet()))
        assertFalse(matchesBacklinkFilter(refs, include = emptySet(), exclude = setOf(WordId(13))))
        assertTrue(matchesBacklinkFilter(refs, include = emptySet(), exclude = setOf(WordId(99))))
        assertTrue(matchesBacklinkFilter(refs, include = emptySet(), exclude = emptySet()))
        // Exclude wins even when the include term is present.
        assertFalse(matchesBacklinkFilter(refs, include = setOf(WordId(14)), exclude = setOf(WordId(13))))
    }

    @Test fun `getEffectiveReferences inherits etymology ancestors`() = withRepo { repo ->
        // Criterion 6: 'cordially' (12) has no ontology out-edges of
        // its own; its node derives from the 'heart' (13) node, so 13
        // is an effective reference, and 13's own reference 14 comes
        // along transitively.
        val refs = repo.getEffectiveReferences(WordId(12))
        assertEquals(setOf(WordId(13), WordId(14)), refs)
        assertTrue(matchesBacklinkFilter(refs, include = setOf(WordId(13)), exclude = emptySet()))
        assertFalse(matchesBacklinkFilter(refs, include = setOf(WordId(99)), exclude = emptySet()))
    }

    @Test fun `getEffectiveReferences prunes excluded branches`() = withRepo { repo ->
        // Criterion 7: A -> B -> C with B excluded (12 -etym-> 13
        // -ont-> 14). C is never reached, so include {C} fails.
        val pruned = repo.getEffectiveReferences(WordId(12), excludedWordIds = setOf(WordId(13)))
        assertTrue(pruned.isEmpty())
        assertFalse(matchesBacklinkFilter(pruned, include = setOf(WordId(14)), exclude = setOf(WordId(13))))
    }

    @Test fun `getEffectiveReferences is transitive and cycle-safe`() = withRepo { repo ->
        // 13 -> 14 -> 12 -> (etymology parent) 13: the cycle terminates
        // via the visited set, and the root is never its own reference.
        assertEquals(setOf(WordId(12), WordId(14)), repo.getEffectiveReferences(WordId(13)))
        assertEquals(setOf(WordId(13), WordId(14)), repo.getEffectiveReferences(WordId(12)))
        // The cycle also makes 'core' (14) a referrer of 'cordially' (12).
        assertEquals(
            listOf(BacklinkReferrer(WordId(14), "core", "DERIVED", 1)),
            repo.getBacklinks(WordId(12)),
        )
        // 'cordial' (1) reaches only its doublet partner; the self-edge
        // is skipped.
        assertEquals(setOf(WordId(15)), repo.getEffectiveReferences(WordId(1)))
    }

    @Test fun `doublet backlinks are symmetric`() = withRepo { repo ->
        assertEquals(
            listOf(BacklinkReferrer(WordId(16), "frail", "DOUBLET", 1)),
            repo.getBacklinks(WordId(17)),
        )
        assertEquals(
            listOf(BacklinkReferrer(WordId(17), "fragile", "DOUBLET", 1)),
            repo.getBacklinks(WordId(16)),
        )
    }

    @Test fun `backlink query completes under the bound on a larger fixture lexicon`() = withLargeRepo { repo ->
        // Criterion 10: 799 referrers into one word. The list is capped
        // at 40 (all edgeCounts 1, so the order is lemma ASC) and the
        // query — an inverse join, never a text scan — completes well
        // under the 5 s bound on the JVM fixture harness.
        val start = System.nanoTime()
        val backlinks = repo.getBacklinks(WordId(1))
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertEquals(40, backlinks.size)
        assertTrue(backlinks.all { it.edgeCount == 1 })
        assertEquals(backlinks.map { it.lemma }, backlinks.map { it.lemma }.sorted())
        assertEquals("word10", backlinks.first().lemma)
        assertTrue("getBacklinks took ${elapsedMs}ms", elapsedMs < 5_000)
        assertEquals(799, repo.getBacklinkCount(WordId(1)))
    }

    @Test fun `backlink functions return empty for unknown ids`() = withRepo { repo ->
        val unknown = WordId(9999)
        assertTrue(repo.resolveBacklinkTargetIds(unknown).isEmpty())
        assertTrue(repo.getBacklinks(unknown).isEmpty())
        assertEquals(0, repo.getBacklinkCount(unknown))
        assertTrue(repo.getUnlinkedMentions(unknown, "cordial").isEmpty())
        assertTrue(repo.getEffectiveReferences(unknown).isEmpty())
    }
}

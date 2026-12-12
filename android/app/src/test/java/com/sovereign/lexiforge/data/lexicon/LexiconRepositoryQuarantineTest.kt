// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import android.content.Context
import android.content.res.AssetManager
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileInputStream
import java.sql.DriverManager

/**
 * Covers SW-J1/SW-k1 (quarantine honesty) in [LexiconRepository.ensureOpen]:
 * retry-once before condemning a file, the `PRAGMA quick_check` probe on the
 * retry open, the quarantine notice, and the `lexicon.db.bad` lifecycle
 * (deleted when a fresh download installs). Uses the same JDBC-backed lexicon
 * query boundary as LexiconRepositoryValidationTest.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryQuarantineTest {
    @get:Rule val temporary = TemporaryFolder()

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

    /** Plain JDBC opener: every open succeeds against the file on disk. */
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

    /**
     * Counting opener: the first [failOpens] opens throw (transient failure),
     * the next open returns [retryDb] when non-null (a handle whose
     * `quick_check` fails), and every later open uses the JDBC opener.
     * [openAttempts] records how many opens were attempted.
     */
    private fun countingOpener(
        failOpens: Int,
        retryDb: LexiconDatabase? = null,
        openAttempts: MutableList<Int>,
    ): (File) -> LexiconDatabase {
        val jdbc = jdbcSqliteOpener()
        var attempts = 0
        return { file ->
            attempts += 1
            openAttempts += attempts
            when {
                attempts <= failOpens -> error("Simulated transient open failure #$attempts")
                attempts == failOpens + 1 && retryDb != null -> retryDb
                else -> jdbc(file)
            }
        }
    }

    /**
     * Builds a small but valid shipped-shaped DB that passes the full
     * [LexiconRepository.validateOpenDatabase] gate: 10 words, every word
     * with a sense, a phonetics row, syllable_text, and an FTS row; one
     * pie_roots row linked to a glossed ine-pro node.
     */
    private fun buildValidDb(file: File, wordCount: Int = 10) {
        file.delete()
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { conn ->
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
                st.execute("INSERT INTO db_meta VALUES ('schema_version', '2')")
                st.execute("INSERT INTO db_meta VALUES ('word_count', '$wordCount')")
                for (i in 1..wordCount) {
                    st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, freq_rank, etymology_summary) VALUES ($i, 'word$i', 'word$i', 'noun', 'word·$i', ${i * 1000}, 'From word$i.')")
                    st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES ($i, 0, 'Sense of word$i.')")
                    st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES ($i, 0, 'W ER1 D', 'ER D', 'D', 'ER', 'ER', 'D', 'W')")
                    st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES ($i, 'word$i', 'Sense of word$i.')")
                }
                st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (100, 'ine-pro', 'Proto-Indo-European', '*weg-', 'to be awake', NULL)")
                st.execute("INSERT INTO pie_roots (root_lemma, core_meaning, etym_node_id) VALUES ('*weg-', 'to be awake', 100)")
            }
        }
    }

/** Repository with the quarantine retry delay zeroed so tests cost no wall time. */
    private fun repository(context: Context, opener: (File) -> LexiconDatabase): LexiconRepository =
        LexiconRepository(context, opener).also { it.quarantineRetryDelayMs = 0L }

    /** Context whose filesDir is [filesDir] and whose bundled asset is [seedFile]. */
    private fun contextWithSeed(filesDir: File, seedFile: File): Context {
        val context = mockk<Context>()
        every { context.filesDir } returns filesDir
        val assets = mockk<AssetManager>()
        every { context.assets } returns assets
        every { assets.open("lexicon.db") } answers { FileInputStream(seedFile) }
        return context
    }

    @Test fun `transient open failure is retried and nothing is quarantined`() {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        buildValidDb(dbFile)
        val attempts = mutableListOf<Int>()
        val repository = repository(
            contextWithSeed(filesDir, File(filesDir, "seed.db").also { buildValidDb(it) }),
            countingOpener(failOpens = 1, openAttempts = attempts),
        )
        try {
            assertTrue(repository.isReady())
            // First open failed, retry opened: two attempts, no quarantine.
            assertEquals(listOf(1, 2), attempts)
            assertFalse(File(filesDir, "lexicon.db.bad").exists())
            assertNull(repository.peekQuarantineNotice())
        } finally {
            repository.invalidate()
        }
    }

    @Test fun `two open failures quarantine the file, arm the notice, and restore the seed`() {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        buildValidDb(dbFile)
        val originalBytes = dbFile.readBytes()
        val seedFile = File(filesDir, "seed.db").also { buildValidDb(it) }
        val attempts = mutableListOf<Int>()
        val repository = repository(
            contextWithSeed(filesDir, seedFile),
            countingOpener(failOpens = 2, openAttempts = attempts),
        )
        try {
            assertTrue(repository.isReady())
            // First open + retry both failed; the seed install opened twice more.
            assertEquals(listOf(1, 2, 3, 4), attempts)
            val badFile = File(filesDir, "lexicon.db.bad")
            assertTrue(badFile.exists())
            assertEquals(originalBytes.toList(), badFile.readBytes().toList())
            val notice = repository.peekQuarantineNotice()
            assertNotNull(notice)
            assertTrue(notice!!.reason.contains("could not be opened"))
            assertEquals(originalBytes.size.toLong(), notice.quarantinedBytes)
            val message = notice.userMessage()
            assertTrue(message.contains("could not be opened"))
            assertTrue(message.contains("set aside"))
            assertTrue(message.contains("starter lexicon was restored"))
            // The starter seed is what is served now.
            assertEquals("10", repository.readMeta()["word_count"])
        } finally {
            repository.invalidate()
        }
    }

    @Test fun `quarantine drops the cached token index built from the old DB`() {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        buildValidDb(dbFile)
        val seedFile = File(filesDir, "seed.db").also { buildValidDb(it) }
        val attempts = mutableListOf<Int>()
        val repository = repository(
            contextWithSeed(filesDir, seedFile),
            countingOpener(failOpens = 2, openAttempts = attempts),
        )
        try {
            // Seed a stale snapshot as a long-lived process would hold after
            // serving queries from the installed DB (the field is private;
            // reflection is the only way to stage this without going through
            // a successful open first, which would consume the failure count).
            val sentinel = SortedTokenIndex(listOf(SortedTokenEntry("sentinel", "sentinel")), "test-rules")
            val field = LexiconRepository::class.java.getDeclaredField("cachedTokenIndex")
            field.isAccessible = true
            field.set(repository, sentinel)
            assertSame(sentinel, repository.tokenIndex())

            assertTrue(repository.isReady())

            // Quarantine + seed reinstall must drop the stale snapshot; the
            // rebuilt index reflects the restored seed (10 distinct tokens).
            assertNotSame(sentinel, repository.tokenIndex())
            assertEquals(10, repository.tokenIndex().size)
        } finally {
            repository.invalidate()
        }
    }

    @Test fun `retry open succeeds but integrity check fails quarantines the file`() {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        buildValidDb(dbFile)
        val seedFile = File(filesDir, "seed.db").also { buildValidDb(it) }
        val corruptDb = mockk<LexiconDatabase>(relaxed = true)
        every { corruptDb.isOpen } returns true
        every { corruptDb.rawQuery("PRAGMA quick_check", null) } answers {
            materializedCursor(listOf(arrayOf("*** in database main ***")))
        }
        val attempts = mutableListOf<Int>()
        val repository = repository(
            contextWithSeed(filesDir, seedFile),
            countingOpener(failOpens = 1, retryDb = corruptDb, openAttempts = attempts),
        )
        try {
            assertTrue(repository.isReady())
            assertTrue(File(filesDir, "lexicon.db.bad").exists())
            val notice = repository.peekQuarantineNotice()
            assertNotNull(notice)
            assertTrue(notice!!.reason.contains("integrity check"))
            assertTrue(notice.userMessage().contains("integrity check"))
        } finally {
            repository.invalidate()
        }
    }

    @Test fun `quarantined file is deleted and the notice cleared when a fresh download installs`() {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        buildValidDb(dbFile)
        val seedFile = File(filesDir, "seed.db").also { buildValidDb(it) }
        val attempts = mutableListOf<Int>()
        val repository = repository(
            contextWithSeed(filesDir, seedFile),
            countingOpener(failOpens = 2, openAttempts = attempts),
        )
        try {
            assertTrue(repository.isReady())
            assertTrue(File(filesDir, "lexicon.db.bad").exists())
            assertNotNull(repository.peekQuarantineNotice())
            // A fresh download installs a new lexicon (word_count 10 here,
            // standing in for the downloaded tier).
            val candidate = File(filesDir, "candidate.db").also { buildValidDb(it) }
            repository.replaceDatabase(candidate)
            assertFalse(File(filesDir, "lexicon.db.bad").exists())
            assertNull(repository.peekQuarantineNotice())
            assertEquals("10", repository.readMeta()["word_count"])
        } finally {
            repository.invalidate()
        }
    }

    @Test fun `stale quarantined file re-arms the notice on the next open`() {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        buildValidDb(dbFile)
        val badFile = File(filesDir, "lexicon.db.bad")
        badFile.writeBytes(ByteArray(12 * 1_048_576))
        val context = mockk<Context>()
        every { context.filesDir } returns filesDir
        val repository = repository(context, jdbcSqliteOpener())
        try {
            assertTrue(repository.isReady())
            val notice = repository.peekQuarantineNotice()
            assertNotNull(notice)
            assertTrue(notice!!.reason.contains("earlier launch"))
            assertEquals(badFile.length(), notice.quarantinedBytes)
            assertTrue(notice.userMessage().contains("12 MB set aside"))
            repository.clearQuarantineNotice()
            assertNull(repository.peekQuarantineNotice())
        } finally {
            repository.invalidate()
        }
    }

    @Test fun `delete affordance removes the quarantined copy and clears the notice`() {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        buildValidDb(dbFile)
        val seedFile = File(filesDir, "seed.db").also { buildValidDb(it) }
        val attempts = mutableListOf<Int>()
        val repository = repository(
            contextWithSeed(filesDir, seedFile),
            countingOpener(failOpens = 2, openAttempts = attempts),
        )
        try {
            assertTrue(repository.isReady())
            assertTrue(File(filesDir, "lexicon.db.bad").exists())
            assertNotNull(repository.peekQuarantineNotice())
            assertTrue(repository.deleteQuarantinedLexicon())
            assertFalse(File(filesDir, "lexicon.db.bad").exists())
            assertNull(repository.peekQuarantineNotice())
            // Second delete is a no-op: nothing left to delete.
            assertFalse(repository.deleteQuarantinedLexicon())
        } finally {
            repository.invalidate()
        }
    }

    @Test fun `delete affordance is a no-op without a quarantined copy`() {
        val filesDir = temporary.newFolder()
        val dbFile = File(filesDir, "lexicon.db")
        buildValidDb(dbFile)
        val repository = repository(
            contextWithSeed(filesDir, File(filesDir, "seed.db").also { buildValidDb(it) }),
            jdbcSqliteOpener(),
        )
        try {
            assertTrue(repository.isReady())
            assertNull(repository.peekQuarantineNotice())
            assertFalse(repository.deleteQuarantinedLexicon())
        } finally {
            repository.invalidate()
        }
    }

    @Test fun `quarantine message omits the size when it is unknown`() {
        val message = LexiconRepository.QuarantineEvent(
            quarantinedBytes = 0L,
            reason = "could not be opened after a retry",
        ).userMessage()
        assertTrue(message.contains("could not be opened after a retry"))
        assertFalse(message.contains("MB set aside"))
    }
}

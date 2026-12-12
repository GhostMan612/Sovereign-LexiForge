// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.sql.DriverManager

/**
 * M11: the bundled asset copied by [LexiconRepository.ensureOpen] must pass the same
 * validation gate as a downloaded asset. The asset is served from mocked
 * [AssetManager] bytes into a fresh filesDir; the sqlite-jdbc opener from
 * [LexiconRepositoryDedupeTest] stands in for the Android SQLite opener.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconRepositoryBundledAssetTest {
    @get:Rule val temporary = TemporaryFolder()

    @Before fun mockLog() {
        mockkStatic(Log::class)
        every { Log.w(any(), any(), any() as Throwable) } returns 0
    }

    @After fun unmockLog() = unmockkStatic(Log::class)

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

    /** Builds a candidate asset DB file; [mutate] runs after the valid baseline is written. */
    private fun buildCandidate(mutated: Boolean = false, mutate: (java.sql.Statement) -> Unit = {}): File {
        val candidate = temporary.newFile("candidate.db")
        DriverManager.getConnection("jdbc:sqlite:${candidate.absolutePath}").use { conn ->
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
                // H's gate (PR #15) requires pie_roots + FTS + phonetics + syllable
                // coverage, so the valid baseline models a shipped-shaped DB.
                st.execute("CREATE TABLE pie_roots (id INTEGER PRIMARY KEY, root_lemma TEXT NOT NULL UNIQUE, core_meaning TEXT NOT NULL, notes TEXT, etym_node_id INTEGER REFERENCES etymology_nodes(id))")
                st.execute("CREATE VIRTUAL TABLE lexicon_fts USING fts5(word_id UNINDEXED, lemma, definitions, tokenize = 'porter unicode61')")
                st.execute("INSERT INTO db_meta VALUES ('schema_version', '2')")
                st.execute("INSERT INTO db_meta VALUES ('word_count', '1')")
                st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, syllable_count, freq_rank) VALUES (1, 'melancholy', 'melancholy', 'noun', 'mel·an·chol·y', 4, 46099)")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (1, 0, 'A feeling of pensive sadness.')")
                st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (1, 'ine-pro', 'Proto-Indo-European', '*ḱḗr', 'heart', NULL)")
                st.execute("INSERT INTO pie_roots (id, root_lemma, core_meaning, etym_node_id) VALUES (1, '*ḱḗr', 'heart', 1)")
                st.execute("INSERT INTO phonetics (id, word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES (1, 1, 0, 'M EH1 L AH0 N K AA2 L IY0', 'AA L IY', 'AA L IY', 'EH AH AA IY', 'AA IY', 'L', 'M')")
                st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (1, 'melancholy', 'A feeling of pensive sadness.')")
                if (mutated) mutate(st)
            }
        }
        return candidate
    }

    private fun buildRepo(filesDir: File, assetFile: File, sidecar: String? = null): LexiconRepository {
        val assets = mockk<AssetManager>()
        every { assets.open("lexicon.db") } answers { assetFile.inputStream() }
        if (sidecar != null) {
            every { assets.open("lexicon.db.sha256") } answers { sidecar.byteInputStream() }
        }
        val context = mockk<Context>().apply {
            every { this@apply.filesDir } returns filesDir
            every { this@apply.assets } returns assets
        }
        return LexiconRepository(context, jdbcSqliteOpener())
    }

    /** SHA-256 hex of [file], mirroring the production helper. */
    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    @Test fun `valid bundled asset installs and serves queries`() {
        val filesDir = temporary.newFolder("files")
        val repo = buildRepo(filesDir, buildCandidate())

        assertTrue(repo.isReady())
        assertEquals("2", repo.readMeta()["schema_version"])
        assertEquals("1", repo.readMeta()["word_count"])
        assertEquals("melancholy", repo.lookupDossier("melancholy")?.lemma)
        assertTrue(File(filesDir, "lexicon.db").exists())
        assertFalse(File(filesDir, "lexicon.db.tmp").exists())
        repo.invalidate()
    }

    @Test fun `bundled asset with schema_version 3 is rejected and never installed`() {
        val filesDir = temporary.newFolder("files")
        val candidate = buildCandidate(mutated = true) { st ->
            st.execute("UPDATE db_meta SET value = '3' WHERE key = 'schema_version'")
        }
        val repo = buildRepo(filesDir, candidate)

        assertFalse(repo.isReady())
        assertFalse(File(filesDir, "lexicon.db").exists())
        assertFalse(File(filesDir, "lexicon.db.tmp").exists())
        // A retry must not install it either.
        assertFalse(repo.isReady())
        assertFalse(File(filesDir, "lexicon.db").exists())
    }

    @Test fun `bundled asset missing a required table is rejected and never installed`() {
        val filesDir = temporary.newFolder("files")
        val candidate = buildCandidate(mutated = true) { st ->
            st.execute("DROP TABLE doublet_pairs")
        }
        val repo = buildRepo(filesDir, candidate)

        assertFalse(repo.isReady())
        assertFalse(File(filesDir, "lexicon.db").exists())
        assertFalse(File(filesDir, "lexicon.db.tmp").exists())
    }

    @Test fun `bundled asset with word_count mismatch is rejected and never installed`() {
        val filesDir = temporary.newFolder("files")
        val candidate = buildCandidate(mutated = true) { st ->
            st.execute("UPDATE db_meta SET value = '2' WHERE key = 'word_count'")
        }
        val repo = buildRepo(filesDir, candidate)

        assertFalse(repo.isReady())
        assertFalse(File(filesDir, "lexicon.db").exists())
        assertFalse(File(filesDir, "lexicon.db.tmp").exists())
    }

    @Test fun `corrupt bundled asset bytes are rejected and never installed`() {
        val filesDir = temporary.newFolder("files")
        val garbage = temporary.newFile("garbage.db").apply { writeText("this is not a sqlite database") }
        val repo = buildRepo(filesDir, garbage)

        assertFalse(repo.isReady())
        assertFalse(File(filesDir, "lexicon.db").exists())
        assertFalse(File(filesDir, "lexicon.db.tmp").exists())
    }

    @Test fun `bundled asset with a matching hash sidecar installs (LC-m11)`() {
        val filesDir = temporary.newFolder("files")
        val candidate = buildCandidate()
        val repo = buildRepo(filesDir, candidate, sidecar = sha256Hex(candidate) + "\n")

        assertTrue(repo.isReady())
        assertEquals("melancholy", repo.lookupDossier("melancholy")?.lemma)
        assertTrue(File(filesDir, "lexicon.db").exists())
        assertFalse(File(filesDir, "lexicon.db.tmp").exists())
        repo.invalidate()
    }

    @Test fun `bundled asset with a mismatching hash sidecar is rejected and never installed (LC-m11)`() {
        val filesDir = temporary.newFolder("files")
        val repo = buildRepo(filesDir, buildCandidate(), sidecar = "0".repeat(64) + "\n")

        assertFalse(repo.isReady())
        assertFalse(File(filesDir, "lexicon.db").exists())
        assertFalse(File(filesDir, "lexicon.db.tmp").exists())
        // A retry must not install it either.
        assertFalse(repo.isReady())
        assertFalse(File(filesDir, "lexicon.db").exists())
    }
}

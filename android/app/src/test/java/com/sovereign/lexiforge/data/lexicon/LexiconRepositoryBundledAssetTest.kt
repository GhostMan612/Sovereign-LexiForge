package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import android.content.res.AssetManager
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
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
import java.sql.DriverManager

/**
 * M11: the bundled asset copied by [LexiconRepository.ensureOpen] must pass the same
 * validation gate as a downloaded asset. The asset is served from mocked
 * [AssetManager] bytes into a fresh filesDir; the sqlite-jdbc opener from
 * [LexiconRepositoryDedupeTest] stands in for the Android SQLite opener.
 */
class LexiconRepositoryBundledAssetTest {
    @get:Rule val temporary = TemporaryFolder()

    @Before fun mockLog() {
        mockkStatic(Log::class)
        every { Log.w(any(), any(), any() as Throwable) } returns 0
    }

    @After fun unmockLog() = unmockkStatic(Log::class)

    private fun jdbcSqliteOpener(): (File) -> SQLiteDatabase = { file ->
        val connection = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
        var open = true
        val db = mockk<SQLiteDatabase>(relaxed = true)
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

    private fun materializedCursor(rows: List<Array<Any?>>): Cursor {
        var index = -1
        val cursor = mockk<Cursor>(relaxed = true)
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
                st.execute("CREATE TABLE words (id INTEGER PRIMARY KEY, lemma TEXT NOT NULL, lemma_lower TEXT NOT NULL, pos TEXT NOT NULL, ipa TEXT, syllable_text TEXT, syllable_count INTEGER, stress_pattern TEXT, freq_rank INTEGER NOT NULL DEFAULT 999999, first_era TEXT, etymology_summary TEXT)")
                st.execute("CREATE TABLE senses (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL, sense_order INTEGER NOT NULL, definition TEXT NOT NULL, tags TEXT, example TEXT)")
                st.execute("CREATE TABLE phonetics (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL, pron_variant INTEGER NOT NULL DEFAULT 0, arpabet TEXT NOT NULL, rhyme_key_primary TEXT NOT NULL, rhyme_key_tail TEXT NOT NULL, vowel_skeleton TEXT NOT NULL, tail_vowels TEXT NOT NULL, consonant_tail TEXT NOT NULL, onset TEXT NOT NULL)")
                st.execute("CREATE TABLE ontology_edges (src_word_id INTEGER NOT NULL, dst_word_id INTEGER NOT NULL, rel_type TEXT NOT NULL, source TEXT NOT NULL)")
                st.execute("CREATE TABLE etymology_nodes (id INTEGER PRIMARY KEY, lang_code TEXT NOT NULL, era_label TEXT NOT NULL, lemma TEXT NOT NULL, gloss TEXT, word_id INTEGER)")
                st.execute("CREATE TABLE etymology_edges (child_id INTEGER NOT NULL, parent_id INTEGER NOT NULL, rel_type TEXT NOT NULL)")
                st.execute("CREATE TABLE morphemes (id INTEGER PRIMARY KEY, form TEXT NOT NULL, kind TEXT NOT NULL, origin_lang TEXT, meaning TEXT)")
                st.execute("CREATE TABLE word_morphemes (word_id INTEGER NOT NULL, morpheme_id INTEGER NOT NULL, position INTEGER NOT NULL)")
                st.execute("CREATE TABLE doublet_pairs (word_id_a INTEGER NOT NULL, word_id_b INTEGER NOT NULL, shared_root_hint TEXT)")
                st.execute("CREATE VIRTUAL TABLE lexicon_fts USING fts5(word_id UNINDEXED, lemma, definitions, tokenize = 'porter unicode61')")
                st.execute("INSERT INTO db_meta VALUES ('schema_version', '2')")
                st.execute("INSERT INTO db_meta VALUES ('word_count', '1')")
                st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'melancholy', 'melancholy', 'noun', 46099)")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (1, 0, 'A feeling of pensive sadness.')")
                if (mutated) mutate(st)
            }
        }
        return candidate
    }

    private fun buildRepo(filesDir: File, assetFile: File): LexiconRepository {
        val assets = mockk<AssetManager>()
        every { assets.open("lexicon.db") } answers { assetFile.inputStream() }
        val context = mockk<Context>().apply {
            every { this@apply.filesDir } returns filesDir
            every { this@apply.assets } returns assets
        }
        return LexiconRepository(context, jdbcSqliteOpener())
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
}

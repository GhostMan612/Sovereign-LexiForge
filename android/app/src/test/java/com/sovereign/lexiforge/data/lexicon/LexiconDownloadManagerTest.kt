// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import org.junit.runner.RunWith

import android.content.Context
import app.cash.turbine.test
import com.sovereign.lexiforge.ai.download.DownloadNetworkType
import com.sovereign.lexiforge.ai.download.DownloadRecord
import com.sovereign.lexiforge.ai.download.DownloadRetryPolicy
import com.sovereign.lexiforge.ai.download.DownloadStatus
import com.sovereign.lexiforge.ai.download.FakeDownloadRecordDao
import com.sovereign.lexiforge.ai.download.testEngineHostFactory
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.ResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.sql.DriverManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class LexiconDownloadManagerTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun jdbcSqliteOpener(
        fts5Support: Boolean? = null,
        onQuery: (String, Array<String>?) -> Unit = { _, _ -> },
        failSmokeQueryForFile: ((File, String) -> Boolean)? = null,
    ): (File) -> LexiconDatabase = { file ->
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
            onQuery(sql, args)
            if (sql == "SELECT sqlite_compileoption_used('ENABLE_FTS5')" && fts5Support != null) {
                return@answers materializedCursor(listOf(arrayOf(if (fts5Support) 1L else 0L)))
            }
            if (fts5Support == false && (sql.contains("lexicon_fts") || sql == "PRAGMA quick_check")) {
                error("An FTS-incapable connection must not query the virtual table or global quick_check")
            }
            if (failSmokeQueryForFile?.invoke(file, sql) == true) {
                error("Simulated smoke-query failure")
            }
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

    private fun createLexiconDb(
        file: File,
        schemaVersion: String = "2",
        wordCountMeta: String? = "1",
        tag: String = "seed",
        dropTable: String? = null,
        includeWords: Boolean = true,
    ) {
        file.delete()
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                val ddl = listOf(
                    "CREATE TABLE db_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)",
                    "CREATE TABLE words (id INTEGER PRIMARY KEY, lemma TEXT NOT NULL, lemma_lower TEXT NOT NULL, pos TEXT NOT NULL, ipa TEXT, syllable_text TEXT, syllable_count INTEGER, stress_pattern TEXT, freq_rank INTEGER NOT NULL DEFAULT 80000, first_era TEXT, etymology_summary TEXT, UNIQUE(lemma_lower, pos))",
                    "CREATE TABLE senses (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), sense_order INTEGER NOT NULL, definition TEXT NOT NULL, tags TEXT, example TEXT, UNIQUE(word_id, sense_order))",
                    "CREATE TABLE phonetics (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL REFERENCES words(id), pron_variant INTEGER NOT NULL DEFAULT 0, arpabet TEXT NOT NULL, rhyme_key_primary TEXT NOT NULL, rhyme_key_tail TEXT NOT NULL, vowel_skeleton TEXT NOT NULL, tail_vowels TEXT NOT NULL, consonant_tail TEXT NOT NULL, onset TEXT NOT NULL, UNIQUE(word_id, pron_variant))",
                    "CREATE TABLE ontology_edges (src_word_id INTEGER NOT NULL REFERENCES words(id), dst_word_id INTEGER NOT NULL REFERENCES words(id), rel_type TEXT NOT NULL, source TEXT NOT NULL, PRIMARY KEY (src_word_id, dst_word_id, rel_type))",
                    "CREATE TABLE etymology_nodes (id INTEGER PRIMARY KEY, lang_code TEXT NOT NULL, era_label TEXT NOT NULL DEFAULT 'Historical', lemma TEXT NOT NULL, gloss TEXT, word_id INTEGER REFERENCES words(id), UNIQUE(lang_code, lemma))",
                    "CREATE TABLE etymology_edges (child_id INTEGER NOT NULL REFERENCES etymology_nodes(id), parent_id INTEGER NOT NULL REFERENCES etymology_nodes(id), rel_type TEXT NOT NULL, PRIMARY KEY (child_id, parent_id, rel_type))",
                    "CREATE TABLE morphemes (id INTEGER PRIMARY KEY, form TEXT NOT NULL, kind TEXT NOT NULL, origin_lang TEXT, meaning TEXT, UNIQUE(form, kind))",
                    "CREATE TABLE word_morphemes (word_id INTEGER NOT NULL REFERENCES words(id), morpheme_id INTEGER NOT NULL REFERENCES morphemes(id), position INTEGER NOT NULL, PRIMARY KEY (word_id, morpheme_id, position))",
                    "CREATE TABLE doublet_pairs (word_id_a INTEGER NOT NULL REFERENCES words(id), word_id_b INTEGER NOT NULL REFERENCES words(id), shared_root_hint TEXT, PRIMARY KEY (word_id_a, word_id_b))",
                    "CREATE TABLE pie_roots (id INTEGER PRIMARY KEY, root_lemma TEXT NOT NULL UNIQUE, core_meaning TEXT NOT NULL, notes TEXT, etym_node_id INTEGER REFERENCES etymology_nodes(id))",
                    "CREATE VIRTUAL TABLE lexicon_fts USING fts5(word_id UNINDEXED, lemma, definitions, tokenize = 'porter unicode61')",
                )
                ddl.forEach { sql ->
                    if (dropTable == null || !sql.contains(" $dropTable ")) {
                        st.execute(sql)
                    }
                }
                st.execute("INSERT INTO db_meta VALUES ('schema_version', '$schemaVersion')")
                st.execute("INSERT INTO db_meta VALUES ('profile', '$tag')")
                if (wordCountMeta != null) {
                    st.execute("INSERT INTO db_meta VALUES ('word_count', '$wordCountMeta')")
                }
                if (includeWords) {
                    makeEntry(
                        st, 1, "vigilant", "adj", "Watchful and alert.",
                        "V IH1 JH AH0 L AH0 N T", "IH JH AH L AH N T", "AH N T",
                        "IH AH AH", "AH", "NT", "V",
                        syllableText = "vig·i·lant", freqRank = 6000,
                    )
                    makeEtymologyNode(st, 100, "ine-pro", "Proto-Indo-European", "*weg-", "to be awake", null)
                    makePieRoot(st, "*weg-", "to be awake", 100)
                }
            }
        }
    }

    private fun gzipFileBytes(file: File): ByteArray =
        ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { gz -> gz.write(file.readBytes()) }
        }.toByteArray()

    private fun sha256(bytes: ByteArray): String {
        val temp = temporary.newFile()
        temp.writeBytes(bytes)
        return DownloadIntegrity.sha256Hex(temp)
    }

    private fun mockContext(filesDir: File): Context = mockk<Context>().apply {
        every { this@apply.filesDir } returns filesDir
    }

    @Test fun `valid slim gzip passes sha256, schema check, and swaps atomically`() = runTest {
        val filesDir = temporary.newFolder("files_valid")
        val existingDb = File(filesDir, "lexicon.db")
        createLexiconDb(existingDb, tag = "seed-old")

        val candidateDb = temporary.newFile("candidate.db")
        createLexiconDb(candidateDb, tag = "mobile-slim-new")
        val gzBytes = gzipFileBytes(candidateDb)
        val digest = sha256(gzBytes)

        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        assertEquals("seed-old", repo.readMeta()["profile"])

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(gzBytes)))
            val manager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                        expectedCompressedBytes = gzBytes.size.toLong(),
                        expectedSha256 = digest,
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
            )
            val progress = mutableListOf<Float>()
            val result = manager.downloadLexicon(LexiconTier.SLIM) { progress += it }
            assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals(1f, progress.last(), 0.0001f)
            assertEquals("mobile-slim-new", repo.readMeta()["profile"])
            assertFalse(File(filesDir, "lexicon.db.bak").exists())
            assertFalse(File(filesDir, "lexicon.db.download").exists())
            assertFalse(File(filesDir, "lexicon.db.gz.download").exists())
        }
        repo.invalidate()
    }

    // -- LC-m9: the expanded DB's hash is pinned, not just the gzip's ----
    //
    // The release notes publish both hashes; the downloader used to pin
    // only the gzip one, so a gzip unpacking to a different DB installed
    // cleanly. The positive test pins the expanded hash and installs;
    // the negative test pins a wrong expanded hash and must fail before
    // the swap, preserving the old DB and leaving no temp behind.

    @Test fun `expanded sha256 pin passes when the unpacked DB matches`() = runTest {
        val filesDir = temporary.newFolder("files_expanded_ok")
        val existingDb = File(filesDir, "lexicon.db")
        createLexiconDb(existingDb, tag = "seed-old")

        val candidateDb = temporary.newFile("candidate.db")
        createLexiconDb(candidateDb, tag = "mobile-slim-new")
        val gzBytes = gzipFileBytes(candidateDb)

        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        assertEquals("seed-old", repo.readMeta()["profile"])

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(gzBytes)))
            val manager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                        expectedCompressedBytes = gzBytes.size.toLong(),
                        expectedSha256 = sha256(gzBytes),
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                        expectedExpandedSha256 = sha256(candidateDb.readBytes()),
                    ),
                ),
            )
            val result = manager.downloadLexicon(LexiconTier.SLIM) {}
            assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals("mobile-slim-new", repo.readMeta()["profile"])
            assertFalse(File(filesDir, "lexicon.db.download").exists())
        }
        repo.invalidate()
    }

    @Test fun `wrong expanded sha256 fails before swap and preserves old DB`() = runTest {
        val filesDir = temporary.newFolder("files_expanded_bad")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "good-seed")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())

        val candidate = temporary.newFile("cand.db")
        createLexiconDb(candidate, tag = "new")
        val gzBytes = gzipFileBytes(candidate)

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(gzBytes)))
            val manager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/badexpanded.db.gz").toString(),
                        expectedCompressedBytes = gzBytes.size.toLong(),
                        expectedSha256 = sha256(gzBytes),
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                        expectedExpandedSha256 = "0".repeat(64),
                    ),
                ),
            )
            assertTrue(manager.downloadLexicon(LexiconTier.SLIM).isFailure)
            assertEquals("good-seed", repo.readMeta()["profile"])
            assertFalse(File(filesDir, "lexicon.db.download").exists())
        }
        repo.invalidate()
    }

    // -- MB-P2: MockWebServer redirect-behaviour evidence for OE-M3 -------
    //
    // Tests only — no production-code change. Records what OkHttp 4.12.0
    // actually does with the production default client (followRedirects
    // left at its default), before any redirect fix is designed.

    @Test fun `MB-P2 cross-host redirect is followed and carries no credentials`() = runTest {
        val filesDir = temporary.newFolder("files_redirect")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "good-seed")

        val candidateDb = temporary.newFile("candidate-redirect.db")
        createLexiconDb(candidateDb, tag = "mobile-slim-redirect")
        val gzBytes = gzipFileBytes(candidateDb)
        val digest = sha256(gzBytes)

        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        MockWebServer().use { origin ->
            MockWebServer().use { target ->
                target.enqueue(MockResponse().setBody(Buffer().write(gzBytes)))
                target.start()
                origin.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        MockResponse().setResponseCode(302)
                            .addHeader("Location", target.url("/lexicon_slim.db.gz").toString())
                }
                origin.start()
                // Production default client (no client override): the
                // behaviour observed here is the shipped client's.
                val manager = LexiconDownloadManager(
                    engineHostFactory = testEngineHostFactory(),
                    context = mockContext(filesDir),
                    repository = repo,
                    tierSpecs = mapOf(
                        LexiconTier.SLIM to LexiconSourceSpec(
                            assetUrl = origin.url("/lexicon_slim.db.gz").toString(),
                            expectedCompressedBytes = gzBytes.size.toLong(),
                            expectedSha256 = digest,
                            requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                        ),
                    ),
                )
                val result = manager.downloadLexicon(LexiconTier.SLIM)
                // (a) the redirect was followed all the way through to a
                // verified, installed lexicon — the download did not fail
                // at the redirect, it consumed the target's bytes.
                assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)
                assertEquals("mobile-slim-redirect", repo.readMeta()["profile"])
                assertEquals(1, origin.requestCount)
                assertEquals(1, target.requestCount)
                // (c) the lexicon path sends no Authorization (or any
                // credential) at all, so nothing sensitive can leak
                // across the redirect to the unexpected host.
                assertNull(target.takeRequest().getHeader("Authorization"))
            }
        }
        repo.invalidate()
    }


    // -- QA-M6: the HTTP shell around the download contract ---------------
    //
    // The integrity half (SHA-256, Content-Length, schema) is covered by
    // the tests above; these two pin the HTTP shell the integrity half
    // assumes: a 404 fails fast as a fatal client error (no retry loop, old
    // DB preserved), and the request carries OkHttp's default
    // `Accept-Encoding: gzip` — the pinned asset URL must serve the `.gz`
    // WITHOUT a `Content-Encoding: gzip` header, or OkHttp's transparent
    // decompression would hand the installer raw DB bytes. The 503 leg is
    // NOT a manager test: 503 is transient (DownloadRetryPolicyTest pins
    // isTransient(503)) and the engine retries it with backoff until the
    // 120 s stall give-up, so a manager-level 503 test would take ~120 s
    // of real time; the retry path itself is covered by
    // ResumableDownloadEngineTest's 429-retry test on the same branch.

    @Test fun `404 fails fast as a client error and preserves the old DB`() = runTest {
        val filesDir = temporary.newFolder("files_404")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "seed-old")

        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        assertEquals("seed-old", repo.readMeta()["profile"])

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            val manager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                        expectedCompressedBytes = 1L,
                        expectedSha256 = "deadbeef",
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
            )
            val result = manager.downloadLexicon(LexiconTier.SLIM)
            assertTrue("Expected failure, got success", result.isFailure)
            assertTrue(
                "Expected a 404 client error, got ${result.exceptionOrNull()}",
                result.exceptionOrNull()?.message?.contains("404") == true,
            )
            assertEquals("seed-old", repo.readMeta()["profile"])
            assertEquals(1, server.requestCount)
        }
        repo.invalidate()
    }

    @Test fun `download request carries Accept-Encoding gzip and the gz body arrives raw`() = runTest {
        val filesDir = temporary.newFolder("files_accept_encoding")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "seed-old")

        val candidateDb = temporary.newFile("candidate-encoding.db")
        createLexiconDb(candidateDb, tag = "mobile-slim-encoding")
        val gzBytes = gzipFileBytes(candidateDb)
        val digest = sha256(gzBytes)

        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(gzBytes)))
            val manager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                        expectedCompressedBytes = gzBytes.size.toLong(),
                        expectedSha256 = digest,
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
            )
            val result = manager.downloadLexicon(LexiconTier.SLIM)
            assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals("mobile-slim-encoding", repo.readMeta()["profile"])
            // OkHttp's BridgeInterceptor adds this when the request does not
            // set it; the installer gunzips the body itself, so the value
            // matters: it is what the server sees, and the server must not
            // answer with Content-Encoding: gzip on top of it.
            assertEquals("gzip", server.takeRequest().getHeader("Accept-Encoding"))
        }
        repo.invalidate()
    }


    @Test fun `wrong schema_version is rejected and old DB is preserved`() = runTest {
        val filesDir = temporary.newFolder("files_wrong_schema")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "good-seed")

        val badDb = temporary.newFile("bad_schema.db")
        createLexiconDb(badDb, schemaVersion = "1", tag = "wrong-schema")
        val gzBytes = gzipFileBytes(badDb)

        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(gzBytes)))
            val manager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                        expectedCompressedBytes = gzBytes.size.toLong(),
                        expectedSha256 = sha256(gzBytes),
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
            )
            val result = manager.downloadLexicon(LexiconTier.SLIM)
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("schema_version"))
            assertEquals("good-seed", repo.readMeta()["profile"])
        }
        repo.invalidate()
    }

    @Test fun `missing required table and mismatched word_count are rejected while preserving old DB`() = runTest {
        val filesDir = temporary.newFolder("files_missing_table")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "good-seed")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())

        val missingTableDb = temporary.newFile("missing_table.db")
        createLexiconDb(missingTableDb, dropTable = "ontology_edges", tag = "incomplete")
        val gzMissing = gzipFileBytes(missingTableDb)

        val badCountDb = temporary.newFile("bad_count.db")
        createLexiconDb(badCountDb, wordCountMeta = "999", tag = "bad-count")
        val gzCount = gzipFileBytes(badCountDb)

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(gzMissing)))
            server.enqueue(MockResponse().setBody(Buffer().write(gzCount)))

            val m1 = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/missing.db.gz").toString(),
                        expectedCompressedBytes = gzMissing.size.toLong(),
                        expectedSha256 = sha256(gzMissing),
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
            )
            assertTrue(m1.downloadLexicon(LexiconTier.SLIM).isFailure)
            assertEquals("good-seed", repo.readMeta()["profile"])

            val m2 = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/count.db.gz").toString(),
                        expectedCompressedBytes = gzCount.size.toLong(),
                        expectedSha256 = sha256(gzCount),
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
            )
            assertTrue(m2.downloadLexicon(LexiconTier.SLIM).isFailure)
            assertEquals("good-seed", repo.readMeta()["profile"])
        }
        repo.invalidate()
    }

    @Test fun `sha256 mismatch and truncated gzip fail before swap and preserve old DB`() = runTest {
        val filesDir = temporary.newFolder("files_bad_gz")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "good-seed")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())

        val candidate = temporary.newFile("cand.db")
        createLexiconDb(candidate, tag = "new")
        val gzBytes = gzipFileBytes(candidate)
        val truncated = gzBytes.copyOf(gzBytes.size / 2)

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(gzBytes)))
            server.enqueue(MockResponse().setChunkedBody(Buffer().write(truncated), 64))

            val badHashManager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/badhash.db.gz").toString(),
                        expectedCompressedBytes = gzBytes.size.toLong(),
                        expectedSha256 = "f".repeat(64),
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
            )
            assertTrue(badHashManager.downloadLexicon(LexiconTier.SLIM).isFailure)
            assertEquals("good-seed", repo.readMeta()["profile"])

            val truncatedManager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/trunc.db.gz").toString(),
                        expectedCompressedBytes = gzBytes.size.toLong(),
                        expectedSha256 = null,
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
            )
            assertTrue(truncatedManager.downloadLexicon(LexiconTier.SLIM).isFailure)
            assertEquals("good-seed", repo.readMeta()["profile"])
        }
        repo.invalidate()
    }

    @Test fun `post-swap smoke query failure rolls back to backup DB`() {
        val filesDir = temporary.newFolder("files_rollback")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "original-good")
        val candidate = temporary.newFile("cand_rollback.db")
        createLexiconDb(candidate, tag = "fails-smoke")

        var failOnce = true
        val repo = LexiconRepository(
            mockContext(filesDir),
            jdbcSqliteOpener { _, sql ->
                if (failOnce && sql.startsWith("SELECT id, lemma FROM words LIMIT 1")) {
                    failOnce = false
                    true
                } else {
                    false
                }
            },
        )
        assertEquals("original-good", repo.readMeta()["profile"])

        assertThrows(IllegalStateException::class.java) {
            repo.replaceDatabase(candidate)
        }
        assertEquals("original-good", repo.readMeta()["profile"])
        assertFalse(File(filesDir, "lexicon.db.bak").exists())
        repo.invalidate()
    }

    private fun setWalJournalMode(file: File) {
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("PRAGMA journal_mode=WAL")
            }
        }
    }

    @Test fun `replaceDatabase refuses WAL-mode candidate and leaves installed DB untouched`() {
        // m24: the swap must fail before any file is moved, so the installed
        // DELETE-mode DB keeps serving and the candidate is not consumed.
        val filesDir = temporary.newFolder("files_wal_candidate")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "original-good")
        val candidate = temporary.newFile("cand_wal.db")
        createLexiconDb(candidate, tag = "wal-candidate")
        setWalJournalMode(candidate)

        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        assertEquals("original-good", repo.readMeta()["profile"])

        assertThrows(IllegalStateException::class.java) {
            repo.replaceDatabase(candidate)
        }
        assertEquals("original-good", repo.readMeta()["profile"])
        assertTrue(candidate.exists())
        assertFalse(File(filesDir, "lexicon.db.bak").exists())
        repo.invalidate()
    }

    @Test fun `replaceDatabase refuses WAL-mode installed DB and leaves it untouched`() {
        // m24: a WAL-mode installed DB has no safe .bak rollback (its -wal
        // sidecar would not be moved), so the swap must not run at all.
        val filesDir = temporary.newFolder("files_wal_installed")
        val installed = File(filesDir, "lexicon.db")
        createLexiconDb(installed, tag = "original-good")
        setWalJournalMode(installed)
        val candidate = temporary.newFile("cand_good.db")
        createLexiconDb(candidate, tag = "replacement")

        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        assertThrows(IllegalStateException::class.java) {
            repo.replaceDatabase(candidate)
        }
        assertTrue(installed.exists())
        assertTrue(candidate.exists())
        assertFalse(File(filesDir, "lexicon.db.bak").exists())
        assertEquals("original-good", repo.readMeta()["profile"])
        repo.invalidate()
    }

    @Test fun `reverseSearch ranks petrichor ahead of earlier-rowid distractor`() {
        val filesDir = temporary.newFolder("files_fts")
        val dbFile = File(filesDir, "lexicon.db")
        createLexiconDb(dbFile, includeWords = false, wordCountMeta = "4")
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                makeWord(st, 1, "onding", "noun", freqRank = 80000)
                makeWord(st, 2, "smell", "noun", freqRank = 35100)
                makeWord(st, 3, "scent", "noun", freqRank = 41800)
                makeWord(st, 4, "petrichor", "noun", freqRank = 64000)
                makeOntologyEdge(st, 2, 3)
                makeFtsEntry(st, 1, "onding", "Breathing; smelling. | A heavy continuous fall of rain.")
                makeFtsEntry(st, 2, "smell", "A sensation perceived by the nose.")
                makeFtsEntry(st, 3, "scent", "A distinctive aroma.")
                makeFtsEntry(st, 4, "petrichor", "The distinctive scent accompanying the first rain after dry weather.")
            }
        }
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        val hits = repo.reverseSearch("smell of rain", limit = 5)
        assertTrue("Expected hits for 'smell of rain'", hits.isNotEmpty())
        assertEquals(WordId(4) to "petrichor", hits.first())
        repo.invalidate()
    }

    private fun createReverseSearchDb(): File {
        val file = File(temporary.newFolder(), "lexicon.db")
        createLexiconDb(file, includeWords = false, wordCountMeta = "4")
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { connection ->
            connection.createStatement().use { statement ->
                makeWord(statement, 1, "onding", "noun", freqRank = 80000)
                makeWord(statement, 2, "smell", "noun", freqRank = 35100)
                makeWord(statement, 3, "scent", "noun", freqRank = 41800)
                makeWord(statement, 4, "petrichor", "noun", freqRank = 64000)
                makeOntologyEdge(statement, 2, 3)
                val definitions = listOf(
                    "Breathing; smelling. A heavy continuous fall of rain.",
                    "A sensation perceived by the nose.",
                    "A distinctive aroma.",
                    "The distinctive scent accompanying the first rain after dry weather.",
                )
                connection.prepareStatement("INSERT INTO senses (word_id, sense_order, definition) VALUES (?, 0, ?)").use { insert ->
                    definitions.forEachIndexed { index, definition ->
                        insert.setInt(1, index + 1)
                        insert.setString(2, definition)
                        insert.executeUpdate()
                    }
                }
                statement.execute(
                    """INSERT INTO lexicon_fts (word_id, lemma, definitions)
                       SELECT w.id, w.lemma, s.definition FROM words w JOIN senses s ON s.word_id = w.id""",
                )
            }
        }
        return file
    }

    @Test fun `capability probe on the real FTS5 connection enables materialized BM25 and ranks petrichor first`() {
        val file = createReverseSearchDb()
        val queries = mutableListOf<String>()
        val repo = LexiconRepository(
            mockContext(file.parentFile!!),
            jdbcSqliteOpener(onQuery = { sql, _ -> queries += sql }),
        )
        try {
            assertTrue(repo.hasFts5Support())
            assertEquals(WordId(4) to "petrichor", repo.reverseSearch("smell rain").first())
            assertTrue(queries.any { it.contains("bm25(lexicon_fts)") && it.contains("LIMIT ?") })
            assertFalse(queries.any { it.contains("LOWER(s.definition) LIKE") })
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `FTS unavailable uses parameterized senses LIKE with synonym groups and frequency ranking`() {
        val file = createReverseSearchDb()
        val queries = mutableListOf<Pair<String, List<String>>>()
        val repo = LexiconRepository(
            mockContext(file.parentFile!!),
            jdbcSqliteOpener(fts5Support = false, onQuery = { sql, args -> queries += sql to args.orEmpty().toList() }),
        )
        try {
            assertFalse(repo.hasFts5Support())
            assertEquals(WordId(4) to "petrichor", repo.reverseSearch("smell rain", limit = 5).first())
            val fallback = queries.single { it.first.contains("LOWER(s.definition) LIKE") }
            assertTrue(fallback.first.contains("freq_rank"))
            assertTrue(fallback.second.containsAll(listOf("%smell%", "%scent%", "%rain%", "5")))
            assertFalse(queries.any { it.first.contains("lexicon_fts") })
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `LIKE fallback treats wildcard tokens literally and binds them outside SQL`() {
        val file = createReverseSearchDb()
        val queries = mutableListOf<Pair<String, List<String>>>()
        val repo = LexiconRepository(
            mockContext(file.parentFile!!),
            jdbcSqliteOpener(fts5Support = false, onQuery = { sql, args -> queries += sql to args.orEmpty().toList() }),
        )
        try {
            assertTrue(repo.reverseSearch("smell% rain").isEmpty())
            val fallback = queries.single { it.first.contains("LOWER(s.definition) LIKE") }
            assertFalse(fallback.first.contains("smell%"))
            assertTrue(fallback.second.contains("%smell\\%%"))
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `failed capability probe falls back without crashing`() {
        val file = createReverseSearchDb()
        val repo = LexiconRepository(
            mockContext(file.parentFile!!),
            jdbcSqliteOpener { _, sql -> sql.contains("sqlite_compileoption_used") },
        )
        try {
            assertFalse(repo.hasFts5Support())
            assertEquals("petrichor", repo.reverseSearch("smell rain").first().second)
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `stale positive FTS capability still recovers through LIKE if MATCH fails`() {
        val file = createReverseSearchDb()
        val repo = LexiconRepository(
            mockContext(file.parentFile!!),
            jdbcSqliteOpener { _, sql -> sql.contains("bm25(lexicon_fts)") },
        )
        try {
            assertTrue(repo.hasFts5Support())
            assertEquals("petrichor", repo.reverseSearch("smell rain").first().second)
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `unavailable FTS module cannot block validation of a real FTS-containing lexicon`() {
        val file = File(temporary.newFolder(), "lexicon.db")
        createLexiconDb(file)
        val queries = mutableListOf<String>()
        val repo = LexiconRepository(
            mockContext(file.parentFile!!),
            jdbcSqliteOpener(fts5Support = false, onQuery = { sql, _ -> queries += sql }),
        )
        try {
            repo.validateDatabaseFile(file)
            assertFalse(repo.hasFts5Support())
            assertTrue(queries.contains("PRAGMA quick_check('words')"))
            assertTrue(queries.contains("PRAGMA quick_check('senses')"))
            assertFalse(queries.contains("PRAGMA quick_check"))
            assertFalse(queries.any { it.contains("lexicon_fts") })
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `download manager quick_check validates and installs a real FTS5 virtual table`() = runTest {
        val filesDir = temporary.newFolder()
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "before")
        val candidate = temporary.newFile("real-fts5.db")
        createLexiconDb(candidate, tag = "fts5-download")
        val gzip = gzipFileBytes(candidate)
        val queries = mutableListOf<String>()
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener(onQuery = { sql, _ -> queries += sql }))
        try {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody(Buffer().write(gzip)))
                val manager = LexiconDownloadManager(
                    engineHostFactory = testEngineHostFactory(),
                    context = mockContext(filesDir),
                    repository = repo,
                    freeStorageMb = { 2000 },
                    tierSpecs = mapOf(LexiconTier.SLIM to LexiconSourceSpec(
                        server.url("/fts5.db.gz").toString(), gzip.size.toLong(), sha256(gzip), 600,
                    )),
                )
                val result = manager.downloadLexicon(LexiconTier.SLIM)
                assertTrue("Expected FTS5 download success: ${result.exceptionOrNull()}", result.isSuccess)
            }
            assertTrue(queries.count { it == "PRAGMA quick_check" } >= 2)
            assertEquals("fts5-download", repo.readMeta()["profile"])
            assertTrue(repo.hasFts5Support())
            assertEquals("vigilant", repo.reverseSearch("watchful alert").first().second)
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `starter seed classification is by declared word count`() {
        assertTrue(LexiconRepository.isStarterSeedWordCount(68L))
        assertTrue(LexiconRepository.isStarterSeedWordCount(999L))
        assertFalse(LexiconRepository.isStarterSeedWordCount(1000L))
        assertFalse(LexiconRepository.isStarterSeedWordCount(175679L))
        assertFalse(LexiconRepository.isStarterSeedWordCount(null))
        assertFalse(LexiconRepository.isStarterSeedWordCount(0L))
    }

    @Test fun `column fingerprint rejects a same-version DB missing a queried column`() {
        val file = File(temporary.newFolder(), "lexicon.db")
        createLexiconDb(file)
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { conn ->
            conn.createStatement().use { it.execute("ALTER TABLE words DROP COLUMN freq_rank") }
        }
        val repo = LexiconRepository(mockContext(file.parentFile!!), jdbcSqliteOpener())
        try {
            val error = assertThrows(IllegalStateException::class.java) {
                repo.validateDatabaseFile(file)
            }
            assertTrue(error.message.orEmpty().contains("missing required columns"))
            assertTrue(error.message.orEmpty().contains("freq_rank"))
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `traceEtymology deduplicates converging ancestors by id keeping shallowest depth`() {
        val filesDir = temporary.newFolder()
        File(filesDir, "lexicon.db").createNewFile()
        val rows = listOf(
            arrayOf<Any?>(9L, 3, "inh", "ine-pro", "PIE", "root-deep", null, null),
            arrayOf<Any?>(5L, 2, "inh", "gem-pro", "Proto-Germanic", "mid", null, null),
            arrayOf<Any?>(9L, 1, "inh", "ine-pro", "PIE", "root-deep", null, null),
        )
        val db = mockk<LexiconDatabase>(relaxed = true)
        every { db.isOpen } returns true
        every { db.rawQuery(any(), any()) } answers { materializedCursor(rows) }
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        val repo = LexiconRepository(context) { db }
        try {
            val nodes = repo.traceEtymology(WordId(42))
            assertEquals(listOf(EtymologyNodeId(9), EtymologyNodeId(5)), nodes.map { it.id })
            assertEquals(listOf(1, 2), nodes.map { it.depth })
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `empty input and nonpositive limits do not produce broad reverse-search results`() {
        val file = createReverseSearchDb()
        val repo = LexiconRepository(mockContext(file.parentFile!!), jdbcSqliteOpener(fts5Support = false))
        try {
            assertTrue(repo.reverseSearch("  ").isEmpty())
            assertTrue(repo.reverseSearch("rain", limit = 0).isEmpty())
            assertTrue(repo.reverseSearch("rain", limit = -1).isEmpty())
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `downloadLexicon routes SLIM and FULL tiers to their pinned URLs and hashes`() = runTest {
        val filesDir = temporary.newFolder("files_tiers")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "seed-old")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())

        val slimDb = temporary.newFile("tier_slim.db")
        createLexiconDb(slimDb, tag = "mobile-slim")
        val slimGz = gzipFileBytes(slimDb)
        val slimSha = sha256(slimGz)

        val fullDb = temporary.newFile("tier_full.db")
        createLexiconDb(fullDb, tag = "full-933k")
        val fullGz = gzipFileBytes(fullDb)
        val fullSha = sha256(fullGz)

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(slimGz)))
            server.enqueue(MockResponse().setBody(Buffer().write(fullGz)))

            val manager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                freeStorageMb = { 2000L },
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                        expectedCompressedBytes = slimGz.size.toLong(),
                        expectedSha256 = slimSha,
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                    LexiconTier.FULL to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon.db.gz").toString(),
                        expectedCompressedBytes = fullGz.size.toLong(),
                        expectedSha256 = fullSha,
                        requiredFreeMb = LexiconTier.FULL.requiredFreeMb,
                    ),
                ),
            )

            val slimResult = manager.downloadLexicon(LexiconTier.SLIM)
            assertTrue("Expected SLIM success, got ${slimResult.exceptionOrNull()}", slimResult.isSuccess)
            assertEquals("mobile-slim", repo.readMeta()["profile"])
            assertEquals("/lexicon_slim.db.gz", server.takeRequest().path)

            val fullResult = manager.downloadLexicon(LexiconTier.FULL)
            assertTrue("Expected FULL success, got ${fullResult.exceptionOrNull()}", fullResult.isSuccess)
            assertEquals("full-933k", repo.readMeta()["profile"])
            assertEquals("/lexicon.db.gz", server.takeRequest().path)
        }
        repo.invalidate()
    }

    @Test fun `downloadLexicon rejects insufficient free storage per tier before making network request`() = runTest {
        val filesDir = temporary.newFolder("files_storage")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "good-seed")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())

        val slimDb = temporary.newFile("storage_slim.db")
        createLexiconDb(slimDb, tag = "mobile-slim")
        val slimGz = gzipFileBytes(slimDb)
        val slimSha = sha256(slimGz)

        MockWebServer().use { server ->
            val specs = mapOf(
                LexiconTier.SLIM to LexiconSourceSpec(
                    assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                    expectedCompressedBytes = slimGz.size.toLong(),
                    expectedSha256 = slimSha,
                    requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                ),
                LexiconTier.FULL to LexiconSourceSpec(
                    assetUrl = server.url("/lexicon.db.gz").toString(),
                    expectedCompressedBytes = slimGz.size.toLong(),
                    expectedSha256 = slimSha,
                    requiredFreeMb = LexiconTier.FULL.requiredFreeMb,
                ),
            )

            // 500 MB free is below SLIM's 600 MB floor.
            val lowStorageManager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                freeStorageMb = { 500L },
                tierSpecs = specs,
            )
            val slimDenied = lowStorageManager.downloadLexicon(LexiconTier.SLIM)
            assertTrue(slimDenied.isFailure)
            assertTrue(slimDenied.exceptionOrNull()?.message.orEmpty().contains("600 MB"))
            assertEquals(0, server.requestCount)
            assertEquals("good-seed", repo.readMeta()["profile"])

            // 1,000 MB free fails FULL's 1,200 MB floor before network I/O, yet passes SLIM's 600 MB floor.
            val midStorageManager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                freeStorageMb = { 1000L },
                tierSpecs = specs,
            )
            val fullDenied = midStorageManager.downloadLexicon(LexiconTier.FULL)
            assertTrue(fullDenied.isFailure)
            assertTrue(fullDenied.exceptionOrNull()?.message.orEmpty().contains("1200 MB"))
            assertEquals(0, server.requestCount)
            assertEquals("good-seed", repo.readMeta()["profile"])

            server.enqueue(MockResponse().setBody(Buffer().write(slimGz)))
            val slimAllowed = midStorageManager.downloadLexicon(LexiconTier.SLIM)
            assertTrue("Expected SLIM to succeed at 1000 MB free, got ${slimAllowed.exceptionOrNull()}", slimAllowed.isSuccess)
            assertEquals(1, server.requestCount)
            assertEquals("mobile-slim", repo.readMeta()["profile"])
        }
        repo.invalidate()
    }

    @Test fun `concurrent downloadAsync calls coalesce onto one in-flight job`() = runTest {
        // SW-j4: a second start while a download is in flight returns the
        // existing Job (either tier) and the server sees exactly one request.
        val filesDir = temporary.newFolder("files_dedup")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "good-seed")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())

        val candidate = temporary.newFile("dedup.db")
        createLexiconDb(candidate, tag = "dedup-new")
        val gzBytes = gzipFileBytes(candidate)

        MockWebServer().use { server ->
            // Throttle so the first download is still in flight for the second call.
            server.enqueue(
                MockResponse().setBody(Buffer().write(gzBytes))
                    .throttleBody(1024, 50, TimeUnit.MILLISECONDS),
            )
            val manager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                        expectedCompressedBytes = gzBytes.size.toLong(),
                        expectedSha256 = sha256(gzBytes),
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
                downloadScope = backgroundScope,
            )
            val first = manager.downloadAsync(LexiconTier.SLIM)
            val second = manager.downloadAsync(LexiconTier.FULL)
            assertSame("Second start must return the in-flight job", first, second)
            first.join()
            assertEquals(1, server.requestCount)
            val done = manager.state.value as LexiconDownloadState.Done
            assertEquals(LexiconTier.SLIM, done.tier)
            assertEquals("dedup-new", repo.readMeta()["profile"])
        }
        repo.invalidate()
    }

    @Test fun `cancel aborts in-flight download, cleans partial files, preserves old DB, and allows a fresh download`() = runTest {
        // SW-j5: cancel stops the job, the failure path deletes the partial
        // `.download` files, the installed DB is untouched, and a new
        // download can start afterwards.
        val filesDir = temporary.newFolder("files_cancel")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "good-seed")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())

        val candidate = temporary.newFile("cancel.db")
        createLexiconDb(candidate, tag = "cancel-new")
        val gzBytes = gzipFileBytes(candidate)
        val digest = sha256(gzBytes)

        // Deterministic cancel gate (replaces the old throttleBody timing
        // window, which flaked on loaded runners when the small body finished
        // before cancel landed): the first response body is wrapped so its
        // first read signals streamEntered and then blocks until the test has
        // called cancel() and opens releaseStream. The stream therefore
        // cannot complete before the cancel is issued, on any scheduler.
        val streamEntered = CompletableDeferred<Unit>()
        val releaseStream = CountDownLatch(1)
        val gateArmed = AtomicInteger(1)
        val gatingInterceptor = Interceptor { chain ->
            val response = chain.proceed(chain.request())
            val original = response.body
            if (original == null || gateArmed.getAndDecrement() <= 0) {
                response
            } else {
                val gatedSource = object : ForwardingSource(original.source()) {
                    private var gatePassed = false
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (!gatePassed) {
                            gatePassed = true
                            streamEntered.complete(Unit)
                            if (!releaseStream.await(30, TimeUnit.SECONDS)) {
                                throw IOException("cancel-test gate timeout")
                            }
                        }
                        return super.read(sink, byteCount)
                    }
                }
                val gatedBody = object : ResponseBody() {
                    override fun contentType() = original.contentType()
                    override fun contentLength() = original.contentLength()
                    override fun source() = gatedSource.buffer()
                }
                response.newBuilder().body(gatedBody).build()
            }
        }
        val realFactory = testEngineHostFactory()

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(gzBytes)))
            server.enqueue(MockResponse().setBody(Buffer().write(gzBytes)))
            val manager = LexiconDownloadManager(
                engineHostFactory = { ctx, client, scope ->
                    realFactory(ctx, client.newBuilder().addInterceptor(gatingInterceptor).build(), scope)
                },
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                        expectedCompressedBytes = gzBytes.size.toLong(),
                        expectedSha256 = digest,
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
                downloadScope = backgroundScope,
            )
            val job = manager.downloadAsync(LexiconTier.SLIM)
            // Deterministic mid-stream proof (no wall-clock window): the
            // gated source signals when the engine enters its first read and
            // then blocks. The rest of the body cannot arrive until
            // releaseStream opens, and it opens only after cancel() returns —
            // so the download cannot complete before the cancel is issued, on
            // any scheduler load. The state assertions below still drain any
            // buffered Downloading emissions after join, so they read the
            // terminal state, not a buffered intermediate.
            manager.state.test {
                try {
                streamEntered.await()
                manager.cancel()
                releaseStream.countDown()
                job.join()
                // Skip the replayed initial Idle and any buffered Downloading
                // emissions: the terminal item is the first Cancelled/Done/Failed.
                var end = awaitItem()
                while (end is LexiconDownloadState.Downloading || end is LexiconDownloadState.Idle) end = awaitItem()
                assertTrue("Expected Cancelled, got $end", end is LexiconDownloadState.Cancelled)
                assertFalse(File(filesDir, "lexicon.db.gz.download").exists())
                assertFalse(File(filesDir, "lexicon.db.download").exists())
                assertEquals("good-seed", repo.readMeta()["profile"])

                val retry = manager.downloadAsync(LexiconTier.SLIM)
                assertNotSame("Fresh start after cancel must be a new job", job, retry)
                retry.join()
                var done = awaitItem()
                while (done is LexiconDownloadState.Downloading || done is LexiconDownloadState.Idle) done = awaitItem()
                assertTrue("Expected Done, got $done", done is LexiconDownloadState.Done)
                assertEquals(2, server.requestCount)
                assertEquals("cancel-new", repo.readMeta()["profile"])
                cancelAndIgnoreRemainingEvents()
                } finally {
                    // Never leave the gated reader blocked (e.g. on an early
                    // assertion failure) — teardown must not hang.
                    releaseStream.countDown()
                }
            }
        }
        repo.invalidate()
    }

    @Test fun `pause during startup keeps the row paused and never hits the network`() = runTest {
        // Cancel-intent residual: pause() used to read job/id under separate
        // locks and record nothing when the row id was not yet published, so
        // a pause in the startup window was dropped and the row later
        // resurfaced as a QUEUED zombie on reattach. Deterministic gate: the
        // fake DAO blocks its first byDestination call (inside
        // controller.start, on the IO thread) until the test has issued
        // pause(), which must land in pausePending and be honoured by the
        // onRowReady callback before the runner is scheduled.
        val filesDir = temporary.newFolder("files_pause_startup")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "good-seed")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())

        val candidate = temporary.newFile("pause.db")
        createLexiconDb(candidate, tag = "pause-new")
        val gzBytes = gzipFileBytes(candidate)

        val daoEntered = CountDownLatch(1)
        val releaseDao = CountDownLatch(1)
        val gatedDao = object : FakeDownloadRecordDao() {
            override suspend fun byDestination(destination: String): List<DownloadRecord> {
                daoEntered.countDown()
                releaseDao.await(10, TimeUnit.SECONDS)
                return super.byDestination(destination)
            }
        }

        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(gzBytes)))
            val manager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(dao = gatedDao),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                        expectedCompressedBytes = gzBytes.size.toLong(),
                        expectedSha256 = sha256(gzBytes),
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
                downloadScope = backgroundScope,
            )
            val job = manager.downloadAsync(LexiconTier.SLIM)
            runCurrent()
            assertTrue("start never reached the DAO gate", daoEntered.await(10, TimeUnit.SECONDS))
            manager.pause()
            releaseDao.countDown()
            job.join()
            runCurrent()
            assertEquals(0, server.requestCount)
            assertEquals("good-seed", repo.readMeta()["profile"])
            assertTrue(
                "Expected Cancelled state after startup pause, got ${manager.state.value}",
                manager.state.value is LexiconDownloadState.Cancelled,
            )

            // The pending pause was for that generation only: an explicit
            // fresh start downloads normally.
            val retry = manager.downloadAsync(LexiconTier.SLIM)
            retry.join()
            runCurrent()
            assertEquals("pause-new", repo.readMeta()["profile"])
            assertEquals(1, server.requestCount)
        }
        repo.invalidate()
    }

    // R6: offline download fails fast without touching the network.
    @Test fun `offline download fails fast without touching the network`() = runTest {
        val filesDir = temporary.newFolder("lexicon_offline")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        MockWebServer().use { server ->
            val manager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                        expectedCompressedBytes = 1L,
                        expectedSha256 = null,
                        requiredFreeMb = 1L,
                    ),
                ),
                connectivityCheck = { false },
            )
            val result = manager.downloadLexicon(LexiconTier.SLIM)
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message?.contains("offline") == true)
            assertEquals(0, server.requestCount)
        }
        repo.invalidate()
    }

    // S6: a forged Content-Length is rejected before a single byte is
    // written — downloadSpec requires the declared length to equal the
    // pinned expected bytes, so a server (or proxy) claiming a larger
    // body cannot smuggle extra bytes past the length gate, and the old
    // installed DB is preserved.
    @Test fun `downloadLexicon rejects a forged Content-Length before writing anything`() = runTest {
        val filesDir = temporary.newFolder("files_forged_length")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "seed-old")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())

        val slimDb = temporary.newFile("tier_slim_forged.db")
        createLexiconDb(slimDb, tag = "mobile-slim")
        val slimGz = gzipFileBytes(slimDb)
        val slimSha = sha256(slimGz)

        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(Buffer().write(slimGz))
                    .setHeader("Content-Length", (slimGz.size + 1000).toString()),
            )
            val manager = LexiconDownloadManager(
                engineHostFactory = testEngineHostFactory(),
                context = mockContext(filesDir),
                repository = repo,
                freeStorageMb = { 2000L },
                tierSpecs = mapOf(
                    LexiconTier.SLIM to LexiconSourceSpec(
                        assetUrl = server.url("/lexicon_slim.db.gz").toString(),
                        expectedCompressedBytes = slimGz.size.toLong(),
                        expectedSha256 = slimSha,
                        requiredFreeMb = LexiconTier.SLIM.requiredFreeMb,
                    ),
                ),
            )
            val result = manager.downloadLexicon(LexiconTier.SLIM)
            assertTrue("Expected failure, got $result", result.isFailure)
            // P4: the Content-Length check moved into the engine (the
            // catalog pin wins over the server's declared length), so the
            // failure now carries the engine's size-mismatch message.
            val message = result.exceptionOrNull()?.message.orEmpty()
            assertTrue(message, message.contains(DownloadRetryPolicy.SIZE_MISMATCH_ERROR))
            assertEquals("seed-old", repo.readMeta()["profile"])
            assertFalse(File(filesDir, "lexicon.db.gz.download").exists())
            assertFalse(File(filesDir, "lexicon.db.download").exists())
        }
        repo.invalidate()
    }

    @Test fun `startup sweep removes only stale lexicon temps (persona temps deliberately kept)`() {
        val filesDir = temporary.newFolder("sweep")
        File(filesDir, "lexicon.db.gz.download").writeText("stale")
        File(filesDir, "lexicon.db.download").writeText("stale")
        File(filesDir, "lexicon.db.tmp").writeText("stale")
        File(filesDir, "lexicon.db").writeText("real")
        File(filesDir, "keep.part").writeText("resume state")
        val persona = File(filesDir, "persona").apply { mkdirs() }
        File(persona, "memory.md.tmp").writeText("stale")
        File(persona, "memory.md").writeText("real")

        assertEquals(3, LexiconDownloadManager.sweepStaleTempFiles(filesDir))

        assertFalse(File(filesDir, "lexicon.db.gz.download").exists())
        assertFalse(File(filesDir, "lexicon.db.download").exists())
        assertFalse(File(filesDir, "lexicon.db.tmp").exists())
        // X-m16 Option B: persona/*.tmp is NEVER swept — PersonaMemoryStore
        // may be mid-atomicWrite on an IO thread (deferred construction),
        // and deleting its live temp is the #198 NoSuchFileException race.
        assertTrue(File(persona, "memory.md.tmp").exists())
        assertTrue(File(filesDir, "lexicon.db").exists())
        assertTrue(File(filesDir, "keep.part").exists())
        assertTrue(File(persona, "memory.md").exists())
    }

    @Test fun `startup sweep tolerates a missing persona dir`() {
        val filesDir = temporary.newFolder("sweep_no_persona")
        assertEquals(0, LexiconDownloadManager.sweepStaleTempFiles(filesDir))
    }

    // BG-P6: the startup sweep must not destroy the only copy of a verified
    // download. A reboot between transport commit and install leaves a
    // COMPLETED row pointing at `lexicon.db.gz.download`; the old
    // unconditional sweep deleted it and orphaned the row (device finding).
    @Test fun `startup sweep keeps files a durable row still references`() {
        val filesDir = temporary.newFolder("sweep_keep")
        File(filesDir, "lexicon.db.gz.download").writeText("completed transport")
        File(filesDir, "lexicon.db.download").writeText("gunzip temp")
        File(filesDir, "lexicon.db.tmp").writeText("seed temp")

        val removed = LexiconDownloadManager.sweepStaleTempFiles(
            filesDir,
            keep = setOf("lexicon.db.gz.download", "lexicon.db.tmp"),
        )

        // The kept download survives; the gunzip temp and the seed temp go.
        assertEquals(2, removed)
        assertTrue(File(filesDir, "lexicon.db.gz.download").exists())
        assertFalse(File(filesDir, "lexicon.db.download").exists())
        // The bundled-seed temp is always swept, even if a caller names it.
        assertFalse(File(filesDir, "lexicon.db.tmp").exists())
    }

    // BG-P6 acceptance (JVM half): a COMPLETED row whose destination survived
    // reattaches, installs, and is deleted.
    @Test fun `reattach installs a COMPLETED row whose destination survived`() = runBlocking {
        val filesDir = temporary.newFolder("reattach_install")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "seed-old")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        val candidate = temporary.newFile("reattach_new.db")
        createLexiconDb(candidate, tag = "full-new")
        val gz = gzipFileBytes(candidate)
        val destination = File(filesDir, "lexicon.db.gz.download")
        destination.writeBytes(gz)
        val dao = FakeDownloadRecordDao()
        dao.insertDownload(
            DownloadRecord(
                id = "row-install",
                url = "https://example.invalid/lexicon.db.gz",
                destination = destination.absolutePath,
                kind = DownloadRecord.KIND_LEXICON,
                label = "Full Lexicon",
                ownerKey = LexiconTier.FULL.name,
                totalBytes = gz.size.toLong(),
                downloadedBytes = gz.size.toLong(),
                status = DownloadStatus.COMPLETED,
                priority = 0,
                networkType = DownloadNetworkType.ANY,
                createdAt = 1L,
            ),
        )
        LexiconDownloadManager(
            context = mockContext(filesDir),
            repository = repo,
            freeStorageMb = { 2000L },
            tierSpecs = mapOf(
                LexiconTier.FULL to LexiconSourceSpec(
                    assetUrl = "https://example.invalid/lexicon.db.gz",
                    expectedCompressedBytes = gz.size.toLong(),
                    expectedSha256 = sha256(gz),
                    requiredFreeMb = 2000L,
                ),
            ),
            engineHostFactory = testEngineHostFactory(dao = dao),
        )

        withTimeout(15_000) {
            while (dao.getDownload("row-install") != null) delay(25)
        }
        assertEquals("full-new", repo.readMeta()["profile"])
        assertFalse("the install consumes the .gz", destination.exists())
        repo.invalidate()
    }

    // BG-P6 acceptance (JVM half): a COMPLETED row whose destination is gone
    // ends terminal with the row deleted, not an orphan that keeps the UI in a
    // fake "Downloading" state.
    @Test fun `reattach drops a COMPLETED row whose destination is gone`() = runBlocking {
        val filesDir = temporary.newFolder("reattach_orphan")
        createLexiconDb(File(filesDir, "lexicon.db"), tag = "seed-old")
        val repo = LexiconRepository(mockContext(filesDir), jdbcSqliteOpener())
        val dao = FakeDownloadRecordDao()
        dao.insertDownload(
            DownloadRecord(
                id = "row-orphan",
                url = "https://example.invalid/lexicon.db.gz",
                destination = File(filesDir, "lexicon.db.gz.download").absolutePath,
                kind = DownloadRecord.KIND_LEXICON,
                label = "Full Lexicon",
                ownerKey = LexiconTier.FULL.name,
                totalBytes = 10L,
                downloadedBytes = 10L,
                status = DownloadStatus.COMPLETED,
                priority = 0,
                networkType = DownloadNetworkType.ANY,
                createdAt = 1L,
            ),
        )
        LexiconDownloadManager(
            context = mockContext(filesDir),
            repository = repo,
            freeStorageMb = { 2000L },
            engineHostFactory = testEngineHostFactory(dao = dao),
        )

        withTimeout(15_000) {
            while (dao.getDownload("row-orphan") != null) delay(25)
        }
        // Nothing was installed and nothing was destroyed.
        assertEquals("seed-old", repo.readMeta()["profile"])
        repo.invalidate()
    }
}

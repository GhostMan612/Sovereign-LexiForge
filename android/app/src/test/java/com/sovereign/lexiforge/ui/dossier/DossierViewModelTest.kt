// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.dossier
import org.junit.runner.RunWith

import app.cash.turbine.test
import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.sovereign.lexiforge.data.lexicon.BacklinkFilter
import com.sovereign.lexiforge.data.lexicon.BacklinkReferrer
import com.sovereign.lexiforge.data.lexicon.LexiconCursor
import com.sovereign.lexiforge.data.lexicon.LexiconDatabase
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.OntologyNeighbor
import com.sovereign.lexiforge.data.lexicon.RhymeMatch
import com.sovereign.lexiforge.data.lexicon.RhymeTier
import com.sovereign.lexiforge.data.lexicon.UnlinkedMention
import com.sovereign.lexiforge.data.lexicon.UserEdge
import com.sovereign.lexiforge.data.lexicon.UserLexiconDao
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordSense
import com.sovereign.lexiforge.data.lexicon.WordId
import com.sovereign.lexiforge.test.MainDispatcherRule
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.sql.DriverManager

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class DossierViewModelTest {
    @get:Rule val temporary = TemporaryFolder()

    // R8: shared Main-dispatcher rule (StandardTestDispatcher) replaces the
    // hand-rolled setMain/resetMain block.
    @get:Rule val mainDispatcherRule = MainDispatcherRule()
    private val testDispatcher get() = mainDispatcherRule.testDispatcher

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
                st.execute("CREATE TABLE etymology_nodes (id INTEGER PRIMARY KEY, lang_code TEXT NOT NULL, era_label TEXT NOT NULL DEFAULT 'Historical', lemma TEXT NOT NULL, gloss TEXT, word_id INTEGER REFERENCES words(id), UNIQUE(lang_code, lemma))")
                st.execute("CREATE TABLE etymology_edges (child_id INTEGER NOT NULL REFERENCES etymology_nodes(id), parent_id INTEGER NOT NULL REFERENCES etymology_nodes(id), rel_type TEXT NOT NULL, PRIMARY KEY (child_id, parent_id, rel_type))")
                st.execute("CREATE TABLE morphemes (id INTEGER PRIMARY KEY, form TEXT NOT NULL, kind TEXT NOT NULL, origin_lang TEXT, meaning TEXT, UNIQUE(form, kind))")
                st.execute("CREATE TABLE word_morphemes (word_id INTEGER NOT NULL REFERENCES words(id), morpheme_id INTEGER NOT NULL REFERENCES morphemes(id), position INTEGER NOT NULL, PRIMARY KEY (word_id, morpheme_id, position))")
                st.execute("CREATE TABLE doublet_pairs (word_id_a INTEGER NOT NULL REFERENCES words(id), word_id_b INTEGER NOT NULL REFERENCES words(id), shared_root_hint TEXT, PRIMARY KEY (word_id_a, word_id_b))")
                st.execute("CREATE TABLE pie_roots (id INTEGER PRIMARY KEY, root_lemma TEXT NOT NULL UNIQUE, core_meaning TEXT NOT NULL, notes TEXT, etym_node_id INTEGER REFERENCES etymology_nodes(id))")
                st.execute("CREATE VIRTUAL TABLE lexicon_fts USING fts5(word_id UNINDEXED, lemma, definitions, tokenize = 'porter unicode61')")
                st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (1, 'cordial', 'Warm and friendly.')")
                st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (2, 'fragile', 'Easily broken or damaged.')")
                st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (3, 'vigilant', 'Keeping careful watch.')")
                st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES (6, 'petrichor', 'The scent of rain on dry earth.')")

                // Eligible Word-of-the-Day pool ordered by freq_rank:
                // index 0: cordial (rank 100), index 1: fragile (rank 200), index 2: vigilant (rank 300)
                st.execute("INSERT INTO words VALUES (1, 'cordial', 'cordial', 'adj', '/ˈkɔːr.dʒəl/', 'cor·dial', 2, '10', 100, '14c Latin', 'From Latin cor (heart).')")
                st.execute("INSERT INTO words VALUES (2, 'fragile', 'fragile', 'adj', '/ˈfrædʒ.əl/', 'frag·ile', 2, '10', 200, '16c Latin', 'From Latin fragilis (easily broken).')")
                st.execute("INSERT INTO words VALUES (3, 'vigilant', 'vigilant', 'adj', '/ˈvɪdʒ.ɪ.lənt/', 'vig·i·lant', 3, '100', 300, '15c Latin', 'From Latin vigilare (to keep watch).')")
                // Duplicate POS row for cordial should be deduplicated out of the daily pool.
                st.execute("INSERT INTO words VALUES (4, 'cordial', 'cordial', 'noun', '/ˈkɔːr.dʒəl/', 'cor·dial', 2, '10', 400, '14c Latin', 'A sweet liqueur.')")
                // Missing syllable_text -> excluded from Word-of-the-Day pool despite low freq_rank.
                st.execute("INSERT INTO words VALUES (5, 'rhythm', 'rhythm', 'noun', '/ˈrɪð.əm/', NULL, 2, '10', 50, '16c Greek', 'From Greek rhythmos.')")
                // Missing etymology_summary -> excluded from Word-of-the-Day pool despite low freq_rank.
                st.execute("INSERT INTO words VALUES (6, 'petrichor', 'petrichor', 'noun', '/ˈpɛt.rɪ.kɔːr/', 'pe·tri·chor', 3, '100', 60, '20c English', NULL)")
                // Proper noun -> excluded from Word-of-the-Day pool.
                st.execute("INSERT INTO words VALUES (7, 'Apollo', 'apollo', 'name', '/əˈpɒl.oʊ/', 'A·pol·lo', 3, '010', 70, 'Greek', 'From Greek Apollon.')")
                // Bound suffix morpheme -> excluded from Word-of-the-Day pool despite very low freq_rank.
                st.execute("INSERT INTO words VALUES (8, '-long', '-long', 'suffix', '/lɔːŋ/', 'long', 1, '1', 10, 'Old English', 'From long.')")

                st.execute("INSERT INTO db_meta VALUES ('word_count', '8')")
                st.execute("INSERT INTO db_meta VALUES ('schema_version', '2')")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (1, 0, 'Warm and friendly.')")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (2, 0, 'Easily broken or damaged.')")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (3, 0, 'Keeping careful watch.')")
                st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (6, 0, 'The scent of rain on dry earth.')")
            }
        }
        val context = mockk<Context>().apply { every { this@apply.filesDir } returns filesDir }
        return LexiconRepository(context, jdbcSqliteOpener())
    }

    @Test fun `cold launch starts with empty query and loads deterministic Word of the Day`() = runTest(testDispatcher) {
        val repo = buildRepository()
        try {
            val app = mockk<Application>(relaxed = true)
            // 3 eligible words: [cordial, fragile, vigilant]. 20001 % 3 == 0 -> cordial.
            val vmDay0 = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
            assertEquals("", vmDay0.uiState.value.query)
            assertTrue(vmDay0.uiState.value.isWordOfTheDay)

            advanceUntilIdle()
            assertEquals("", vmDay0.uiState.value.query)
            assertTrue(vmDay0.uiState.value.isWordOfTheDay)
            assertEquals("cordial", vmDay0.uiState.value.word)
            assertEquals("cordial", vmDay0.uiState.value.dossier?.lemma)
            assertNull(vmDay0.uiState.value.error)
            assertEquals(8, vmDay0.uiState.value.starterSeedWords)

            // Next epoch day rotates deterministically: 20002 % 3 == 1 -> fragile.
            val vmDay1 = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_002L })
            advanceUntilIdle()
            assertEquals("", vmDay1.uiState.value.query)
            assertTrue(vmDay1.uiState.value.isWordOfTheDay)
            assertEquals("fragile", vmDay1.uiState.value.dossier?.lemma)

            // Day +2 -> vigilant (never rhythm, petrichor, or Apollo).
            val vmDay2 = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_003L })
            advanceUntilIdle()
            assertEquals("vigilant", vmDay2.uiState.value.dossier?.lemma)
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `selectWord populates query and clearQuery restores empty search and Word of the Day`() = runTest(testDispatcher) {
        val repo = buildRepository()
        try {
            val app = mockk<Application>(relaxed = true)
            val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
            advanceUntilIdle()
            assertEquals("cordial", vm.uiState.value.dossier?.lemma)
            assertEquals("", vm.uiState.value.query)

            vm.selectWord("petrichor")
            advanceUntilIdle()
            assertEquals("petrichor", vm.uiState.value.query)
            assertFalse(vm.uiState.value.isWordOfTheDay)
            assertNotNull(vm.uiState.value.dossier)
            assertEquals("petrichor", vm.uiState.value.dossier?.lemma)

            vm.clearQuery()
            advanceUntilIdle()
            assertEquals("", vm.uiState.value.query)
            assertTrue(vm.uiState.value.isWordOfTheDay)
            assertEquals("cordial", vm.uiState.value.dossier?.lemma)
            assertNull(vm.uiState.value.error)
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `description query falls back to reverseSearch matches instead of not-found`() = runTest(testDispatcher) {
        val repo = buildRepository()
        try {
            val app = mockk<Application>(relaxed = true)
            val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
            advanceUntilIdle()
            assertEquals("cordial", vm.uiState.value.dossier?.lemma)

            // "scent of rain" is not a lemma, so exact lookup misses; the
            // reverse-search fallback should surface petrichor as a chip
            // instead of the not-found error.
            vm.onQueryChange("scent of rain")
            advanceUntilIdle()
            assertNull(vm.uiState.value.dossier)
            assertNull(vm.uiState.value.error)
            assertTrue(vm.uiState.value.reverseMatches.contains("petrichor"))

            // Picking a reverse match loads its dossier and clears the matches.
            vm.selectWord("petrichor")
            advanceUntilIdle()
            assertEquals("petrichor", vm.uiState.value.dossier?.lemma)
            assertTrue(vm.uiState.value.reverseMatches.isEmpty())
            assertNull(vm.uiState.value.error)

            // A description with no match at all keeps the not-found error.
            vm.onQueryChange("zzzzqqq florp")
            advanceUntilIdle()
            assertNull(vm.uiState.value.dossier)
            assertTrue(vm.uiState.value.reverseMatches.isEmpty())
            assertNotNull(vm.uiState.value.error)
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `auto-read skips cold-start Word of the Day, speaks explicit search, and cancels on typing or clear`() = runTest(testDispatcher) {
        val repo = buildRepository()
        try {
            val app = mockk<Application>(relaxed = true)
            val voiceOutput = mockk<VoiceOutputEngine>(relaxed = true)
            every { voiceOutput.ttsError } returns kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
            // m36: the auto-read gate reads isSpeaking — model the orb as silent
            // explicitly, as AiVoiceViewModelTest and StudioViewModelTest do.
            every { voiceOutput.isSpeaking } returns kotlinx.coroutines.flow.MutableStateFlow(false)
            var autoRead = true
            val vm = DossierViewModel(
                application = app,
                lexicon = repo,
                ioDispatcher = testDispatcher,
                epochDayProvider = { 20_001L },
                voiceOutput = voiceOutput,
                isAutoReadEnabled = { autoRead },
            )
            advanceUntilIdle()
            assertEquals("cordial", vm.uiState.value.dossier?.lemma)
            // Cold-start Word of the Day must never auto-read.
            verify(exactly = 0) { voiceOutput.speakCadence(any()) }

            // Selecting a word triggers top-2 overview read-aloud.
            vm.selectWord("fragile")
            advanceUntilIdle()
            verify(exactly = 1) {
                voiceOutput.speakCadence(match { it.startsWith("fragile.") && it.contains("Easily broken") && it.contains("Etymology:") })
            }

            // Typing a new query cancels current playback immediately, then auto-reads once debounce completes.
            vm.onQueryChange("vigilant")
            verify(atLeast = 1) { voiceOutput.stop() }
            advanceUntilIdle()
            verify(exactly = 1) {
                voiceOutput.speakCadence(match { it.startsWith("vigilant.") && it.contains("Keeping careful watch") })
            }

            // Clearing the query cancels playback and restores Word of the Day without auto-reading.
            vm.clearQuery()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isWordOfTheDay)
            verify(exactly = 2) { voiceOutput.speakCadence(any()) }

            // Disabling auto-read prevents reading subsequent selections.
            autoRead = false
            vm.selectWord("petrichor")
            advanceUntilIdle()
            verify(exactly = 2) { voiceOutput.speakCadence(any()) }
        } finally {
            repo.invalidate()
        }
    }

    @Test fun `lexicon read failure is distinct from word not found`() = runTest(testDispatcher) {
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        every { repo.wordOfTheDay(any()) } returns "cordial"
        every { repo.lookupDossier(any()) } throws RuntimeException("no such column: freq_rank")
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
        advanceUntilIdle()
        val error = vm.uiState.value.error.orEmpty()
        assertTrue(error.contains("Lexicon couldn't be read"))
        assertTrue(error.contains("no such column"))
        assertFalse(error.contains("was not found"))
        assertNull(vm.uiState.value.dossier)
    }

    @Test fun `quarantine notice surfaces in UiState and dismiss clears it`() = runTest(testDispatcher) {
        // SW-J1/SW-k1: after ensureOpen quarantines the installed lexicon,
        // the dossier banner must carry the notice (not just the generic
        // starter-seed line), and dismissing it clears both state and repo.
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        every { repo.wordOfTheDay(any()) } returns null
        every { repo.starterSeedWordCount() } returns 10L
        every { repo.peekQuarantineNotice() } returns LexiconRepository.QuarantineEvent(
            quarantinedBytes = 138L * 1_048_576L,
            reason = "could not be opened after a retry",
        )
        every { repo.clearQuarantineNotice() } returns Unit
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
        advanceUntilIdle()
        assertEquals(10, vm.uiState.value.starterSeedWords)
        val notice = vm.uiState.value.quarantineNotice.orEmpty()
        assertTrue(notice.contains("could not be opened"))
        assertTrue(notice.contains("set aside"))
        assertTrue(notice.contains("starter lexicon was restored"))

        vm.dismissQuarantineNotice()
        assertNull(vm.uiState.value.quarantineNotice)
        verify(exactly = 1) { repo.clearQuarantineNotice() }
    }

    // SW-j2: a reverse-search DB failure is a read error, not "not found".
    @Test fun `reverse-search failure is a lexicon read error, not word not found`() = runTest(testDispatcher) {
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        every { repo.wordOfTheDay(any()) } returns null
        every { repo.lookupDossier(any()) } returns null
        every { repo.reverseSearch(any(), any()) } throws RuntimeException("database disk image is malformed")
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)

        vm.selectWord("zzzzqqq florp")
        advanceUntilIdle()
        val error = vm.uiState.value.error.orEmpty()
        assertTrue(error.contains("Lexicon couldn't be read"))
        assertTrue(error.contains("database disk image is malformed"))
        assertFalse(error.contains("was not found"))
        assertNull(vm.uiState.value.dossier)
        assertTrue(vm.uiState.value.reverseMatches.isEmpty())
    }

    // SW-j3: rhymes/ontology failures surface as a non-fatal note while the
    // dossier itself still loads.
    @Test fun `rhymes and ontology failures surface as a non-fatal note while the dossier still loads`() = runTest(testDispatcher) {
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        val dossier = WordDossier(
            id = WordId(1), lemma = "cordial", pos = "adj", ipa = null, syllableText = "cor·dial",
            syllableCount = 2, stressPattern = "10", firstEra = null, etymologySummary = null,
            senses = listOf(WordSense(0, "Warm and friendly.", emptyList(), null)),
            morphemes = emptyList(), doublets = emptyList(),
        )
        every { repo.wordOfTheDay(any()) } returns "cordial"
        every { repo.lookupDossier(any()) } returns dossier
        every { repo.findRhymes(any(), any(), any()) } throws RuntimeException("no such table: phonetics")
        every { repo.getOntology(any(), any()) } throws RuntimeException("no such table: ontology_edges")
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.dossier?.lemma)
        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.rhymes.isEmpty())
        assertTrue(vm.uiState.value.ontology.isEmpty())
        val note = vm.uiState.value.companionNote.orEmpty()
        assertTrue(note.contains("Rhymes"))
        assertTrue(note.contains("related words"))
        assertTrue(note.contains("couldn't be loaded"))
    }

    // W2: the per-dossier cached-asset byte total rides in UiState when
    // the repository can report it.
    @Test fun `offline byte total surfaces in UiState when the word has cached assets`() = runTest(testDispatcher) {
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        val dossier = WordDossier(
            id = WordId(1), lemma = "cordial", pos = "adj", ipa = null, syllableText = "cor·dial",
            syllableCount = 2, stressPattern = "10", firstEra = null, etymologySummary = null,
            senses = listOf(WordSense(0, "Warm and friendly.", emptyList(), null)),
            morphemes = emptyList(), doublets = emptyList(),
        )
        every { repo.wordOfTheDay(any()) } returns "cordial"
        every { repo.lookupDossier(any()) } returns dossier
        every { repo.findRhymes(any(), any(), any()) } returns emptyList()
        every { repo.getOntology(any(), any()) } returns emptyList()
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        every { repo.offlineBytesForWord(WordId(1)) } returns 12_345L
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.dossier?.lemma)
        assertNull(vm.uiState.value.error)
        assertEquals(12_345L, vm.uiState.value.offlineBytes)
    }

    // W2: an unreadable byte total degrades to null and never fails the load.
    @Test fun `offline byte total failure degrades to null without failing the load`() = runTest(testDispatcher) {
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        val dossier = WordDossier(
            id = WordId(1), lemma = "cordial", pos = "adj", ipa = null, syllableText = "cor·dial",
            syllableCount = 2, stressPattern = "10", firstEra = null, etymologySummary = null,
            senses = listOf(WordSense(0, "Warm and friendly.", emptyList(), null)),
            morphemes = emptyList(), doublets = emptyList(),
        )
        every { repo.wordOfTheDay(any()) } returns "cordial"
        every { repo.lookupDossier(any()) } returns dossier
        every { repo.findRhymes(any(), any(), any()) } returns emptyList()
        every { repo.getOntology(any(), any()) } returns emptyList()
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        every { repo.offlineBytesForWord(any()) } throws RuntimeException("cannot open offline_cache.db")
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.dossier?.lemma)
        assertNull(vm.uiState.value.error)
        assertNull(vm.uiState.value.offlineBytes)
    }

    // W8: the offline-availability predicate rides in UiState — online
    // means available even when the word is not installed.
    @Test fun `isAvailableOffline is true when online`() = runTest(testDispatcher) {
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        val dossier = WordDossier(
            id = WordId(1), lemma = "cordial", pos = "adj", ipa = null, syllableText = "cor·dial",
            syllableCount = 2, stressPattern = "10", firstEra = null, etymologySummary = null,
            senses = listOf(WordSense(0, "Warm and friendly.", emptyList(), null)),
            morphemes = emptyList(), doublets = emptyList(),
        )
        every { repo.wordOfTheDay(any()) } returns "cordial"
        every { repo.lookupDossier(any()) } returns dossier
        every { repo.findRhymes(any(), any(), any()) } returns emptyList()
        every { repo.getOntology(any(), any()) } returns emptyList()
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        every { repo.isAvailableOffline(any(), any()) } returns true
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L }, isOnlineProvider = { true })
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.dossier?.lemma)
        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.isAvailableOffline)
    }

    // W8: offline and not installed means not available.
    @Test fun `isAvailableOffline is false when offline and not installed`() = runTest(testDispatcher) {
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        val dossier = WordDossier(
            id = WordId(1), lemma = "cordial", pos = "adj", ipa = null, syllableText = "cor·dial",
            syllableCount = 2, stressPattern = "10", firstEra = null, etymologySummary = null,
            senses = listOf(WordSense(0, "Warm and friendly.", emptyList(), null)),
            morphemes = emptyList(), doublets = emptyList(),
        )
        every { repo.wordOfTheDay(any()) } returns "cordial"
        every { repo.lookupDossier(any()) } returns dossier
        every { repo.findRhymes(any(), any(), any()) } returns emptyList()
        every { repo.getOntology(any(), any()) } returns emptyList()
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        every { repo.isAvailableOffline(any(), any()) } returns false
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.dossier?.lemma)
        assertNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.isAvailableOffline)
    }

    // W8: an unreadable predicate degrades to false and never fails the load.
    @Test fun `isAvailableOffline failure degrades to false without failing the load`() = runTest(testDispatcher) {
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        val dossier = WordDossier(
            id = WordId(1), lemma = "cordial", pos = "adj", ipa = null, syllableText = "cor·dial",
            syllableCount = 2, stressPattern = "10", firstEra = null, etymologySummary = null,
            senses = listOf(WordSense(0, "Warm and friendly.", emptyList(), null)),
            morphemes = emptyList(), doublets = emptyList(),
        )
        every { repo.wordOfTheDay(any()) } returns "cordial"
        every { repo.lookupDossier(any()) } returns dossier
        every { repo.findRhymes(any(), any(), any()) } returns emptyList()
        every { repo.getOntology(any(), any()) } returns emptyList()
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        // isAvailableOffline deliberately unstubbed: the VM guard must
        // fail closed instead of failing the load.
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.dossier?.lemma)
        assertNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.isAvailableOffline)
    }

    // P4: after process death the VM restores the saved word instead of
    // reloading the Word of the Day.
    @Test fun `saved word restores instead of Word of the Day after process death`() = runTest(testDispatcher) {
        val repo = buildRepository()
        try {
            val app = mockk<Application>(relaxed = true)
            val handle = SavedStateHandle(
                mapOf(DossierViewModel.SAVED_WORD_KEY to "vigilant"),
            )
            val vm = DossierViewModel(
                app, repo, testDispatcher,
                epochDayProvider = { 20_001L },
                savedStateHandle = handle,
            )
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isWordOfTheDay)
            assertEquals("vigilant", vm.uiState.value.dossier?.lemma)
        } finally {
            repo.invalidate()
        }
    }

    // P4: selectWord persists the word into the handle; clearQuery drops it
    // so the next cold start shows the Word of the Day again.
    @Test fun `selectWord persists the word and clearQuery drops it`() = runTest(testDispatcher) {
        val repo = buildRepository()
        try {
            val app = mockk<Application>(relaxed = true)
            val handle = SavedStateHandle()
            val vm = DossierViewModel(
                app, repo, testDispatcher,
                epochDayProvider = { 20_001L },
                savedStateHandle = handle,
            )
            advanceUntilIdle()
            assertEquals("cordial", vm.uiState.value.dossier?.lemma)
            assertFalse(handle.contains(DossierViewModel.SAVED_WORD_KEY))

            vm.selectWord("petrichor")
            advanceUntilIdle()
            assertEquals("petrichor", vm.uiState.value.dossier?.lemma)
            assertEquals("petrichor", handle[DossierViewModel.SAVED_WORD_KEY])

            vm.clearQuery()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isWordOfTheDay)
            assertEquals("cordial", vm.uiState.value.dossier?.lemma)
            assertFalse(handle.contains(DossierViewModel.SAVED_WORD_KEY))
        } finally {
            repo.invalidate()
        }
    }

    // S2: Turbine adoption — the cold-launch UiState sequence as an ordered
    // emission stream, not three separate `value` snapshots: initial
    // (empty, not loading) -> loading -> summary-first Word of the Day
    // (dossier present, companions still loading) -> final Word of the Day.
    @Test fun `cold launch emits initial then loading then Word of the Day via Turbine`() = runTest(testDispatcher) {
        val repo = buildRepository()
        try {
            val app = mockk<Application>(relaxed = true)
            val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
            vm.uiState.test {
                val initial = awaitItem()
                assertEquals("", initial.query)
                assertNull(initial.dossier)
                assertFalse(initial.isLoading)
                testScheduler.advanceUntilIdle()
                val loading = awaitItem()
                assertTrue(loading.isLoading)
                val summary = awaitItem()
                assertFalse(summary.isLoading)
                assertTrue(summary.companionsLoading)
                assertEquals("cordial", summary.dossier?.lemma)
                val loaded = awaitItem()
                assertFalse(loaded.isLoading)
                assertFalse(loaded.companionsLoading)
                assertEquals("cordial", loaded.dossier?.lemma)
                assertEquals(8, loaded.starterSeedWords)
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            repo.invalidate()
        }
    }

    // S2: the selectWord transition as an ordered stream: the synchronous
    // query/word update (dossier still the old word, not loading) -> the
    // loading state -> the summary-first publish (new dossier, companions
    // still loading) -> the final dossier. The 200 ms debounce collector
    // fires during the advance but reloads nothing (word already matches,
    // dossier loaded), so no extra emission appears.
    @Test fun `selectWord emits query update then loading then the new dossier via Turbine`() = runTest(testDispatcher) {
        val repo = buildRepository()
        try {
            val app = mockk<Application>(relaxed = true)
            val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
            vm.uiState.test {
                awaitItem() // initial
                testScheduler.advanceUntilIdle()
                awaitItem() // loading (Word of the Day)
                val wotdSummary = awaitItem() // summary-first Word of the Day
                assertTrue(wotdSummary.companionsLoading)
                assertEquals("cordial", wotdSummary.dossier?.lemma)
                val wotd = awaitItem() // final Word of the Day
                assertFalse(wotd.companionsLoading)
                assertEquals("cordial", wotd.dossier?.lemma)
                vm.selectWord("petrichor")
                val picked = awaitItem()
                assertEquals("petrichor", picked.query)
                assertEquals("cordial", picked.dossier?.lemma)
                assertFalse(picked.isLoading)
                testScheduler.advanceUntilIdle()
                val loading = awaitItem()
                assertTrue(loading.isLoading)
                val summary = awaitItem() // summary-first: new dossier, companions pending
                assertFalse(summary.isLoading)
                assertTrue(summary.companionsLoading)
                assertEquals("petrichor", summary.dossier?.lemma)
                val loaded = awaitItem()
                assertFalse(loaded.isLoading)
                assertFalse(loaded.companionsLoading)
                assertEquals("petrichor", loaded.dossier?.lemma)
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            repo.invalidate()
        }
    }

    // P7: the generation flow refreshes the UI — this replaces the S2
    // stale-contract test (invalidate() notified nobody, so the UI kept
    // showing the previously loaded dossier). A generation bump now
    // re-queries and shows the new tier's definition without
    // re-selection, and the initial generation emission alone does not
    // re-query (drop(1) in the VM).
    @Test fun `generation bump refreshes the dossier without re-selection`() = runTest(testDispatcher) {
        val repo = mockk<LexiconRepository>()
        val generation = MutableStateFlow(0L)
        every { repo.generation } returns generation
        val v1 = WordDossier(
            id = WordId(1), lemma = "cordial", pos = "adj", ipa = null, syllableText = "cor·dial",
            syllableCount = 2, stressPattern = "10", firstEra = null, etymologySummary = null,
            senses = listOf(WordSense(0, "Warm and friendly.", emptyList(), null)),
            morphemes = emptyList(), doublets = emptyList(),
        )
        val v2 = v1.copy(senses = listOf(WordSense(0, "Changed definition.", emptyList(), null)))
        every { repo.wordOfTheDay(any()) } returns "cordial"
        every { repo.lookupDossier("cordial") } returnsMany listOf(v1, v2)
        every { repo.findRhymes(any(), any(), any()) } returns emptyList()
        every { repo.getOntology(any(), any()) } returns emptyList()
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
        advanceUntilIdle()
        assertEquals("Warm and friendly.", vm.uiState.value.dossier?.senses?.firstOrNull()?.definition)
        verify(exactly = 1) { repo.lookupDossier("cordial") }
        generation.value = 1L
        advanceUntilIdle()
        assertEquals("Changed definition.", vm.uiState.value.dossier?.senses?.firstOrNull()?.definition)
        verify(exactly = 2) { repo.lookupDossier("cordial") }
    }

    // W5: the offline-badge date formatter — ISO instants (with Z or an
    // offset) become a short local date; null/blank/garbage yields null.
    @Test fun `formatOfflineSavedDate parses ISO instants and rejects bad input`() {
        val utc = java.time.ZoneId.of("UTC")
        assertEquals("7 Dec 2026", formatOfflineSavedDate("2026-12-07T12:00:00Z", utc))
        assertEquals("7 Dec 2026", formatOfflineSavedDate("2026-12-07T12:00:00+00:00", utc))
        assertEquals("7 Dec 2026", formatOfflineSavedDate("2026-12-07T05:12:33.123456+00:00", utc))
        assertNull(formatOfflineSavedDate(null, utc))
        assertNull(formatOfflineSavedDate("", utc))
        assertNull(formatOfflineSavedDate("not a date", utc))
    }

    // W5 summary-first: the cold-launch stream publishes the dossier
    // header with companionsLoading=true and empty companions before the
    // final publish fills rhymes/ontology and clears the flag; both
    // publishes carry the offline save date from db_meta built_at.
    @Test fun `summary-first publish shows dossier while companions load, then clears the flag`() = runTest(testDispatcher) {
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        val dossier = WordDossier(
            id = WordId(1), lemma = "cordial", pos = "adj", ipa = null, syllableText = "cor·dial",
            syllableCount = 2, stressPattern = "10", firstEra = null, etymologySummary = null,
            senses = listOf(WordSense(0, "Warm and friendly.", emptyList(), null)),
            morphemes = emptyList(), doublets = emptyList(),
        )
        every { repo.wordOfTheDay(any()) } returns "cordial"
        every { repo.lookupDossier(any()) } returns dossier
        every { repo.findRhymes(any(), any(), any()) } returns
            listOf(RhymeMatch(WordId(2), "fragile", 2, "10", RhymeTier.PERFECT))
        every { repo.getOntology(any(), any()) } returns
            listOf(OntologyNeighbor(WordId(3), "vigilant", "SYN"))
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        every { repo.readMeta() } returns mapOf("built_at" to "2026-12-07T12:00:00Z")
        val app = mockk<Application>(relaxed = true)
        val vm = DossierViewModel(app, repo, testDispatcher, epochDayProvider = { 20_001L })
        vm.uiState.test {
            val initial = awaitItem()
            assertNull(initial.dossier)
            assertFalse(initial.isLoading)
            testScheduler.advanceUntilIdle()
            val loading = awaitItem()
            assertTrue(loading.isLoading)
            val summary = awaitItem()
            assertFalse(summary.isLoading)
            assertTrue(summary.companionsLoading)
            assertEquals("cordial", summary.dossier?.lemma)
            assertTrue(summary.rhymes.isEmpty())
            assertTrue(summary.ontology.isEmpty())
            assertEquals(formatOfflineSavedDate("2026-12-07T12:00:00Z"), summary.offlineSavedAt)
            assertNotNull(summary.offlineSavedAt)
            val loaded = awaitItem()
            assertFalse(loaded.companionsLoading)
            assertEquals(listOf("fragile"), loaded.rhymes.map { it.lemma })
            assertEquals(listOf("vigilant"), loaded.ontology.map { it.lemma })
            assertEquals(summary.offlineSavedAt, loaded.offlineSavedAt)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // ---- L3 backlinks (criteria 4, 5, 8, 9) ----
    //
    // The backlink tests stub the repository + user DAO with MockK,
    // exactly like the quarantine / SW-j3 tests above — no real DB.
    // The pure filter function (matchesBacklinkFilter) runs for real:
    // it is a top-level function, not a repository member, so it cannot
    // be stubbed on the mock and its semantics are exercised here
    // through the VM's per-referrer application (criterion 5).

    private fun backlinkDossier(
        id: WordId = WordId(1),
        lemma: String = "cordial",
        definition: String = "Warm and friendly.",
    ) = WordDossier(
        id = id, lemma = lemma, pos = "adj", ipa = null, syllableText = "cor·dial",
        syllableCount = 2, stressPattern = "10", firstEra = null, etymologySummary = null,
        senses = listOf(WordSense(0, definition, emptyList(), null)),
        morphemes = emptyList(), doublets = emptyList(),
    )

    private fun backlinkRepo(
        backlinkCount: Int = 1,
        backlinks: List<BacklinkReferrer> = listOf(BacklinkReferrer(WordId(2), "fragile", "SYN", 2)),
        mentions: List<UnlinkedMention> = listOf(
            UnlinkedMention(WordId(3), "vigilant", "Keeping careful … cordial … watch."),
        ),
        effectiveRefs: Map<WordId, Set<WordId>> = emptyMap(),
        dossier: WordDossier = backlinkDossier(),
    ): LexiconRepository {
        val repo = mockk<LexiconRepository>()
        every { repo.generation } returns MutableStateFlow(0L)
        every { repo.wordOfTheDay(any()) } returns "cordial"
        every { repo.lookupDossier("cordial") } returns dossier
        every { repo.findRhymes(any(), any(), any()) } returns emptyList()
        every { repo.getOntology(any(), any()) } returns emptyList()
        every { repo.starterSeedWordCount() } returns null
        every { repo.peekQuarantineNotice() } returns null
        every { repo.readMeta() } returns emptyMap()
        every { repo.offlineBytesForWord(any()) } returns 0L
        every { repo.isAvailableOffline(any(), any()) } returns false
        every { repo.getBacklinkCount(any()) } returns backlinkCount
        every { repo.getBacklinks(any(), any()) } returns backlinks
        every { repo.getUnlinkedMentions(any(), any(), any()) } returns mentions
        every { repo.getEffectiveReferences(any(), any()) } answers {
            // WordId is a @JvmInline value class: on the JVM the arg
            // arrives as its underlying Long, so firstArg<WordId>()
            // throws ClassCastException — read the Long and re-wrap.
            effectiveRefs[WordId(firstArg<Long>())] ?: emptySet()
        }
        return repo
    }

    private fun backlinkUserDao(
        edges: List<UserEdge> = emptyList(),
        filter: BacklinkFilter? = null,
    ): UserLexiconDao {
        val dao = mockk<UserLexiconDao>()
        coEvery { dao.getEdgesForTarget(any()) } returns edges
        coEvery { dao.getFilter(any()) } returns filter
        // The write methods (insertEdge / upsertFilter / deleteFilter)
        // are deliberately unstubbed: the VM swallows their failures,
        // and verify() below reads the recorded calls. Stubbing them
        // would pin their return types, which the contract does not.
        return dao
    }

    private fun backlinkVm(
        repo: LexiconRepository,
        dao: UserLexiconDao,
    ): DossierViewModel {
        val app = mockk<Application>(relaxed = true)
        return DossierViewModel(
            app, repo, testDispatcher,
            epochDayProvider = { 20_001L },
            userLexiconDao = dao,
        )
    }

    // L3 (criterion 8): backlink lists publish into UiState, the
    // loading flag clears on the final publish, and the nine-slot page
    // carries the backlink text.
    @Test fun `backlink lists publish into UiState with the loading flag cleared`() = runTest(testDispatcher) {
        val vm = backlinkVm(backlinkRepo(), backlinkUserDao())
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.dossier?.lemma)
        assertEquals(listOf("fragile"), vm.uiState.value.linkedReferences.map { it.lemma })
        assertEquals(2, vm.uiState.value.linkedReferences.first().edgeCount)
        assertEquals("SYN", vm.uiState.value.linkedReferences.first().relation)
        assertEquals(listOf("vigilant"), vm.uiState.value.unlinkedMentions.map { it.sourceLemma })
        assertFalse(vm.uiState.value.backlinksLoading)
        assertEquals(FilterState.NONE, vm.uiState.value.backlinkFilter.state)
        assertEquals("fragile", vm.uiState.value.sections.first { it.anchor == DossierAnchors.LINKED_REFERENCES }.text)
        assertEquals("vigilant", vm.uiState.value.sections.first { it.anchor == DossierAnchors.UNLINKED_MENTIONS }.text)
    }

    // L3 (criterion 8): a zero backlink count loads no backlink list —
    // the backlink list stays empty (so the screen renders no Linked
    // references section) and the backlink query never runs. Unlinked
    // mentions still load (DQ8 correction): a zero-backlink word is
    // exactly the word most likely to have mentions to convert.
    @Test fun `zero backlink count loads no backlink list but still loads mentions`() = runTest(testDispatcher) {
        val repo = backlinkRepo(backlinkCount = 0, backlinks = emptyList(), mentions = emptyList())
        val vm = backlinkVm(repo, backlinkUserDao())
        advanceUntilIdle()
        assertTrue(vm.uiState.value.linkedReferences.isEmpty())
        assertTrue(vm.uiState.value.unlinkedMentions.isEmpty())
        assertFalse(vm.uiState.value.backlinksLoading)
        verify(exactly = 1) { repo.getBacklinkCount(any()) }
        verify(exactly = 0) { repo.getBacklinks(any(), any()) }
        verify(exactly = 1) { repo.getUnlinkedMentions(any(), any(), any()) }
    }

    // L3 (DQ8): user edges merge in even when the lexicon count is zero
    // — the count covers lexicon edges only, the VM owns the merge.
    @Test fun `user edges merge into linked references when the lexicon count is zero`() = runTest(testDispatcher) {
        val repo = backlinkRepo(backlinkCount = 0, backlinks = emptyList(), mentions = emptyList())
        val dao = backlinkUserDao(
            edges = listOf(
                UserEdge(srcWordId = 2L, dstWordId = 1L, srcLemma = "fragile", dstLemma = "cordial", relType = "LINK", createdAt = 0L),
            ),
        )
        val vm = backlinkVm(repo, dao)
        advanceUntilIdle()
        assertEquals(listOf("fragile"), vm.uiState.value.linkedReferences.map { it.lemma })
        assertEquals("LINK", vm.uiState.value.linkedReferences.first().relation)
        assertEquals(1, vm.uiState.value.linkedReferences.first().edgeCount)
        assertTrue(vm.uiState.value.unlinkedMentions.isEmpty())
        verify(exactly = 0) { repo.getBacklinks(any(), any()) }
    }

    // L3: a user edge to a source that already links in the lexicon
    // dedupes by word id, summing counts, keeping the lexicon relation.
    @Test fun `user edge dedupes against a lexicon backlink summing counts`() = runTest(testDispatcher) {
        val dao = backlinkUserDao(
            edges = listOf(
                UserEdge(srcWordId = 2L, dstWordId = 1L, srcLemma = "fragile", dstLemma = "cordial", relType = "LINK", createdAt = 0L),
            ),
        )
        val vm = backlinkVm(backlinkRepo(), dao)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.linkedReferences.size)
        assertEquals("fragile", vm.uiState.value.linkedReferences.first().lemma)
        assertEquals(3, vm.uiState.value.linkedReferences.first().edgeCount)
        assertEquals("SYN", vm.uiState.value.linkedReferences.first().relation)
    }

    // L3 (criterion 3): a source the user already linked leaves the
    // unlinked list — the two lists are disjoint by construction.
    @Test fun `user-linked sources are filtered out of unlinked mentions`() = runTest(testDispatcher) {
        val dao = backlinkUserDao(
            edges = listOf(
                UserEdge(srcWordId = 3L, dstWordId = 1L, srcLemma = "vigilant", dstLemma = "cordial", relType = "LINK", createdAt = 0L),
            ),
        )
        val vm = backlinkVm(backlinkRepo(), dao)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.unlinkedMentions.isEmpty())
        assertEquals(listOf("fragile", "vigilant"), vm.uiState.value.linkedReferences.map { it.lemma }.sorted())
    }

    // L3 (criterion 4): converting a mention inserts the user edge and
    // reloads the word; on the reload the mention has moved from the
    // unlinked list to the linked list (the second answers below model
    // the post-convert store state).
    @Test fun `convertMentionToLink inserts the edge and the mention moves on reload`() = runTest(testDispatcher) {
        val repo = backlinkRepo()
        val dao = backlinkUserDao()
        val movedEdge = UserEdge(srcWordId = 3L, dstWordId = 1L, srcLemma = "vigilant", dstLemma = "cordial", relType = "LINK", createdAt = 0L)
        coEvery { dao.getEdgesForTarget(any()) } returnsMany listOf(emptyList(), listOf(movedEdge))
        every { repo.getUnlinkedMentions(any(), any(), any()) } returnsMany listOf(
            listOf(UnlinkedMention(WordId(3), "vigilant", "Keeping careful … cordial … watch.")),
            emptyList(),
        )
        val vm = backlinkVm(repo, dao)
        advanceUntilIdle()
        assertEquals(listOf("vigilant"), vm.uiState.value.unlinkedMentions.map { it.sourceLemma })
        assertEquals(listOf("fragile"), vm.uiState.value.linkedReferences.map { it.lemma })

        vm.convertMentionToLink(vm.uiState.value.unlinkedMentions.first())
        advanceUntilIdle()
        coVerify { dao.insertEdge(match { it.srcWordId == 3L && it.dstWordId == 1L && it.srcLemma == "vigilant" && it.relType == "LINK" }) }
        verify(exactly = 2) { repo.lookupDossier("cordial") }
        assertEquals("cordial", vm.uiState.value.dossier?.lemma)
        assertTrue(vm.uiState.value.unlinkedMentions.isEmpty())
        assertEquals(listOf("fragile", "vigilant"), vm.uiState.value.linkedReferences.map { it.lemma }.sorted())
    }

    // L3 (criterion 5 + 9): setting a filter persists it (normalised),
    // updates state, and re-applies it to the lists without a full
    // dossier reload; clearing it deletes the persisted filter and
    // restores the full lists. Effective references here: fragile
    // references vigilant, vigilant references nothing — so
    // include={vigilant} keeps fragile and drops vigilant.
    @Test fun `filter set and clear persist, update state, and re-apply without a dossier reload`() = runTest(testDispatcher) {
        val repo = backlinkRepo(
            backlinks = listOf(
                BacklinkReferrer(WordId(2), "fragile", "SYN", 2),
                BacklinkReferrer(WordId(3), "vigilant", "SYN", 1),
            ),
            effectiveRefs = mapOf(
                WordId(2) to setOf(WordId(3)),
                WordId(3) to emptySet(),
            ),
        )
        every { repo.lookupDossier("vigilant") } returns backlinkDossier(id = WordId(3), lemma = "vigilant", definition = "Keeping careful watch.")
        every { repo.lookupDossier("fragile") } returns backlinkDossier(id = WordId(2), lemma = "fragile", definition = "Easily broken or damaged.")
        val dao = backlinkUserDao()
        val vm = backlinkVm(repo, dao)
        advanceUntilIdle()
        assertEquals(listOf("fragile", "vigilant"), vm.uiState.value.linkedReferences.map { it.lemma }.sorted())
        assertEquals(FilterState.NONE, vm.uiState.value.backlinkFilter.state)

        // Messy input normalises to lemma_lower, deduped, sorted.
        vm.setBacklinkFilter(listOf(" Vigilant ", "VIGILANT"), listOf("Fragile ", "fragile"))
        advanceUntilIdle()
        coVerify {
            dao.upsertFilter(
                match { it.wordLemma == "cordial" && it.includeLemmas == "vigilant" && it.excludeLemmas == "fragile" },
            )
        }
        assertEquals(listOf("vigilant"), vm.uiState.value.backlinkFilter.include)
        assertEquals(listOf("fragile"), vm.uiState.value.backlinkFilter.exclude)
        assertEquals(FilterState.BOTH, vm.uiState.value.backlinkFilter.state)
        assertEquals(listOf("fragile"), vm.uiState.value.linkedReferences.map { it.lemma })
        // No full reload: the dossier lookup ran once, for the initial load.
        verify(exactly = 1) { repo.lookupDossier("cordial") }

        vm.clearBacklinkFilter()
        advanceUntilIdle()
        coVerify { dao.deleteFilter("cordial") }
        assertTrue(vm.uiState.value.backlinkFilter.include.isEmpty())
        assertTrue(vm.uiState.value.backlinkFilter.exclude.isEmpty())
        assertEquals(FilterState.NONE, vm.uiState.value.backlinkFilter.state)
        assertEquals(listOf("fragile", "vigilant"), vm.uiState.value.linkedReferences.map { it.lemma }.sorted())
        verify(exactly = 1) { repo.lookupDossier("cordial") }
    }

    // L3 (criterion 9, VM half): a persisted filter restores on load
    // and applies to the lists. The Room round-trip itself (insert →
    // new DAO instance → read back; other word reads empty) is covered
    // by UserLexiconDatabaseTest, not here.
    @Test fun `persisted filter restores on load and applies to the lists`() = runTest(testDispatcher) {
        val repo = backlinkRepo(
            backlinks = listOf(
                BacklinkReferrer(WordId(2), "fragile", "SYN", 2),
                BacklinkReferrer(WordId(3), "vigilant", "SYN", 1),
            ),
            effectiveRefs = mapOf(
                WordId(2) to setOf(WordId(3)),
                WordId(3) to emptySet(),
            ),
        )
        every { repo.lookupDossier("vigilant") } returns backlinkDossier(id = WordId(3), lemma = "vigilant", definition = "Keeping careful watch.")
        val dao = backlinkUserDao(
            filter = BacklinkFilter(wordLemma = "cordial", includeLemmas = "vigilant", excludeLemmas = "", updatedAt = 0L),
        )
        val vm = backlinkVm(repo, dao)
        advanceUntilIdle()
        coVerify { dao.getFilter("cordial") }
        assertEquals(listOf("vigilant"), vm.uiState.value.backlinkFilter.include)
        assertEquals(FilterState.INCLUDE_ONLY, vm.uiState.value.backlinkFilter.state)
        assertEquals(listOf("fragile"), vm.uiState.value.linkedReferences.map { it.lemma })
    }

    // L3: an include lemma with no dossier row matches nothing — it
    // cannot appear in any referrer's effective references.
    @Test fun `unresolvable include lemma matches no referrer`() = runTest(testDispatcher) {
        val repo = backlinkRepo()
        every { repo.lookupDossier("zzzzqqq") } returns null
        val vm = backlinkVm(repo, backlinkUserDao())
        advanceUntilIdle()
        assertEquals(listOf("fragile"), vm.uiState.value.linkedReferences.map { it.lemma })

        vm.setBacklinkFilter(listOf("zzzzqqq"), emptyList())
        advanceUntilIdle()
        assertTrue(vm.uiState.value.linkedReferences.isEmpty())
        assertEquals(FilterState.INCLUDE_ONLY, vm.uiState.value.backlinkFilter.state)
    }

    // L3: a backlink-leg failure is non-fatal — the dossier still loads
    // and the note names linked references.
    @Test fun `backlink leg failure is a non-fatal companion note`() = runTest(testDispatcher) {
        val repo = backlinkRepo()
        every { repo.getBacklinkCount(any()) } throws RuntimeException("no such table: ontology_edges")
        val vm = backlinkVm(repo, backlinkUserDao())
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.dossier?.lemma)
        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.linkedReferences.isEmpty())
        assertTrue(vm.uiState.value.unlinkedMentions.isEmpty())
        assertFalse(vm.uiState.value.backlinksLoading)
        val note = vm.uiState.value.companionNote.orEmpty()
        assertTrue(note.contains("linked references"))
        assertTrue(note.contains("couldn't be loaded"))
    }

    // L3: combined companion failures name each failed leg, in display
    // order, with the pre-L3 single/two-leg strings unchanged.
    @Test fun `combined companion failures name each failed leg`() = runTest(testDispatcher) {
        val repo = backlinkRepo()
        every { repo.findRhymes(any(), any(), any()) } throws RuntimeException("no such table: phonetics")
        every { repo.getBacklinkCount(any()) } throws RuntimeException("no such table: ontology_edges")
        val vm = backlinkVm(repo, backlinkUserDao())
        advanceUntilIdle()
        assertEquals("cordial", vm.uiState.value.dossier?.lemma)
        assertNull(vm.uiState.value.error)
        val note = vm.uiState.value.companionNote.orEmpty()
        assertTrue(note.contains("Rhymes"))
        assertTrue(note.contains("linked references"))
        assertTrue(note.contains("couldn't be loaded"))
        assertEquals("Rhymes and linked references couldn't be loaded.", note)
    }
}

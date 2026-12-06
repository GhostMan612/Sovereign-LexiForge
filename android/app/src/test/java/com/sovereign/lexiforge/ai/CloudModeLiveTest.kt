// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.data.lexicon.EtymologyNode
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.RhymeMatch
import com.sovereign.lexiforge.data.lexicon.RhymeTier
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordSense
import com.sovereign.lexiforge.data.studio.MapNodeEntity
import com.sovereign.lexiforge.data.studio.MindMapEntity
import com.sovereign.lexiforge.data.studio.StudioDao
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Optional hybrid-cloud smoke test. Skipped unless explicitly enabled:
 *   LEXIFORGE_LIVE_CLOUD=1 LEXIFORGE_CLOUD_URL=https://.../v1 \
 *   LEXIFORGE_CLOUD_KEY=... LEXIFORGE_CLOUD_MODEL=gpt-4o-mini ./gradlew testDebugUnitTest
 * The offline test suite never contacts the network.
 */
class CloudModeLiveTest {
    @Test
    fun `cloud engine dispatches grounded tools`() = runBlocking {
        val url = System.getenv("LEXIFORGE_CLOUD_URL")
        assumeTrue(System.getenv("LEXIFORGE_LIVE_CLOUD") == "1" && !url.isNullOrBlank())

        val lexicon = mockk<LexiconRepository>()
        val dao = mockk<StudioDao>(relaxed = true)
        val voice = mockk<VoiceOutputEngine>(relaxed = true)
        val fastPath = mockk<FastPathRouter>()

        coEvery { fastPath.tryHandle(any()) } returns null
        every { lexicon.lookupDossier("melancholy") } returns WordDossier(
            id = 9L, lemma = "melancholy", pos = "noun", ipa = "/ˈmɛlənkəli/",
            syllableText = "mel·an·chol·y", syllableCount = 4, stressPattern = "1020",
            firstEra = "Middle English", etymologySummary = "Greek melas + chole",
            senses = listOf(WordSense(0, "a gloomy mood", emptyList(), null)),
            morphemes = emptyList(), doublets = emptyList(),
        )
        every { lexicon.findRhymes(any(), any(), any()) } returns listOf(
            RhymeMatch(1L, "folly", 2, "10", RhymeTier.SLANT),
        )
        every { lexicon.traceEtymology(any()) } returns listOf(
            EtymologyNode(1L, 1, "der", "grc", "Ancient Greek", "melas", "black", null),
        )
        coEvery { dao.getMap(any()) } returns MindMapEntity(id = 1L, title = "LexiForge Studio")
        coEvery { dao.getSeedNode(any()) } returns MapNodeEntity(id = 1L, mapId = 1L, label = "melancholy", x = 0f, y = 0f)
        coEvery { dao.upsertNode(any()) } returns 2L
        coEvery { dao.upsertEdge(any()) } returns 1L

        val registry = LexiconToolRegistry(lexicon, dao, voice)
        val provider = OpenAiCompatibleLlmProvider(
            baseUrl = url!!,
            model = System.getenv("LEXIFORGE_CLOUD_MODEL") ?: "gpt-4o-mini",
            apiKey = System.getenv("LEXIFORGE_CLOUD_KEY") ?: "",
        )
        val orchestrator = AiOrchestrator(fastPath, registry, provider, maxHops = 2)

        val turn = orchestrator.handleUserUtterance(
            "Give me two slant rhymes for melancholy, trace its Greek roots, and pin the top rhyme",
        )
        assertTrue("expected grounded tool calls, got: ${turn.toolEvents}", turn.toolEvents.isNotEmpty())
    }
}

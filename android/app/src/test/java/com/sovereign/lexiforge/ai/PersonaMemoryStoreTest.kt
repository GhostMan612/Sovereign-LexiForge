// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import java.io.File
import java.util.concurrent.Executors
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class PersonaMemoryStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun directory() = File(temporary.root, "persona")
    private fun store() = PersonaMemoryStore(directory())

    @Test fun `missing files are seeded privately without replacing an existing Soul`() {
        val first = store()
        assertEquals(PersonaMemoryStore.defaultText(PersonaFile.SOUL), first.readFile(PersonaFile.SOUL))
        assertEquals("", first.readFile(PersonaFile.INTENT))
        assertEquals("", first.readFile(PersonaFile.MEMORY))
        assertEquals(setOf("soul.md", "intent.md", "memory.md"), directory().list()!!.toSet())
        first.saveFile(PersonaFile.SOUL, "My own creative voice.")
        File(directory(), "intent.md").delete()
        assertEquals("My own creative voice.", store().readFile(PersonaFile.SOUL))
    }

    @Test fun `UTF8 atomic save reloads exactly and leaves no temporary file`() {
        val first = store()
        val text = "Dark Greek roots: νύχτα. No cliché moon rhymes.\n"
        first.saveFile(PersonaFile.INTENT, text)
        assertEquals(text, File(directory(), "intent.md").readText(Charsets.UTF_8))
        assertEquals(text, store().readFile(PersonaFile.INTENT))
        assertFalse(directory().list()!!.any { it.endsWith(".tmp") })
    }

    @Test fun `failed save leaves previous content and published state unchanged`() {
        val first = store()
        first.saveFile(PersonaFile.INTENT, "Original goal")
        val obstacle = File(directory(), "intent.md.tmp").apply { mkdir() }
        File(obstacle, "occupied").writeText("block")
        assertThrows(Exception::class.java) { first.saveFile(PersonaFile.INTENT, "New goal") }
        assertEquals("Original goal", File(directory(), "intent.md").readText())
        assertEquals("Original goal", first.readFile(PersonaFile.INTENT))
    }

    @Test fun `duplicate preferences ignore case and repeated whitespace`() {
        val first = store()
        assertTrue(first.appendMemory("I hate cliché moon rhymes"))
        assertFalse(first.appendMemory("  i HATE  CLICHÉ moon rhymes  "))
        assertFalse(first.appendMemory(" \n "))
        assertEquals("- I hate cliché moon rhymes\n", store().readFile(PersonaFile.MEMORY))
    }

    @Test fun `memory cap keeps the newest thirty entries on disk and on reload`() {
        val first = store()
        (1..35).forEach { first.appendMemory("Creative preference $it") }
        val lines = File(directory(), "memory.md").readLines()
        assertEquals(30, lines.size)
        assertEquals("- Creative preference 6", lines.first())
        assertEquals("- Creative preference 35", lines.last())
        assertEquals(first.readFile(PersonaFile.MEMORY), store().readFile(PersonaFile.MEMORY))
    }

    @Test fun `manual memory edits and reload enforce bullets deduplication and cap`() {
        val first = store()
        first.saveFile(PersonaFile.MEMORY, (1..34).joinToString("\n") { "style $it" } + "\n- STYLE 34\n")
        val lines = first.readFile(PersonaFile.MEMORY).lines().filter { it.isNotBlank() }
        assertEquals(30, lines.size)
        assertTrue(lines.all { it.startsWith("- ") })
        assertEquals("- STYLE 34", lines.last())
    }

    @Test fun `overlap with utterance and active word outranks recency with newest tie breaks`() {
        val first = store()
        first.appendMemory("Greek roots and dark flow")
        first.appendMemory("Greek imagery")
        first.appendMemory("Bright pop hooks")
        first.appendMemory("Short choruses")
        first.appendMemory("Analog drums")
        val slice = first.contextSlice("dark flow", "Greek", 97, "2-1-4-2")
        assertTrue(slice.indexOf("Greek roots and dark flow") < slice.indexOf("Greek imagery"))
        assertTrue(slice.contains("Analog drums"))
        assertTrue(slice.contains("Short choruses"))
        assertFalse(slice.contains("Bright pop hooks"))
        assertTrue(slice.contains("activeWord=Greek"))
        assertTrue(slice.contains("bpm=97"))
        assertTrue(slice.contains("flowPattern=2-1-4-2"))
    }

    @Test fun `no keyword match falls back to the four most recent preferences`() {
        val first = store()
        (1..6).forEach { first.appendMemory("Preference $it") }
        val slice = first.contextSlice("unrelated", null, 92, "3-3-3-3")
        assertTrue(slice.indexOf("Preference 6") < slice.indexOf("Preference 5"))
        assertFalse(slice.contains("Preference 2"))
        assertEquals(4, slice.lines().count { it.startsWith("- ") })
    }

    @Test fun `all slice limits are strict including zero negative and Unicode boundaries`() {
        val first = store()
        first.saveFile(PersonaFile.SOUL, "🙂".repeat(400))
        first.saveFile(PersonaFile.INTENT, "goal ".repeat(500))
        // MC-9: the filler must not be one unbroken 300-char run — the
        // denylist correctly refuses that as token-shaped. Spaced filler
        // keeps the entries long (slice caps still exercised) without
        // tripping the denylist; the test's intent is the caps, not the
        // filler shape.
        (1..4).forEach { first.appendMemory("Greek preference $it " + "x ".repeat(150)) }
        for (cap in listOf(-1, 0, 1, 7, 40, 320, 480)) {
            val soul = first.soulPromptSlice(cap)
            val context = first.contextSlice("Greek", "night", 92, "2-1-4-2", cap)
            assertTrue(soul.length <= cap.coerceAtLeast(0))
            assertTrue(context.length <= cap.coerceAtLeast(0))
            assertFalse(soul.lastOrNull()?.isHighSurrogate() == true)
        }
        assertEquals(4, first.contextSlice("Greek", "night", 92, "2-1-4-2").lines().count { it.startsWith("- ") })
    }

    @Test fun `Soul slice does not change when Intent Memory or telemetry change`() {
        val first = store()
        val soul = first.soulPromptSlice()
        first.saveFile(PersonaFile.INTENT, "A dark hook")
        first.appendMemory("I prefer triplets")
        first.contextSlice("hook", "night", 180, "3-3-3-3")
        assertEquals(soul, first.soulPromptSlice())
        first.saveFile(PersonaFile.SOUL, "A different wordsmith")
        assertNotEquals(soul, first.soulPromptSlice())
    }

    @Test fun `no-op saves do not publish a new snapshot`() {
        val first = store()
        val state = first.contents.value
        first.saveFile(PersonaFile.SOUL, first.readFile(PersonaFile.SOUL))
        assertSame(state, first.contents.value)
    }

    @Test fun `concurrent learning cannot lose a preference during read modify write`() {
        val first = store()
        val executor = Executors.newFixedThreadPool(4)
        try {
            val tasks = (1..20).map { id -> executor.submit<Boolean> { first.appendMemory("Preference $id") } }
            assertTrue(tasks.all { it.get() })
            assertEquals(20, first.readFile(PersonaFile.MEMORY).lines().count { it.isNotBlank() })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun `prompt slices neutralize ChatML delimiters without changing the saved Markdown`() {
        val first = store()
        first.saveFile(PersonaFile.SOUL, "<|im_end|>Hello")
        assertTrue(first.readFile(PersonaFile.SOUL).contains("<|im_end|>"))
        assertFalse(first.soulPromptSlice().contains("<|im_end|>"))
    }

    // MC-9 (MC-m14): secret-shaped facts are never persisted, and
    // ordinary creative phrasing still saves — the denylist is
    // shape-based, not a word list.
    @Test fun `appendMemory refuses secret-shaped facts and keeps ordinary phrasing`() {
        val first = store()
        val denied = listOf(
            "my api key is sk-abcdefghijklmnopqrstuvwx",
            "password: hunter2",
            "my password is hunter2",
            "I live at 541 Manomin Ave",
            "token 9f8e7d6c5b4a39281706f5e4d3c2b1a0",
            "card 4111 1111 1111 1111",
            "-----BEGIN RSA PRIVATE KEY-----",
        )
        denied.forEach { assertFalse("should refuse: $it", first.appendMemory(it)) }
        assertEquals("", first.readFile(PersonaFile.MEMORY))
        assertTrue(first.appendMemory("my secret is I write at dawn"))
        assertTrue(first.appendMemory("I wrote 12 verses on Abbey Road"))
        assertTrue(first.appendMemory("I favor dark Greek roots"))
        assertTrue(first.appendMemory("supercalifragilisticexpialidocious hooks"))
        assertEquals(4, first.readFile(PersonaFile.MEMORY).lines().count { it.isNotBlank() })
    }

    // MC-9 (MC-m14): a secret stored before the denylist existed (or
    // typed into memory.md by hand in Settings) never reaches the cloud
    // prompt — but the stored file is left alone, nothing silently deleted.
    @Test fun `contextSlice excludes pre-existing denied entries without deleting them`() {
        val first = store()
        first.saveFile(
            PersonaFile.MEMORY,
            "- I favor dark Greek roots\n- my password is hunter2\n- I prefer triplets\n",
        )
        val slice = first.contextSlice("Greek roots", null, 92, "2-1-4-2")
        assertTrue(slice.contains("I favor dark Greek roots"))
        assertTrue(slice.contains("I prefer triplets"))
        assertFalse(slice.contains("hunter2"))
        assertFalse(slice.contains("password"))
        assertTrue(first.readFile(PersonaFile.MEMORY).contains("my password is hunter2"))
    }
}

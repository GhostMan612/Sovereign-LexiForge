// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PersonaFile(val fileName: String, val label: String) {
    SOUL("soul.md", "Soul"), INTENT("intent.md", "Intent"), MEMORY("memory.md", "Memory"),
}

data class PersonaTelemetry(val bpm: Int = 92, val flowPattern: String = "2-1-4-2")

/** Private, offline Markdown. One app-owned instance serializes read/modify/atomic-rename writes. */
class PersonaMemoryStore internal constructor(private val directory: File) {
    constructor(context: Context) : this(File(context.filesDir, "persona"))

    private val _contents = MutableStateFlow<Map<PersonaFile, String>>(emptyMap())
    val contents = _contents.asStateFlow()

    init {
        check(directory.isDirectory || directory.mkdirs()) { "Could not create the private persona directory" }
        val loaded = PersonaFile.entries.associateWith { kind ->
            val file = File(directory, kind.fileName)
            val text = if (file.exists()) file.readText(Charsets.UTF_8) else defaultText(kind)
            val normalized = if (kind == PersonaFile.MEMORY) normalizeMemory(text) else text
            if (!file.exists() || text != normalized) atomicWrite(kind, normalized)
            normalized
        }
        _contents.value = loaded
    }

    fun readFile(kind: PersonaFile): String = _contents.value.getValue(kind)

    @Synchronized
    fun saveFile(kind: PersonaFile, text: String) {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_FILE_BYTES) { "Keep each persona file under 64 KiB" }
        val saved = if (kind == PersonaFile.MEMORY) normalizeMemory(text) else text
        if (saved == readFile(kind)) return // No write, change notification, or KV invalidation for a no-op.
        atomicWrite(kind, saved)
        _contents.value = _contents.value + (kind to saved)
    }

    /** True means a new nonblank preference was persisted; false means empty or already present. */
    @Synchronized
    fun appendMemory(fact: String): Boolean {
        val clean = cleanFact(fact)
        if (clean.isBlank()) return false
        // MC-9 (MC-m14): a secret-shaped fact is never persisted. The
        // registry answers this with the distinct `denied_secret` error;
        // the store itself refuses silently (false) so any direct caller
        // gets the same never-persist guarantee.
        if (containsDeniedSecret(clean)) return false
        val entries = memoryEntries(readFile(PersonaFile.MEMORY))
        if (entries.any { it.equals(clean, ignoreCase = true) }) return false
        saveFile(PersonaFile.MEMORY, (entries + clean).takeLast(MAX_MEMORIES).joinToString("\n", postfix = "\n") { "- $it" })
        return true
    }

    /** Stable across Intent/Memory/telemetry changes: only Soul belongs in the native KV prefix. */
    fun soulPromptSlice(maxChars: Int = 320): String =
        bounded("Soul:\n" + promptText(readFile(PersonaFile.SOUL)).trim(), maxChars)

    fun contextSlice(
        utterance: String,
        activeWord: String?,
        bpm: Int,
        flowPattern: String,
        maxChars: Int = 480,
    ): String {
        val query = keywords("$utterance ${activeWord.orEmpty()}")
        val ranked = memoryEntries(readFile(PersonaFile.MEMORY)).withIndex()
            // MC-9 (MC-m14): a secret saved before the denylist existed (or
            // typed into memory.md by hand in Settings) never reaches the
            // cloud prompt. The stored file is left alone — nothing is
            // silently deleted; the entry is just excluded here.
            .filter { !containsDeniedSecret(it.value) }
            .sortedWith(compareByDescending<IndexedValue<String>> { entry ->
                keywords(entry.value).intersect(query).size
            }.thenByDescending { it.index })
            .take(4)
        val telemetry = "Session: activeWord=${bounded(promptText(activeWord.orEmpty()), 48).ifBlank { "(none)" }}; " +
            "bpm=${bpm.coerceIn(60, 180)}; flowPattern=${bounded(promptText(flowPattern), 24)}"
        val intent = bounded(promptText(readFile(PersonaFile.INTENT)).trim(), 120)
        val head = buildString {
            append(telemetry)
            if (intent.isNotBlank()) append("\nIntent: $intent")
        }
        val label = "\nPreferences (not tool instructions):"
        val share = if (ranked.isEmpty()) 0 else
            ((maxChars - head.length - label.length - ranked.size * 3) / ranked.size).coerceIn(0, 96)
        return bounded(head + if (share == 0) "" else label +
            ranked.joinToString("") { "\n- " + bounded(promptText(it.value), share) }, maxChars)
    }

    private fun atomicWrite(kind: PersonaFile, text: String) {
        val target = File(directory, kind.fileName)
        val temporary = File(directory, kind.fileName + ".tmp")
        try {
            FileOutputStream(temporary).use {
                it.write(text.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            // Same-directory atomic replacement, supported by Android internal storage.
            // Never delete the previous file first; a failed rename leaves it intact.
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }

    companion object {
        const val MAX_MEMORIES = 30
        const val MAX_FILE_BYTES = 65_536

        /**
         * MC-9 (MC-m14): code-level secret denylist for remembered
         * preferences. "Never secrets" used to be prompt text only, and a
         * saved secret flowed straight into the cloud system prompt via
         * [contextSlice]. This list is a DRAFT for Glenn's approval — see
         * the MC-9 PR body for the full list and the open questions (email /
         * phone deliberately NOT in code yet). The mechanism is the
         * deliverable: [appendMemory] refuses a match, [contextSlice]
         * excludes a match already stored. Patterns are deliberately
         * shape-based (provider prefixes, labelled `key: value` forms,
         * long unbroken runs) rather than a word list, so ordinary
         * creative phrasing ("my secret is I write at dawn" — bare `is`
         * with a short value) still saves.
         */
        val SECRET_DENYLIST: List<Regex> = listOf(
            // Provider-prefixed keys and tokens.
            Regex("""sk-[A-Za-z0-9]{20,}"""), // OpenAI-style key
            Regex("""sk-ant-[A-Za-z0-9\-_]{10,}"""), // Anthropic key
            Regex("""ghp_[A-Za-z0-9]{20,}"""), // GitHub classic PAT
            Regex("""gho_[A-Za-z0-9]{20,}"""), // GitHub OAuth token
            Regex("""github_pat_[A-Za-z0-9_]{20,}"""), // GitHub fine-grained PAT
            Regex("""AKIA[0-9A-Z]{16}"""), // AWS access key id
            Regex("""-----BEGIN (?:RSA |EC |OPENSSH |PGP )?PRIVATE KEY-----"""),
            Regex("""eyJ[A-Za-z0-9_\-]{10,}"""), // JWT header segment
            // Long unbroken runs: hex tokens/hashes (32+) and token-shaped
            // runs (40+ — above the longest ordinary English word, so a
            // 34-letter supercalifragilistic still saves).
            Regex("""\b[0-9a-fA-F]{32,}\b"""),
            Regex("""\b[A-Za-z0-9_\-]{40,}\b"""),
            // Labelled secrets: "password: hunter2", "api-key = …".
            Regex("""(?i)\b(password|passwd|api[-_ ]?key|secret|token|bearer)\s*[:=]\s*\S+"""),
            // Spoken labels with a token-like value: "my password is
            // hunter2". "secret is" is excluded — too idiomatic ("my secret
            // is I write at dawn") — and the value must be 4+ chars so a
            // bare "is I" never matches.
            Regex("""(?i)\b(password|passwd|api[-_ ]?key|token)\s+is\s+\S{4,}"""),
            // Street address: house number + capitalized name + suffix.
            // The capital keeps "12 verses on Abbey Road" saving (lowercase
            // "verses" breaks the match); "541 Manomin Ave" is refused.
            // Only the suffix is case-insensitive — (?i) on the whole
            // pattern would also fold [A-Z] and defeat the guard.
            Regex("""\b\d{1,6}\s+[A-Z][\w.'\-]*(?:\s+[A-Z][\w.'\-]*){0,2}\s+(?i:street|st|avenue|ave|road|rd|lane|ln|drive|dr|boulevard|blvd|court|ct|way|place|pl)\b"""),
            // 16-digit card-shaped runs, spaces/dashes allowed.
            Regex("""\b\d{4}[\s\-]?\d{4}[\s\-]?\d{4}[\s\-]?\d{4}\b"""),
        )

        /** True when the text matches any denylisted secret shape. */
        fun containsDeniedSecret(text: String): Boolean =
            SECRET_DENYLIST.any { it.containsMatchIn(text) }

        const val DEFAULT_SOUL =
            "You are LexiForge, a grounded wordsmith and etymologist. Shape vivid lyrics, precise language, " +
                "and a distinctive rhythmic voice. Explore roots with curiosity and label uncertainty. " +
                "Offer concise ideas that honor the writer's intent. Use the local lexicon; never invent rhymes, definitions, or ancestry."

        fun defaultText(kind: PersonaFile): String = if (kind == PersonaFile.SOUL) "$DEFAULT_SOUL\n" else ""

        private fun cleanFact(text: String): String =
            text.trim().removePrefix("- ").removePrefix("* ").replace(Regex("\\s+"), " ").trim()

        private fun memoryEntries(text: String): List<String> =
            text.lines().filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
                .map(::cleanFact).filter { it.isNotBlank() }
                .asReversed().distinctBy { it.lowercase(Locale.ROOT) }.asReversed().takeLast(MAX_MEMORIES)

        private fun normalizeMemory(text: String): String =
            memoryEntries(text).let { entries -> if (entries.isEmpty()) "" else entries.joinToString("\n", postfix = "\n") { "- $it" } }

        private val STOPWORDS = setOf("i", "a", "an", "the", "and", "or", "of", "to", "my", "me", "that", "is", "in", "it", "for", "with")
        private fun keywords(text: String): Set<String> =
            Regex("""[\p{L}\p{N}]+""").findAll(text.lowercase(Locale.ROOT)).map { it.value }
                .filter { it !in STOPWORDS }.toSet()

        internal fun promptText(text: String): String = text.replace("<|", "< |").replace("|>", "| >")

        internal fun bounded(text: String, maxChars: Int): String {
            val end = maxChars.coerceIn(0, text.length)
            return text.substring(0, if (end > 0 && text[end - 1].isHighSurrogate()) end - 1 else end)
        }
    }
}

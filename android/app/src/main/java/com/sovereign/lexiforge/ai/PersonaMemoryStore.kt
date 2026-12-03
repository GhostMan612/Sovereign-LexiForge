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
        val entries = memoryEntries(readFile(PersonaFile.MEMORY))
        if (entries.any { it.equals(clean, ignoreCase = true) }) return false
        saveFile(PersonaFile.MEMORY, (entries + clean).takeLast(MAX_MEMORIES).joinToString("\n", postfix = "\n") { "- $it" })
        return true
    }

    @Synchronized
    fun resetDefaults() {
        PersonaFile.entries.forEach { saveFile(it, defaultText(it)) }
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

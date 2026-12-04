package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.studio.StudioDao
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import java.util.Locale

/**
 * Implements grounded lexicon/navigation tools and explicit creative preference learning.
 *
 * Tool results are plain compact strings the small on-device model can quote
 * verbatim. lookup_word and trace_etymology both carry the etymology summary
 * (truncated to [etymologyBudgetChars]: 260 chars on LITE, 500 on
 * BALANCED/PRO) so the model can answer "where does X come from" from the
 * tool result instead of inventing a lineage. The QLoRA dataset generator
 * (etl/generate_lora_dataset.py) mirrors these exact shapes.
 */
class LexiconToolRegistry(
    private val lexicon: LexiconRepository,
    private val studioDao: StudioDao,
    private val voiceOutput: VoiceOutputEngine,
    private val onOpenWord: (String, NavigationTarget) -> Unit = { _, _ -> Unit },
    private val etymologyBudgetChars: Int = LITE_ETYMOLOGY_BUDGET_CHARS,
    private val personaStore: PersonaMemoryStore? = null,
) {
    /** Tool definitions advertised to the LLM in OpenAI function-calling format. */
    fun toolSpecs(): List<ToolSpec> = listOf(
        ToolSpec("lookup_word", "Look up a word's senses, IPA, syllables, morphemes, doublets and etymology summary.",
            """{"type":"object","properties":{"lemma":{"type":"string","description":"word to define"}},"required":["lemma"]}"""),
        ToolSpec("find_rhymes", "Find perfect, tail or slant rhymes, optionally filtered by syllable count.",
            """{"type":"object","properties":{"word":{"type":"string"},"syllables":{"type":"integer"}},"required":["word"]}"""),
        ToolSpec("get_ontology", "Get SYN, ANT, HYPER, HYPO or MERO neighbors of a word.",
            """{"type":"object","properties":{"word":{"type":"string"},"relation":{"type":"string"}},"required":["word"]}"""),
        ToolSpec("trace_etymology", "Trace the recursive ancestor lineage of a word back to PIE, with its etymology summary.",
            """{"type":"object","properties":{"word":{"type":"string"}},"required":["word"]}"""),
        ToolSpec("get_etymology", "Get a word's etymology summary, ancestor chain, morphemes and doublets in one result.",
            """{"type":"object","properties":{"word":{"type":"string"}},"required":["word"]}"""),
        ToolSpec("find_root_cousins", "Find modern English words that share a word's deepest ancestor root.",
            """{"type":"object","properties":{"word":{"type":"string"}},"required":["word"]}"""),
        ToolSpec("reverse_search", "Reverse-dictionary search across definitions using FTS5.",
            """{"type":"object","properties":{"keywords":{"type":"string"}},"required":["keywords"]}"""),
        ToolSpec("pin_to_mindmap", "Pin a word onto the active mind map and link it to the seed node.",
            """{"type":"object","properties":{"word":{"type":"string"},"branch_type":{"type":"string"}},"required":["word"]}"""),
        ToolSpec("speak_word", "Pronounce a word normally or syllable-by-syllable via TTS.",
            """{"type":"object","properties":{"word":{"type":"string"},"mode":{"type":"string"}},"required":["word"]}"""),
        ToolSpec("open_word", "Navigate to a word's Dossier or Root Map in the UI.",
            """{"type":"object","properties":{"word":{"type":"string"},"target":{"type":"string","enum":["dossier","root_map"]}},"required":["word"]}"""),
        ToolSpec("remember_preference", "Save an explicitly stated creative style preference, never inferred personal facts or secrets.",
            """{"type":"object","properties":{"fact":{"type":"string"}},"required":["fact"]}"""),
    )

    suspend fun execute(call: ToolCall, activeMapId: Long = 1L): String {
        return when (call.name) {
        "remember_preference" -> {
            val fact = call.args["fact"].orEmpty()
            if (fact.isBlank()) return "memory_error:empty_fact"
            val store = personaStore ?: return "memory_error:unavailable"
            if (store.appendMemory(fact)) "memory_saved" else "memory_already_saved"
        }
        "lookup_word" -> {
            val w = call.args["lemma"].orEmpty()
            val dossier = lexicon.lookupDossier(w) ?: return "not_found"
            lookupWordResult(dossier)
        }
        "find_rhymes" -> {
            val w = call.args["word"].orEmpty()
            val syl = call.args["syllables"]?.toIntOrNull()
            lexicon.findRhymes(w, syllables = syl, limit = 20).joinToString(",") { it.lemma }
        }
        "get_ontology" -> {
            val w = call.args["word"].orEmpty()
            val rel = call.args["relation"] ?: "SYN"
            val dossier = lexicon.lookupDossier(w) ?: return "not_found"
            lexicon.getOntology(dossier.id, rel).joinToString(",") { it.lemma }
        }
        "trace_etymology" -> {
            val w = call.args["word"].orEmpty()
            val dossier = lexicon.lookupDossier(w) ?: return "not_found"
            traceEtymologyResult(dossier)
        }
        "get_etymology" -> {
            val w = call.args["word"].orEmpty()
            val dossier = lexicon.lookupDossier(w) ?: return "not_found"
            getEtymologyResult(dossier)
        }
        "find_root_cousins" -> {
            val w = call.args["word"].orEmpty()
            val dossier = lexicon.lookupDossier(w) ?: return "not_found"
            val chain = lexicon.traceEtymology(dossier.id)
            val deepest = chain.maxByOrNull { it.depth } ?: return "no_etymology"
            lexicon.findRootCousins(deepest.id).map { it.lemma }
                .filter { !it.equals(dossier.lemma, ignoreCase = true) }
                .distinctBy { it.lowercase(Locale.ROOT) }
                .take(10)
                .joinToString(",")
        }
        "reverse_search" -> {
            val kw = call.args["keywords"].orEmpty()
            lexicon.reverseSearch(kw).joinToString(",") { it.second }
        }
        "pin_to_mindmap" -> {
            val w = call.args["word"].orEmpty()
            val branch = call.args["branch_type"] ?: "rhyme"
            studioDao.pinWord(activeMapId, w, branch)
            "pinned:$w"
        }
        "speak_word" -> {
            val w = call.args["word"].orEmpty()
            if (call.args["mode"] == "sound_it_out") {
                val syls = lexicon.lookupDossier(w)?.syllableText
                    ?.split("·")?.filter { it.isNotBlank() }?.ifEmpty { listOf(w) } ?: listOf(w)
                voiceOutput.soundItOut(syls)
            } else {
                voiceOutput.speakNormal(w)
            }
            "spoken:$w"
        }
        "open_word" -> {
            val w = call.args["word"].orEmpty()
            val target = when (call.args["target"]?.lowercase(Locale.ROOT)) {
                "root_map", "root", "roots", "etymology" -> NavigationTarget.ROOT_MAP
                else -> NavigationTarget.DOSSIER
            }
            onOpenWord(w, target)
            "opened:$w -> $target"
        }
        else -> "unknown_tool:${call.name}"
        }
    }

    private fun lookupWordResult(dossier: WordDossier): String {
        val definition = dossier.senses.firstOrNull()?.definition?.take(DEFINITION_BUDGET_CHARS).orEmpty()
        val syllables = dossier.syllableCount?.let { "$it syl" } ?: "syllables unknown"
        val parts = mutableListOf("${dossier.lemma} (${dossier.pos}, $syllables): $definition")
        dossier.etymologySummary?.take(etymologyBudgetChars)?.trim()
            ?.takeIf { it.isNotBlank() }?.let { parts += "etym: $it" }
        morphemesText(dossier)?.let { parts += "morph: $it" }
        doubletsText(dossier)?.let { parts += "doublets: $it" }
        return parts.joinToString(" | ")
    }

    private fun traceEtymologyResult(dossier: WordDossier): String {
        val chain = etymologyChainText(dossier)
        val summary = dossier.etymologySummary?.take(etymologyBudgetChars)?.trim()
        return when {
            chain.isNotBlank() && !summary.isNullOrBlank() -> "$chain | summary: $summary"
            chain.isNotBlank() -> chain
            !summary.isNullOrBlank() -> "summary: $summary"
            else -> "no_etymology"
        }
    }

    private fun getEtymologyResult(dossier: WordDossier): String {
        val parts = mutableListOf<String>()
        dossier.etymologySummary?.take(etymologyBudgetChars)?.trim()
            ?.takeIf { it.isNotBlank() }?.let { parts += "etymology of ${dossier.lemma}: $it" }
        etymologyChainText(dossier).takeIf { it.isNotBlank() }?.let { parts += "chain: $it" }
        morphemesText(dossier)?.let { parts += "morph: $it" }
        doubletsText(dossier)?.let { parts += "doublets: $it" }
        return parts.joinToString(" | ").ifBlank { "no_etymology" }
    }

    private fun etymologyChainText(dossier: WordDossier): String =
        lexicon.traceEtymology(dossier.id)
            .joinToString(" -> ") { "${it.eraLabel}:${it.lemma}(${it.gloss.orEmpty()})" }

    private fun morphemesText(dossier: WordDossier): String? =
        dossier.morphemes.take(MORPHEME_LIMIT)
            .joinToString(", ") { "${it.form} (${it.kind})" }
            .takeIf { it.isNotBlank() }

    private fun doubletsText(dossier: WordDossier): String? =
        dossier.doublets.take(DOUBLET_LIMIT).joinToString(", ").takeIf { it.isNotBlank() }

    companion object {
        /** Etymology summary budget on LITE (nCtx <= 1024); see ToolContextBudget. */
        const val LITE_ETYMOLOGY_BUDGET_CHARS = 260

        /** Etymology summary budget on BALANCED/PRO (nCtx >= 2048). */
        const val FULL_ETYMOLOGY_BUDGET_CHARS = 500

        const val DEFINITION_BUDGET_CHARS = 160
        const val MORPHEME_LIMIT = 6
        const val DOUBLET_LIMIT = 4
    }
}

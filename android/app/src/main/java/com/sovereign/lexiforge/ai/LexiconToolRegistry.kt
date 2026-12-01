package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.studio.StudioDao
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import java.util.Locale

/**
 * Implements the 8 grounded tools callable by the On-Board Specialist AI or Boost Mode LLM.
 */
class LexiconToolRegistry(
    private val lexicon: LexiconRepository,
    private val studioDao: StudioDao,
    private val voiceOutput: VoiceOutputEngine,
    private val onOpenWord: (String, NavigationTarget) -> Unit = { _, _ -> Unit },
) {
    /** Tool definitions advertised to the LLM in OpenAI function-calling format. */
    fun toolSpecs(): List<ToolSpec> = listOf(
        ToolSpec("lookup_word", "Look up a word's senses, IPA, syllables, morphemes and doublets.",
            """{"type":"object","properties":{"lemma":{"type":"string","description":"word to define"}},"required":["lemma"]}"""),
        ToolSpec("find_rhymes", "Find perfect, tail or slant rhymes, optionally filtered by syllable count.",
            """{"type":"object","properties":{"word":{"type":"string"},"syllables":{"type":"integer"}},"required":["word"]}"""),
        ToolSpec("get_ontology", "Get SYN, ANT, HYPER, HYPO or MERO neighbors of a word.",
            """{"type":"object","properties":{"word":{"type":"string"},"relation":{"type":"string"}},"required":["word"]}"""),
        ToolSpec("trace_etymology", "Trace the recursive ancestor lineage of a word back to PIE.",
            """{"type":"object","properties":{"word":{"type":"string"}},"required":["word"]}"""),
        ToolSpec("reverse_search", "Reverse-dictionary search across definitions using FTS5.",
            """{"type":"object","properties":{"keywords":{"type":"string"}},"required":["keywords"]}"""),
        ToolSpec("pin_to_mindmap", "Pin a word onto the active mind map and link it to the seed node.",
            """{"type":"object","properties":{"word":{"type":"string"},"branch_type":{"type":"string"}},"required":["word"]}"""),
        ToolSpec("speak_word", "Pronounce a word normally or syllable-by-syllable via TTS.",
            """{"type":"object","properties":{"word":{"type":"string"},"mode":{"type":"string"}},"required":["word"]}"""),
        ToolSpec("open_word", "Navigate to a word's Dossier or Root Map in the UI.",
            """{"type":"object","properties":{"word":{"type":"string"},"target":{"type":"string","enum":["dossier","root_map"]}},"required":["word"]}"""),
    )

    suspend fun execute(call: ToolCall, activeMapId: Long = 1L): String {
        return when (call.name) {
        "lookup_word" -> {
            val w = call.args["lemma"].orEmpty()
            lexicon.lookupDossier(w)?.let {
                "${it.lemma} (${it.pos}, ${it.syllableCount} syl): ${it.senses.firstOrNull()?.definition}"
            } ?: "not_found"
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
            lexicon.traceEtymology(dossier.id).joinToString(" -> ") { "${it.eraLabel}:${it.lemma}(${it.gloss.orEmpty()})" }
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
                val syls = lexicon.lookupDossier(w)?.syllableText?.split("·") ?: listOf(w)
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
}

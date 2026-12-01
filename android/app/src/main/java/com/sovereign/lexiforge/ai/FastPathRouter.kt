package com.sovereign.lexiforge.ai

import java.util.Locale

import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.voice.VoiceOutputEngine

/**
 * Offline command router that bypasses LLM inference for direct dictionary/rhyme/root queries.
 */
class FastPathRouter(
    private val lexicon: LexiconRepository,
    private val voiceOutput: VoiceOutputEngine,
) {
    fun tryHandle(utterance: String): AssistantTurn? {
        val clean = utterance.trim().lowercase(Locale.ROOT)

        val soundOutMatch = Regex("""^(sound out|pronounce)\s+([a-z-]+)$""").find(clean)
        if (soundOutMatch != null) {
            val word = soundOutMatch.groupValues[2]
            val dossier = lexicon.lookupDossier(word)
            val syls = dossier?.syllableText?.split("·") ?: listOf(word)
            if (soundOutMatch.groupValues[1] == "sound out") {
                voiceOutput.soundItOut(syls)
            } else {
                voiceOutput.speakNormal(word)
            }
            return AssistantTurn(
                spokenReply = "",
                suggestedWords = listOf(word),
                toolEvents = listOf("sound_it_out($word)"),
            )
        }

        val rhymeMatch = Regex("""^rhymes? (with|for)\s+([a-z-]+)$""").find(clean)
        if (rhymeMatch != null) {
            val word = rhymeMatch.groupValues[2]
            val rhymes = lexicon.findRhymes(word, limit = 12).map { it.lemma }
            val reply = if (rhymes.isEmpty()) "No rhymes found for $word in lexicon."
            else "Top rhymes for $word: ${rhymes.take(5).joinToString(", ")}."
            voiceOutput.speakNormal(reply)
            return AssistantTurn(reply, suggestedWords = rhymes, toolEvents = listOf("find_rhymes($word)"))
        }

        val defineMatch = Regex("""^(define|what is|meaning of)\s+([a-z-]+)$""").find(clean)
        if (defineMatch != null) {
            val word = defineMatch.groupValues[2]
            val dossier = lexicon.lookupDossier(word)
            val firstDef = dossier?.senses?.firstOrNull()?.definition
            val reply = firstDef?.let { "$word: $it" } ?: "I couldn't find $word in your local lexicon."
            voiceOutput.speakNormal(reply)
            return AssistantTurn(reply, suggestedWords = listOf(word), toolEvents = listOf("lookup_word($word)"))
        }

        return null
    }
}

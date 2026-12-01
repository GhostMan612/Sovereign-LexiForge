package com.sovereign.lexiforge.ai

/** Immutable snapshot of the Voice Orb's current state, owned by AiVoiceViewModel. */
data class VoiceUiState(
    val isListening: Boolean = false,
    val transcript: String = "",
    val reply: String = "",
    val suggestedWords: List<String> = emptyList(),
    val toolEvents: List<String> = emptyList(),
    val isGenerating: Boolean = false,
    val error: String? = null,
    val requiresModelSetup: Boolean = false,
)

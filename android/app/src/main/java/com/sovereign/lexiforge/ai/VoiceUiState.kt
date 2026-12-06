// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

/** Immutable snapshot of the Voice Orb's current state, owned by AiVoiceViewModel. */
data class VoiceUiState(
    val isListening: Boolean = false,
    val transcript: String = "",
    val reply: String = "",
    val suggestedWords: List<String> = emptyList(),
    val toolEvents: List<String> = emptyList(),
    val isGenerating: Boolean = false,
    /** True while STT is automatically retrying after a recoverable error. */
    val isReconnecting: Boolean = false,
    val error: String? = null,
    val requiresModelSetup: Boolean = false,
)

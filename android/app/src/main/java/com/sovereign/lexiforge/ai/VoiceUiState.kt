// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import androidx.compose.runtime.Immutable

/** Immutable snapshot of the Voice Orb's current state, owned by AiVoiceViewModel. */
@Immutable
data class VoiceUiState(
    val isListening: Boolean = false,
    /** Live mic level 0f..1f (Q2, m42); 0f when not listening. Read by the orb glow in Draw only. */
    val audioLevel: Float = 0f,
    val transcript: String = "",
    val reply: String = "",
    val suggestedWords: List<String> = emptyList(),
    val toolEvents: List<String> = emptyList(),
    val isGenerating: Boolean = false,
    /** True while STT is automatically retrying after a recoverable error. */
    val isReconnecting: Boolean = false,
    val error: String? = null,
    /** True when the orb error's fix lives in Settings (rejected cloud key, 401): show the "Open Settings" action. */
    val errorOpensSettings: Boolean = false,
    val requiresModelSetup: Boolean = false,
)

// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import androidx.compose.runtime.Immutable

/**
 * P5: sealed state shape for the Voice Orb. The stored state is one of
 * Idle / Listening / Generating / Error — exactly one turn phase is active,
 * and an error can no longer coexist with a live mic or a running turn
 * (the audit's `isListening && error != null` example). The error paths
 * the VM actually produces agree: the STT `onError` callback already
 * cleared `isListening`, and the audio-focus errors (`voiceErrorEvents`)
 * only fire from TTS/speak paths, when the mic is not live.
 *
 * The last turn's record ([Content]) is shared by every variant and shown
 * in every phase — the overlay renders the heard text / reply / tool
 * events under the phase chrome, exactly as before.
 *
 * The interface also carries read-only derived views of the old flat
 * fields ([isListening], [isGenerating], [error], …) so existing readers
 * (MainActivity halo, tests) keep compiling: they are views, not stored
 * state. The orb itself branches on the variants with an exhaustive
 * `when`, never on these views.
 */
@Immutable
sealed interface VoiceUiState {
    val content: Content
    val transcript: String
    val reply: String
    val suggestedWords: List<String>
    val toolEvents: List<String>
    val audioLevel: Float
    val isListening: Boolean
    val isGenerating: Boolean
    val isReconnecting: Boolean
    val error: String?
    val errorOpensSettings: Boolean
    val requiresModelSetup: Boolean

    /** The last turn's record, shown in every phase. */
    data class Content(
        val transcript: String = "",
        val reply: String = "",
        val suggestedWords: List<String> = emptyList(),
        val toolEvents: List<String> = emptyList(),
    )

    /** Mic off, no turn running, no error. */
    data class Idle(
        override val content: Content = Content(),
        override val requiresModelSetup: Boolean = false,
    ) : VoiceUiState {
        override val transcript get() = content.transcript
        override val reply get() = content.reply
        override val suggestedWords get() = content.suggestedWords
        override val toolEvents get() = content.toolEvents
        /** Live mic level 0f..1f (Q2, m42); 0f when not listening. Read by the orb glow in Draw only. */
        override val audioLevel = 0f
        override val isListening = false
        override val isGenerating = false
        override val isReconnecting = false
        override val error: String? = null
        override val errorOpensSettings = false
    }

    /** Mic live; [audioLevel] tracks it, [isReconnecting] is STT auto-retry. */
    data class Listening(
        override val content: Content = Content(),
        override val audioLevel: Float = 0f,
        /** True while STT is automatically retrying after a recoverable error. */
        override val isReconnecting: Boolean = false,
    ) : VoiceUiState {
        override val transcript get() = content.transcript
        override val reply get() = content.reply
        override val suggestedWords get() = content.suggestedWords
        override val toolEvents get() = content.toolEvents
        override val isListening = true
        override val isGenerating = false
        override val error: String? = null
        override val errorOpensSettings = false
        override val requiresModelSetup = false
    }

    /** A turn is running (orb spinner). */
    data class Generating(
        override val content: Content = Content(),
    ) : VoiceUiState {
        override val transcript get() = content.transcript
        override val reply get() = content.reply
        override val suggestedWords get() = content.suggestedWords
        override val toolEvents get() = content.toolEvents
        override val audioLevel = 0f
        override val isListening = false
        override val isGenerating = true
        override val isReconnecting = false
        override val error: String? = null
        override val errorOpensSettings = false
        override val requiresModelSetup = false
    }

    /** A turn or playback failed; [message] is the user-facing text. */
    data class Error(
        val message: String,
        override val content: Content = Content(),
        val opensSettings: Boolean = false,
        override val requiresModelSetup: Boolean = false,
    ) : VoiceUiState {
        override val transcript get() = content.transcript
        override val reply get() = content.reply
        override val suggestedWords get() = content.suggestedWords
        override val toolEvents get() = content.toolEvents
        override val audioLevel = 0f
        override val isListening = false
        override val isGenerating = false
        override val isReconnecting = false
        override val error get() = message
        /** True when the orb error's fix lives in Settings (rejected cloud key, 401): show the "Open Settings" action. */
        override val errorOpensSettings get() = opensSettings
    }
}

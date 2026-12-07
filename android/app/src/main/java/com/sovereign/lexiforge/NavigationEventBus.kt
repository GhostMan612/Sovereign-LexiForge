// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge

import com.sovereign.lexiforge.ai.NavigationEvent
import com.sovereign.lexiforge.ai.NavigationTarget
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.concurrent.atomic.AtomicInteger

/**
 * R7 (L-m2): the single one-shot navigation-event bus (voice `open_word`
 * tool + fast-path open intent -> MainActivity tab switch), extracted from
 * `LexiForgeApp` so the emit contract is unit-testable.
 *
 * Shape: `Channel(BUFFERED)` + `receiveAsFlow()` — the Pack 5 §5.4 shape,
 * adopted over SharedFlow. The first attempt kept
 * `SharedFlow(replay = 0, extraBufferCapacity = 1)` with a checked
 * `tryEmit`, and CI run 47744248339 failed 2 of its 4 Turbine tests: an
 * event emitted with no collector was NEVER delivered to the next
 * subscriber (`awaitItem` timed out), and the second no-collector emit did
 * not report the drop. A replay-0 SharedFlow only buffers for an EXISTING
 * slow collector; with zero collectors the value is lost — and `tryEmit`'s
 * Boolean does not reliably report it. So the "delayed, not duplicated"
 * property L-m2 assumes is unreachable with SharedFlow: only a Channel
 * retains an event for a future single collector and delivers it exactly
 * once. The single-collector requirement is satisfied — MainActivity is
 * the only collector, and `receiveAsFlow()` throws on a second concurrent
 * collector, which would be a bug rather than a silent loss.
 *
 * Capacity is `Channel.BUFFERED` (64), the Pack 5 literal — not 1: the
 * collector processes events sequentially (`selectWord`/`load` suspend),
 * so a second event can legitimately arrive while the first is being
 * handled; 64 keeps the old buffer-8 depth's headroom and then some.
 * [emit] still reports a full buffer — false + [droppedCount] — instead
 * of dropping silently, and the caller logs the drop.
 */
class NavigationEventBus {
    private val channel = Channel<NavigationEvent>(capacity = Channel.BUFFERED)
    val events: Flow<NavigationEvent> = channel.receiveAsFlow()

    private val _dropped = AtomicInteger(0)

    /** Events dropped because the buffer was full. */
    val droppedCount: Int get() = _dropped.get()

    /**
     * Enqueue one navigation event. Returns true when the event was
     * accepted, false when the buffer was full and the event was dropped
     * (in which case [droppedCount] is incremented).
     */
    fun emit(word: String, target: NavigationTarget): Boolean {
        val result = channel.trySend(NavigationEvent(word, target))
        if (result.isFailure) _dropped.incrementAndGet()
        return result.isSuccess
    }
}

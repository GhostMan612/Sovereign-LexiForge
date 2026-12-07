// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge

import com.sovereign.lexiforge.ai.NavigationEvent
import com.sovereign.lexiforge.ai.NavigationTarget
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.atomic.AtomicInteger

/**
 * R7 (L-m2): the single one-shot navigation-event bus (voice `open_word`
 * tool + fast-path open intent -> MainActivity tab switch).
 *
 * Shape decision (audit #6, track-k2 L-P2 — judgement call, recorded here,
 * not a Glenn decision): keep `SharedFlow`, do NOT convert to
 * `Channel(BUFFERED)`:
 * - The emitters are synchronous. `onOpenWord` is a `(String,
 *   NavigationTarget) -> Unit` lambda invoked from `FastPathRouter`'s
 *   synchronous `tryHandle` (via its `runBlocking` bridge) and from the LLM
 *   tool path. A Channel would force `trySend` there — the same unchecked
 *   drop, renamed — or a suspend API rippling through the router's sync
 *   contract, which is out of scope for this fix.
 * - Pack 5's "explicitly NOT `SharedFlow(0)`" is about a replay-0 flow
 *   with no buffer at all. This bus is `replay = 0` with
 *   `extraBufferCapacity = 1` — the Pack 1 caveat's accepted modern
 *   alternative to `Channel` (buffer 1, not 8). One slot matches the
 *   traffic: at most one navigation event per orchestrator hop, hops run
 *   sequentially, and there is exactly one collector.
 * - `replay = 0` plus a single collector means at-most-once delivery: an
 *   event is never replayed to a re-subscribing collector.
 *
 * The old shape (`extraBufferCapacity = 8`, unchecked `tryEmit`) could
 * silently drop a burst past 8 buffered events. The new shape checks every
 * emit: [emit] returns false and bumps [droppedCount] when the single slot
 * is full, and the caller logs the drop — a full buffer is now visible in
 * logcat and countable in tests, never silent.
 */
class NavigationEventBus {
    private val _events = MutableSharedFlow<NavigationEvent>(
        replay = 0,
        extraBufferCapacity = 1,
    )
    val events: SharedFlow<NavigationEvent> = _events.asSharedFlow()

    private val _dropped = AtomicInteger(0)

    /** Events dropped because the single buffer slot was full. */
    val droppedCount: Int get() = _dropped.get()

    /**
     * Enqueue one navigation event. Returns true when the event was
     * accepted, false when the buffer was full and the event was dropped
     * (in which case [droppedCount] is incremented).
     */
    fun emit(word: String, target: NavigationTarget): Boolean {
        val accepted = _events.tryEmit(NavigationEvent(word, target))
        if (!accepted) _dropped.incrementAndGet()
        return accepted
    }
}

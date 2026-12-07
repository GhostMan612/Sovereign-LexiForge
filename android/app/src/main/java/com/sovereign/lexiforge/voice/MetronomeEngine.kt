// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.voice

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Last four tap timestamps (three intervals); a long break starts a new tap sequence. */
class TapTempo {
    private val taps = ArrayDeque<Long>()

    fun tap(nowMs: Long): Int? {
        val previous = taps.lastOrNull()
        if (previous != null && (nowMs <= previous || nowMs - previous > 2_000L)) taps.clear()
        taps.addLast(nowMs)
        while (taps.size > 4) taps.removeFirst()
        if (taps.size < 2) return null
        return (60_000.0 * (taps.size - 1) / (taps.last() - taps.first())).roundToInt().coerceIn(60, 180)
    }
}

class MetronomeEngine(
    private val onTick: (isDownbeat: Boolean) -> Unit,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    scope: CoroutineScope? = null,
    private val onDebugLog: (String) -> Unit = {},
) {
    private val ownsScope = scope == null
    private val engineScope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _isRunning = MutableStateFlow(false)
    val isRunning = _isRunning.asStateFlow()
    private val _currentBeat = MutableStateFlow(-1)
    val currentBeat = _currentBeat.asStateFlow()
    private val _bpm = MutableStateFlow(92)
    val bpm = _bpm.asStateFlow()
    private val taps = TapTempo()
    private var ticker: Job? = null

    fun setBpm(value: Int) {
        val next = value.coerceIn(60, 180)
        if (_bpm.value == next) return
        _bpm.value = next
        if (_isRunning.value) start()
    }

    fun tapTempo(): Int {
        taps.tap(clock())?.let(::setBpm)
        return _bpm.value
    }

    /** Restart on beat one. Deadlines are always anchor + n * period, never chained delays. */
    fun start() {
        ticker?.cancel()
        _isRunning.value = true
        val anchor = clock()
        val period = 60_000.0 / _bpm.value
        onDebugLog("metronome started bpm=${_bpm.value}")
        ticker = engineScope.launch {
            var pulse = 0L
            while (isActive) {
                val remaining = anchor + (pulse * period).roundToLong() - clock()
                if (remaining > 0) delay(remaining)
                ensureActive()
                // Skip missed pulses after a stall instead of bursting stale ticks.
                val tickNow = clock()
                pulse = max(pulse, floor((tickNow - anchor) / period).toLong())
                val beat = (pulse % 4).toInt()
                _currentBeat.value = beat
                onTick(beat == 0)
                // AU-P2: per-tick timestamps for the tick-jitter measurement
                // leg (60 s run at 92 BPM, p50/p95/max inter-tick error vs
                // period). Debug only: LexiForgeApp gates onDebugLog on
                // BuildConfig.DEBUG and the default is a no-op.
                onDebugLog("metronome tick pulse=$pulse beat=$beat t=$tickNow periodMs=${period.roundToLong()}")
                pulse++
            }
        }
    }

    fun stop() {
        ticker?.cancel()
        ticker = null
        val wasRunning = _isRunning.value
        _isRunning.value = false
        _currentBeat.value = -1
        if (wasRunning) onDebugLog("metronome stopped beat=-1")
    }

    fun release() {
        stop()
        if (ownsScope) engineScope.cancel()
    }
}

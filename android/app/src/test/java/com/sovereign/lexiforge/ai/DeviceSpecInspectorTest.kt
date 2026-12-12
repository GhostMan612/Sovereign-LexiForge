// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Test

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class DeviceSpecInspectorTest {

    @Test
    fun `4 GB device gets LITE profile`() {
        val tier = DeviceSpecInspector.tierForRamMb(4096)
        assertEquals(GgufTier.LITE, tier)
        assertEquals("qwen2.5-0.5b-instruct-q4_k_m.gguf", tier.fileName)
        assertEquals(1024, tier.nCtx)
    }

    @Test
    fun `6 GB device gets BALANCED profile`() {
        val tier = DeviceSpecInspector.tierForRamMb(6144)
        assertEquals(GgufTier.BALANCED, tier)
        assertEquals("qwen2.5-1.5b-instruct-q4_k_m.gguf", tier.fileName)
        assertEquals(2048, tier.nCtx)
    }

    @Test
    fun `8 GB device gets PRO profile`() {
        val tier = DeviceSpecInspector.tierForRamMb(8192)
        assertEquals(GgufTier.PRO, tier)
        assertEquals("qwen2.5-3b-instruct-q4_k_m.gguf", tier.fileName)
        assertEquals(2048, tier.nCtx)
    }

    @Test
    fun `detector returns 2 for a stubbed 2P+6E freq table`() {
        // Dimensity 6300 shape: 2x 2.4 GHz A76 + 6x 2.0 GHz A55, in kHz.
        // 2.0 / 2.4 = 83.3% < 85% threshold, so only the 2 fast cores count.
        val freqs = listOf(2_400_000L, 2_400_000L) + List(6) { 2_000_000L }
        assertEquals(2, DeviceSpecInspector.performanceCoresFromFreqs(freqs))
    }

    @Test
    fun `unreadable freqs fall back to 2, never cores over 2`() {
        // BG-M1: the empty-table case is the SELinux / missing-sysfs case.
        assertEquals(2, DeviceSpecInspector.performanceCoresFromFreqs(emptyList()))
        assertEquals(2, DeviceSpecInspector.FALLBACK_PERFORMANCE_CORES)
    }

    @Test
    fun `detector never derives its answer from the table size`() {
        // Regression guard for the LA-M1 shape: an 8-entry table must not
        // yield 4 by halving, and a 16-entry table must not yield 8/4.
        val eightSlow = List(8) { 1_000_000L } // single cluster -> capped 4 by count, not by /2
        assertEquals(4, DeviceSpecInspector.performanceCoresFromFreqs(eightSlow))
        val sixteenMixed = listOf(2_400_000L, 2_400_000L) + List(14) { 2_000_000L }
        assertEquals(2, DeviceSpecInspector.performanceCoresFromFreqs(sixteenMixed))
    }

    @Test
    fun `safeThreads is measured once at inspect time, not re-read per access`() {
        // P9: DeviceSpec carries the measured count as a stored value so
        // reading the spec never re-reads sysfs. This pins the shape: a
        // revert to a getter would not compile (no such constructor param).
        val spec = DeviceSpec(8192, 4096, 1000, listOf("arm64-v8a"), 8, emptyList(), GgufTier.PRO, safeThreads = 2)
        assertEquals(2, spec.safeThreads)
        assertEquals(2, spec.safeThreads)
    }

    @Test
    fun `single fast core returns 1, single cluster caps at 4`() {
        assertEquals(
            1,
            DeviceSpecInspector.performanceCoresFromFreqs(
                listOf(2_400_000L) + List(7) { 2_000_000L },
            ),
        )
        assertEquals(4, DeviceSpecInspector.performanceCoresFromFreqs(List(6) { 2_400_000L }))
    }
}

package com.sovereign.lexiforge.ai

import org.junit.Assert.assertEquals
import org.junit.Test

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
    fun `thread count is clamped to two through four`() {
        assertEquals(2, DeviceSpecInspector.safeThreadsFor(2))
        assertEquals(2, DeviceSpecInspector.safeThreadsFor(4))
        assertEquals(3, DeviceSpecInspector.safeThreadsFor(6))
        assertEquals(4, DeviceSpecInspector.safeThreadsFor(8))
        assertEquals(4, DeviceSpecInspector.safeThreadsFor(16))
    }
}

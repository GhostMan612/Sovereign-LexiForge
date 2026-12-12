// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util
import org.junit.runner.RunWith

import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Test

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class ThermalStatusLogTest {
    @Test fun `describe names every thermal status`() {
        assertEquals("NONE", ThermalStatusLog.describe(PowerManager.THERMAL_STATUS_NONE))
        assertEquals("LIGHT", ThermalStatusLog.describe(PowerManager.THERMAL_STATUS_LIGHT))
        assertEquals("MODERATE", ThermalStatusLog.describe(PowerManager.THERMAL_STATUS_MODERATE))
        assertEquals("SEVERE", ThermalStatusLog.describe(PowerManager.THERMAL_STATUS_SEVERE))
        assertEquals("CRITICAL", ThermalStatusLog.describe(PowerManager.THERMAL_STATUS_CRITICAL))
        assertEquals("EMERGENCY", ThermalStatusLog.describe(PowerManager.THERMAL_STATUS_EMERGENCY))
        assertEquals("SHUTDOWN", ThermalStatusLog.describe(PowerManager.THERMAL_STATUS_SHUTDOWN))
        assertEquals("UNKNOWN(99)", ThermalStatusLog.describe(99))
    }
}

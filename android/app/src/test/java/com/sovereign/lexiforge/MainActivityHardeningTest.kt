// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge
import org.junit.runner.RunWith

import android.view.View
import android.view.Window
import android.view.WindowManager
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

// C2-B20 (SE-m3 / SE-m7): the window hardening applied in MainActivity
// onCreate, tested on the extracted function without launching the
// activity (MockK mocks — no real Window or View is instantiated).
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class MainActivityHardeningTest {
    @Test fun `hardening sets FLAG_SECURE and tapjacking protection`() {
        val window = mockk<Window>(relaxed = true)
        val content = mockk<View>(relaxed = true)
        applyWindowHardening(window, content)
        verify { window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
        verify { content.filterTouchesWhenObscured = true }
    }

    @Test fun `hardening tolerates a missing content view`() {
        val window = mockk<Window>(relaxed = true)
        applyWindowHardening(window, null)
        verify { window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

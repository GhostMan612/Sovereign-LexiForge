// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util
import org.junit.runner.RunWith

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class ReduceMotionTest {
    @Test fun `animator scale zero is reduce motion`() {
        assertTrue(reduceMotionFromAnimatorScale(0f))
    }

    @Test fun `animator scale one and other factors are not reduce motion`() {
        assertFalse(reduceMotionFromAnimatorScale(1f))
        assertFalse(reduceMotionFromAnimatorScale(0.5f))
        assertFalse(reduceMotionFromAnimatorScale(2f))
    }
}

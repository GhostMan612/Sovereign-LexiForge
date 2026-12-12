// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.InvalidKeyException
import java.security.UnrecoverableKeyException

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class KeystoreRecoveryTest {
    @Test fun `invalidated key recovers once and retries`() {
        var recovered = false
        var attempts = 0
        val result = retryOnceAfterInvalidKey(
            first = { attempts++; throw InvalidKeyException("permanently invalidated") },
            recover = { recovered = true },
            second = { attempts++; "fresh-cipher" },
        )
        assertEquals("fresh-cipher", result)
        assertTrue(recovered)
        assertEquals(2, attempts)
    }

    @Test fun `unrecoverable key also recovers once`() {
        var recovered = false
        val result = retryOnceAfterInvalidKey(
            first = { throw UnrecoverableKeyException("corrupt alias") },
            recover = { recovered = true },
            second = { "fresh-cipher" },
        )
        assertEquals("fresh-cipher", result)
        assertTrue(recovered)
    }

    @Test fun `non-key failures do not trigger recovery`() {
        var recovered = false
        assertThrows(IllegalStateException::class.java) {
            retryOnceAfterInvalidKey<Unit>(
                first = { throw IllegalStateException("boom") },
                recover = { recovered = true },
                second = { },
            )
        }
        assertTrue(!recovered)
    }

    // SW-j6: the deleteAlias failure must propagate (as a distinct
    // "alias unrecoverable" failure) instead of being masked by the
    // original key failure or a same-alias retry.
    @Test fun `a failing recovery propagates instead of masking the original key failure`() {
        assertThrows(IllegalStateException::class.java) {
            retryOnceAfterInvalidKey<String>(
                first = { throw InvalidKeyException("permanently invalidated") },
                recover = { throw IllegalStateException("alias unrecoverable") },
                second = { "fresh-cipher" },
            )
        }
    }
}

package com.sovereign.lexiforge.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.InvalidKeyException
import java.security.UnrecoverableKeyException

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
}

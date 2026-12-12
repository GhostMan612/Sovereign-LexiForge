// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C2-B14 (MB-m5): the secret scrubber for model-bound prompt assembly. */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class SecretScrubberTest {
    @Test fun `ordinary tool output passes through untouched`() {
        val text = "ok: melancholy (adj, 4 syl): a gloomy mood | etym: From Greek melas, black, and khole, bile."
        assertEquals(text, SecretScrubber.scrub(text))
        assertFalse(SecretScrubber.containsSecret(text))
    }

    @Test fun `an OpenAI-style key is masked`() {
        val key = "sk-" + "a".repeat(32)
        assertEquals("key is [redacted] here", SecretScrubber.scrub("key is $key here"))
        assertTrue(SecretScrubber.containsSecret("key is $key here"))
    }

    @Test fun `a GitHub token is masked`() {
        val token = "ghp_" + "b".repeat(36)
        assertEquals("token [redacted]", SecretScrubber.scrub("token $token"))
    }

    @Test fun `a labelled secret keeps its label and loses its value`() {
        assertEquals("api-key: [redacted]", SecretScrubber.scrub("api-key: hunter2-hunter2"))
        assertEquals("password: [redacted]", SecretScrubber.scrub("password: hunter2"))
        assertEquals("Bearer [redacted]", SecretScrubber.scrub("Bearer abcdef123456"))
    }

    @Test fun `a private key block is masked whole`() {
        val block = "-----BEGIN RSA PRIVATE KEY-----\nMIIEowIBAAKCAQEA\n-----END RSA PRIVATE KEY-----"
        assertEquals("key: [redacted]", SecretScrubber.scrub("key: $block"))
    }

    @Test fun `a SHA-256 hex run survives — it is legitimate tool output`() {
        val sha = "a".repeat(64)
        assertEquals("expected $sha", SecretScrubber.scrub("expected $sha"))
    }

    @Test fun `ordinary long words survive`() {
        assertEquals("supercalifragilisticexpialidocious", SecretScrubber.scrub("supercalifragilisticexpialidocious"))
    }

    @Test fun `a JWT-shaped token is masked`() {
        val jwt = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9"
        assertEquals("auth [redacted]", SecretScrubber.scrub("auth $jwt"))
    }
}

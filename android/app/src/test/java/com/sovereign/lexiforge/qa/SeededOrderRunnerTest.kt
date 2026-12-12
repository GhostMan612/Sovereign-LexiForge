// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.qa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runners.BlockJUnit4ClassRunner

/**
 * S12 Route A (TQ-m9): the runner's own contract — it shuffles, it is
 * deterministic per seed, and with no seed it is bit-for-bit the current
 * behaviour. This test proves the runner, not the suite: no test class is
 * wired to it yet (see SeededOrderRunner's doc), so the suite-wide
 * shuffle proof (negative control + 3 seeds) is still the follow-up.
 */
class SeededOrderRunnerTest {

    // Eight methods: two random permutations of 8 collide with
    // probability 1/40320, so a variety assertion over several seeds
    // cannot flake on a coincidence.
    class Fixture {
        @Test fun `alpha`() {}
        @Test fun `bravo`() {}
        @Test fun `charlie`() {}
        @Test fun `delta`() {}
        @Test fun `echo`() {}
        @Test fun `foxtrot`() {}
        @Test fun `golf`() {}
        @Test fun `hotel`() {}
    }

    private fun orderWithSeed(seed: String?): List<String> {
        if (seed == null) System.clearProperty(SeededOrderRunner.SEED_PROPERTY)
        else System.setProperty(SeededOrderRunner.SEED_PROPERTY, seed)
        try {
            return SeededOrderRunner(Fixture::class.java)
                .description.children.map { it.methodName }
        } finally {
            System.clearProperty(SeededOrderRunner.SEED_PROPERTY)
        }
    }

    private fun baseOrder(): List<String> =
        BlockJUnit4ClassRunner(Fixture::class.java)
            .description.children.map { it.methodName }

    @Test fun `no seed preserves the base runner order exactly`() {
        assertEquals(baseOrder(), orderWithSeed(null))
    }

    @Test fun `same seed gives the same order, and it is a permutation of the base`() {
        val first = orderWithSeed("7")
        val second = orderWithSeed("7")
        assertEquals(first, second)
        assertEquals(baseOrder().sorted(), first.sorted())
    }

    @Test fun `different seeds give different orders`() {
        val orders = (1..6).map { orderWithSeed(it.toString()).joinToString(",") }.toSet()
        assertTrue("expected seed variety, got one order for seeds 1..6", orders.size > 1)
    }

    @Test fun `a non-numeric seed is ignored like no seed`() {
        assertEquals(baseOrder(), orderWithSeed("not-a-number"))
    }

    @Test fun `delegating runner shuffles only when a seed is set`() {
        // Negative control first: no seed => delegate order untouched.
        System.clearProperty(SeededOrderRunner.SEED_PROPERTY)
        val plain = DelegatingSeededOrderRunner(Fixture::class.java)
        val plainOrder = plain.description.children.map { it.methodName }
        assertEquals(baseOrder(), plainOrder)

        // Seeded: a permutation of the base order (execution follows the
        // description children, which run() permutes in place).
        System.setProperty(SeededOrderRunner.SEED_PROPERTY, "42")
        try {
            val seeded = DelegatingSeededOrderRunner(Fixture::class.java)
            val seededOrder = seeded.description.children.map { it.methodName }.sorted()
            assertEquals(baseOrder().sorted(), seededOrder)
        } finally {
            System.clearProperty(SeededOrderRunner.SEED_PROPERTY)
        }
    }

    @Test fun `seed property name is the documented one`() {
        // The Gradle Test-task plumbing and the spec doc both name this
        // property; if it ever changes, all three must change together.
        assertEquals("lexiforge.shuffle.seed", SeededOrderRunner.SEED_PROPERTY)
    }
}

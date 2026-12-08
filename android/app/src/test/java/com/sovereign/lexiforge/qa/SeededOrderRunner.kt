// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.qa

import org.junit.runners.BlockJUnit4ClassRunner
import org.junit.runners.model.FrameworkMethod
import kotlin.random.Random

/**
 * S12 Route A (TQ-m9): a seedable JUnit 4 runner.
 *
 * JUnit 4.13.2 has no random `MethodSorters` value, and `@FixMethodOrder`
 * takes only the enum — so a shuffled run needs a runner, not an
 * annotation argument. This runner overrides [BlockJUnit4ClassRunner]
 * `computeTestMethods()` (protected, verified against junit-team/junit4
 * r4.13.2 source): with no seed it returns the base order untouched, so
 * local runs and CI behave exactly as today; with
 * `lexiforge.shuffle.seed` set (system property, forwarded from the
 * `LEXIFORGE_SHUFFLE_SEED` env var by the `Test` task config in
 * `app/build.gradle.kts`) it shuffles the methods with
 * `kotlin.random.Random(seed)` — deterministic per seed, so a failure is
 * reproducible with the same seed.
 *
 * Deliberately NOT wired suite-wide here: applying `@RunWith` per test
 * class is annotation churn across ~40 classes, and the Robolectric
 * classes already carry their own runner, so a suite-wide application
 * cannot be one annotation. The wiring question (per-class `@RunWith`
 * vs the JUnit 5 migration, Route B) is Glenn's route call — see
 * `docs/decisions/jvm-test-shuffle-spec-2026-12-08.md` §10 (B13 status).
 * Until a class opts in, this runner runs nothing; the shuffle proof
 * (negative control + 3 seeds) is the follow-up, not claimed here.
 */
class SeededOrderRunner(testClass: Class<*>) : BlockJUnit4ClassRunner(testClass) {

    companion object {
        const val SEED_PROPERTY = "lexiforge.shuffle.seed"

        fun seedFromProperties(): Long? =
            System.getProperty(SEED_PROPERTY)?.toLongOrNull()
    }

    override fun computeTestMethods(): List<FrameworkMethod> {
        val methods = super.computeTestMethods()
        val seed = seedFromProperties() ?: return methods
        return methods.shuffled(Random(seed))
    }
}

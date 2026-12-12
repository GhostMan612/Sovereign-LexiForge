// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.qa
import org.junit.runner.RunWith

import org.junit.runner.Description
import org.junit.runner.Runner
import org.junit.runner.notification.RunNotifier
import org.junit.runners.BlockJUnit4ClassRunner
import org.junit.runners.model.FrameworkMethod
import kotlin.random.Random

/**
 * S12 Route A (TQ-m9): seedable JUnit 4 runners.
 *
 * JUnit 4.13.2 has no random `MethodSorters` value, and `@FixMethodOrder`
 * takes only the enum — so a shuffled run needs a runner, not an
 * annotation argument. With no seed both runners preserve the base order
 * untouched (local runs and the default CI run behave exactly as today);
 * with `lexiforge.shuffle.seed` set (system property, forwarded from the
 * `LEXIFORGE_SHUFFLE_SEED` env var by the `Test` task config in
 * `app/build.gradle.kts`) methods/children are shuffled with
 * `kotlin.random.Random(seed)` — deterministic per seed, so a failure is
 * reproducible with the same seed.
 *
 * [SeededOrderRunner] shuffles at the method level for plain classes.
 * [DelegatingSeededOrderRunner] is the applied wiring (Route A, grill
 * decision 12 Dec 2026): every plain (non-Robolectric) test class carries
 * `@RunWith(DelegatingSeededOrderRunner::class)`. It wraps the class's
 * effective runner and permutes the delegate description's children in
 * place before delegating `run`, so execution order (not just display
 * order) shuffles. The unshuffled run stays the default
 * `testDebugUnitTest` invocation — with no seed the delegating runner
 * is behavior-identical to the class's original runner.
 *
 * Robolectric classes keep `@RunWith(RobolectricTestRunner::class)`:
 * wrapping that runner breaks sandbox activation
 * (`RuntimeEnvironment.getApplication()` returns null in `@Before` —
 * verified locally 12 Dec; all 9 Robolectric classes failed that way
 * under delegation and pass natively). Shuffling Robolectric method
 * order needs a runner that extends RobolectricTestRunner itself —
 * follow-up, not this change. (A JUnit Suite entry point was also tried
 * first: Gradle's JUnit4 detector does not surface suite classes to
 * `--tests` filters, so the suite approach cannot drive the shuffled
 * CI run; per-class delegation is the detector-native wiring.)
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

/**
 * Delegating variant: wraps the runner JUnit would use for [testClass]
 * (its `@RunWith` value, or [SeededOrderRunner] when unannotated) and, when
 * a shuffle seed is set, shuffles the delegate description's children in
 * place. [Runner.getDescription] is computed once by the framework and
 * the same instance drives execution, so mutating its child list before
 * delegating `run` changes the real execution order. Robolectric classes
 * are deliberately NOT routed here (see the class-level note): their
 * `@RunWith(RobolectricTestRunner)` stays as-is. Parameterized classes
 * likewise keep `@RunWith(Parameterized::class)` — the block runner
 * cannot instantiate their constructor-arg instances (verified: seed-7
 * proof run failed initialization on FastPathRouterBoundaryTest).
 */
class DelegatingSeededOrderRunner(private val testClass: Class<*>) : Runner() {

    private val delegate: Runner = resolveDelegate()
    private var prepared = false

    private fun resolveDelegate(): Runner {
        val runnerClass = testClass.getAnnotation(org.junit.runner.RunWith::class.java)?.value?.java
        if (runnerClass != null && runnerClass != DelegatingSeededOrderRunner::class.java) {
            return runnerClass.getConstructor(Class::class.java).newInstance(testClass) as Runner
        }
        return SeededOrderRunner(testClass)
    }

    override fun getDescription(): Description = delegate.description

    override fun run(notifier: RunNotifier) {
        if (!prepared) {
            prepared = true
            val seed = SeededOrderRunner.seedFromProperties()
            if (seed != null) {
                val children = delegate.description.children
                val shuffled = children.shuffled(Random(seed + testClass.name.hashCode()))
                children.clear()
                children.addAll(shuffled)
            }
        }
        delegate.run(notifier)
    }
}



// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.test

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * R8: one shared Main-dispatcher rule for every ViewModel test, replacing
 * the four hand-rolled `Dispatchers.setMain` / `resetMain` blocks
 * (AiVoiceViewModelTest, DossierViewModelTest, EtymologyViewModelTest,
 * StudioViewModelTest).
 *
 * The rule installs a [StandardTestDispatcher] (NOT Unconfined): Unconfined
 * executes eagerly on the calling thread, so a ViewModel's `init` collectors
 * run before the test can arrange state and virtual time cannot be
 * controlled; Standard queues work on the test scheduler, so
 * `advanceUntilIdle` / `runCurrent` decide when it runs.
 *
 * Tests keep using their dispatcher through [testDispatcher] — the same
 * instance the rule installs as Main and the one `runTest(...)` receives.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val testDispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(testDispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

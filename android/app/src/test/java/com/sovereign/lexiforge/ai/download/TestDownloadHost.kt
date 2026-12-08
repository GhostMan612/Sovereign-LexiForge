// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): shared test-host factory for the manager tests. The
// host uses a fake DAO and an inline scheduler that runs the engine as a
// child of the manager's own scope — no Room, no WorkManager, no Robolectric.
// The DAO and runs registry are returned alongside the factory when a test
// needs to inspect the rows (reattach tests); otherwise the factory owns
// them.

package com.sovereign.lexiforge.ai.download

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient
import java.io.File

fun testEngineHostFactory(
    dao: FakeDownloadRecordDao = FakeDownloadRecordDao(),
    runs: DownloadRuns = DownloadRuns(),
    spaceGuard: ((part: File, written: Long, total: Long) -> Unit)? = null,
    spaceCheckIntervalBytes: Long = ResumableDownloadEngine.DEFAULT_SPACE_CHECK_INTERVAL_BYTES,
): (Context, OkHttpClient, CoroutineScope) -> DownloadEngineHost = { _, client, scope ->
    val engineFactory: (OkHttpClient) -> ResumableDownloadEngine = { c ->
        ResumableDownloadEngine(
            dao = dao,
            runs = runs,
            client = c,
            spaceGuard = spaceGuard,
            spaceCheckIntervalBytes = spaceCheckIntervalBytes,
        )
    }
    DownloadEngineHost(
        dao = dao,
        runs = runs,
        scheduler = InlineRunnerScheduler(scope, runs) { engineFactory(client) },
        engineFactory = engineFactory,
    )
}

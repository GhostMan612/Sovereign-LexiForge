// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): the production/test seam for the persistent download
// engine. Production (`real`) wires the Room database, the process-wide run
// registry, and the UIDT-first/WorkManager-fallback scheduler; the engine's
// clock is the monotonic elapsed-realtime clock and its User-Agent carries the
// app version. Tests build a host with a fake DAO and an inline scheduler
// (see the test sources) — no Room, no WorkManager, no Robolectric.

package com.sovereign.lexiforge.ai.download

import android.content.Context
import android.os.SystemClock
import com.sovereign.lexiforge.BuildConfig
import okhttp3.OkHttpClient
import java.util.UUID

class DownloadEngineHost(
    val dao: DownloadRecordDao,
    val runs: DownloadRuns,
    val scheduler: RunnerScheduler,
    val engineFactory: (OkHttpClient) -> ResumableDownloadEngine,
    val clock: () -> Long = System::currentTimeMillis,
    val newId: () -> String = { UUID.randomUUID().toString() },
) {
    fun controller(): DownloadController = DownloadController(dao, runs, scheduler, clock, newId)

    fun engine(client: OkHttpClient): ResumableDownloadEngine = engineFactory(client)

    companion object {
        fun real(context: Context): DownloadEngineHost {
            val appContext = context.applicationContext
            val dao = DownloadDatabase.getInstance(appContext).downloadRecordDao()
            val runs = DownloadRuns.process
            val scheduler = DownloadScheduler(appContext, runs)
            val userAgent = "LexiForge/${BuildConfig.VERSION_NAME} (com.sovereign.lexiforge)"
            return DownloadEngineHost(
                dao = dao,
                runs = runs,
                scheduler = scheduler,
                engineFactory = { client ->
                    ResumableDownloadEngine(
                        dao = dao,
                        runs = runs,
                        client = client,
                        userAgent = userAgent,
                        now = SystemClock::elapsedRealtime,
                        spaceGuard = ResumableDownloadEngine::defaultSpaceGuard,
                    )
                },
            )
        }
    }
}

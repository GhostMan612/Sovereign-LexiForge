// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// P4 (REA auto-copy): adapted from PocketPal AI's download package
// (github.com/a-ghorbani/pocketpal-ai @ f83a909, MIT License,
// Copyright (c) 2024 Asghar Ghorbani) — DownloadNotifications.kt.
// Pure notification helper for the UIDT job service (the WorkManager worker
// needs none — plain WorkManager work runs without a foreground notification).
// LexiForge adaptation: no R.string dependency — the channel name is a literal,
// so this file does not touch res/ (out of scope for this worker).

package com.sovereign.lexiforge.ai.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi

@RequiresApi(34)
class DownloadNotifications(private val context: Context) {
    private val launchIntent: PendingIntent? =
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }

    init {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        CHANNEL_NAME,
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
        }
    }

    fun progress(title: String, percent: Int?): Notification =
        Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent ?: 0, percent == null)
            .setContentIntent(launchIntent)
            .build()

    companion object {
        const val CHANNEL_ID = "lexiforge_downloads"
        const val CHANNEL_NAME = "LexiForge downloads"

        fun percent(downloadedBytes: Long, totalBytes: Long): Int? =
            if (totalBytes > 0) (downloadedBytes * 100 / totalBytes).toInt().coerceIn(0, 100) else null
    }
}

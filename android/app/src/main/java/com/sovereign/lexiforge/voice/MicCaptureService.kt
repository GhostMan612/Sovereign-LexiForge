// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * k5: typed mic-capture foreground service. SpeechRecognizer runs
 * in-process; without an FGS the capture dies when the app is
 * backgrounded mid-turn, and Android 14+ restricts background mic
 * access to a service carrying `foregroundServiceType="microphone"`.
 * [AndroidVoiceInputEngine] starts this service when listening starts
 * and stops it when listening stops, so the mic is only held while a
 * turn is live. The notification is a low-importance ongoing
 * "Listening" row — no sound, no badge. The service holds no state of
 * its own: it exists only to carry the microphone FGS type. Start/stop
 * failures are swallowed by the callers' runCatching, so a device that
 * refuses the service still gets in-foreground recognition.
 */
class MicCaptureService : Service() {

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
        manager?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Listening",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "Shows while LexiForge is capturing audio." },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Listening")
            .setContentText("LexiForge is capturing audio.")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "lexiforge_mic_capture"
        const val NOTIFICATION_ID = 1
    }
}

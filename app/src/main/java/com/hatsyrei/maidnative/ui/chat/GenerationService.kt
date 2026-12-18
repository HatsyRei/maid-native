package com.hatsyrei.maidnative.ui.chat

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.hatsyrei.maidnative.MainActivity
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.data.prefs.AppLocale

/**
 * Keeps the process in a valid lifecycle while a reply streams, so leaving the
 * app does not get its socket torn down (Android 15+ cuts network access for
 * backgrounded processes, surfacing as "Software caused connection abort").
 *
 * It does no work of its own: the stream stays in the view model. No wake lock
 * is held and POST_NOTIFICATIONS is never requested; without it the
 * notification is simply hidden and the service runs regardless.
 *
 * [start] and [stop] are main-thread only, as are the service callbacks.
 */
class GenerationService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always promote first: a started foreground service that stops without
        // calling startForeground crashes the app, and [stop] may have run
        // between the start request and this callback.
        val promoted = runCatching {
            // Inlined constant; ServiceCompat drops the type below API 29.
            @SuppressLint("InlinedApi")
            val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
        }.isSuccess
        if (active && promoted) instance = this else stopSelf()
        return START_NOT_STICKY
    }

    // Android 15+ caps dataSync at 6 h a day; a reply never gets near it, but
    // overrunning the cap without stopping is a crash.
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun notification(): Notification {
        val text = AppLocale.wrap(this)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                text.getString(R.string.generation_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        // Same as the launcher's intent, so it brings the existing task forward.
        val open = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClass(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(text.getString(R.string.generation_notification))
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "generation"
        private const val NOTIFICATION_ID = 1

        private var active = false
        private var instance: GenerationService? = null

        fun start(context: Context) {
            active = true
            if (instance != null) return
            // Only allowed while the app is in the foreground, which it is when
            // the user sends; should it fail, the reply still streams as before.
            val _ = runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, GenerationService::class.java),
                )
            }
        }

        fun stop() {
            active = false
            instance?.let {
                instance = null
                it.stopSelf()
            }
        }
    }
}

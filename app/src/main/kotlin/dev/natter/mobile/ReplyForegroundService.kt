package dev.natter.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

object ReplyNotifications {
    private const val ACTION_START = "dev.natter.mobile.reply.START"
    private const val ACTION_PROGRESS = "dev.natter.mobile.reply.PROGRESS"
    private const val ACTION_COMPLETE = "dev.natter.mobile.reply.COMPLETE"
    private const val ACTION_CANCEL = "dev.natter.mobile.reply.CANCEL"
    private const val EXTRA_CHARACTERS = "characters"

    fun start(context: Context) = send(context, ACTION_START, foreground = true)

    fun progress(context: Context, characterCount: Int) = send(context, ACTION_PROGRESS) {
        putExtra(EXTRA_CHARACTERS, characterCount)
    }

    fun complete(context: Context, succeeded: Boolean) = send(context, ACTION_COMPLETE) {
        putExtra("succeeded", succeeded)
    }

    fun cancel(context: Context) = send(context, ACTION_CANCEL)

    private inline fun send(context: Context, action: String, foreground: Boolean = false, extras: Intent.() -> Unit = {}) {
        val intent = Intent(context, ReplyForegroundService::class.java).setAction(action).apply(extras)
        if (foreground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
        else context.startService(intent)
    }
}

class ReplyForegroundService : Service() {
    private val manager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ACTIVE, "Natter generation", NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Completed replies", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val notification = activeNotification("Generating your reply")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
            ACTION_PROGRESS -> manager.notify(NOTIFICATION_ID, activeNotification("Generating your reply · ${intent.getIntExtra(EXTRA_CHARACTERS, 0)} characters received"))
            ACTION_COMPLETE -> {
                val succeeded = intent.getBooleanExtra("succeeded", false)
                manager.notify(
                    COMPLETION_ID,
                    Notification.Builder(this, CHANNEL_DONE)
                        .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                        .setContentTitle(if (succeeded) "Natter reply is ready" else "Natter reply stopped")
                        .setContentText(if (succeeded) "Your response is ready to read." else "Open Natter to review the partial reply or retry.")
                        .setContentIntent(openAppIntent())
                        .setAutoCancel(true)
                        .build(),
                )
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            ACTION_CANCEL -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, foregroundServiceType: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun activeNotification(status: String): Notification =
        Notification.Builder(this, CHANNEL_ACTIVE)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle("Natter is working")
            .setContentText(status)
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .build()

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private companion object {
        const val ACTION_START = "dev.natter.mobile.reply.START"
        const val ACTION_PROGRESS = "dev.natter.mobile.reply.PROGRESS"
        const val ACTION_COMPLETE = "dev.natter.mobile.reply.COMPLETE"
        const val ACTION_CANCEL = "dev.natter.mobile.reply.CANCEL"
        const val EXTRA_CHARACTERS = "characters"
        const val CHANNEL_ACTIVE = "reply_active"
        const val CHANNEL_DONE = "reply_complete"
        const val NOTIFICATION_ID = 1101
        const val COMPLETION_ID = 1102
    }
}

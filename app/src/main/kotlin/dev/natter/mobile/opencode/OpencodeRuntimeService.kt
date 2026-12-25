package dev.natter.mobile.opencode

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class OpencodeRuntimeService : Service() {
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val executor = Executors.newSingleThreadExecutor()
    private val watchdog: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var idleSince = 0L

    private val exitReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == OpencodeRuntime.ACTION_RUNTIME_EXITED) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Code agent runtime", NotificationManager.IMPORTANCE_LOW),
        )
        ContextCompat.registerReceiver(
            this,
            exitReceiver,
            IntentFilter(OpencodeRuntime.ACTION_RUNTIME_EXITED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        watchdog.scheduleAtFixedRate(
            { checkIdle() },
            IDLE_CHECK_INTERVAL_MS,
            IDLE_CHECK_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun checkIdle() {
        if (uiVisible) {
            idleSince = 0L
            return
        }
        val state = OpencodeRuntime.state.value
        if (state.phase != OpencodeRuntimePhase.RUNNING) {
            idleSince = 0L
            return
        }
        val active = runCatching { hasActiveSession(state.port, state.password) }.getOrNull()
        if (active == null || active) {
            idleSince = 0L
            return
        }
        val now = System.currentTimeMillis()
        if (idleSince == 0L) {
            idleSince = now
            return
        }
        if (now - idleSince < IDLE_STOP_MS) return
        idleSince = 0L
        runCatching { OpencodeRuntime.stop() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun hasActiveSession(port: Int, password: String): Boolean {
        if (port <= 0 || password.isBlank()) return false
        val connection = URL("http://127.0.0.1:$port/api/session/active").openConnection() as HttpURLConnection
        connection.connectTimeout = 1_500
        connection.readTimeout = 2_500
        connection.setRequestProperty("Authorization", basicAuth("opencode", password))
        connection.setRequestProperty("Accept", "application/json")
        return try {
            if (connection.responseCode != 200) return true
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val data = JSONObject(text).optJSONObject("data") ?: return true
            data.length() > 0
        } finally {
            connection.disconnect()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                OpencodeRuntime.init(applicationContext)
                startForegroundCompat(buildNotification("Starting NatterCode agent…"))
                executor.execute {
                    val before = OpencodeRuntime.state.value.phase
                    if (before == OpencodeRuntimePhase.STOPPED || before == OpencodeRuntimePhase.ERROR) {
                        OpencodeRuntime.start()
                    }
                    val state = OpencodeRuntime.state.value
                    when (state.phase) {
                        OpencodeRuntimePhase.RUNNING -> {
                            val version = state.version.takeIf { it.isNotBlank() }?.let { " v$it" }.orEmpty()
                            manager.notify(NOTIFICATION_ID, buildNotification("NatterCode$version running on-device"))
                        }
                        OpencodeRuntimePhase.STARTING -> {
                            manager.notify(NOTIFICATION_ID, buildNotification("Starting NatterCode agent…"))
                        }
                        OpencodeRuntimePhase.ERROR -> {
                            val summary = state.error.lineSequence().firstOrNull().orEmpty().take(140)
                            manager.notify(NOTIFICATION_ID, buildNotification("NatterCode failed: $summary"))
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf(startId)
                        }
                        else -> {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf(startId)
                        }
                    }
                }
            }
            ACTION_STOP -> {
                OpencodeRuntime.init(applicationContext)
                Thread { OpencodeRuntime.stop() }.start()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, foregroundServiceType: Int) {
        Thread { OpencodeRuntime.stop() }.start()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { unregisterReceiver(exitReceiver) }
        watchdog.shutdownNow()
        executor.shutdown()
        val phase = OpencodeRuntime.state.value.phase
        if (phase == OpencodeRuntimePhase.RUNNING || phase == OpencodeRuntimePhase.STARTING) {
            Thread { OpencodeRuntime.stop() }.start()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(status: String): Notification {
        val openIntent = Intent(this, CodeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, OpencodeRuntimeService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle("Natter Code agent")
            .setContentText(status)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent).build())
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "opencode_runtime"
        private const val NOTIFICATION_ID = 1201
        private const val ACTION_START = "dev.natter.mobile.opencode.START"
        private const val ACTION_STOP = "dev.natter.mobile.opencode.STOP"
        private const val IDLE_CHECK_INTERVAL_MS = 15_000L
        private const val IDLE_STOP_MS = 60_000L

        @Volatile private var uiVisible = false

        fun setUiVisible(visible: Boolean) {
            uiVisible = visible
        }

        fun start(context: Context) {
            val intent = Intent(context, OpencodeRuntimeService::class.java).setAction(ACTION_START)
            // Android refuses this once the app is in the background; the screen starts the runtime again when it returns.
            runCatching { context.startForegroundService(intent) }
                .onFailure { Log.w("OpencodeRuntime", "runtime service not started: ${it.message}") }
        }

        fun stop(context: Context) {
            val intent = Intent(context, OpencodeRuntimeService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
                .onFailure { Thread { OpencodeRuntime.stop() }.start() }
        }
    }
}

package com.aicodeplace.dirsync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import com.aicodeplace.dirsync.core.DEFAULT_PORT
import com.aicodeplace.dirsync.core.SyncServer

/**
 * Runs the sync server while the computer needs it. Started from the app, or over USB by the
 * Ubuntu app (`adb shell am start-foreground-service ... --es token <code> --ez auto true`).
 * When started over USB it stops itself after 10 minutes without a connection.
 */
class SyncService : Service() {
    companion object {
        const val EXTRA_TOKEN = "token"
        const val EXTRA_AUTO = "auto"
        const val ACTION_STOP = "com.aicodeplace.dirsync.STOP"
        const val ACTION_RESTART = "com.aicodeplace.dirsync.RESTART"
        private const val CHANNEL = "server"
        private const val NOTIFICATION_ID = 1
        private const val IDLE_STOP_MS = 10 * 60 * 1000L

        fun start(context: Context, action: String? = null) {
            val i = Intent(context, SyncService::class.java).setAction(action)
            context.startForegroundService(i)
        }

        fun stop(context: Context) { context.stopService(Intent(context, SyncService::class.java)) }
    }

    private lateinit var prefs: Prefs
    private var server: SyncServer? = null
    private var serverWifi = false
    private var autoStop = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val handler = Handler(Looper.getMainLooper())
    private val idleStop = Runnable { if (ServerState.clients.value == 0) stopSelf() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Sync server", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.keepRunning = false
            stopSelf()
            return START_NOT_STICKY
        }
        // A token from adb: only the adb shell can reach this service (see the manifest).
        intent?.getStringExtra(EXTRA_TOKEN)?.takeIf { it.length >= 16 }?.let { prefs.token = it }
        val auto = intent?.getBooleanExtra(EXTRA_AUTO, false) ?: false
        autoStop = auto && !prefs.keepRunning

        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        } catch (e: Exception) {
            ServerState.log("Could not start: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        if (server?.isRunning != true || serverWifi != prefs.allowWifi || intent?.action == ACTION_RESTART) startServer()
        scheduleIdleStop()
        return if (prefs.keepRunning) START_STICKY else START_NOT_STICKY
    }

    private fun startServer() {
        server?.stop()
        val s = SyncServer(
            root = Environment.getExternalStorageDirectory(),
            token = { prefs.token },
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
            storageAccess = { hasStorageAccess(this) },
            listener = object : SyncServer.Listener {
                override fun onClients(count: Int) { handler.post { onClientsChanged(count) } }
                override fun onLog(line: String) = ServerState.log(line)
            },
        )
        try {
            s.start(DEFAULT_PORT, prefs.allowWifi)
            server = s
            serverWifi = prefs.allowWifi
            ServerState.running.value = true
            ServerState.log("Server on port $DEFAULT_PORT (${if (serverWifi) "USB and Wi-Fi" else "USB only"})")
        } catch (e: Exception) {
            ServerState.log("Server failed: ${e.message}")
            stopSelf()
        }
    }

    private fun onClientsChanged(count: Int) {
        val was = ServerState.clients.value
        ServerState.clients.value = count
        if (count > 0 && was == 0) {
            ServerState.log("Computer connected")
            acquireLocks()
        } else if (count == 0 && was > 0) {
            ServerState.log("Computer disconnected")
            releaseLocks()
        }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
        scheduleIdleStop()
    }

    private fun scheduleIdleStop() {
        handler.removeCallbacks(idleStop)
        if (autoStop && !prefs.keepRunning && ServerState.clients.value == 0) handler.postDelayed(idleStop, IDLE_STOP_MS)
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dirsync:transfer").apply { acquire(6 * 60 * 60 * 1000L) }
        }
        if (serverWifi && wifiLock == null) {
            @Suppress("DEPRECATION")
            wifiLock = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "dirsync:transfer").apply { acquire() }
        }
    }

    private fun releaseLocks() {
        wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null
        wifiLock?.let { if (it.isHeld) it.release() }; wifiLock = null
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SyncService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val text = if (ServerState.clients.value > 0) "Syncing with your computer" else "Ready for your computer"
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("DirSync")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    override fun onDestroy() {
        handler.removeCallbacks(idleStop)
        server?.stop(); server = null
        releaseLocks()
        ServerState.running.value = false
        ServerState.clients.value = 0
        ServerState.log("Server stopped")
        super.onDestroy()
    }
}

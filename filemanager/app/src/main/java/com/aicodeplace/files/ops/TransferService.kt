package com.aicodeplace.files.ops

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
import android.os.IBinder
import android.os.PowerManager
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.aicodeplace.files.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps copies, moves, deletes, ZIP and downloads running while the app is
 * in the background or the screen is off. It shows a progress notification with a Cancel button,
 * holds a CPU wake lock and a Wi-Fi lock (so network transfers don't slow down or drop), and stops
 * itself when the queue is empty, leaving a "finished" notification.
 */
class TransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            Operations.cancelAll()
            return START_NOT_STICKY
        }
        ensureChannels(this)
        ServiceCompat.startForeground(
            this, PROGRESS_ID, progressNotification(),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        acquireLocks()
        if (watcher == null) watcher = scope.launch {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            Operations.ops.sample(500).collectLatest { ops ->
                if (ops.none { it.active }) {
                    finish()
                } else {
                    getSystemService(NotificationManager::class.java).notify(PROGRESS_ID, progressNotification())
                }
            }
        }
        // Covers the race where the queue emptied before the watcher started.
        if (!Operations.hasActive()) finish()
        return START_NOT_STICKY
    }

    private fun finish() {
        val done = Operations.takeFinishedForNotification()
        if (done.isNotEmpty()) {
            val failed = done.count { it.status == OpStatus.Failed }
            val text = when {
                failed > 0 -> "$failed failed: " + done.first { it.status == OpStatus.Failed }.let { "${it.title} – ${it.error}" }
                done.all { it.status == OpStatus.Cancelled } -> "Cancelled"
                else -> done.filter { it.status == OpStatus.Done }.joinToString(", ") { it.title.lowercase() }.replaceFirstChar { it.uppercase() } + " finished"
            }
            val n = NotificationCompat.Builder(this, CHANNEL_DONE)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(if (failed > 0) "File operation failed" else "Files")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build()
            getSystemService(NotificationManager::class.java).notify(DONE_ID, n)
        }
        releaseLocks()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun progressNotification(): Notification {
        val ops = Operations.ops.value
        val cur = ops.firstOrNull { it.status == OpStatus.Running } ?: ops.firstOrNull { it.active }
        val waiting = ops.count { it.status == OpStatus.Waiting } - if (cur?.status == OpStatus.Waiting) 1 else 0
        val p = cur?.progress
        val pct = when {
            p == null -> -1
            p.totalBytes > 0 -> (p.doneBytes * 100 / p.totalBytes).toInt()
            p.totalFiles > 0 -> p.doneFiles * 100 / p.totalFiles
            else -> -1
        }
        val detail = buildString {
            if (p != null && p.totalFiles > 0) append("%,d of %,d files".format(p.doneFiles, p.totalFiles))
            if (p != null && p.totalBytes > 0) append(" · ${Formatter.formatShortFileSize(this@TransferService, p.doneBytes)} of ${Formatter.formatShortFileSize(this@TransferService, p.totalBytes)}")
            if (waiting > 0) append(" · $waiting waiting")
        }
        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle((cur?.title ?: "Working") + "…" + if (pct >= 0) " $pct%" else "")
            .setContentText(detail.ifEmpty { p?.currentName ?: "Preparing" })
            .setSubText(p?.currentName?.takeIf { it.isNotEmpty() })
            .setProgress(100, pct.coerceAtLeast(0), pct < 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp())
            .addAction(0, "Cancel", PendingIntent.getService(this, 1, Intent(this, TransferService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun openApp() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun acquireLocks() {
        if (wakeLock == null) wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Files:transfer").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        if (wifiLock == null) wifiLock = applicationContext.getSystemService(WifiManager::class.java)?.let { wm ->
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wm.createWifiLock(mode, "Files:transfer").apply { setReferenceCounted(false); acquire() }
        }
    }

    private fun releaseLocks() {
        try { wakeLock?.release() } catch (_: Exception) {}
        try { wifiLock?.release() } catch (_: Exception) {}
        wakeLock = null; wifiLock = null
    }

    override fun onDestroy() {
        releaseLocks()
        scope.cancel()
        watcher = null
    }

    companion object {
        private const val CHANNEL_PROGRESS = "transfers"
        private const val CHANNEL_DONE = "transfers_done"
        private const val PROGRESS_ID = 1
        private const val DONE_ID = 2
        private const val ACTION_CANCEL = "com.aicodeplace.files.CANCEL"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, TransferService::class.java))
        }

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_PROGRESS, "File operations in progress", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Finished file operations", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }
}

package com.aicodeplace.pagekeeper

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Periodic background sync with the self-hosted PageKeeper sync server. Only runs when a server and
 * token are configured; otherwise it quietly does nothing. The sync itself is last-write-wins and
 * is implemented in [Sync].
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    override fun doWork(): Result {
        val ctx = applicationContext
        val prefs = ctx.getSharedPreferences("pk", Context.MODE_PRIVATE)
        val server = prefs.getString("server", "") ?: ""
        val token = prefs.getString("token", "") ?: ""
        if (server.isBlank() || token.isBlank()) return Result.success()
        val r = Sync.run(ctx, server, token)
        if (r.ok) prefs.edit().putString("sync_status", r.summary()).apply()
        // A failed sync is almost always "server unreachable right now" — retry on the next cycle
        // rather than hammering, so WorkManager's normal period is the backoff.
        return Result.success()
    }

    companion object {
        private const val NAME = "pagekeeper-sync"

        /** Schedule (or refresh) a ~1-hourly background sync. Safe to call on every launch. */
        fun schedule(ctx: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(ctx)
                .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

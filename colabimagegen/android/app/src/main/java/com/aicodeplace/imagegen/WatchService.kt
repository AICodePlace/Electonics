package com.aicodeplace.imagegen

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.aicodeplace.imagegen.core.ApiClient
import com.aicodeplace.imagegen.core.ApiException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Work started from the phone that the app follows until it ends: a story (or its Continue), a cover,
 *  a Multi run or a video. The label is a title or a kind, never story text. */
data class WatchItem(val kind: String, val id: String, val label: String) {
    fun toJson(): JSONObject = JSONObject().put("kind", kind).put("id", id).put("label", label)

    companion object {
        fun fromJson(o: JSONObject) = WatchItem(o.optString("kind"), o.optString("id"), o.optString("label"))
    }
}

/** Follows the watched work on the server while the app may be closed, and posts a "done" notification for
 *  each. A small "Working…" notification shows meanwhile (Android requires it); it ends by itself. */
class WatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channels(this)
        val items = load(this)
        ServiceCompat.startForeground(this, ONGOING_ID, ongoing(items.size),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        if (!running) {
            running = true
            scope.launch { loop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun loop() {
        val prefs = getSharedPreferences("imagegen", 0)
        val url = prefs.getString("url", null)
        val key = prefs.getString("key", null)
        if (url.isNullOrBlank() || key.isNullOrBlank()) return finish()
        val api = ApiClient(url, key)
        var failures = 0
        while (true) {
            val items = load(this)
            if (items.isEmpty()) return finish()
            notifier().notify(ONGOING_ID, ongoing(items.size))
            for (item in items) {
                val result = try { check(api, item).also { failures = 0 } } catch (e: ApiException) {
                    if (e.code == 404) "gone" else null  // deleted on the server: stop following it
                } catch (e: Exception) { failures++; null }
                if (result != null) {
                    remove(this, item)
                    if (result != "gone") done(item, result)
                }
            }
            if (failures > 90) return finish()  // about 15 minutes without the server: give up quietly
            delay(10_000)
        }
    }

    /** null while the work goes on; otherwise the text of the "done" notification. */
    private fun check(api: ApiClient, item: WatchItem): String? = when (item.kind) {
        "story" -> api.story(item.id).let { st ->
            when {
                st.isRunning -> null
                st.status == "done" -> "Story finished: ${st.title.ifBlank { "Story" }}"
                st.status == "cancelled" -> "Story stopped: ${st.title.ifBlank { "Story" }}"
                else -> "Story failed: ${st.title.ifBlank { "Story" }}"
            }
        }
        "cover" -> api.story(item.id).let { st ->
            when {
                st.coverStatus == "making" -> null
                st.coverStatus == null && st.cover != null -> "Cover ready: ${st.title.ifBlank { "Story" }}"
                else -> "Cover failed: ${st.title.ifBlank { "Story" }}"
            }
        }
        "batch" -> api.batches().firstOrNull { it.id == item.id }.let { b ->
            when {
                b == null -> "gone"
                b.isRunning -> null
                else -> "Multi run done: ${b.items.sumOf { it.images.size }} ${if (b.isVideo) "videos" else "pictures"}"
            }
        }
        "image" -> api.job(item.id).let { j ->
            when (j.status) {
                "done" -> "Pictures ready: ${j.images.size}"
                "error" -> "Picture failed"
                else -> null
            }
        }
        "illus" -> api.story(item.id).let { st ->
            when {
                st.illustrating -> null
                st.illusStatus == null -> "Illustrations ready: ${st.title.ifBlank { "Story" }} (${st.illustrations.size} pictures)"
                else -> "Illustrations failed: ${st.title.ifBlank { "Story" }}"
            }
        }
        "agent" -> api.agentChat(item.id).let { c ->
            when {
                c.thinking -> null
                c.error != null -> "Agent: ${c.error}"
                else -> "Agent: " + (c.messages.lastOrNull()?.content?.take(120)?.ifBlank { null } ?: "done")
            }
        }
        "workflow" -> api.workflows().firstOrNull { it.id == item.id }.let { w ->
            val pics = w?.images?.filter { !it.video }?.sumOf { it.done } ?: 0
            val clips = w?.images?.filter { it.video }?.sumOf { it.done } ?: 0
            val stories = w?.stories?.count { it.status == "done" } ?: 0
            val made = listOfNotNull(stories.takeIf { it > 0 }?.let { "$it ${if (it == 1) "story" else "stories"}" },
                pics.takeIf { it > 0 }?.let { "$it ${if (it == 1) "picture" else "pictures"}" },
                clips.takeIf { it > 0 }?.let { "$it ${if (it == 1) "clip" else "clips"}" }).joinToString(", ").ifEmpty { "nothing made" }
            when {
                w == null -> "gone"
                w.active -> null
                w.status == "done" -> "Workflow finished: $made"
                w.status == "cancelled" -> "Workflow cancelled: $made"
                else -> "Workflow failed: ${w.error ?: made}"
            }
        }
        "train" -> api.trains().firstOrNull { it.id == item.id }.let { t ->
            when {
                t == null -> "gone"
                t.running -> null
                t.status == "done" -> "LoRA trained: ${t.lora ?: t.name} is in your catalog"
                t.status == "cancelled" -> "Training stopped: ${t.name}"
                else -> "Training failed: ${t.name}"
            }
        }
        "gpu" -> api.state().let { s ->
            when (s.state) {
                "ready" -> "GPU ready${s.gpu?.let { " ($it)" } ?: ""}"
                "starting" -> null
                "error" -> "The GPU did not start"
                else -> "gone"
            }
        }
        "llm" -> api.state().let { s ->
            val m = s.llms.firstOrNull { it.name == item.id }
            when {
                m == null -> "gone"
                m.state == "ready" -> "Chat model ready: ${m.title.ifBlank { m.name }}"
                m.state in setOf("starting", "downloading", "loading") -> null
                m.error != null -> "Chat model failed: ${m.title.ifBlank { m.name }}"
                else -> "gone"
            }
        }
        "downloads" -> api.state().let { s ->
            when {
                s.state != "ready" -> "gone"
                s.downloads.values.any { it.state in setOf("queued", "downloading") } -> null
                s.downloads.values.any { it.state == "error" } -> "Downloads to the VM finished, some failed"
                else -> "Downloads to the VM finished"
            }
        }
        "plan" -> api.plan(item.id).let { p ->
            when {
                p.isRunning -> null
                p.status == "done" -> "Prompts ready: ${p.items.size}"
                p.status == "cancelled" -> "Prompt writing stopped: ${p.items.size} ready"
                else -> "Prompt writing failed"
            }
        }
        "video" -> api.job(item.id).let { j ->
            when (j.status) {
                "done" -> "Video ready"
                "error" -> "Video failed"
                else -> null
            }
        }
        else -> "gone"
    }

    private fun done(item: WatchItem, text: String) {
        val n = NotificationCompat.Builder(this, DONE_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("ImageGen")
            .setContentText(text)
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        notifier().notify((item.kind + item.id).hashCode(), n)
    }

    private fun ongoing(count: Int): Notification = NotificationCompat.Builder(this, WORK_CHANNEL)
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setContentTitle("ImageGen")
        .setContentText(if (count == 1) "Working on 1 task…" else "Working on $count tasks…")
        .setContentIntent(openApp())
        .setOngoing(true)
        .setSilent(true)
        .build()

    private fun openApp() = PendingIntent.getActivity(this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun notifier() = getSystemService(NotificationManager::class.java)

    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        running = false
    }

    companion object {
        private const val ONGOING_ID = 4711
        private const val WORK_CHANNEL = "work"
        private const val DONE_CHANNEL = "done"
        private val lock = Any()

        /** Follow this work until it ends (starts the service if needed). */
        fun watch(context: Context, item: WatchItem) {
            synchronized(lock) {
                val items = load(context).filterNot { it.kind == item.kind && it.id == item.id } + item
                save(context, items)
            }
            ContextCompat.startForegroundService(context, Intent(context, WatchService::class.java))
        }

        private fun channels(c: Context) {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(WORK_CHANNEL, "Work in progress", NotificationManager.IMPORTANCE_MIN))
            nm.createNotificationChannel(NotificationChannel(DONE_CHANNEL, "Finished work", NotificationManager.IMPORTANCE_DEFAULT))
        }

        private fun load(c: Context): List<WatchItem> = try {
            val a = JSONArray(c.getSharedPreferences("imagegen", 0).getString("watch", "[]"))
            (0 until a.length()).map { WatchItem.fromJson(a.getJSONObject(it)) }
        } catch (e: Exception) { emptyList() }

        private fun save(c: Context, items: List<WatchItem>) =
            c.getSharedPreferences("imagegen", 0).edit().putString("watch", JSONArray(items.map { it.toJson() }).toString()).apply()

        private fun remove(c: Context, item: WatchItem) = synchronized(lock) {
            save(c, load(c).filterNot { it.kind == item.kind && it.id == item.id })
        }
    }
}

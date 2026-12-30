package com.aicodeplace.postgrab

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import com.aicodeplace.postgrab.core.Kind
import com.aicodeplace.postgrab.core.MediaItem
import com.aicodeplace.postgrab.core.Reddit
import com.aicodeplace.postgrab.core.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * [images]: photos; [videos]: videos and GIFs. [full]: read every listing (the first time, or "Scan all");
 * otherwise only new posts.
 */
data class Options(val images: Boolean = true, val videos: Boolean = true,
                   val deep: Boolean = true, val full: Boolean = true)

data class Progress(
    val user: String = "", // "u/name" or "r/name"
    val running: Boolean = false,
    val phase: String = "",
    val posts: Int = 0,
    val found: Int = 0,
    val saved: Int = 0,
    val had: Int = 0,
    val failed: Int = 0,
    val copies: Int = 0,
    val bytes: Long = 0,
    val current: String = "",
)

/** Live state for the screen. */
object Jobs {
    val progress = MutableStateFlow(Progress())
    val queue = MutableStateFlow<List<Pair<String, Options>>>(emptyList())
    val log = MutableStateFlow<List<String>>(emptyList())
    /** A community or user Reddit refused, with why: the screen offers to open it on Reddit and try again. */
    val blocked = MutableStateFlow<Pair<String, String>?>(null)
    private val time = SimpleDateFormat("HH:mm", Locale.getDefault())
    fun log(line: String) = log.update { (listOf("${time.format(Date())}  $line") + it).take(80) }
}

/**
 * Downloads every post of the users and communities in [Jobs.queue], one at a time: reads the listings
 * (pacing itself for Reddit) while three workers download what it finds.
 */
class DownloadService : Service() {
    companion object {
        private const val ACTION_STOP = "stop"
        private const val CHANNEL = "downloads"
        private const val ID = 1

        fun enqueue(context: Context, source: Source, options: Options) {
            val id = source.id
            Jobs.queue.update { q -> if (q.any { it.first.equals(id, true) }) q else q + (id to options) }
            context.startForegroundService(Intent(context, DownloadService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, DownloadService::class.java).setAction(ACTION_STOP))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var session: RedditSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Jobs.queue.value = emptyList()
            worker?.cancel()
            Jobs.log("Stopped.")
            stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(this, ID, notification(Jobs.progress.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (worker?.isActive != true) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "postgrab:download").apply { acquire(4 * 60 * 60 * 1000L) }
            worker = scope.launch { runQueue() }
        }
        return START_NOT_STICKY
    }

    private suspend fun runQueue() {
        val session = RedditSession(this).also { this.session = it }
        val redgifs = RedGifs(session)
        while (true) {
            val (id, options) = Jobs.queue.value.firstOrNull() ?: break
            val source = Source.fromId(id)
            try {
                Jobs.blocked.update { if (it?.first == id) null else it }
                try {
                    download(session, redgifs, source, options)
                } catch (e: HttpError) {
                    // Quarantined, or refused without a reason: accept the warning for the account
                    // (the OK button on the site) and try once more.
                    if (!source.community || e.code != 403 || (e.reason != null && e.reason != "quarantined")) throw e
                    Jobs.log("$id refused: accepting Reddit's quarantine warning for your account…")
                    val (ok, how) = session.quarantineOptIn(source.name)
                    Jobs.log("$id: ${if (ok) "warning accepted, trying again" else "could not accept the warning: $how"}")
                    if (!ok) throw e
                    download(session, redgifs, source, options)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val why = describe(e, source)
                Jobs.log("$id: $why")
                if (e is HttpError && e.code in setOf(403, 451)) Jobs.blocked.value = id to why
            } finally {
                Jobs.progress.update { it.copy(running = false) }
            }
            Jobs.queue.update { q -> q.filterNot { it.first == id } }
        }
        stopSelf()
    }

    private fun describe(e: Exception, source: Source) = when {
        e is HttpError && e.reason == "quarantined" ->
            "quarantined. Reddit did not take the app's OK: open it on Reddit, press the button to view it, then Try again."
        e is HttpError && e.reason == "private" -> "private: only its members can see it, and your account is not one."
        e is HttpError && e.reason == "banned" -> "banned by Reddit, so nothing can be downloaded."
        e is HttpError && e.reason == "gated" ->
            "behind a warning page. Open it on Reddit, press the button to view it, then Try again."
        e is HttpError && e.code == 404 -> if (source.community) "no such community, or it was banned." else "no such user, or the account is gone."
        e is HttpError && e.code == 403 && session?.signedIn != true ->
            "refused because you are not signed in. Sign in to Reddit on the Download tab, then Try again."
        e is HttpError && e.code == 403 -> "refused by Reddit without saying why. What each try got: ${e.message}"
        else -> e.message ?: e.javaClass.simpleName
    }

    private suspend fun download(session: RedditSession, redgifs: RedGifs, source: Source, o: Options) = coroutineScope {
        val index = UserIndex(this@DownloadService, source)
        val p = MutableStateFlow(Progress(user = source.id, running = true, phase = "Reading the posts"))
        val tick = launch { while (isActive) { Jobs.progress.value = p.value; updateNotification(p.value); delay(700) } }
        val posts = AtomicInteger(); val found = AtomicInteger(); val saved = AtomicInteger()
        val had = AtomicInteger(); val failed = AtomicInteger(); val bytes = AtomicLong(); val copies = AtomicInteger()
        fun push(phase: String? = null, current: String? = null) = p.update {
            it.copy(phase = phase ?: it.phase, posts = posts.get(), found = found.get(), saved = saved.get(), had = had.get(),
                failed = failed.get(), bytes = bytes.get(), copies = copies.get(), current = current ?: it.current)
        }

        Jobs.log("${source.id}: started${if (index.files > 0) " (already have ${index.files} files)" else ""}")
        val work = Channel<MediaItem>(capacity = 500)
        val workers = List(3) {
            launch {
                for (item in work) {
                    push(current = item.fileName())
                    try {
                        val sub = source.folder + if (item.kind == Kind.IMAGE) "/Photos" else "/Videos"
                        val new = fetch(session, redgifs, sub, item, index) { bytes.addAndGet(it.toLong()) }
                        index.add(item.key)
                        if (new) { if (saved.incrementAndGet() % 5 == 0) index.save() } else copies.incrementAndGet()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        index.media.remove(mediaKey(item)) // not saved: try it again next time
                        failed.incrementAndGet()
                        Jobs.log("✗ ${item.fileName()}: ${e.message}")
                    }
                    push()
                }
            }
        }

        val seen = HashSet<String>()
        val skipped = HashMap<String, Int>()
        index.photos = o.images
        index.videos = o.videos
        // A kind never fetched before (videos turned on later) needs every post read once.
        val update = !o.full && index.lastRun > 0 && index.missing.isEmpty()
        if (!o.full && !update && index.lastRun > 0) Jobs.log("${source.id}: reading all posts once to fetch ${index.missing.joinToString(" and ")}")
        val paths = if (update) Reddit.listingPaths(source, false) else Reddit.listingPaths(source, o.deep)
        try {
            for ((i, path) in paths.withIndex()) {
                var after: String? = null
                do {
                    push(phase = if (paths.size > 1) "Reading the posts (pass ${i + 1} of ${paths.size})" else "Reading the posts")
                    val listing = Reddit.parseListing(session.listing(path, after))
                    for (post in listing.posts) {
                        if (!seen.add(post.id)) continue
                        posts.incrementAndGet()
                        post.skipped?.let { skipped.merge(it.substringBefore(" to "), 1, Int::plus) }
                        for (item in post.media) {
                            val wanted = if (item.kind == Kind.IMAGE) o.images else o.videos
                            if (!wanted) continue
                            found.incrementAndGet()
                            when {
                                item.key in index.done -> had.incrementAndGet()
                                // The same media in another post (crosspost, or posted to several communities).
                                !index.claim(mediaKey(item)) -> { copies.incrementAndGet(); index.add(item.key) }
                                else -> work.send(item)
                            }
                        }
                    }
                    push()
                    after = listing.after
                    delay(1200) // stay well inside Reddit's request limits
                    // Getting new posts: a page where every post with media is already here means the rest is too.
                    val withMedia = listing.posts.filter { it.media.isNotEmpty() }
                    if (update && withMedia.isNotEmpty() && withMedia.all { pp -> pp.media.all { it.key in index.done } }) break
                } while (after != null)
            }
            work.close()
            push(phase = "Downloading")
            workers.forEach { it.join() }
            if (!update) index.scanned += index.wanted // every post read: "Get new" can stop early next time
        } finally {
            work.close()
            index.lastRun = System.currentTimeMillis()
            index.save()
            tick.cancel()
            push(phase = "Done")
            Jobs.progress.value = p.value.copy(running = false)
        }
        val extra = skipped.entries.joinToString { "${it.value} ${it.key}${if (it.value > 1) "s" else ""}" }
        Jobs.log("${source.id}: ${saved.get()} new files, ${had.get()} already had, ${copies.get()} copies skipped, ${failed.get()} failed, " +
            "${posts.get()} posts read" + (if (extra.isNotEmpty()) " (no media: $extra)" else ""))
    }

    /** The media's address without its query (preview links carry a changing signature). */
    private fun mediaKey(item: MediaItem) = item.redgifsId?.let { "rg:${it.lowercase()}" } ?: "url:" + item.url.substringBefore('?')

    /**
     * Downloads one item to a temporary file, joins sound if any, and saves it.
     * Returns false when it was a copy of a file already saved (same contents or same name), so nothing was saved.
     */
    private fun fetch(session: RedditSession, redgifs: RedGifs, folder: String, item: MediaItem, index: UserIndex,
                      onBytes: (Int) -> Unit): Boolean {
        if (Saver.exists(this, folder, item.fileName())) return false
        val tmp = File(cacheDir, "dl-${item.key}.part")
        val audio = File(cacheDir, "dl-${item.key}.audio")
        val joined = File(cacheDir, "dl-${item.key}.mp4")
        try {
            val url = item.redgifsId?.let { redgifs.videoUrl(it) ?: throw IOException("RedGifs has no video for ${item.redgifsId}") } ?: item.url
            session.open(url).saveTo(tmp, onBytes)
            var result = tmp
            for (a in item.audioUrls) {
                val got = runCatching { session.open(a).saveTo(audio, onBytes) }.isSuccess
                if (got) {
                    runCatching { Muxer.join(tmp, audio, joined); result = joined }
                        .onFailure { Jobs.log("Kept ${item.fileName()} without sound: ${it.message}") }
                    break
                }
            }
            // A re-upload of the same file under another post: same contents, so keep one.
            if (!index.claim("sha:" + sha256(result.inputStream()))) return false
            // A re-compressed repost: different bytes, same picture.
            val look = if (item.kind == Kind.IMAGE) Looks.ofFile(result) else null
            if (look != null) synchronized(index) {
                if (Looks.known(index, look)) return false
                index.media += Looks.key(look.first, look.second, look.third)
            }
            Saver.save(this, folder, item.fileName(), result)
            return true
        } finally {
            tmp.delete(); audio.delete(); joined.delete()
        }
    }

    private fun notification(p: Progress): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val todo = p.found - p.had
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(p.user.ifEmpty { "PostGrab" })
            .setContentText(if (p.user.isEmpty()) "Starting…" else "${p.phase}: ${p.saved + p.failed} of $todo new files")
            .setProgress(todo.coerceAtLeast(0), p.saved + p.failed, todo <= 0)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun updateNotification(p: Progress) = getSystemService(NotificationManager::class.java).notify(ID, notification(p))

    override fun onDestroy() {
        session?.let { s -> CoroutineScope(Dispatchers.Main).launch { runCatching { s.web.close() } } }
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        Jobs.progress.update { it.copy(running = false) }
        super.onDestroy()
    }
}

package com.aicodeplace.pagekeeper

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import net.dankito.readability4j.Readability4J
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.safety.Safelist

/**
 * Downloads one page, extracts the readable article, saves it and its images for offline reading.
 * Runs in the background (WorkManager) so sharing from Chrome returns immediately.
 */
class SaveWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    override fun doWork(): Result {
        val id = inputData.getString("id") ?: return Result.failure()
        val url = inputData.getString("url") ?: return Result.failure()
        val ctx = applicationContext
        // Whole-save budget, so a slow or rate-limiting site can't leave a page stuck on "Saving".
        val deadline = System.currentTimeMillis() + SAVE_TIMEOUT_MS
        val stop = { isStopped }
        try {
            Store.setStage(ctx, id, STAGE_FETCH)
            val page = Fetcher.get(url, 30000, deadline = deadline, stop = stop)
            if (isStopped) return Result.success() // paused by the user; leave the state as-is
            if (!page.contentType.contains("html", true) && !looksLikeHtml(page)) {
                Store.markError(ctx, id, "That link isn’t a web page.")
                notify(ctx, id, "Couldn’t save", Store.hostOf(url) + " — not a web page")
                MainActivity.notifyChanged(ctx)
                return Result.success()
            }
            val htmlText = page.text()
            Store.setStage(ctx, id, STAGE_EXTRACT)
            val parsed = extract(htmlText, page.finalUrl)
            val assets = Assets(ctx, id, deadline, stop)
            Store.setStage(ctx, id, STAGE_IMAGES)
            var lastTick = 0L
            val meta = saveImagesAndContent(ctx, id, parsed, page.finalUrl, assets) { done, total ->
                val now = System.currentTimeMillis()
                val live = done == total || now - lastTick > 400
                if (live) lastTick = now
                Store.setStage(ctx, id, STAGE_IMAGES, if (total > 0) "$done / $total images" else null, live)
            }
            // full text for library search (article text + title + site)
            Store.writeSearchText(ctx, id, parsed.doc.text() + " " + meta.optString("title") + " " + meta.optString("site"))
            // the page as it was, for offline "Original" view (best-effort)
            Store.setStage(ctx, id, STAGE_ORIGINAL)
            val hasOriginal = Archive.saveOriginal(ctx, id, htmlText, page.finalUrl, assets)
            meta.put("hasOriginal", hasOriginal)
            if (isStopped) return Result.success()
            Store.setStage(ctx, id, STAGE_FINISH)
            Store.finishReady(ctx, id, meta)
            notify(ctx, id, "Saved for offline reading", meta.optString("title").ifEmpty { Store.hostOf(url) })
            MainActivity.notifyChanged(ctx)
            return Result.success()
        } catch (e: Exception) {
            if (isStopped || e.message == "paused") return Result.success() // user paused — keep PAUSED state
            // Genuine connectivity trouble (no route / can't resolve host): don't fail and look
            // frozen — let WorkManager retry with backoff so the save resumes on its own once the
            // network is back, and show that we're waiting rather than stuck.
            if (isConnectivityError(e) && runAttemptCount < MAX_NET_RETRIES) {
                Store.setStage(ctx, id, STAGE_FETCH, "waiting for a connection…")
                return Result.retry()
            }
            val timedOut = e.message == "timed out"
            val offline = isConnectivityError(e)
            Store.markError(ctx, id, when {
                offline -> "No connection — tap to retry."
                timedOut -> "Timed out — the site may be rate-limiting. Tap to retry."
                else -> e.message ?: "couldn’t load the page"
            })
            notify(ctx, id, "Couldn’t save the page", when {
                offline -> "No connection · tap to retry"
                timedOut -> "Took too long (the site may be rate-limiting) · tap to retry"
                else -> (e.message ?: "") + " · tap to retry"
            })
            MainActivity.notifyChanged(ctx)
            return Result.success()
        }
    }

    private fun isConnectivityError(e: Throwable): Boolean =
        e is UnknownHostException || e is ConnectException ||
            e.cause?.let { it is UnknownHostException || it is ConnectException } == true

    // Expedited work runs as a short-lived foreground service on Android < 12, which needs this.
    override fun getForegroundInfo(): ForegroundInfo {
        val ctx = applicationContext
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(PROGRESS_CHANNEL, "Saving pages", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Shown briefly while a page is being saved" })
        val n = android.app.Notification.Builder(ctx, PROGRESS_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_save)
            .setContentTitle("Saving a page…")
            .setContentText(Store.hostOf(inputData.getString("url") ?: ""))
            .setColor(0xFF2C6BED.toInt())
            .setOngoing(true)
            .build()
        return ForegroundInfo((inputData.getString("id") ?: "save").hashCode(), n)
    }

    private fun looksLikeHtml(p: Fetcher.Response): Boolean =
        p.text().take(1000).contains("<html", true) || p.text().take(1000).contains("<!doctype html", true)

    private class Parsed(
        val title: String, val site: String?, val byline: String?,
        val excerpt: String?, val wordCount: Int, val doc: Document,
    )

    private fun extract(html: String, url: String): Parsed {
        val article = Readability4J(url, html).parse()
        val raw = article.content ?: article.textContent?.let { "<p>$it</p>" } ?: "<p></p>"
        // Keep only safe, readable markup; resolve links/images to absolute URLs.
        val safelist = Safelist.relaxed()
            .addTags("figure", "figcaption", "hr")
            .addAttributes("img", "src", "alt")
            .addAttributes(":all", "title")
        safelist.preserveRelativeLinks(false)
        val cleanHtml = Jsoup.clean(raw, url, safelist)
        val doc = Jsoup.parse(cleanHtml, url)
        doc.select("a").forEach { it.attr("target", "_blank").attr("rel", "noopener") }
        val words = (article.textContent ?: doc.text()).trim().split(Regex("\\s+")).count { it.isNotEmpty() }
        return Parsed(
            title = (article.title ?: doc.selectFirst("h1")?.text() ?: Store.hostOf(url)).trim(),
            site = article.byline?.takeIf { false } ?: siteName(html, url),
            byline = article.byline?.trim()?.takeIf { it.isNotEmpty() },
            excerpt = article.excerpt?.trim()?.takeIf { it.isNotEmpty() },
            wordCount = words,
            doc = doc,
        )
    }

    private fun siteName(html: String, url: String): String {
        val m = Regex("<meta[^>]+property=[\"']og:site_name[\"'][^>]+content=[\"']([^\"']+)",
            RegexOption.IGNORE_CASE).find(html)
        return m?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: Store.hostOf(url)
    }

    /** Download the article's images into the page folder, rewrite their src, and write content.html. */
    private fun saveImagesAndContent(
        ctx: Context, id: String, p: Parsed, url: String, assets: Assets,
        onImage: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): JSONObject {
        var hero: String? = null
        var n = 0
        val imgs = p.doc.select("img")
        val total = imgs.size
        onImage(0, total)
        var done = 0
        for (img in imgs) {
            val src = img.absUrl("src").ifEmpty { img.absUrl("data-src") }
            img.removeAttr("srcset"); img.removeAttr("data-src")
            val name = if (src.isNotBlank()) assets.fetch(src, imageOnly = true) else null
            done++; onImage(done, total)
            if (name == null) { img.remove(); continue }
            img.attr("src", "/pages/$id/$name")
            if (hero == null && assets.sizeOf(name) > 8 * 1024) hero = "/pages/$id/$name"
            n++
        }
        Store.contentFile(ctx, id).writeText(p.doc.body().html())
        val readingMin = maxOf(1, Math.round(p.wordCount / 220.0).toInt())
        return JSONObject()
            .put("title", p.title)
            .put("site", p.site ?: Store.hostOf(url))
            .put("url", url)
            .put("byline", p.byline ?: JSONObject.NULL)
            .put("excerpt", p.excerpt ?: JSONObject.NULL)
            .put("wordCount", p.wordCount)
            .put("readingMin", readingMin)
            .put("image", hero ?: JSONObject.NULL)
            .put("images", n)
    }

    private fun notify(ctx: Context, id: String, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        nm.createNotificationChannel(
            NotificationChannel("saves", "Saved pages", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "When a shared page finishes saving" })
        val open = PendingIntent.getActivity(ctx, id.hashCode(),
            Intent(ctx, MainActivity::class.java).putExtra("open", id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = android.app.Notification.Builder(ctx, "saves")
            .setSmallIcon(R.drawable.ic_stat_save)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setColor(0xFF2C6BED.toInt())
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(id.hashCode(), n)
    }

    companion object {
        // Whole-save timeout. The user asked for ~1–2 minutes; we use 2 so bigger pages still finish.
        const val SAVE_TIMEOUT_MS = 120_000L
        // How many times to retry a save that failed for lack of a connection before giving up.
        private const val MAX_NET_RETRIES = 8
        private const val PROGRESS_CHANNEL = "saving"

        // Save steps, shown on the card so you can see where a save is (or where it stuck).
        // Keep in sync with the STEPS list in app.js.
        const val STAGE_FETCH = 1      // downloading the page
        const val STAGE_EXTRACT = 2    // pulling out the article
        const val STAGE_IMAGES = 3     // downloading images
        const val STAGE_ORIGINAL = 4   // archiving the original page
        const val STAGE_FINISH = 5     // finishing up

        /**
         * Each page's job is unique by id, so it can be cancelled (pause) and replaced (resume/retry).
         * Expedited so it starts right away instead of being deferred by Doze/app-standby, and with
         * no network constraint: the fetch itself handles connectivity (retrying when truly offline),
         * so a save never sits waiting for the system to decide the network is "good enough" — the
         * cause of saves that wouldn't start until you toggled Wi-Fi.
         */
        fun enqueue(ctx: Context, id: String, url: String) {
            val req = OneTimeWorkRequestBuilder<SaveWorker>()
                .setInputData(workDataOf("id" to id, "url" to url))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(id, ExistingWorkPolicy.REPLACE, req)
        }

        fun cancel(ctx: Context, id: String) = WorkManager.getInstance(ctx).cancelUniqueWork(id)
    }
}

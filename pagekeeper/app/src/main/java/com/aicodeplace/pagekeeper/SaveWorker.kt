package com.aicodeplace.pagekeeper

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import net.dankito.readability4j.Readability4J
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.safety.Safelist
import java.io.File
import java.util.Locale

/**
 * Downloads one page, extracts the readable article, saves it and its images for offline reading.
 * Runs in the background (WorkManager) so sharing from Chrome returns immediately.
 */
class SaveWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    override fun doWork(): Result {
        val id = inputData.getString("id") ?: return Result.failure()
        val url = inputData.getString("url") ?: return Result.failure()
        val ctx = applicationContext
        try {
            val page = Fetcher.get(url)
            if (!page.contentType.contains("html", true) && !looksLikeHtml(page)) {
                Store.markError(ctx, id, "That link isn’t a web page.")
                notify(ctx, id, "Couldn’t save", Store.hostOf(url) + " — not a web page")
                return Result.success()
            }
            val parsed = extract(page.text(), page.finalUrl)
            val meta = saveImagesAndContent(ctx, id, parsed, page.finalUrl)
            Store.finishReady(ctx, id, meta)
            notify(ctx, id, "Saved for offline reading", meta.optString("title").ifEmpty { Store.hostOf(url) })
            MainActivity.notifyChanged(ctx)
            return Result.success()
        } catch (e: Exception) {
            Store.markError(ctx, id, e.message ?: "couldn’t load the page")
            notify(ctx, id, "Couldn’t save the page", (e.message ?: "") + " · tap to retry")
            MainActivity.notifyChanged(ctx)
            return Result.success()
        }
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
    private fun saveImagesAndContent(ctx: Context, id: String, p: Parsed, url: String): JSONObject {
        val dir = Store.dir(ctx, id).apply { mkdirs() }
        var hero: String? = null
        var n = 0
        var bytesUsed = 0L
        val imgs = p.doc.select("img")
        for (img in imgs) {
            val src = img.absUrl("src").ifEmpty { img.absUrl("data-src") }
            if (src.isBlank() || !src.startsWith("http")) { img.remove(); continue }
            if (n >= 40 || bytesUsed > 25 * 1024 * 1024) { img.remove(); continue }
            try {
                val r = Fetcher.get(src, 15000, 4 * 1024 * 1024)
                if (!r.contentType.startsWith("image", true) && !r.contentType.isEmpty()) { img.remove(); continue }
                val ext = extFor(r.contentType, src)
                val name = "img_$n.$ext"
                File(dir, name).writeBytes(r.bytes)
                bytesUsed += r.bytes.size
                img.attr("src", "/pages/$id/$name")
                img.removeAttr("srcset"); img.removeAttr("data-src")
                if (hero == null && r.bytes.size > 8 * 1024) hero = "/pages/$id/$name"
                n++
            } catch (e: Exception) {
                img.remove()
            }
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

    private fun extFor(contentType: String, src: String): String {
        val ct = contentType.lowercase(Locale.ROOT)
        return when {
            ct.contains("png") -> "png"
            ct.contains("gif") -> "gif"
            ct.contains("webp") -> "webp"
            ct.contains("svg") -> "svg"
            ct.contains("jpeg") || ct.contains("jpg") -> "jpg"
            else -> Regex("\\.(png|gif|webp|svg|jpe?g)", RegexOption.IGNORE_CASE)
                .find(src)?.groupValues?.get(1)?.lowercase() ?: "jpg"
        }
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
        fun enqueue(ctx: Context, id: String, url: String) {
            val req = OneTimeWorkRequestBuilder<SaveWorker>()
                .setInputData(workDataOf("id" to id, "url" to url))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueue(req)
        }
    }
}

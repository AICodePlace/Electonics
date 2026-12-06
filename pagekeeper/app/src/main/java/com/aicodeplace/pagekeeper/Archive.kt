package com.aicodeplace.pagekeeper

import android.content.Context
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.File
import java.util.Locale

const val APPASSETS = "https://appassets.androidplatform.net"

/**
 * Downloads a page's assets (images, css, fonts) into its folder once, reusing a file when the
 * same URL is needed again (so the reader and the saved original share downloads). Bounded in
 * count and size so a save stays quick and small.
 */
class Assets(
    private val ctx: Context,
    private val id: String,
    private val deadline: Long = Long.MAX_VALUE,
    private val stop: () -> Boolean = { false },
) {
    private val dir = Store.dir(ctx, id).apply { mkdirs() }
    private val byUrl = HashMap<String, String?>()
    private var n = 0
    private var bytes = 0L
    private val maxCount = 80
    private val maxBytes = 30L * 1024 * 1024
    private val perFile = 5 * 1024 * 1024

    /** Returns the local file name for [absUrl] (downloading it once), or null if it can't be saved. */
    fun fetch(absUrl: String, imageOnly: Boolean = false): String? {
        if (!absUrl.startsWith("http")) return null
        byUrl[absUrl]?.let { return it }
        if (byUrl.containsKey(absUrl)) return null
        if (n >= maxCount || bytes >= maxBytes) { byUrl[absUrl] = null; return null }
        if (stop() || System.currentTimeMillis() > deadline) { byUrl[absUrl] = null; return null }
        return try {
            val r = Fetcher.get(absUrl, 15000, perFile, deadline, stop)
            if (imageOnly && r.contentType.isNotEmpty() && !r.contentType.startsWith("image", true)) {
                byUrl[absUrl] = null; return null
            }
            val name = "a_$n.${extOf(r.contentType, absUrl)}"
            File(dir, name).writeBytes(r.bytes)
            n++; bytes += r.bytes.size
            byUrl[absUrl] = name
            name
        } catch (e: Exception) {
            byUrl[absUrl] = null
            null
        }
    }

    fun sizeOf(name: String): Long = File(dir, name).length()
    val deadlineAt: Long get() = deadline
    fun stopped(): Boolean = stop()

    private fun extOf(ct: String, src: String): String {
        val t = ct.lowercase(Locale.ROOT)
        return when {
            t.contains("png") -> "png"; t.contains("gif") -> "gif"; t.contains("webp") -> "webp"
            t.contains("svg") -> "svg"; t.contains("jpeg") || t.contains("jpg") -> "jpg"
            t.contains("css") -> "css"; t.contains("woff2") -> "woff2"; t.contains("woff") -> "woff"
            t.contains("ttf") -> "ttf"
            else -> Regex("\\.(png|gif|webp|svg|jpe?g|css|woff2?|ttf)(\\?|$)", RegexOption.IGNORE_CASE)
                .find(src)?.groupValues?.get(1)?.lowercase() ?: "bin"
        }
    }
}

/**
 * Saves the page "as it was" for offline reading alongside the reader view: the original HTML with
 * its images and stylesheets downloaded and relinked to local copies. Scripts, event handlers and
 * frames are removed so nothing runs; a <base> keeps anything not captured loading from the site
 * when online. Best-effort — if it fails, the reader view is still saved.
 */
object Archive {
    fun saveOriginal(ctx: Context, id: String, rawHtml: String, url: String, assets: Assets): Boolean {
        return try {
            val doc = Jsoup.parse(rawHtml, url)
            // strip anything executable
            doc.select("script, noscript, template").remove()
            doc.select("iframe, frame, embed, object, [onload], [onclick], [onerror]").forEach { el ->
                el.attributes().map { it.key }.filter { it.startsWith("on", true) }.forEach { el.removeAttr(it) }
                if (el.tagName() in setOf("iframe", "frame", "embed", "object")) el.remove()
            }
            doc.select("a[href^=javascript:]").forEach { it.removeAttr("href") }
            doc.select("link[rel=preload], link[rel=prefetch], link[rel=modulepreload]").remove()

            // images
            for (img in doc.select("img")) {
                val src = img.absUrl("src").ifEmpty { img.absUrl("data-src") }
                img.removeAttr("srcset"); img.removeAttr("loading"); img.removeAttr("data-src")
                val name = if (src.isNotBlank()) assets.fetch(src, imageOnly = true) else null
                if (name != null) img.attr("src", "$APPASSETS/pages/$id/$name")
            }
            doc.select("source").forEach { it.removeAttr("srcset") }

            // stylesheets (link + inline), rewriting url(...) inside them
            var css = 0
            for (link in doc.select("link[rel=stylesheet]")) {
                if (css++ >= 10) { link.remove(); continue }
                val href = link.absUrl("href")
                val local = if (href.isNotBlank()) fetchCss(ctx, id, href, assets) else null
                if (local != null) link.attr("href", "$APPASSETS/pages/$id/$local") else link.remove()
            }
            for (style in doc.select("style")) {
                val base = style.baseUri().ifEmpty { url }
                style.text(rewriteCssUrls(style.data().ifEmpty { style.html() }, base, id, assets))
            }

            doc.head().prependElement("base").attr("href", url)
            doc.head().appendElement("meta").attr("name", "viewport")
                .attr("content", "width=device-width, initial-scale=1")
            Store.originalFile(ctx, id).writeText(doc.outerHtml())
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun fetchCss(ctx: Context, id: String, href: String, assets: Assets): String? {
        return try {
            val r = Fetcher.get(href, 15000, 2 * 1024 * 1024, assets.deadlineAt) { assets.stopped() }
            val rewritten = rewriteCssUrls(r.text(), href, id, assets)
            val name = "css_${href.hashCode().toUInt().toString(16)}.css"
            File(Store.dir(ctx, id), name).writeText(rewritten)
            name
        } catch (e: Exception) {
            null
        }
    }

    private val URL_RE = Regex("url\\(\\s*['\"]?([^'\")]+)['\"]?\\s*\\)", RegexOption.IGNORE_CASE)

    /** Download url(...) assets referenced by a stylesheet and point them at the local copies. */
    private fun rewriteCssUrls(cssText: String, cssBase: String, id: String, assets: Assets): String {
        return URL_RE.replace(cssText) { m ->
            val ref = m.groupValues[1].trim()
            if (ref.startsWith("data:") || ref.startsWith("#")) return@replace m.value
            val abs = runCatching { java.net.URL(java.net.URL(cssBase), ref).toString() }.getOrNull()
                ?: return@replace m.value
            val name = assets.fetch(abs)
            if (name != null) "url(\"$APPASSETS/pages/$id/$name\")" else m.value
        }
    }
}

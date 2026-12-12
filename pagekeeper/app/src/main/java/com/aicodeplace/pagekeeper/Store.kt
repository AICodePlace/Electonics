package com.aicodeplace.pagekeeper

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Saved pages live under filesDir/pages/<id>/:
 *   meta.json     - title, url, site, excerpt, state ...
 *   content.html  - the sanitized article (reader view), images point at /pages/<id>/img_*
 *   img_*         - downloaded images, so the page reads offline
 *
 * The same folder is served to the WebView at /pages/ by InternalStoragePathHandler,
 * so content.html and its images load without file:// access.
 */
object Store {
    const val SAVING = "saving"
    const val READY = "ready"
    const val ERROR = "error"
    const val PAUSED = "paused"

    fun root(ctx: Context): File = File(ctx.filesDir, "pages").apply { mkdirs() }
    fun dir(ctx: Context, id: String): File = File(root(ctx), id)
    fun metaFile(ctx: Context, id: String) = File(dir(ctx, id), "meta.json")
    private fun tombstonesFile(ctx: Context) = File(ctx.filesDir, "tombstones.json")
    fun contentFile(ctx: Context, id: String) = File(dir(ctx, id), "content.html")
    fun originalFile(ctx: Context, id: String) = File(dir(ctx, id), "original.html")
    private fun searchFile(ctx: Context, id: String) = File(dir(ctx, id), "search.txt")
    // The raw text/markdown a note was written from, so editing round-trips exactly.
    private fun sourceFile(ctx: Context, id: String) = File(dir(ctx, id), "source.txt")

    fun writeSearchText(ctx: Context, id: String, text: String) {
        dir(ctx, id).mkdirs()
        searchFile(ctx, id).writeText(text.lowercase())
    }

    /** The raw source text of an editable note, or null for a fetched page that has none. */
    fun source(ctx: Context, id: String): String? {
        val f = sourceFile(ctx, id)
        return if (f.exists()) f.readText() else null
    }

    fun newId(): String = System.currentTimeMillis().toString(36) + "-" +
        (Math.random() * 1_000_000).toInt().toString(36)

    @Synchronized
    fun createPending(ctx: Context, id: String, url: String, title: String?) {
        dir(ctx, id).mkdirs()
        val m = JSONObject()
            .put("id", id)
            .put("url", url)
            .put("title", (title ?: url).trim())
            .put("site", hostOf(url))
            .put("savedAt", System.currentTimeMillis())
            .put("state", SAVING)
            .put("stage", 1)
        writeMeta(ctx, id, m)
    }

    /**
     * Record which step of the save is running (1-based), with an optional short detail
     * (e.g. "3 / 12 images"), so the library can show exactly where a save is — and, if it
     * errors, exactly where it stopped. Only annotates a page that is still saving.
     */
    @Synchronized
    fun setStage(ctx: Context, id: String, stage: Int, note: String? = null, notify: Boolean = true) {
        val m = readMeta(ctx, id) ?: return
        if (m.optString("state") != SAVING) return
        m.put("stage", stage)
        if (note.isNullOrEmpty()) m.remove("note") else m.put("note", note)
        writeMeta(ctx, id, m)
        if (notify) MainActivity.notifyChanged(ctx)
    }

    /**
     * Create a finished page from text the user typed/pasted or imported from a .txt/.md file.
     * [html] is the rendered body (shown in the reader); [text] is the plain text (for search and
     * the excerpt). There is no source URL, so the page has no "Open original".
     */
    @Synchronized
    fun createText(ctx: Context, title: String, html: String, text: String, md: Boolean = false): String {
        val id = newId()
        dir(ctx, id).mkdirs()
        val clean = text.trim()
        val name = title.trim().ifEmpty { clean.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120) ?: "Untitled" }
        val words = clean.split(Regex("\\s+")).count { it.isNotEmpty() }
        val m = JSONObject()
            .put("id", id)
            .put("url", "")
            .put("title", name)
            .put("site", "note")
            .put("savedAt", System.currentTimeMillis())
            .put("state", READY)
            .put("md", md)
            .put("excerpt", clean.replace(Regex("\\s+"), " ").take(200))
            .put("readingMin", maxOf(1, Math.round(words / 200.0).toInt()))
        contentFile(ctx, id).writeText(html)
        sourceFile(ctx, id).writeText(text)
        writeSearchText(ctx, id, (name + "\n" + clean))
        writeMeta(ctx, id, m)   // stamps updatedAt
        MainActivity.notifyChanged(ctx)
        return id
    }

    /**
     * Edit a saved page's title and body text. [html] is the re-rendered body; [text] the raw
     * source (kept so a later edit round-trips); [md] whether the source is Markdown. Works on any
     * page — a fetched article becomes text-backed after its first edit. Bumps updatedAt so the
     * change propagates on the next sync.
     */
    @Synchronized
    fun updateText(ctx: Context, id: String, title: String, html: String, text: String, md: Boolean): Boolean {
        val m = readMeta(ctx, id) ?: return false
        val clean = text.trim()
        val name = title.trim().ifEmpty { clean.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120) ?: "Untitled" }
        val words = clean.split(Regex("\\s+")).count { it.isNotEmpty() }
        m.put("title", name)
        m.put("md", md)
        m.put("excerpt", clean.replace(Regex("\\s+"), " ").take(200))
        m.put("readingMin", maxOf(1, Math.round(words / 200.0).toInt()))
        contentFile(ctx, id).writeText(html)
        sourceFile(ctx, id).writeText(text)
        writeSearchText(ctx, id, (name + "\n" + clean))
        writeMeta(ctx, id, m)   // stamps updatedAt
        MainActivity.notifyChanged(ctx)
        return true
    }

    @Synchronized
    fun finishReady(ctx: Context, id: String, patch: JSONObject) {
        val m = readMeta(ctx, id) ?: JSONObject().put("id", id)
        patch.keys().forEach { m.put(it, patch.get(it)) }
        m.put("state", READY)
        m.remove("error")
        m.remove("stage")
        m.remove("note")
        writeMeta(ctx, id, m)
    }

    @Synchronized
    fun markError(ctx: Context, id: String, message: String) {
        val m = readMeta(ctx, id) ?: JSONObject().put("id", id)
        m.put("state", ERROR).put("error", message)
        writeMeta(ctx, id, m)
    }

    /**
     * Mark a page that didn't finish (failed or paused) as done, so it reads like any saved page.
     * Clears the error/paused state; leaves the body as-is (the user can give it text via Edit).
     * Bumps updatedAt so the change propagates on the next sync.
     */
    @Synchronized
    fun markDone(ctx: Context, id: String): Boolean {
        val m = readMeta(ctx, id) ?: return false
        m.put("state", READY)
        m.remove("error"); m.remove("stage"); m.remove("note")
        if (!contentFile(ctx, id).exists()) contentFile(ctx, id).writeText("")
        writeMeta(ctx, id, m)
        MainActivity.notifyChanged(ctx)
        return true
    }

    /** Mark a save as paused by the user (its background job is cancelled). */
    @Synchronized
    fun markPaused(ctx: Context, id: String) {
        val m = readMeta(ctx, id) ?: return
        m.put("state", PAUSED).remove("error")
        writeMeta(ctx, id, m)
    }

    /** Put a page back into the saving state (for resume / retry), before re-enqueuing the job. */
    @Synchronized
    fun markSaving(ctx: Context, id: String) {
        val m = readMeta(ctx, id) ?: return
        m.put("state", SAVING).remove("error")
        m.put("stage", 1).remove("note")
        writeMeta(ctx, id, m)
    }

    /** Flag (or unflag) a page as a favourite. Returns the new state. */
    @Synchronized
    fun setStarred(ctx: Context, id: String, starred: Boolean): Boolean {
        val m = readMeta(ctx, id) ?: return false
        m.put("starred", starred)
        writeMeta(ctx, id, m)
        return starred
    }

    /** Put a page into a named group (e.g. a book's chapters), or clear it when [group] is blank. */
    @Synchronized
    fun setGroup(ctx: Context, id: String, group: String?) {
        val m = readMeta(ctx, id) ?: return
        if (group.isNullOrBlank()) m.remove("group") else m.put("group", group.trim())
        writeMeta(ctx, id, m)
    }

    /** Manual sort position (smaller = higher in the list). */
    @Synchronized
    fun setPos(ctx: Context, id: String, pos: Double) {
        val m = readMeta(ctx, id) ?: return
        m.put("pos", pos)
        writeMeta(ctx, id, m)
    }

    /** Replace a page's tags from a JSON array string; trimmed, de-duplicated, blanks dropped. */
    @Synchronized
    fun setTags(ctx: Context, id: String, tagsJson: String) {
        val m = readMeta(ctx, id) ?: return
        val arr = runCatching { JSONArray(tagsJson) }.getOrDefault(JSONArray())
        val seen = LinkedHashSet<String>()
        for (i in 0 until arr.length()) { val t = arr.optString(i).trim(); if (t.isNotEmpty()) seen.add(t) }
        if (seen.isEmpty()) m.remove("tags") else m.put("tags", JSONArray(seen.toList()))
        writeMeta(ctx, id, m)
    }

    /** Rename a page (its display title). Ignores a blank title. */
    @Synchronized
    fun setTitle(ctx: Context, id: String, title: String) {
        val t = title.trim()
        if (t.isEmpty()) return
        val m = readMeta(ctx, id) ?: return
        m.put("title", t)
        writeMeta(ctx, id, m)
    }

    /** Mark a page read / unread. */
    @Synchronized
    fun setRead(ctx: Context, id: String, read: Boolean) {
        val m = readMeta(ctx, id) ?: return
        if (read) m.put("read", true) else m.remove("read")
        writeMeta(ctx, id, m)
    }

    /** Save (or clear, when [fraction] < 0) a reading-position bookmark, 0..1 down the article. */
    @Synchronized
    fun setBookmark(ctx: Context, id: String, fraction: Double) {
        val m = readMeta(ctx, id) ?: return
        if (fraction < 0) m.remove("bookmark") else m.put("bookmark", fraction.coerceIn(0.0, 1.0))
        writeMeta(ctx, id, m)
    }

    /** Rate a page 1..5, or clear it with 0. */
    @Synchronized
    fun setRating(ctx: Context, id: String, rating: Int) {
        val m = readMeta(ctx, id) ?: return
        if (rating in 1..5) m.put("rating", rating) else m.remove("rating")
        writeMeta(ctx, id, m)
    }

    /** True while a save is still in flight (so the UI knows whether a stop button is useful). */
    fun isSaving(ctx: Context, id: String): Boolean = readMeta(ctx, id)?.optString("state") == SAVING

    fun readMeta(ctx: Context, id: String): JSONObject? {
        val f = metaFile(ctx, id)
        if (!f.exists()) return null
        return runCatching { JSONObject(f.readText()) }.getOrNull()
    }

    private fun writeMeta(ctx: Context, id: String, m: JSONObject) = writeMeta(ctx, id, m, true)

    /**
     * Persist a page's meta. When [touch] (the default) it stamps updatedAt with "now", so any
     * local edit is newer than the copy on the sync server. The sync client pulls remote pages
     * with touch=false to keep the server's updatedAt, so last-write-wins stays correct.
     */
    @Synchronized
    fun writeMeta(ctx: Context, id: String, m: JSONObject, touch: Boolean) {
        if (touch) m.put("updatedAt", System.currentTimeMillis())
        dir(ctx, id).mkdirs()
        metaFile(ctx, id).writeText(m.toString())
    }

    // ---- sync: timestamps, tombstones and the manifest -------------------------------------

    @Synchronized
    fun readTombstones(ctx: Context): JSONObject {
        val f = tombstonesFile(ctx)
        if (!f.exists()) return JSONObject()
        return runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject())
    }

    @Synchronized
    fun addTombstone(ctx: Context, id: String, ts: Long = System.currentTimeMillis()) {
        val t = readTombstones(ctx)
        // keep the newest deletion time if one is already recorded
        if (ts >= t.optLong(id, 0L)) t.put(id, ts)
        tombstonesFile(ctx).writeText(t.toString())
    }

    /** Drop a tombstone once a page with that id exists again (e.g. pulled back from the server). */
    @Synchronized
    fun clearTombstone(ctx: Context, id: String) {
        val t = readTombstones(ctx)
        if (t.has(id)) { t.remove(id); tombstonesFile(ctx).writeText(t.toString()) }
    }

    /** updatedAt for a READY page; falls back to savedAt for pages saved before sync existed. */
    fun updatedAt(ctx: Context, id: String): Long = readMeta(ctx, id)?.let { stamp(it) } ?: 0L

    private fun stamp(m: JSONObject): Long {
        val u = m.optLong("updatedAt", 0L)
        return if (u > 0L) u else m.optLong("savedAt", 0L)
    }

    /**
     * What this device holds, for a sync diff:
     *   { "pages": { id: updatedAt (READY only) }, "tombstones": { id: deletedAt } }
     */
    fun manifest(ctx: Context): JSONObject {
        val pages = JSONObject()
        root(ctx).listFiles { f -> f.isDirectory }?.forEach { d ->
            val m = readMeta(ctx, d.name) ?: return@forEach
            if (m.optString("state") == READY) pages.put(d.name, stamp(m))
        }
        return JSONObject().put("pages", pages).put("tombstones", readTombstones(ctx))
    }

    // Manual order when set ("pos"), otherwise newest first. Smaller sorts higher.
    private fun orderKey(m: JSONObject): Double =
        if (m.has("pos")) m.optDouble("pos") else -m.optLong("savedAt").toDouble()

    /** All saved pages, in manual order (newest first until reordered), as a JSON array of their metas. */
    fun list(ctx: Context): JSONArray {
        val items = root(ctx).listFiles { f -> f.isDirectory }?.mapNotNull { readMeta(ctx, it.name) }
            ?.sortedBy { orderKey(it) } ?: emptyList()
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        return arr
    }

    fun content(ctx: Context, id: String): String {
        val f = contentFile(ctx, id)
        return if (f.exists()) f.readText() else ""
    }

    /** Ids of pages whose title/site/summary, tags or full text contain every word of [query]. */
    fun search(ctx: Context, query: String): JSONArray {
        val words = query.lowercase().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val metas = root(ctx).listFiles { f -> f.isDirectory }?.mapNotNull { readMeta(ctx, it.name) }
            ?.sortedBy { orderKey(it) } ?: emptyList()
        val arr = JSONArray()
        for (m in metas) {
            val id = m.optString("id")
            if (words.isEmpty()) { arr.put(id); continue }
            val hay = buildString {
                append(m.optString("title")).append(' ')
                append(m.optString("site")).append(' ')
                append(m.optString("byline")).append(' ')
                append(m.optString("excerpt")).append(' ')
                append(m.optString("group")).append(' ')
                append(m.optString("url")).append(' ')
                val tags = m.optJSONArray("tags")
                if (tags != null) for (i in 0 until tags.length()) append(tags.optString(i)).append(' ')
                val sf = searchFile(ctx, id)
                if (sf.exists()) append(sf.readText())
            }.lowercase()
            if (words.all { hay.contains(it) }) arr.put(id)
        }
        return arr
    }

    @Synchronized
    fun delete(ctx: Context, id: String) = delete(ctx, id, true)

    /** Delete a page; when [tombstone] (default) record the deletion so it propagates on sync. */
    @Synchronized
    fun delete(ctx: Context, id: String, tombstone: Boolean) {
        if (id.contains("/") || id.contains("..")) return
        dir(ctx, id).deleteRecursively()
        if (tombstone) addTombstone(ctx, id)
    }

    fun hostOf(url: String): String = runCatching {
        java.net.URI(url).host?.removePrefix("www.") ?: url
    }.getOrDefault(url)
}

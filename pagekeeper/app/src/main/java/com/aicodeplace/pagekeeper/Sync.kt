package com.aicodeplace.pagekeeper

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Two-way, last-write-wins sync of the local library with a self-hosted PageKeeper sync server.
 *
 * This is the Kotlin twin of the desktop client's `_sync_once`, speaking the same tiny protocol:
 *   GET    /manifest            -> { "pages": {id: updatedAt}, "tombstones": {id: deletedAt} }
 *   GET    /page/<id>           -> a zip of the page folder (meta.json, content.html, img_*, ...)
 *   PUT    /page/<id>           -> upload that zip (header X-Updated-At: <ms>)
 *   DELETE /page/<id>           -> record a deletion (header X-Deleted-At: <ms>)
 * Every request carries `Authorization: Bearer <token>`.
 *
 * For each page id seen on either side we compare the newest "page" fact against the newest
 * "deletion" fact: a later deletion removes the page everywhere; otherwise the newer copy wins and
 * is pulled or pushed. Pulled pages are written with touch=false so the server's updatedAt stands.
 */
object Sync {

    class Result {
        var pulled = 0
        var pushed = 0
        var deletedLocal = 0
        var deletedRemote = 0
        var error = ""
        val ok get() = error.isEmpty()
        val removed get() = deletedLocal + deletedRemote

        /**
         * A human line for the UI / toast. Spells out exactly what moved, e.g.
         * "Synced · 2 received · 1 sent · 1 removed", or "Up to date — nothing to sync".
         */
        fun summary(): String {
            if (error.isNotEmpty()) return "Sync failed: $error"
            if (pulled == 0 && pushed == 0 && removed == 0) return "Up to date — nothing to sync"
            val parts = ArrayList<String>()
            parts.add("$pulled received")
            parts.add("$pushed sent")
            if (removed > 0) parts.add("$removed removed")
            return "Synced · " + parts.joinToString(" · ")
        }
    }

    /** Public form of [base] so the UI can build the server's web-view URL. */
    fun baseUrl(server: String): String = base(server)

    private fun base(server: String): String {
        var s = server.trim().trimEnd('/')
        if (s.isEmpty()) return ""
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
        return s
    }

    fun run(ctx: Context, server: String, token: String): Result {
        val res = Result()
        val b = base(server)
        if (b.isEmpty()) { res.error = "no server set"; return res }
        if (token.isBlank()) { res.error = "no token set"; return res }

        val remote: JSONObject = try {
            val r = httpGet("$b/manifest", token)
            if (r.code == 401) { res.error = "wrong token"; return res }
            if (r.code !in 200..299) { res.error = "server error ${r.code}"; return res }
            JSONObject(String(r.body, Charsets.UTF_8))
        } catch (e: Exception) {
            res.error = e.message ?: "connection failed"; return res
        }

        val local = Store.manifest(ctx)
        val lp = local.getJSONObject("pages"); val lt = local.getJSONObject("tombstones")
        val rp = remote.optJSONObject("pages") ?: JSONObject()
        val rt = remote.optJSONObject("tombstones") ?: JSONObject()

        val ids = LinkedHashSet<String>()
        lp.keys().forEach { ids.add(it) }; rp.keys().forEach { ids.add(it) }
        lt.keys().forEach { ids.add(it) }; rt.keys().forEach { ids.add(it) }

        for (pid in ids) {
            if (pid.contains("/") || pid.contains("..")) continue
            val lu = if (lp.has(pid)) lp.getLong(pid) else null
            val ru = if (rp.has(pid)) rp.getLong(pid) else null
            val lts = if (lt.has(pid)) lt.getLong(pid) else null
            val rts = if (rt.has(pid)) rt.getLong(pid) else null
            val newestPage = maxOrNull(lu, ru) ?: -1L
            val newestTomb = maxOrNull(lts, rts) ?: -1L
            try {
                if (newestTomb > newestPage) {
                    // a deletion is the most recent fact about this page
                    if (lu != null) {
                        Store.delete(ctx, pid, false)
                        Store.addTombstone(ctx, pid, newestTomb)
                        res.deletedLocal++
                    } else if ((lts ?: -1L) < newestTomb) {
                        Store.addTombstone(ctx, pid, newestTomb)
                    }
                    if (ru != null || (rts ?: -1L) < newestTomb) {
                        httpSend("DELETE", "$b/page/$pid", token, mapOf("X-Deleted-At" to newestTomb.toString()), null)
                        if (ru != null) res.deletedRemote++
                    }
                } else if (newestPage >= 0) {
                    if (lu == null || (ru != null && ru > lu)) {
                        // pull the server's newer / only copy
                        val r = httpGet("$b/page/$pid", token)
                        if (r.code in 200..299) { writePageZip(ctx, pid, r.body); res.pulled++ }
                        else throw IOException("GET page ${r.code}")
                    } else if (ru == null || lu > ru) {
                        // push our newer / only copy
                        val body = pageZipBytes(ctx, pid)
                        val r = httpSend("PUT", "$b/page/$pid", token,
                            mapOf("X-Updated-At" to lu.toString(), "Content-Type" to "application/zip"), body)
                        if (r.code in 200..299) res.pushed++ else throw IOException("PUT page ${r.code}")
                    }
                }
            } catch (e: Exception) {
                res.error = e.message ?: "sync error"
            }
        }
        if (res.pulled > 0 || res.deletedLocal > 0) MainActivity.notifyChanged(ctx)
        return res
    }

    private fun maxOrNull(a: Long?, b: Long?): Long? =
        when { a == null -> b; b == null -> a; else -> maxOf(a, b) }

    // ---- page folder <-> zip ----------------------------------------------------------------

    private fun pageZipBytes(ctx: Context, pid: String): ByteArray {
        val d = Store.dir(ctx, pid)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            d.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { f ->
                val rel = f.relativeTo(d).path.replace(File.separatorChar, '/')
                z.putNextEntry(ZipEntry(rel))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun writePageZip(ctx: Context, pid: String, data: ByteArray) {
        val d = Store.dir(ctx, pid)
        d.deleteRecursively(); d.mkdirs()
        ZipInputStream(data.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (!e.isDirectory) {
                    val parts = e.name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != ".." }
                    if (parts.isNotEmpty()) {
                        val outFile = File(d, parts.joinToString(File.separator))
                        outFile.parentFile?.mkdirs()
                        outFile.outputStream().use { z.copyTo(it) }
                    }
                }
                z.closeEntry()
                e = z.nextEntry
            }
        }
        // a freshly pulled page is no longer deleted here
        Store.clearTombstone(ctx, pid)
    }

    // ---- tiny HTTP --------------------------------------------------------------------------

    private class Resp(val code: Int, val body: ByteArray)

    private fun httpGet(url: String, token: String): Resp {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20000; readTimeout = 60000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Connection", "close")
        }
        return readResp(c)
    }

    private fun httpSend(method: String, url: String, token: String,
                         headers: Map<String, String>, body: ByteArray?): Resp {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20000; readTimeout = 120000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Connection", "close")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) { doOutput = true; setFixedLengthStreamingMode(body.size) }
        }
        if (body != null) c.outputStream.use { it.write(body) }
        return readResp(c)
    }

    private fun readResp(c: HttpURLConnection): Resp {
        return try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else (c.errorStream ?: c.inputStream)
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            Resp(code, bytes)
        } finally {
            c.disconnect()
        }
    }
}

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
 * Add-only sync of the local library with a self-hosted PageKeeper sync server.
 *
 * This is the Kotlin twin of the desktop client's `_sync_once`, speaking the same tiny protocol:
 *   GET    /manifest            -> { "pages": {id: updatedAt} }
 *   GET    /page/<id>           -> a zip of the page folder (meta.json, content.html, img_*, ...)
 *   PUT    /page/<id>           -> upload that zip (header X-Updated-At: <ms>)
 * Every request carries `Authorization: Bearer <token>`.
 *
 * The newer copy of a page wins; a page on only one side is copied to the other. Sync never
 * deletes, so a page can only ever appear, never vanish. Pulled pages are written with
 * touch=false so the server's updatedAt stands.
 */
object Sync {

    class Result {
        var pulled = 0
        var pushed = 0
        var error = ""
        val ok get() = error.isEmpty()

        /** A short, human line for the UI ("Synced · 1 in, 2 out" / "Sync failed: ..."). */
        fun summary(): String =
            if (error.isNotEmpty()) "Sync failed: $error"
            else "Synced · $pulled in, $pushed out"
    }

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

        val lp = Store.manifest(ctx).getJSONObject("pages")
        val rp = remote.optJSONObject("pages") ?: JSONObject()

        val ids = LinkedHashSet<String>()
        lp.keys().forEach { ids.add(it) }; rp.keys().forEach { ids.add(it) }

        for (pid in ids) {
            if (pid.contains("/") || pid.contains("..")) continue
            val lu = if (lp.has(pid)) lp.getLong(pid) else null
            val ru = if (rp.has(pid)) rp.getLong(pid) else null
            try {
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
            } catch (e: Exception) {
                res.error = e.message ?: "sync error"
            }
        }
        if (res.pulled > 0) MainActivity.notifyChanged(ctx)
        return res
    }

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

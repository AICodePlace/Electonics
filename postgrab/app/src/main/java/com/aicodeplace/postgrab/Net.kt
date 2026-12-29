package com.aicodeplace.postgrab

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import com.aicodeplace.postgrab.core.Reddit
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** [reason]: what Reddit's error says, e.g. "quarantined", "private", "banned" or "gated". */
class HttpError(val code: Int, msg: String, val reason: String? = null) : IOException(msg)

/**
 * Talks to Reddit as the signed-in account: the session cookies the login page left in the
 * WebView, and the WebView's own browser name, so requests look like the same browser.
 * The password is never seen or kept; only the cookies, which stay in the app's private storage.
 */
class RedditSession(private val context: Context) {
    val userAgent: String = WebSettings.getDefaultUserAgent(context)

    private val cookies get() = CookieManager.getInstance().getCookie("https://www.reddit.com").orEmpty()

    /** The session cookies plus Reddit's "I confirmed I am over 18" cookie, which the site sets when you press OK. */
    private val requestCookies get() = cookies.let { if (it.contains("over18=")) it else if (it.isEmpty()) "over18=1" else "$it; over18=1" }

    val signedIn get() = cookie("reddit_session") != null || cookies.contains("token_v2")

    private fun cookie(name: String) = cookies.split(';').map { it.trim() }
        .firstOrNull { it.startsWith("$name=") }?.substringAfter('=')?.takeIf { it.isNotEmpty() }

    data class Me(val name: String, val over18: Boolean)

    /** Who is signed in, or null. */
    fun me(): Me? {
        runCatching {
            val d = JSONObject(getJson("https://www.reddit.com/api/me.json")).optJSONObject("data")
            if (d != null && d.optString("name").isNotEmpty()) return Me(d.getString("name"), d.optBoolean("over_18"))
        }
        cookie("token_v2")?.let { token ->
            runCatching {
                val d = JSONObject(open("https://oauth.reddit.com/api/v1/me", bearer = token).readText())
                if (d.optString("name").isNotEmpty()) return Me(d.getString("name"), d.optBoolean("over_18"))
            }
        }
        return null
    }

    /** The hidden browser, for when Reddit refuses the app's own requests. */
    val web by lazy { WebFetch(context) }

    /**
     * One page of a listing, e.g. "/user/x/submitted?sort=new". Tries www.reddit.com with the
     * cookies first; if Reddit refuses, asks again through the hidden sign-in browser, then the
     * API host the Reddit website itself uses, with its session token.
     * Waits and retries when Reddit asks to slow down. When all fail, the error lists what each answered.
     */
    suspend fun listing(path: String, after: String?): String {
        val www = Reddit.listingUrl("www.reddit.com", path, after, json = true)
        var lastError: IOException? = null
        repeat(4) { attempt ->
            val notes = mutableListOf<String>()
            var reason: String? = null
            var code = 403
            fun note(where: String, e: Exception) {
                notes += "$where: ${e.message}"
                if (e is HttpError) { code = e.code; if (e.reason != null) reason = e.reason }
            }
            try {
                return getJson(www)
            } catch (e: HttpError) {
                if (e.code == 429) { delay(30_000L * (attempt + 1)); lastError = e; return@repeat }
                if (e.code == 404 && e.reason == null) throw e
                note("app", e)
            } catch (e: IOException) { lastError = e; delay(3000); return@repeat }

            // old.reddit.com usually says why in its JSON (quarantined, private…).
            try {
                return getJson(Reddit.listingUrl("old.reddit.com", path, after, json = true))
            } catch (e: HttpError) {
                if (e.code == 429) { delay(30_000L * (attempt + 1)); lastError = e; return@repeat }
                note("old", e)
            } catch (e: IOException) { notes += "old: ${e.message}" }

            // The hidden browser: the same as the page you can open in the app.
            try {
                val (status, body) = web.request(www)
                if (status == 200 && body.trimStart().startsWith("{")) return body
                if (status == 429) { delay(30_000L * (attempt + 1)); lastError = HttpError(429, "slow down"); return@repeat }
                val r = runCatching { JSONObject(body).optString("reason").takeIf { it.isNotEmpty() } }.getOrNull()
                    ?: reasonFromPage(body)
                note("browser", HttpError(status, if (status == 200) "a web page instead of data" else
                    "HTTP $status" + (r?.let { " ($it)" } ?: "") + (Regex("<title[^>]*>([^<]*)</title>").find(body)?.groupValues?.get(1)
                        ?.trim()?.takeIf { it.isNotEmpty() }?.let { " \u201c${it.take(80)}\u201d" } ?: ""), r?.lowercase()))
            } catch (e: Exception) {
                notes += "browser: ${e.message ?: e.javaClass.simpleName}"
            }

            // The API host the website uses, with its session token.
            val token = cookie("token_v2")
            if (token == null) notes += "API: no session token (sign in again)"
            else try {
                return open(Reddit.listingUrl("oauth.reddit.com", path, after, json = false), bearer = token).readText()
            } catch (e: HttpError) {
                if (e.code == 429) { delay(30_000L * (attempt + 1)); lastError = e; return@repeat }
                note("API", e)
            }
            throw HttpError(code, notes.joinToString("; "), reason)
        }
        throw lastError ?: IOException("Reddit did not answer")
    }

    /** Reddit's refusal pages are web pages: guess the reason from their words, and keep the title. */
    private fun reasonFromPage(html: String): String? {
        val t = html.lowercase()
        return when {
            "quarantine" in t -> "quarantined"
            "private community" in t || "community is private" in t -> "private"
            else -> null
        }
    }

    private fun getJson(url: String): String {
        val text = open(url, withCookies = true).readText()
        if (!text.trimStart().startsWith("{")) throw HttpError(403, "Reddit sent a web page instead of data")
        return text
    }

    /**
     * Accepts a quarantined community's warning for this account, as pressing its OK button on the site does.
     * Tries the API host with the session token, then www.reddit.com with the cookies and the account's modhash.
     */
    suspend fun quarantineOptIn(community: String): Pair<Boolean, String> {
        val form = "sr_name=" + java.net.URLEncoder.encode(community, "UTF-8") + "&accept=true"
        val notes = mutableListOf<String>()
        cookie("token_v2")?.let { token ->
            runCatching { open("https://oauth.reddit.com/api/quarantine_optin", bearer = token, post = form).close() }
                .onSuccess { return true to "accepted (API)" }.onFailure { notes += "API: ${it.message}" }
        } ?: run { notes += "API: no session token" }
        val modhash = runCatching {
            JSONObject(getJson("https://www.reddit.com/api/me.json")).optJSONObject("data")?.optString("modhash")
        }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: runCatching { JSONObject(web.request("https://www.reddit.com/api/me.json").second).optJSONObject("data")?.optString("modhash") }
                .getOrNull()?.takeIf { it.isNotEmpty() }
            ?: return false to (notes + "no modhash from /api/me").joinToString("; ")
        runCatching {
            open("https://www.reddit.com/api/quarantine_optin", withCookies = true, post = "$form&uh=$modhash",
                extra = mapOf("X-Modhash" to modhash)).close()
        }.onSuccess { return true to "accepted (www)" }.onFailure { notes += "www: ${it.message}" }
        runCatching {
            web.request("https://www.reddit.com/api/quarantine_optin", post = "$form&uh=$modhash", headers = mapOf("X-Modhash" to modhash))
        }.onSuccess { (status, _) -> if (status in 200..299) return true to "accepted (browser)"; notes += "browser: HTTP $status" }
            .onFailure { notes += "browser: ${it.message}" }
        return false to notes.joinToString("; ")
    }

    /** Where a short share link leads: follows the redirects, whatever the last page answers. */
    fun resolve(url: String): String {
        var current = url
        repeat(6) {
            val c = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 20_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", userAgent)
                if (requestCookies.isNotEmpty()) setRequestProperty("Cookie", requestCookies)
            }
            val code = c.responseCode
            val next = c.getHeaderField("Location")
            c.disconnect()
            if (code !in 300..399 || next == null) return current
            current = URL(URL(current), next).toString()
        }
        return current
    }

    /** Opens a URL with this browser's name; throws [HttpError] for anything but 2xx. [post]: a form to send. */
    fun open(url: String, withCookies: Boolean = false, bearer: String? = null, extra: Map<String, String> = emptyMap(),
             post: String? = null): Response {
        var current = url
        repeat(5) {
            val c = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "application/json, */*")
                if (withCookies) setRequestProperty("Cookie", requestCookies)
                bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
                extra.forEach { (k, v) -> setRequestProperty(k, v) }
                if (post != null) {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    outputStream.use { it.write(post.toByteArray()) }
                }
            }
            val code = c.responseCode
            if (code in 300..399) {
                current = URL(URL(current), c.getHeaderField("Location") ?: throw HttpError(code, "bad redirect")).toString()
                c.disconnect()
                return@repeat
            }
            if (code !in 200..299) {
                // Reddit's errors say why, e.g. {"reason": "quarantined", "message": "Forbidden", "error": 403}.
                val reason = runCatching {
                    val body = c.errorStream?.use { it.readBytes() }?.toString(Charsets.UTF_8).orEmpty()
                    JSONObject(body).optString("reason").takeIf { it.isNotEmpty() }
                }.getOrNull()
                c.disconnect()
                throw HttpError(code, "HTTP $code for ${URL(current).host}" + (reason?.let { " ($it)" } ?: ""), reason?.lowercase())
            }
            return Response(c)
        }
        throw IOException("too many redirects")
    }

    class Response(private val c: HttpURLConnection) {
        /** Where the last redirect led. */
        val url: String get() = c.url.toString()
        val length get() = c.contentLengthLong
        fun close() = c.disconnect()
        val type: String get() = c.contentType.orEmpty()
        fun stream(): InputStream = c.inputStream
        fun readText() = c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        fun saveTo(f: File, onBytes: (Int) -> Unit) {
            c.inputStream.use { inp ->
                f.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        onBytes(n)
                    }
                }
            }
        }
    }

    companion object {
        fun signOut() {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
        }
    }
}

/** RedGifs needs a short-lived guest token, made for the same browser name. */
class RedGifs(private val session: RedditSession) {
    private var token: String? = null
    private var tokenAt = 0L

    fun videoUrl(id: String): String? {
        if (token == null || System.currentTimeMillis() - tokenAt > 20 * 60_000) {
            token = JSONObject(session.open("https://api.redgifs.com/v2/auth/temporary").readText()).getString("token")
            tokenAt = System.currentTimeMillis()
        }
        val text = session.open("https://api.redgifs.com/v2/gifs/$id", bearer = token).readText()
        return com.aicodeplace.postgrab.core.Reddit.redgifsUrl(text)
    }
}

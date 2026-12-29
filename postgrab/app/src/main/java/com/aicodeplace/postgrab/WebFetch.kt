package com.aicodeplace.postgrab

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Asks Reddit through a hidden copy of the sign-in browser, so the request is the same as the
 * page you see there: same browser, same sign-in, same OK pressed on warnings. Used when Reddit
 * refuses the app's own requests but shows the page in the browser.
 */
class WebFetch(private val context: Context) {
    private var web: WebView? = null
    private var ready = CompletableDeferred<Unit>()
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<Pair<Int, String>>>()
    private val ids = AtomicInteger()

    @Suppress("unused")
    private inner class Bridge {
        @JavascriptInterface fun done(id: Int, status: Int, body: String) { pending.remove(id)?.complete(status to body) }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private suspend fun page(): WebView {
        val w = withContext(Dispatchers.Main) {
            web ?: WebView(context.applicationContext).also { w ->
                ready = CompletableDeferred()
                w.settings.javaScriptEnabled = true
                w.addJavascriptInterface(Bridge(), "PostGrab")
                w.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) { ready.complete(Unit) }
                }
                // A small page on www.reddit.com, so requests from it go to the same site with its cookies.
                w.loadUrl("https://www.reddit.com/robots.txt")
                web = w
            }
        }
        withTimeout(30_000) { ready.await() }
        return w
    }

    /** (HTTP status, body); status -1 when the request did not get through. */
    suspend fun request(url: String, post: String? = null, headers: Map<String, String> = emptyMap()): Pair<Int, String> {
        val w = page()
        val id = ids.incrementAndGet()
        val result = CompletableDeferred<Pair<Int, String>>()
        pending[id] = result
        val h = JSONObject(mapOf("Accept" to "application/json") + headers +
            (if (post != null) mapOf("Content-Type" to "application/x-www-form-urlencoded") else emptyMap()))
        val init = JSONObject().put("credentials", "include").put("headers", h)
        if (post != null) init.put("method", "POST").put("body", post)
        val js = "fetch(${JSONObject.quote(url)}, $init)" +
            ".then(r => r.text().then(t => PostGrab.done($id, r.status, t)))" +
            ".catch(e => PostGrab.done($id, -1, String(e)))"
        withContext(Dispatchers.Main) { w.evaluateJavascript(js, null) }
        return try { withTimeout(90_000) { result.await() } } finally { pending.remove(id) }
    }

    suspend fun close() = withContext(Dispatchers.Main) { web?.destroy(); web = null }
}

package com.aicodeplace.pagekeeper

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject

/**
 * The library + reader UI. It's a web page in assets; a native bridge gives it the list of saved
 * pages, their content, delete, re-save and "open original". Saved images are served from internal
 * storage at /pages/ so the reader works fully offline.
 */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private var insetTop = 0
    private var insetBottom = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)

        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#0F1726"))
        web.overScrollMode = View.OVER_SCROLL_NEVER
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
        }

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/pages/", WebViewAssetLoader.InternalStoragePathHandler(this, Store.root(this)))
            .build()
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.host == WebViewAssetLoader.DEFAULT_DOMAIN) return false
                openExternally(request.url.toString())
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                pushInsets()
                intent?.getStringExtra("open")?.let {
                    web.evaluateJavascript("window.App && App.open && App.open(${JSONObject.quote(it)})", null)
                }
            }
        }
        web.addJavascriptInterface(Bridge(), "Native")

        web.setOnApplyWindowInsetsListener { v, insets ->
            val d = resources.displayMetrics.density
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                insetTop = (b.top / d).toInt(); insetBottom = (b.bottom / d).toInt()
            } else {
                @Suppress("DEPRECATION") run { insetTop = (insets.systemWindowInsetTop / d).toInt() }
                @Suppress("DEPRECATION") run { insetBottom = (insets.systemWindowInsetBottom / d).toInt() }
            }
            pushInsets()
            v.onApplyWindowInsets(insets)
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

        web.loadUrl("https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/web/index.html")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("open")?.let {
            web.evaluateJavascript("window.App && App.open && App.open(${JSONObject.quote(it)})", null)
        }
    }

    private fun pushInsets() = web.evaluateJavascript("window.App && App.insets($insetTop, $insetBottom)", null)
    private fun reload() = web.evaluateJavascript("window.App && App.reload && App.reload()", null)
    private fun openExternally(url: String) =
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.getOrDefault(Unit)

    override fun onResume() { super.onResume(); live = this; reload() }
    override fun onPause() { if (live === this) live = null; super.onPause() }
    override fun onDestroy() { web.destroy(); super.onDestroy() }

    @Deprecated("handled by the page first (reader back, then exit)")
    override fun onBackPressed() {
        web.evaluateJavascript("!!(window.App && App.back && App.back())") { handled ->
            @Suppress("DEPRECATION") if (handled != "true") super.onBackPressed()
        }
    }

    inner class Bridge {
        @JavascriptInterface fun list(): String = Store.list(this@MainActivity).toString()
        @JavascriptInterface fun search(q: String): String = Store.search(this@MainActivity, q).toString()
        @JavascriptInterface fun read(id: String): String {
            val m = Store.readMeta(this@MainActivity, id) ?: return "{}"
            return JSONObject().put("meta", m).put("html", Store.content(this@MainActivity, id)).toString()
        }
        @JavascriptInterface fun remove(id: String) {
            SaveWorker.cancel(this@MainActivity, id)
            Store.delete(this@MainActivity, id)
        }
        // retry (after a failure) and resume (after a pause) both start the save over.
        @JavascriptInterface fun retry(id: String) = restart(id)
        @JavascriptInterface fun resume(id: String) = restart(id)
        private fun restart(id: String) {
            val m = Store.readMeta(this@MainActivity, id) ?: return
            Store.markSaving(this@MainActivity, id)
            SaveWorker.enqueue(this@MainActivity, id, m.optString("url"))
        }
        @JavascriptInterface fun pause(id: String) {
            SaveWorker.cancel(this@MainActivity, id)
            Store.markPaused(this@MainActivity, id)
        }
        @JavascriptInterface fun star(id: String, on: Boolean): Boolean =
            Store.setStarred(this@MainActivity, id, on)
        @JavascriptInterface fun setGroup(id: String, group: String) =
            Store.setGroup(this@MainActivity, id, group.ifBlank { null })
        @JavascriptInterface fun setTitle(id: String, title: String) = Store.setTitle(this@MainActivity, id, title)
        @JavascriptInterface fun setPos(id: String, pos: Double) = Store.setPos(this@MainActivity, id, pos)
        @JavascriptInterface fun setTags(id: String, tagsJson: String) = Store.setTags(this@MainActivity, id, tagsJson)
        @JavascriptInterface fun setRead(id: String, read: Boolean) = Store.setRead(this@MainActivity, id, read)
        @JavascriptInterface fun setBookmark(id: String, fraction: Double) = Store.setBookmark(this@MainActivity, id, fraction)
        @JavascriptInterface fun setRating(id: String, rating: Int) = Store.setRating(this@MainActivity, id, rating)
        @JavascriptInterface fun saveUrl(url: String) {
            val u = url.trim()
            val m = Regex("https?://[^\\s]+").find(u)?.value ?: ("https://$u")
            val id = Store.newId()
            Store.createPending(this@MainActivity, id, m, null)
            SaveWorker.enqueue(this@MainActivity, id, m)
        }
        @JavascriptInterface fun openOriginal(url: String) = runOnUiThread { openExternally(url) }
        @JavascriptInterface fun share(url: String, title: String) = runOnUiThread {
            val s = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, url).putExtra(Intent.EXTRA_SUBJECT, title)
            startActivity(Intent.createChooser(s, "Share link"))
        }
        @JavascriptInterface fun version(): String = BuildConfig.VERSION_NAME
    }

    companion object {
        @Volatile private var live: MainActivity? = null
        fun notifyChanged(ctx: android.content.Context) { live?.let { a -> a.runOnUiThread { a.reload() } } }
    }
}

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
    private var fileChooser: android.webkit.ValueCallback<Array<Uri>>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)

        // Keep the library in step with a self-hosted sync server in the background (no-op until one
        // is configured in Settings).
        SyncWorker.schedule(this)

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

        // Let the page's <input type=file> (for importing a .txt/.md note) open a picker.
        web.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                callback: android.webkit.ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                fileChooser?.onReceiveValue(null)
                fileChooser = callback
                val i = runCatching { params.createIntent() }.getOrNull()
                    ?: Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                return runCatching {
                    @Suppress("DEPRECATION") startActivityForResult(i, REQ_FILECHOOSER); true
                }.getOrElse { fileChooser = null; false }
            }
        }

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

    @Deprecated("classic result API: this Activity is not a ComponentActivity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FILECHOOSER) {
            val cb = fileChooser; fileChooser = null
            cb?.onReceiveValue(
                android.webkit.WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            )
            return
        }
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_EXPORT -> Thread {
                val n = runCatching { Backup.export(this, uri) }.getOrDefault(-1)
                runOnUiThread { toastMsg(if (n >= 0) "Exported $n page(s)" else "Export failed") }
            }.start()
            REQ_IMPORT -> Thread {
                val n = runCatching { Backup.import(this, uri) }.getOrDefault(-1)
                runOnUiThread {
                    if (n >= 0) { reload(); toastMsg("Imported $n page(s)") } else toastMsg("Import failed")
                }
            }.start()
        }
    }

    private fun toastMsg(s: String) =
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()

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
        /** Mark a failed/paused page as done so it stops showing as a failed save. */
        @JavascriptInterface fun markDone(id: String) {
            SaveWorker.cancel(this@MainActivity, id)
            Thread {
                runCatching { Store.markDone(this@MainActivity, id) }
                runOnUiThread { reload() }
            }.start()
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
        /** Save a manually-entered (or imported .txt/.md) note. HTML is pre-rendered by the page. */
        @JavascriptInterface fun addText(title: String, html: String, text: String) = addText(title, html, text, false)
        @JavascriptInterface fun addText(title: String, html: String, text: String, md: Boolean) {
            Thread {
                runCatching { Store.createText(this@MainActivity, title, html, text, md) }
                runOnUiThread { reload() }
            }.start()
        }

        /** The raw source of an editable note (for the Edit sheet): {text, md}, or "{}" if none. */
        @JavascriptInterface fun readSource(id: String): String {
            val src = Store.source(this@MainActivity, id) ?: return "{}"
            val md = Store.readMeta(this@MainActivity, id)?.optBoolean("md", false) ?: false
            return JSONObject().put("text", src).put("md", md).toString()
        }

        /** Replace a saved page's title and body text (from the Edit sheet). */
        @JavascriptInterface fun updateText(id: String, title: String, html: String, text: String, md: Boolean) {
            Thread {
                runCatching { Store.updateText(this@MainActivity, id, title, html, text, md) }
                runOnUiThread { reload() }
            }.start()
        }
        @JavascriptInterface fun openOriginal(url: String) = runOnUiThread { openExternally(url) }
        @JavascriptInterface fun share(url: String, title: String) = runOnUiThread {
            val s = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, url).putExtra(Intent.EXTRA_SUBJECT, title)
            startActivity(Intent.createChooser(s, "Share link"))
        }
        @JavascriptInterface fun version(): String = BuildConfig.VERSION_NAME

        // ---- backup / sync (desktop interop) --------------------------------
        /** Export the whole library to a .zip the user picks (Storage Access Framework). */
        @JavascriptInterface fun exportLibrary() = runOnUiThread {
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip")
                .putExtra(Intent.EXTRA_TITLE, "pagekeeper-backup.zip")
            runCatching { @Suppress("DEPRECATION") startActivityForResult(i, REQ_EXPORT) }
                .onFailure { toastMsg("No file app to export to") }
        }

        /** Import a backup .zip the user picks, merging it into the library. */
        @JavascriptInterface fun importLibrary() = runOnUiThread {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
            runCatching { @Suppress("DEPRECATION") startActivityForResult(i, REQ_IMPORT) }
                .onFailure { toastMsg("No file app to import from") }
        }

        /** The sync service address the user has set (host[:port]); empty if none yet. */
        @JavascriptInterface fun getServer(): String =
            getSharedPreferences("pk", MODE_PRIVATE).getString("server", "") ?: ""

        /** Remember the sync service address for the upcoming sync feature. */
        @JavascriptInterface fun setServer(addr: String) {
            getSharedPreferences("pk", MODE_PRIVATE).edit().putString("server", addr.trim()).apply()
        }

        /** The shared sync token the user has set; empty if none yet. */
        @JavascriptInterface fun getToken(): String =
            getSharedPreferences("pk", MODE_PRIVATE).getString("token", "") ?: ""

        /** Remember the shared sync token (the same value the server is started with). */
        @JavascriptInterface fun setToken(token: String) {
            getSharedPreferences("pk", MODE_PRIVATE).edit().putString("token", token.trim()).apply()
        }

        /** A short line describing the last sync ("Not synced yet" until one runs). */
        @JavascriptInterface fun getSyncStatus(): String =
            getSharedPreferences("pk", MODE_PRIVATE).getString("sync_status", "Not synced yet") ?: "Not synced yet"

        /**
         * Sync now, on a background thread (the UI polls getSyncStatus). Stores a short status line
         * and refreshes the library when pages changed.
         */
        @JavascriptInterface fun syncNow() {
            val prefs = getSharedPreferences("pk", MODE_PRIVATE)
            prefs.edit().putString("sync_status", "Syncing…").apply()
            Thread {
                val r = Sync.run(this@MainActivity, getServer(), getToken())
                prefs.edit().putString("sync_status", r.summary()).apply()
                // Show the full result (counts) so the user sees exactly what moved.
                runOnUiThread { toastMsg(r.summary()) }
            }.start()
        }

        /**
         * Open the server's read-only web view in the browser. The token is passed once in the URL;
         * the server immediately swaps it for a cookie and redirects to a clean URL.
         */
        @JavascriptInterface fun openServerView() = runOnUiThread {
            val server = getServer()
            if (server.isBlank()) { toastMsg("Set a sync server first"); return@runOnUiThread }
            val base = Sync.baseUrl(server)
            val url = base.trimEnd('/') + "/view?token=" + android.net.Uri.encode(getToken())
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
            runCatching { startActivity(i) }.onFailure { toastMsg("No browser to open the view") }
        }
    }

    companion object {
        private const val REQ_EXPORT = 101
        private const val REQ_IMPORT = 102
        private const val REQ_FILECHOOSER = 103
        @Volatile private var live: MainActivity? = null
        fun notifyChanged(ctx: android.content.Context) { live?.let { a -> a.runOnUiThread { a.reload() } } }
    }
}

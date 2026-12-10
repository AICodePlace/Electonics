package com.aicodeplace.weatherstation

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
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
import java.util.concurrent.Executors

/**
 * The whole UI is a web page bundled in assets/web (same look as the server dashboard).
 * This activity hosts it full-screen and gives it one native function, Native.get(),
 * which makes HTTP requests on the phone's network. Doing the requests natively means
 * `.local` names work (see Mdns) and the station does not need CORS headers.
 */
class MainActivity : Activity() {
    private companion object { const val REQ_NOTIFY = 7 }
    private lateinit var web: WebView
    private val pool = Executors.newFixedThreadPool(4)
    private var insetTop = 0
    private var insetBottom = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }

        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#1B3F73"))
        web.isVerticalScrollBarEnabled = false
        web.overScrollMode = View.OVER_SCROLL_NEVER
        setContentView(web)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true // settings and the last data are kept in localStorage
            allowFileAccess = false
            allowContentAccess = false
            textZoom = 100
        }

        val assets = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                assets.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.host == WebViewAssetLoader.DEFAULT_DOMAIN) return false
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, request.url)) } // links open in the browser
                return true
            }

            override fun onPageFinished(view: WebView, url: String) = pushInsets()
        }
        web.addJavascriptInterface(Bridge(), "Native")

        web.setOnApplyWindowInsetsListener { v, insets ->
            val d = resources.displayMetrics.density
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                insetTop = (bars.top / d).toInt()
                insetBottom = (bars.bottom / d).toInt()
            } else {
                @Suppress("DEPRECATION")
                insetTop = (insets.systemWindowInsetTop / d).toInt()
                @Suppress("DEPRECATION")
                insetBottom = (insets.systemWindowInsetBottom / d).toInt()
            }
            pushInsets()
            v.onApplyWindowInsets(insets)
        }

        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        else web.loadUrl("https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/web/index.html")
    }

    private fun pushInsets() {
        web.evaluateJavascript("window.App && App.insets($insetTop, $insetBottom)", null)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onResume() { super.onResume(); web.onResume() }
    override fun onPause() { web.onPause(); super.onPause() }

    @Deprecated("Back is handled by the page first (closes settings, returns to the first tab)")
    override fun onBackPressed() {
        web.evaluateJavascript("!!(window.App && App.back())") { handled ->
            @Suppress("DEPRECATION")
            if (handled != "true") super.onBackPressed()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFY) web.evaluateJavascript("window.App && App.notifyPermission && App.notifyPermission()", null)
    }

    override fun onDestroy() {
        pool.shutdownNow()
        web.destroy()
        super.onDestroy()
    }

    inner class Bridge {
        @JavascriptInterface
        fun get(id: Int, url: String, timeoutMs: Int) {
            val lower = url.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
                reply(id, 0, "", "only http and https addresses are supported")
                return
            }
            pool.execute {
                try {
                    val r = Http.get(this@MainActivity, url, timeoutMs.coerceIn(1000, 60000))
                    reply(id, r.status, r.body, null)
                } catch (e: Exception) {
                    reply(id, 0, "", e.message ?: "request failed")
                }
            }
        }

        /**
         * Open [url] in the system browser. If it's a `.local` address we resolve it to the
         * station's current IP first (phone browsers can't resolve `.local`), so the page opens.
         */
        @JavascriptInterface
        fun openInBrowser(url: String) {
            val lower = url.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return
            pool.execute {
                val resolved = try {
                    Http.resolvedUrl(this@MainActivity, url)
                } catch (e: Exception) {
                    runOnUiThread {
                        android.widget.Toast.makeText(
                            this@MainActivity, e.message ?: "Couldn't find the station", android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    return@execute
                }
                runOnUiThread {
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(resolved)))
                    }.onFailure {
                        android.widget.Toast.makeText(
                            this@MainActivity, "No browser to open the page", android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }

        @JavascriptInterface
        fun version(): String = BuildConfig.VERSION_NAME

        @JavascriptInterface
        fun setConfig(json: String) = runCatching { Alerts.saveConfig(this@MainActivity, json) }.let { }

        @JavascriptInterface
        fun evaluate(json: String) {
            pool.execute { runCatching { Alerts.evaluate(this@MainActivity, JSONObject(json)) } }
        }

        @JavascriptInterface
        fun notificationsAllowed(): Boolean = Alerts.allowed(this@MainActivity)

        @JavascriptInterface
        fun requestNotifications() {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) runOnUiThread { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY) }
        }

        @JavascriptInterface
        fun testNotification() = Alerts.test(this@MainActivity)

        private fun reply(id: Int, status: Int, body: String, err: String?) {
            val js = "window.__nativeResp($id,$status,${JSONObject.quote(body)},${if (err == null) "null" else JSONObject.quote(err)})"
            runOnUiThread { if (!isDestroyed) web.evaluateJavascript(js, null) }
        }
    }
}

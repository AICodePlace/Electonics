package com.aicodeplace.postgrab

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Reddit's own sign-in page in a WebView. Reddit keeps you signed in with cookies, which stay
 * in this app's private storage; PostGrab never sees your password. Also used to open Reddit's
 * settings (e.g. to turn on mature content) as the signed-in account.
 */
class LoginActivity : ComponentActivity() {
    companion object { const val EXTRA_URL = "url" }

    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CookieManager.getInstance().setAcceptCookie(true)

        val title = TextView(this).apply {
            text = "Sign in to Reddit, then tap Done"
            setTextColor(Color.WHITE)
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        val done = Button(this).apply { text = "Done"; setOnClickListener { finishWithResult() } }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1F2937"))
            setPadding(32, 16, 16, 16)
            addView(title); addView(done)
        }
        web = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false
                override fun onPageFinished(view: WebView, url: String) {
                    CookieManager.getInstance().flush()
                    // Signed in and moved on from the login page: close by itself.
                    val signedIn = CookieManager.getInstance().getCookie("https://www.reddit.com").orEmpty().contains("reddit_session=")
                    if (signedIn && intent.getStringExtra(EXTRA_URL) == null && !url.contains("/login")) finishWithResult()
                }
            }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar); addView(web)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(i.left, i.top, i.right, i.bottom); insets
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (web.canGoBack()) web.goBack() else finishWithResult() }
        })
        web.loadUrl(intent.getStringExtra(EXTRA_URL) ?: "https://www.reddit.com/login/")
    }

    private fun finishWithResult() {
        CookieManager.getInstance().flush()
        setResult(Activity.RESULT_OK)
        finish()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}

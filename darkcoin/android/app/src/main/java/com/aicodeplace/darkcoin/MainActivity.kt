package com.aicodeplace.darkcoin

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private lateinit var state: AppState
    private var backgroundAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BuildConfigLite.VERSION = runCatching { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" }.getOrDefault("1.0")
        state = AppState(Store(this))
        state.locked = state.signedIn && state.store.appLock && Lock.available(this)
        applySecure()
        handle(intent)
        setContent {
            val dark = isDark(state.theme)
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.Transparent.toArgb()) else SystemBarStyle.light(Color.Transparent.toArgb(), Color.Black.toArgb())
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            DarkCoinTheme(state.theme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root() }
            }
        }
        if (state.locked) unlock()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** A shared pay link opens the Pay screen; darkcoin://wallet (after a card top-up) refreshes the balance. */
    private fun handle(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return
        if (Regex("""pay_[A-Za-z0-9]+""").containsMatchIn(text) && !text.startsWith("darkcoin://wallet")) {
            state.stack.clear(); state.push(Screen.Pay(text))
        } else if (text.startsWith("darkcoin://")) {
            state.goTab(Tab.HOME)
        }
    }

    override fun onStop() {
        super.onStop()
        backgroundAt = SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        // Ask again after a minute away, like a banking app.
        if (backgroundAt > 0 && SystemClock.elapsedRealtime() - backgroundAt > 60_000 && state.signedIn && state.store.appLock && Lock.available(this)) {
            state.locked = true
            unlock()
        }
        if (state.signedIn && !state.locked) lifecycleScope.launch { state.refreshHome() }   // e.g. back from the card page
    }

    private fun unlock() = Lock.ask(this, "Unlock ${state.name}", "Use your fingerprint or screen lock", {
        state.locked = false
        lifecycleScope.launch { state.refreshHome() }
    })

    fun applySecure() {
        if (state.store.hideContent) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Composable
    private fun Root() {
        LaunchedEffect(state.signedIn) { if (state.signedIn) state.loadConfig() }
        when {
            !state.signedIn -> LoginScreen(state)
            state.locked -> LockedScreen()
            else -> Signed()
        }
    }

    @Composable
    private fun LockedScreen() {
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(LocalSignals.current.hero), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Lock, null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Gap(16)
            Text("${state.name} is locked", style = MaterialTheme.typography.headlineSmall)
            Text("Unlock with your fingerprint or screen lock.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Gap(20)
            Button(::unlock, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(12.dp)) { Text("Unlock") }
        }
    }

    @Composable
    private fun Signed() {
        val top = state.stack.lastOrNull()
        BackHandler(enabled = top != null || state.tab != Tab.HOME) {
            if (top != null) state.pop() else state.goTab(Tab.HOME)
        }
        Scaffold(
            snackbarHost = { SnackbarHost(state.snackbar) },
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (top == null || top is Screen.Transaction) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    listOf(Triple(Tab.HOME, "Home", Icons.Filled.Home), Triple(Tab.SEND, "Send", Icons.AutoMirrored.Filled.Send),
                        Triple(Tab.STATEMENT, "Statement", Icons.AutoMirrored.Filled.ReceiptLong), Triple(Tab.SETTINGS, "Settings", Icons.Filled.Settings))
                        .forEach { (t, label, icon) ->
                            NavigationBarItem(state.tab == t && top == null, { state.goTab(t) }, { Icon(icon, null) }, label = { Text(label) })
                        }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                AnimatedContent(top ?: state.tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { s ->
                    when (s) {
                        Tab.HOME -> HomeScreen(state)
                        Tab.SEND -> SendScreen(state)
                        Tab.STATEMENT -> StatementScreen(state)
                        Tab.SETTINGS -> SettingsScreen(state) { applySecure() }
                        is Screen.ReviewTransfer -> ReviewScreen(state, s.review)
                        is Screen.Sent -> SentScreen(state, s.review)
                        Screen.TopUp -> TopUpScreen(state)
                        is Screen.Transaction -> TransactionScreen(state, s.line)
                        is Screen.Pay -> PayScreen(state, s.link)
                        Screen.Password -> PasswordScreen(state)
                        Screen.Devices -> DevicesScreen(state)
                        else -> {}
                    }
                }
            }
        }
    }
}

package com.aicodeplace.postgrab

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.postgrab.core.Reddit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val shared = mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        readShare(intent)
        setContent {
            val dark = isSystemInDarkTheme()
            val accent = Color(0xFFEA580C)
            MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = Color(0xFFFB923C)) else lightColorScheme(primary = accent)) {
                Surface(Modifier.fillMaxSize()) { Root() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readShare(intent)
    }

    /** A profile link shared from the Reddit app or a browser fills in the username. */
    private fun readShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { Reddit.cleanUsername(it) }?.let { shared.value = it }
        }
    }

    @Composable
    private fun Root() {
        var tab by remember { mutableIntStateOf(0) }
        val running by Jobs.progress.collectAsState()
        val readMedia = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tab = 1 }
        if (shared.value.isNotEmpty() && tab != 0) tab = 0
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Box(Modifier.weight(1f)) {
                if (tab == 0) DownloadTab() else GalleryTab(refreshKey = running.saved / 25 to running.running)
            }
            NavigationBar {
                NavigationBarItem(tab == 0, onClick = { tab = 0 }, icon = { Text("⬇", fontSize = 20.sp) }, label = { Text("Download") })
                NavigationBarItem(tab == 1, onClick = {
                    // Pictures saved before a reinstall belong to the old install: reading them needs permission.
                    val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                    if (perms.all { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) tab = 1
                    else readMedia.launch(perms)
                }, icon = { Text("▦", fontSize = 20.sp) }, label = { Text("Gallery") })
            }
        }
    }

    @Composable
    private fun DownloadTab() {
        val session = remember { RedditSession(this) }
        var me by remember { mutableStateOf<RedditSession.Me?>(null) }
        var checking by remember { mutableStateOf(true) }
        var refresh by remember { mutableIntStateOf(0) }
        val progress by Jobs.progress.collectAsState()
        val queue by Jobs.queue.collectAsState()
        val log by Jobs.log.collectAsState()
        var users by remember { mutableStateOf(UserIndex.all(this)) }

        var name by remember { mutableStateOf("") }
        var images by remember { mutableStateOf(true) }
        var videos by remember { mutableStateOf(true) }
        var gifs by remember { mutableStateOf(true) }
        var deep by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf<String?>(null) }

        if (shared.value.isNotEmpty()) { name = shared.value; shared.value = "" }

        LaunchedEffect(refresh) {
            checking = true
            me = withContext(Dispatchers.IO) { if (session.signedIn) session.me() else null }
            checking = false
        }
        LaunchedEffect(progress.running) { users = UserIndex.all(this@MainActivity) }

        val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
        val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS) }

        fun start(user: String, full: Boolean) {
            DownloadService.enqueue(this, user, Options(images, videos, gifs, deep, full))
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("PostGrab", fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("Download everything a Reddit user posted: pictures, galleries, GIFs and videos.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            Section("Your Reddit account") {
                when {
                    checking -> Text("Checking…")
                    me != null -> {
                        Text("Signed in as u/${me!!.name}", fontWeight = FontWeight.Medium)
                        if (!me!!.over18) {
                            Text("“Show mature content” is off on your account, so NSFW profiles will look empty. Turn it on:",
                                color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                            Button(onClick = {
                                login.launch(Intent(this@MainActivity, LoginActivity::class.java)
                                    .putExtra(LoginActivity.EXTRA_URL, "https://www.reddit.com/settings/preferences"))
                            }) { Text("Open Reddit settings") }
                        }
                        TextButton(onClick = { RedditSession.signOut(); refresh++ }) { Text("Sign out") }
                    }
                    else -> {
                        Text("Sign in so PostGrab sees what your account sees, including NSFW profiles. " +
                            "You sign in on Reddit's own page; PostGrab never sees your password.", fontSize = 14.sp)
                        Button(onClick = { login.launch(Intent(this@MainActivity, LoginActivity::class.java)) }) { Text("Sign in to Reddit") }
                        Text("Google or Apple sign-in does not work inside apps: use your Reddit username and password " +
                            "(set one in Reddit's account settings if you need to).",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Section("Download a user") {
                OutlinedTextField(
                    value = name, onValueChange = { name = it; error = null },
                    label = { Text("Username, u/name or profile link") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = {
                        Reddit.cleanUsername(name)?.let { start(it, full = true); name = "" } ?: run { error = "That is not a Reddit username." }
                    }),
                    isError = error != null,
                    supportingText = { error?.let { Text(it) } },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Check("Pictures", images) { images = it }
                    Check("Videos", videos) { videos = it }
                    Check("GIFs", gifs) { gifs = it }
                }
                Check("Deep scan (finds posts past Reddit's ~1,000 limit; slower)", deep) { deep = it }
                Button(
                    onClick = { Reddit.cleanUsername(name)?.let { start(it, full = true); name = "" } ?: run { error = "That is not a Reddit username." } },
                    enabled = name.isNotBlank(),
                ) { Text("Download") }
                Text("Saved in Download/PostGrab/<username>", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (progress.running || queue.isNotEmpty()) Section("Downloading u/${progress.user}") {
                val todo = progress.found - progress.had
                Text(progress.phase, fontWeight = FontWeight.Medium)
                if (todo > 0) LinearProgressIndicator(progress = { (progress.saved + progress.failed).toFloat() / todo }, Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("${progress.posts} posts read · ${progress.found} files found\n" +
                    "${progress.saved} saved · ${progress.had} already had · ${progress.failed} failed · ${mb(progress.bytes)}", fontSize = 14.sp)
                if (progress.current.isNotEmpty()) Text(progress.current, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                if (queue.size > 1) Text("Next: " + queue.drop(1).joinToString { "u/${it.first}" }, fontSize = 13.sp)
                OutlinedButton(onClick = { DownloadService.stop(this@MainActivity) }) { Text("Stop") }
            }

            if (users.isNotEmpty()) Section("Users") {
                users.forEach { u ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("u/${u.user}", fontWeight = FontWeight.Medium)
                            Text("${u.files} files · " + DateUtils.getRelativeTimeSpanString(u.lastRun), fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { start(u.user, full = false) }) { Text("Get new") }
                        TextButton(onClick = { start(u.user, full = true) }) { Text("Scan all") }
                    }
                }
                Text("Get new: only posts since the last time. Scan all: read everything again and fill any gaps.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (log.isNotEmpty()) Section("Activity") {
                log.forEach { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
            }
        }
    }

    private fun mb(b: Long) = if (b < 1_000_000) "${b / 1000} KB" else "%.1f MB".format(b / 1_000_000.0)

    @Composable
    private fun Check(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(value, onChange)
            Text(label, fontSize = 14.sp)
            Spacer(Modifier.width(4.dp))
        }
    }

    @Composable
    private fun Section(title: String, content: @Composable () -> Unit) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                content()
            }
        }
    }
}

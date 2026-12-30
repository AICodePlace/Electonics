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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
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
import com.aicodeplace.postgrab.core.Shared
import com.aicodeplace.postgrab.core.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

    /** Share → PostGrab from the Reddit app or a browser: a profile, community or post link. */
    private fun readShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.let { shared.value = it }
    }

    /** What a shared link offers to download, and a line saying what it was. */
    private suspend fun resolveShare(session: RedditSession, text: String): Pair<List<Source>, String> = withContext(Dispatchers.IO) {
        try {
            var s = Reddit.readShare(text) ?: return@withContext emptyList<Source>() to "There is no Reddit profile, community or post in what was shared."
            if (s is Shared.Short) {
                s = Reddit.readShare(session.resolve(s.url))?.takeIf { it !is Shared.Short }
                    ?: return@withContext emptyList<Source>() to "That share link did not lead to a profile, community or post."
            }
            when (s) {
                is Shared.Found -> listOf(s.source) to "Shared: ${s.source.id}"
                is Shared.PostLink -> {
                    val (author, sub) = Reddit.parsePostInfo(session.listing("/comments/${s.id}", null))
                    listOfNotNull(author?.let { Source(false, it) }, Source(true, sub)) to
                        "Shared post by ${author?.let { "u/$it" } ?: "a deleted account"} in r/$sub"
                }
                is Shared.Short -> emptyList<Source>() to "That share link did not lead anywhere."
            }
        } catch (e: HttpError) {
            emptyList<Source>() to "Reddit refused the link (${e.code}). Sign in first, or the post may be removed."
        } catch (e: Exception) {
            emptyList<Source>() to "Could not open the link: ${e.message}"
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
        val blocked by Jobs.blocked.collectAsState()
        var users by remember { mutableStateOf(UserIndex.all(this)) }

        var name by remember { mutableStateOf("") }
        var images by remember { mutableStateOf(true) }
        var videos by remember { mutableStateOf(true) }
        var deep by remember { mutableStateOf(true) }
        var community by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var offer by remember { mutableStateOf<Pair<List<Source>, String>?>(null) }

        val sharedText = shared.value
        LaunchedEffect(sharedText) {
            if (sharedText.isEmpty()) return@LaunchedEffect
            offer = emptyList<Source>() to "Opening the shared link…"
            offer = resolveShare(session, sharedText)
            shared.value = ""
        }

        LaunchedEffect(refresh) {
            checking = true
            me = withContext(Dispatchers.IO) { if (session.signedIn) session.me() else null }
            checking = false
        }
        LaunchedEffect(progress.running) { users = UserIndex.all(this@MainActivity) }

        val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
        var deleting by remember { mutableStateOf<String?>(null) }
        var cleaning by remember { mutableStateOf<String?>(null) }
        var cleanProgress by remember { mutableStateOf("") }
        val trashLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
            Jobs.log(if (r.resultCode == RESULT_OK) "Look-alike copies moved to the trash (restore them from Files › Trash within 30 days)."
                else "Look-alike copies kept.")
        }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        // Android's own "Allow PostGrab to delete these files?" for files an earlier install saved.
        val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
            Jobs.log(if (r.resultCode == RESULT_OK) "Deleted the files from the earlier install too." else "Kept the files from the earlier install.")
        }
        /** Finds copies among [id]'s downloads: exact ones are deleted, look-alikes go to Android's trash (restorable). */
        fun removeCopies(id: String) {
            cleaning = id
            cleanProgress = ""
            scope.launch {
                val src = Source.fromId(id)
                val r = withContext(Dispatchers.IO) {
                    Deleter.removeCopies(this@MainActivity, src.folder, UserIndex(this@MainActivity, src)) { done, total ->
                        cleanProgress = "$done of $total"
                    }
                }
                Jobs.log("$id: checked ${r.checked} files, ${r.groups} groups of copies; ${r.deleted} exact copies deleted" +
                    if (r.toTrash.isNotEmpty()) ", ${r.toTrash.size} look-alikes to move to the trash" else "")
                if (r.toTrash.isNotEmpty()) {
                    if (Build.VERSION.SDK_INT >= 30) trashLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(
                        android.provider.MediaStore.createTrashRequest(contentResolver, r.toTrash, true).intentSender).build())
                    else Jobs.log("$id: Android 10 has no trash, so the ${r.toTrash.size} look-alikes were kept.")
                }
                cleaning = null
            }
        }

        fun delete(id: String, withFiles: Boolean) {
            val src = Source.fromId(id)
            UserIndex.forget(this@MainActivity, id)
            if (withFiles) {
                val r = Deleter.delete(this@MainActivity, src.folder)
                Jobs.log("$id: removed, ${r.deleted} files deleted")
                if (r.needConsent.isNotEmpty()) {
                    if (Build.VERSION.SDK_INT >= 30) consent.launch(androidx.activity.result.IntentSenderRequest.Builder(
                        android.provider.MediaStore.createDeleteRequest(contentResolver, r.needConsent).intentSender).build())
                    else Jobs.log("$id: ${r.needConsent.size} files from an earlier install were kept; delete them in a file app.")
                }
            } else Jobs.log("$id: removed from the list; its files are still in Download/PostGrab/${src.folder}")
            users = UserIndex.all(this@MainActivity)
        }
        deleting?.let { id ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text("Delete $id?") },
                text = { Text("Remove from list: the files stay in Download/PostGrab/${Source.fromId(id).folder}.\n\n" +
                    "Delete files too: also deletes all its downloaded photos and videos. This cannot be undone.") },
                confirmButton = {
                    Column(horizontalAlignment = Alignment.End) {
                        TextButton(onClick = { delete(id, withFiles = false); deleting = null }) { Text("Remove from list") }
                        TextButton(onClick = { delete(id, withFiles = true); deleting = null }) {
                            Text("Delete files too", color = MaterialTheme.colorScheme.error)
                        }
                        TextButton(onClick = { deleting = null }) { Text("Cancel") }
                    }
                },
            )
        }
        val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS) }

        fun start(source: Source, full: Boolean) {
            DownloadService.enqueue(this, source, Options(images, videos, deep, full))
        }
        fun startTyped() {
            Source.parse(name, community)?.let { start(it, full = true); name = "" }
                ?: run { error = if (community) "That is not a community name." else "That is not a Reddit username." }
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("PostGrab", fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("Download everything a Reddit user or community posted: pictures, galleries, GIFs and videos.",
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

            blocked?.let { (id, why) ->
                val src = Source.fromId(id)
                Section("Reddit refused $id") {
                    Text("$id is $why", fontSize = 14.sp)
                    Text("Open on Reddit shows it in the sign-in window as your account. Press its OK or View button, " +
                        "tap Done, then Try again.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            login.launch(Intent(this@MainActivity, LoginActivity::class.java).putExtra(LoginActivity.EXTRA_URL,
                                "https://www.reddit.com/" + (if (src.community) "r/" else "user/") + src.name + "/"))
                        }) { Text("Open on Reddit") }
                        OutlinedButton(onClick = { Jobs.blocked.value = null; start(src, full = true) }) { Text("Try again") }
                    }
                    TextButton(onClick = { Jobs.blocked.value = null }) { Text("Close") }
                }
            }

            offer?.let { (sources, what) ->
                Section("From your share") {
                    Text(what, fontSize = 14.sp)
                    sources.forEach { src ->
                        Button(onClick = { start(src, full = true); offer = null }) { Text("Download ${src.id}") }
                    }
                    TextButton(onClick = { offer = null }) { Text("Close") }
                }
            }

            Section("Download") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!community, onClick = { community = false; error = null }, label = { Text("User") })
                    FilterChip(community, onClick = { community = true; error = null }, label = { Text("Community") })
                }
                OutlinedTextField(
                    value = name, onValueChange = {
                        name = it; error = null
                        // Typing or pasting r/… or u/… picks the matching switch.
                        Source.parse(it, community)?.let { s -> if (Regex("""(^|/)(r|u|user)/""").containsMatchIn(it)) community = s.community }
                    },
                    label = { Text(if (community) "Community: name, r/name or link" else "Username, u/name or profile link") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { startTyped() }),
                    isError = error != null,
                    supportingText = { error?.let { Text(it) } },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Check("Photos", images) { images = it }
                    Check("Videos (and GIFs)", videos) { videos = it }
                }
                Check("Deep scan (finds posts past Reddit's ~1,000 limit; slower)", deep) { deep = it }
                Button(
                    onClick = { startTyped() },
                    enabled = name.isNotBlank() && (images || videos),
                ) { Text("Download") }
                Text("Saved in Download/PostGrab/<username> or r/<community>, in Photos and Videos folders. " +
                    "Tip: in the Reddit app, tap Share on a profile, community or post and pick PostGrab.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (progress.running || queue.isNotEmpty()) Section("Downloading ${progress.user}") {
                val todo = progress.found - progress.had
                Text(progress.phase, fontWeight = FontWeight.Medium)
                if (todo > 0) LinearProgressIndicator(progress = { (progress.saved + progress.failed).toFloat() / todo }, Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("${progress.posts} posts read · ${progress.found} files found\n" +
                    "${progress.saved} saved · ${progress.had} already had · ${progress.copies} copies skipped · ${progress.failed} failed · ${mb(progress.bytes)}", fontSize = 14.sp)
                if (progress.current.isNotEmpty()) Text(progress.current, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                if (queue.size > 1) Text("Next: " + queue.drop(1).joinToString { it.first }, fontSize = 13.sp)
                OutlinedButton(onClick = { DownloadService.stop(this@MainActivity) }) { Text("Stop") }
            }

            if (users.isNotEmpty()) Section("Downloaded") {
                users.forEach { u ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(u.id, fontWeight = FontWeight.Medium)
                        Text("${u.files} files · " + DateUtils.getRelativeTimeSpanString(u.lastRun), fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(u.photos, onClick = {
                                UserIndex.setWanted(this@MainActivity, u.id, !u.photos, u.videos); users = UserIndex.all(this@MainActivity)
                            }, label = { Text("Photos") })
                            FilterChip(u.videos, onClick = {
                                UserIndex.setWanted(this@MainActivity, u.id, u.photos, !u.videos); users = UserIndex.all(this@MainActivity)
                            }, label = { Text("Videos") })
                        }
                        if (u.missing.isNotEmpty()) Text("${u.missing.joinToString(" and ").replaceFirstChar { it.uppercase() }} not downloaded yet: " +
                            "Get new reads all posts once to fetch them.", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        val busy = queue.any { it.first.equals(u.id, true) }
                        Row {
                            val opts = { full: Boolean -> Options(u.photos, u.videos, deep, full) }
                            TextButton(enabled = u.photos || u.videos,
                                onClick = { DownloadService.enqueue(this@MainActivity, Source.fromId(u.id), opts(false)) }) { Text("Get new") }
                            TextButton(enabled = u.photos || u.videos,
                                onClick = { DownloadService.enqueue(this@MainActivity, Source.fromId(u.id), opts(true)) }) { Text("Scan all") }
                            TextButton(enabled = !busy, onClick = { deleting = u.id }) {
                                Text("Delete", color = if (busy) Color.Unspecified else MaterialTheme.colorScheme.error)
                            }
                        }
                        Row {
                            TextButton(enabled = !busy && cleaning == null, onClick = { removeCopies(u.id) }) {
                                Text(if (cleaning == u.id) "Looking for copies… $cleanProgress" else "Remove duplicates")
                            }
                        }
                    }
                }
                Text("Tick Photos or Videos to change what is downloaded for each. Get new: only posts since the last time. " +
                    "Scan all: read everything again and fill any gaps.",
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

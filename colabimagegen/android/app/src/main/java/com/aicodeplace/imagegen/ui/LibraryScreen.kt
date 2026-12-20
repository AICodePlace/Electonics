package com.aicodeplace.imagegen.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkRemove
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.Story
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The Library: stories kept for good. Read them, rename and edit them, export them and bookmark where you are. */
@Composable
fun LibraryScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { while (true) { vm.refreshStories(); delay(6_000) } }
    vm.libraryStory?.let { LibraryReader(vm, it); return }
    var query by remember { mutableStateOf("") }
    val all = vm.stories.filter { it.kept }
    val q = query.trim().lowercase()
    var best by remember { mutableStateOf(vm.libraryBest) }
    val shown = all.filter { q.isEmpty() || it.title.lowercase().contains(q) }.let { l ->
        if (best) l.sortedWith(compareByDescending<Story> { it.rating ?: 0 }.thenByDescending { it.created }) else l
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard("Your kept stories", icon = Icons.Outlined.CollectionsBookmark) {
            if (all.isEmpty()) {
                Text("No stories here yet. Open a story on the Story tab and tap Keep: kept stories stay on the " +
                    "server for good, and you can read, edit and bookmark them here.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!best, { best = false; vm.libraryBest = false }, { Text("Newest first") })
                    FilterChip(best, { best = true; vm.libraryBest = true }, { Text("Best rated first") })
                }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Find by title") }, leadingIcon = { Icon(Icons.Outlined.Search, null) })
            }
            shown.forEach { st ->
                val time = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date((st.created * 1000).toLong()))
                Row(Modifier.fillMaxWidth().clickable { vm.showLibraryStory(st.id) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    StoryCover(vm, st.cover)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(st.title.ifBlank { "Story" }, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Stars(st.rating, 14.dp)
                        Text("$time · " + (if (st.isRunning) statusText(st) else st.model) + (if (st.edited != null) " · edited" else ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (st.bookmark != null) Icon(Icons.Outlined.Bookmark, "Bookmarked")
                }
            }
            if (all.isNotEmpty() && shown.isEmpty()) Text("No title matches \"$query\".",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A story's cover picture, or an empty tile. */
@Composable
private fun StoryCover(vm: AppViewModel, name: String?) {
    val c = vm.client
    val mod = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
    if (name != null && c != null) AsyncImage(model = c.thumbUrl(name), imageLoader = vm.imageLoader, contentDescription = "Cover",
        contentScale = ContentScale.Crop, modifier = mod)
    else Box(mod, contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.CollectionsBookmark, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val SIZES = listOf(14, 16, 18, 21, 24)
private val SPACINGS = listOf("Tight" to 1.4f, "Normal" to 1.65f, "Wide" to 1.9f)
private val SPEEDS = listOf(18f, 30f, 45f, 65f, 95f)  // dp per second at the normal size

@Composable
private fun LibraryReader(vm: AppViewModel, st: Story) {
    var editing by remember(st.id) { mutableStateOf(false) }
    var playing by remember(st.id) { mutableStateOf(false) }
    BackHandler { if (editing) editing = false else { playing = false; vm.libraryStory = null } }
    val context = LocalContext.current
    val txt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.exportStory(context, uri, st)
    }
    val md = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) vm.exportStory(context, uri, st, markdown = true)
    }
    var title by remember(st.id) { mutableStateOf(st.title) }
    var text by remember(st.id) { mutableStateOf(st.text) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showAa by remember { mutableStateOf(false) }
    val paras = st.paragraphs
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val ready = vm.state?.isReady == true
    val density = androidx.compose.ui.platform.LocalDensity.current
    val view = LocalView.current
    val progress by remember(paras.size) {
        derivedStateOf {
            if (paras.isEmpty()) 0f
            else if (!list.canScrollForward) 1f
            else {
                val first = list.layoutInfo.visibleItemsInfo.firstOrNull()
                val frac = first?.let { if (it.size > 0) list.firstVisibleItemScrollOffset.toFloat() / it.size else 0f } ?: 0f
                ((list.firstVisibleItemIndex + frac) / paras.size).coerceIn(0f, 1f)
            }
        }
    }
    // Opens at the bookmark, once.
    LaunchedEffect(st.id) { st.bookmark?.let { if (it < paras.size) list.scrollToItem(it) } }
    // Play: scrolls smoothly; the screen stays on; at the end it stops and bookmarks the last paragraph.
    LaunchedEffect(playing, vm.readSpeed, vm.readSize) {
        view.keepScreenOn = playing
        if (!playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        var carry = 0f
        try {
            while (playing) {
                val now = withFrameNanos { it }
                carry += (now - last) / 1e9f * with(density) { SPEEDS[vm.readSpeed].dp.toPx() } * SIZES[vm.readSize] / 16f
                last = now
                if (carry >= 1f) { list.scrollBy(carry); carry = 0f }
                if (!list.canScrollForward) {
                    playing = false
                    if (paras.isNotEmpty()) vm.bookmarkStory(st.id, paras.size - 1)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (playing && list.isScrollInProgress) playing = false  // the finger took over
            throw e
        } finally { view.keepScreenOn = false }
    }
    val togglePlay: () -> Unit = {
        if (!playing && st.bookmark != null && list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0)
            scope.launch { list.scrollToItem((st.bookmark ?: 0).coerceAtMost(paras.size - 1)); playing = true }
        else playing = !playing
    }
    val (pageBg, pageFg) = when (vm.readTheme) {
        "sepia" -> Color(0xFFF4ECD8) to Color(0xFF4B3B2A)
        "light" -> Color(0xFFFAFAFA) to Color(0xFF1A1A1A)
        else -> MaterialTheme.colorScheme.surface to MaterialTheme.colorScheme.onSurface
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ if (editing) editing = false else { playing = false; vm.libraryStory = null } }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back")
            }
            Text(st.title.ifBlank { "Story" }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!editing) {
                SmallAction(Icons.Outlined.Edit, "Edit", !st.isRunning && !vm.actionBusy) {
                    playing = false; title = st.title; text = st.text; editing = true
                }
                SmallAction(Icons.Outlined.FileDownload, ".txt", st.text.isNotBlank()) { txt.launch(vm.storyFileName(st, "txt")) }
                SmallAction(Icons.Outlined.Description, ".md", st.text.isNotBlank()) { md.launch(vm.storyFileName(st, "md")) }
                SmallAction(Icons.Outlined.Delete, "Delete", !st.isRunning) { confirmDelete = true }
                SmallAction(Icons.Outlined.Tune, if (vm.readOptions) "Hide" else "Options") { vm.toggleReadOptions() }
            }
        }
        if (editing) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Title") })
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().weight(1f), label = { Text("Story") })
                Text("The previous text is kept on the server when you save: Restore brings it back.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton({ editing = false }) { IconLabel(Icons.Outlined.Close, "Cancel") }
                    Button({ vm.patchStory(st.id, title = title, text = text, done = "Saved"); editing = false },
                        enabled = text.isNotBlank() && !vm.actionBusy) { IconLabel(Icons.Outlined.Save, "Save") }
                }
            }
            return@Column
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val small = MaterialTheme.typography.bodySmall
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            if (vm.readOptions || st.isRunning) Text("${statusText(st)} · ${st.wordCount} words" + (if (st.edited != null) " · edited" else ""), style = small,
                color = if (st.status == "error") MaterialTheme.colorScheme.error else muted)
            if (st.isRunning) {
                LinearProgressIndicator({ progressOf(st) }, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Writing: you can close the app.", Modifier.weight(1f), style = small)
                    TextButton({ vm.cancelStory(st.id) }, enabled = !vm.actionBusy) { IconLabel(Icons.Outlined.Stop, "Stop") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (st.rating != null) "Your rating" else "Rate this story", Modifier.weight(1f), style = small, color = muted)
                Stars(st.rating, 22.dp) { vm.rateStory(st.id, it) }
            }
            if (vm.readOptions) {
            ContinueRow(vm, st)
            if (!st.isRunning && st.hasPrevious) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("The text before the last edit is kept.", Modifier.weight(1f), style = small, color = muted)
                TextButton({ vm.restoreStory(st.id) }, enabled = !vm.actionBusy) { IconLabel(Icons.Outlined.Restore, "Restore") }
            }
            if (!st.isRunning) Row(verticalAlignment = Alignment.CenterVertically) {
                if (st.cover != null) { StoryCover(vm, st.cover); androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp)) }
                val failed = st.coverStatus?.startsWith("failed") == true
                Text(when {
                    st.coverStatus == "making" -> "Making the cover…"
                    failed -> "Cover ${st.coverStatus}"
                    st.cover != null -> "Cover picture"
                    ready -> "No cover yet."
                    else -> "Start the GPU session to make a cover."
                }, Modifier.weight(1f), style = small, color = if (failed) MaterialTheme.colorScheme.error else muted)
                TextButton({ vm.makeCover(st.id) }, enabled = ready && !vm.actionBusy && st.coverStatus != "making") {
                    IconLabel(Icons.Outlined.AddPhotoAlternate, if (st.cover != null) "New cover" else "Make cover")
                }
            }
            if (!st.isRunning && paras.isNotEmpty()) StoryExtras(vm, st)
            if (!st.isRunning && paras.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(st.bookmark?.let { "Bookmark: ${it + 1} of ${paras.size}" } ?: "No bookmark yet",
                    Modifier.weight(1f), style = small, color = muted)
                st.bookmark?.let { b ->
                    TextButton({ scope.launch { list.animateScrollToItem(b.coerceAtMost(paras.size - 1)) } }) {
                        IconLabel(Icons.Outlined.Bookmark, "Resume")
                    }
                    IconButton({ vm.bookmarkStory(st.id, null) }) { Icon(Icons.Outlined.BookmarkRemove, "Remove the bookmark") }
                }
                TextButton({ vm.bookmarkStory(st.id, list.firstVisibleItemIndex) }) { IconLabel(Icons.Outlined.BookmarkAdd, "Here") }
            }
            if (paras.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(togglePlay) { IconLabel(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (playing) "Pause" else "Play") }
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SPEEDS.indices.forEach { i -> FilterChip(vm.readSpeed == i, { vm.setReading(speed = i) }, label = { Text("${i + 1}×") }) }
                }
                MsgTools(st.text)
                IconButton({ showAa = true }) { Icon(Icons.Outlined.FormatSize, "Text size and colours") }
            }
            }
        }
        LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(top = 4.dp))
        Box(Modifier.weight(1f)) {
        SelectionContainer(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxSize().background(pageBg).pointerInput(playing) {
                    if (playing) awaitEachGesture { awaitFirstDown(requireUnconsumed = false); playing = false }
                },
                state = list,
            ) {
                if (paras.isEmpty()) item {
                    Text(if (st.isRunning) "The story appears here as it is written…" else "",
                        Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge, color = pageFg)
                }
                itemsIndexed(paras) { i, p ->
                    val marked = i == st.bookmark
                    val size = SIZES[vm.readSize]
                    Column {
                        Text(p, Modifier.fillMaxWidth()
                            .background(if (marked) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                            color = pageFg, fontSize = size.sp, lineHeight = (size * SPACINGS[vm.readSpacing].second).sp)
                        st.illustrations.filter { it.p == i }.forEach { ill ->
                            vm.client?.let { c ->
                                AsyncImage(model = c.imageUrl(ill.image), imageLoader = vm.imageLoader, contentDescription = "Picture",
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { vm.viewer = st.illustrations.map { it.image } to st.illustrations.indexOf(ill) })
                            }
                        }
                    }
                }
            }
        }
        if (paras.isNotEmpty() && !st.isRunning) androidx.compose.material3.SmallFloatingActionButton(togglePlay,
            Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (playing) "Pause" else "Play")
        }
        }
        Text("${(progress * 100).toInt()}% read" + if (playing) " · tap the text to pause" else "",
            Modifier.fillMaxWidth().padding(4.dp), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
    if (showAa) AlertDialog(
        onDismissRequest = { showAa = false },
        title = { Text("Reading") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Text size", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SIZES.indices.forEach { i -> FilterChip(vm.readSize == i, { vm.setReading(size = i) }, label = { Text("A", fontSize = (11 + i * 2).sp) }) }
                }
                Text("Page", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("dark" to "Dark", "sepia" to "Sepia", "light" to "Light").forEach { (t, l) ->
                        FilterChip(vm.readTheme == t, { vm.setReading(theme = t) }, label = { Text(l) })
                    }
                }
                Text("Line spacing", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SPACINGS.forEachIndexed { i, (l, _) -> FilterChip(vm.readSpacing == i, { vm.setReading(spacing = i) }, label = { Text(l) }) }
                }
            }
        },
        confirmButton = { TextButton({ showAa = false }) { Text("Done") } },
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this story?") },
        text = { Text("\"${st.title}\" is removed from the server. Export it first if you want a copy. Or only take " +
            "it out of Files → Stories: it then goes back to the Story tab's list.") },
        confirmButton = { TextButton({ confirmDelete = false; vm.deleteStory(st.id) }) { Text("Delete") } },
        dismissButton = {
            Row {
                TextButton({ confirmDelete = false; vm.patchStory(st.id, kept = false, done = "Removed from Files → Stories"); vm.libraryStory = null }) {
                    Text("Only remove")
                }
                TextButton({ confirmDelete = false }) { Text("Cancel") }
            }
        },
    )
}

/** Next chapter (a new story that follows this one), Rewrite (a better version as a new story) and Illustrate
 *  (pictures between the paragraphs). */
@Composable
private fun StoryExtras(vm: AppViewModel, st: Story) {
    val ready = vm.state?.isReady == true
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var next by remember { mutableStateOf(false) }
    var len by remember { mutableStateOf("medium") }
    var notes by remember { mutableStateOf("") }
    var illus by remember { mutableStateOf(false) }
    var count by remember { mutableStateOf(6) }
    var rewrite by remember { mutableStateOf(false) }
    var rwNotes by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(st.partNo?.let { "Part $it of a series." } ?: "Write what happens next as a new story.", Modifier.weight(1f), style = small, color = muted)
        TextButton({ next = true }, enabled = ready && !vm.actionBusy && vm.stories.none { it.isRunning }) {
            IconLabel(Icons.AutoMirrored.Outlined.PlaylistAdd, "Next chapter")
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (ready) "Write it again, better, as a new story." else "Start the GPU session to rewrite.",
            Modifier.weight(1f), style = small, color = muted)
        TextButton({ rewrite = true }, enabled = ready && !vm.actionBusy && vm.stories.none { it.isRunning }) {
            IconLabel(Icons.Outlined.Autorenew, "Rewrite")
        }
    }
    val failed = st.illusStatus?.startsWith("failed") == true
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(when {
            st.illustrating -> st.illusStatus!!.replaceFirstChar { it.uppercase() } + "…"
            failed -> "Pictures ${st.illusStatus}"
            st.illustrations.isNotEmpty() -> "${st.illustrations.size} picture${if (st.illustrations.size == 1) "" else "s"} in the story"
            ready -> "Pictures for the story's best moments."
            else -> "Start the GPU session to illustrate."
        }, Modifier.weight(1f), style = small, color = if (failed) MaterialTheme.colorScheme.error else muted)
        TextButton({ illus = true }, enabled = ready && !vm.actionBusy && !st.illustrating) {
            IconLabel(Icons.Outlined.Collections, if (st.illustrations.isNotEmpty()) "Redo" else "Illustrate")
        }
    }
    if (next) AlertDialog({ next = false }, title = { Text("Next chapter") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("A new story with the same characters; the AI knows how this part ended." +
                    if (st.kept) " It is kept in Files → Stories too." else "", style = small, color = muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Story.LENGTHS.forEach { (id, label, _) -> FilterChip(len == id, { len = id }, label = { Text(label) }) }
                }
                OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), minLines = 2, label = { Text("What should happen (optional)") })
            }
        },
        confirmButton = { TextButton({ next = false; vm.nextChapter(st.id, len, notes) }) { Text("Write it") } },
        dismissButton = { TextButton({ next = false }) { Text("Cancel") } })
    if (rewrite) AlertDialog({ rewrite = false }, title = { Text("Rewrite the story") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val newTitle = if (Regex("^\\d+\\s").containsMatchIn(st.title)) "with the next number before the title"
                    else "“1 ${st.title.ifBlank { "Story" }}”"
                Text("The AI reads this story and writes it again, part by part, as better prose: same characters " +
                    "and events, about the same length. It is saved as a new story, $newTitle; this one stays as it is." +
                    if (st.kept) " The new one is kept in Files → Stories too." else "", style = small, color = muted)
                OutlinedTextField(rwNotes, { rwNotes = it }, Modifier.fillMaxWidth(), minLines = 2,
                    label = { Text("What to improve (optional)") },
                    placeholder = { Text("More dialogue, slower build-up, richer descriptions…") })
            }
        },
        confirmButton = { TextButton({ rewrite = false; vm.rewriteStory(st.id, rwNotes) }) { Text("Rewrite") } },
        dismissButton = { TextButton({ rewrite = false }) { Text("Cancel") } })
    if (illus) AlertDialog({ illus = false }, title = { Text("Illustrate the story") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Prompt AI picks moments of the story, then a Multi run makes one picture each (every check applies). " +
                    "They show between the paragraphs and are in the Gallery too.", style = small, color = muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (4..8).forEach { n -> FilterChip(count == n, { count = n }, label = { Text("$n") }) }
                }
            }
        },
        confirmButton = { TextButton({ illus = false; vm.illustrate(st.id, count) }) { Text("Make them") } },
        dismissButton = { TextButton({ illus = false }) { Text("Cancel") } })
}

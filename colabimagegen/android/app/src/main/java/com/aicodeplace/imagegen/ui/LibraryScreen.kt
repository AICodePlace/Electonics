package com.aicodeplace.imagegen.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
    val shown = all.filter { q.isEmpty() || it.title.lowercase().contains(q) }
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
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Find by title") }, leadingIcon = { Icon(Icons.Outlined.Search, null) })
            }
            shown.forEach { st ->
                val time = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date((st.created * 1000).toLong()))
                Row(Modifier.fillMaxWidth().clickable { vm.showLibraryStory(st.id) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(st.title.ifBlank { "Story" }, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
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

@Composable
private fun LibraryReader(vm: AppViewModel, st: Story) {
    var editing by remember(st.id) { mutableStateOf(false) }
    BackHandler { if (editing) editing = false else vm.libraryStory = null }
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
    val paras = st.paragraphs
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Opens at the bookmark, once.
    LaunchedEffect(st.id) { st.bookmark?.let { if (it < paras.size) list.scrollToItem(it) } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ if (editing) editing = false else vm.libraryStory = null }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back")
            }
            Text(st.title.ifBlank { "Story" }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!editing) {
                SmallAction(Icons.Outlined.Edit, "Edit", !st.isRunning && !vm.actionBusy) {
                    title = st.title; text = st.text; editing = true
                }
                SmallAction(Icons.Outlined.FileDownload, ".txt", st.text.isNotBlank()) { txt.launch(vm.storyFileName(st, "txt")) }
                SmallAction(Icons.Outlined.Description, ".md", st.text.isNotBlank()) { md.launch(vm.storyFileName(st, "md")) }
                SmallAction(Icons.Outlined.Delete, "Delete", !st.isRunning) { confirmDelete = true }
            }
        }
        if (editing) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Title") })
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().weight(1f), label = { Text("Story") })
                Text("The previous text is kept on the server when you save.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton({ editing = false }) { IconLabel(Icons.Outlined.Close, "Cancel") }
                    Button({ vm.patchStory(st.id, title = title, text = text, done = "Saved"); editing = false },
                        enabled = text.isNotBlank() && !vm.actionBusy) { IconLabel(Icons.Outlined.Save, "Save") }
                }
            }
            return@Column
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${statusText(st)} · ${st.wordCount} words" + (if (st.edited != null) " · edited" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = if (st.status == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (st.isRunning) {
                LinearProgressIndicator({ progressOf(st) }, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Writing: you can close the app.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton({ vm.cancelStory(st.id) }, enabled = !vm.actionBusy) { IconLabel(Icons.Outlined.Stop, "Stop") }
                }
            }
            ContinueRow(vm, st)
            if (!st.isRunning && paras.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(st.bookmark?.let { "Bookmark: paragraph ${it + 1} of ${paras.size}" } ?: "No bookmark yet",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                st.bookmark?.let { b ->
                    TextButton({ scope.launch { list.animateScrollToItem(b.coerceAtMost(paras.size - 1)) } }) {
                        IconLabel(Icons.Outlined.Bookmark, "Resume")
                    }
                    IconButton({ vm.bookmarkStory(st.id, null) }) { Icon(Icons.Outlined.BookmarkRemove, "Remove the bookmark") }
                }
                TextButton({ vm.bookmarkStory(st.id, list.firstVisibleItemIndex) }) {
                    IconLabel(Icons.Outlined.BookmarkAdd, "Here")
                }
            }
        }
        SelectionContainer(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = list) {
                if (paras.isEmpty()) item {
                    Text(if (st.isRunning) "The story appears here as it is written…" else "",
                        Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
                }
                itemsIndexed(paras) { i, p ->
                    val marked = i == st.bookmark
                    Surface(color = if (marked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        else MaterialTheme.colorScheme.surface) {
                        Text(p, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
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

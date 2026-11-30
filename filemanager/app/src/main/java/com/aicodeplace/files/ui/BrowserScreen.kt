package com.aicodeplace.files.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicodeplace.files.Clip
import com.aicodeplace.files.FilesViewModel
import com.aicodeplace.files.core.LocalVfs
import com.aicodeplace.files.core.Paths
import com.aicodeplace.files.core.Vfs
import com.aicodeplace.files.core.VfsEntry
import com.aicodeplace.files.data.FileKind
import com.aicodeplace.files.data.FileTypes
import com.aicodeplace.files.data.Place
import com.aicodeplace.files.data.Thumbs
import kotlinx.coroutines.launch
import java.io.File
import java.net.URLDecoder

private enum class SortBy { Name, Date, Size }

private sealed interface Dialog {
    data object NewFolder : Dialog
    data class Rename(val e: VfsEntry) : Dialog
    data class Info(val e: VfsEntry) : Dialog
    data class Delete(val entries: List<VfsEntry>) : Dialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    vm: FilesViewModel,
    place: Place,
    path: String,
    onNavigate: (String) -> Unit,
    onOpenMedia: (List<VfsEntry>, Int) -> Unit,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    onEditServer: (() -> Unit)?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val version by vm.version.collectAsStateWithLifecycle()
    val clip by vm.clip.collectAsStateWithLifecycle()
    val vfs = remember(place.id) { vm.vfs(place) }

    var sortBy by rememberSaveable { mutableStateOf(SortBy.Name) }
    var descending by rememberSaveable { mutableStateOf(false) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    var selected by remember(path) { mutableStateOf(setOf<String>()) }
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    var menu by remember { mutableStateOf(false) }
    var selMenu by remember { mutableStateOf(false) }

    var result by remember(path) { mutableStateOf<Result<List<VfsEntry>>?>(null) }
    LaunchedEffect(place.id, path, version) { result = vm.list(place, path) }

    val readOnly = vfs.isReadOnlyLevel(path)
    val entries = remember(result, sortBy, descending, showHidden) {
        val list = result?.getOrNull().orEmpty().filter { showHidden || !it.name.startsWith(".") }
        val cmp = when (sortBy) {
            SortBy.Name -> compareBy<VfsEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
            SortBy.Date -> compareBy { it.modified }
            SortBy.Size -> compareBy { it.size }
        }
        list.sortedWith(compareBy<VfsEntry> { !it.isDir }.then(if (descending) cmp.reversed() else cmp))
    }
    val selection = entries.filter { it.path in selected }
    val selecting = selected.isNotEmpty()

    BackHandler(enabled = selecting) { selected = emptySet() }

    fun open(e: VfsEntry) {
        val kind = FileTypes.kind(e.name, e.isDir)
        when {
            e.isDir -> onNavigate(e.path)
            FileTypes.isMedia(kind) -> {
                val media = entries.filter { FileTypes.isMedia(FileTypes.kind(it.name, it.isDir)) }
                onOpenMedia(media, media.indexOf(e))
            }
            vfs is LocalVfs -> openWithOtherApp(context, File(e.path))
            else -> vm.download(place, e) { openWithOtherApp(context, it) }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                if (!selecting) TopAppBar(
                    title = {
                        Column {
                            Text(folderTitle(place, path), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                            result?.getOrNull()?.let {
                                Text("${entries.count { it.isDir }} folders · ${entries.count { !it.isDir }} files",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    actions = {
                        TextButton(onClick = { grid = !grid }) { Text(if (grid) "List" else "Grid") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (!readOnly) DropdownMenuItem(text = { Text("New folder") }, onClick = { menu = false; dialog = Dialog.NewFolder })
                                SortBy.entries.forEach { s ->
                                    DropdownMenuItem(
                                        text = { Text("Sort by ${s.name.lowercase()}" + if (sortBy == s) (if (descending) "  ↓" else "  ↑") else "") },
                                        onClick = { if (sortBy == s) descending = !descending else { sortBy = s; descending = s != SortBy.Name }; menu = false },
                                    )
                                }
                                DropdownMenuItem(text = { Text(if (showHidden) "Hide hidden files" else "Show hidden files") }, onClick = { showHidden = !showHidden; menu = false })
                                if (entries.isNotEmpty()) DropdownMenuItem(text = { Text("Select all") }, onClick = { selected = entries.map { it.path }.toSet(); menu = false })
                                DropdownMenuItem(text = { Text("Refresh") }, onClick = { menu = false; scope.launch { result = vm.list(place, path) } })
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                ) else TopAppBar(
                    title = { Text("${selected.size} selected") },
                    navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Filled.Close, "Clear selection") } },
                    actions = {
                        TextButton(onClick = { vm.setClip(Clip(place, selection, move = false)); selected = emptySet(); onMessage("Copied ${selection.size} — open a folder and tap Paste") }) { Text("Copy") }
                        if (!readOnly) TextButton(onClick = { vm.setClip(Clip(place, selection, move = true)); selected = emptySet(); onMessage("Cut ${selection.size} — open a folder and tap Paste") }) { Text("Move") }
                        if (!readOnly) IconButton(onClick = { dialog = Dialog.Delete(selection) }) { Icon(Icons.Filled.Delete, "Delete") }
                        Box {
                            IconButton(onClick = { selMenu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(expanded = selMenu, onDismissRequest = { selMenu = false }) {
                                if (selection.size == 1 && !readOnly) DropdownMenuItem(text = { Text("Rename") }, onClick = { selMenu = false; dialog = Dialog.Rename(selection[0]) })
                                if (selection.size == 1) DropdownMenuItem(text = { Text("Details") }, onClick = { selMenu = false; dialog = Dialog.Info(selection[0]) })
                                if (vfs is LocalVfs && selection.none { it.isDir }) DropdownMenuItem(
                                    text = { Text("Share") }, leadingIcon = { Icon(Icons.Filled.Share, null) },
                                    onClick = { selMenu = false; shareFiles(context, selection.map { File(it.path) }) },
                                )
                                DropdownMenuItem(text = { Text("Select all") }, onClick = { selMenu = false; selected = entries.map { it.path }.toSet() })
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                )
                Breadcrumbs(place, path, onNavigate)
            }
        },
        floatingActionButton = {
            if (!readOnly && !selecting && clip == null && result?.isSuccess == true) {
                ExtendedFloatingActionButton(
                    onClick = { dialog = Dialog.NewFolder },
                    icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Folder") },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                )
            }
        },
        bottomBar = {
            clip?.let { c ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp) {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${if (c.move) "Move" else "Copy"} ${c.entries.size} item${if (c.entries.size == 1) "" else "s"}", style = MaterialTheme.typography.titleSmall)
                            Text("from ${c.place.title}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        TextButton(onClick = { vm.setClip(null) }) { Text("Cancel") }
                        Button(enabled = !readOnly && result?.isSuccess == true, onClick = { vm.paste(place, path) }) { Text("Paste here") }
                    }
                }
            }
        },
    ) { pad ->
        val r = result
        Box(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            when {
                r == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                r.isFailure -> CenterMessage("Couldn't open this folder:\n" + (r.exceptionOrNull()?.message ?: "unknown error")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { result = null; scope.launch { result = vm.list(place, path) } }) { Text("Retry") }
                        onEditServer?.let { TextButton(onClick = it) { Text("Edit server") } }
                    }
                }
                entries.isEmpty() -> CenterMessage(if (readOnly) "No shares found" else "This folder is empty")
                grid -> LazyVerticalGrid(
                    GridCells.Adaptive(108.dp), Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = pad.calculateBottomPadding() + 88.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(entries, key = { it.path }) { e ->
                        GridTile(vfs, e, e.path in selected,
                            onClick = { if (selecting) selected = selected.toggle(e.path) else open(e) },
                            onLongClick = { selected = selected.toggle(e.path) })
                    }
                }
                else -> LazyColumn(
                    Modifier.fillMaxSize(), state = rememberLazyListState(),
                    contentPadding = PaddingValues(bottom = pad.calculateBottomPadding() + 88.dp),
                ) {
                    items(entries, key = { it.path }) { e ->
                        Row_(vfs, e, readOnly, e.path in selected,
                            onClick = { if (selecting) selected = selected.toggle(e.path) else open(e) },
                            onLongClick = { selected = selected.toggle(e.path) })
                    }
                }
            }
        }
    }

    when (val d = dialog) {
        Dialog.NewFolder -> NameDialog("New folder", "", "Create", onDismiss = { dialog = null }) { name ->
            dialog = null
            scope.launch { vm.mkdir(place, path, name)?.let { onMessage(it) } }
        }
        is Dialog.Rename -> NameDialog("Rename", d.e.name, "Rename", onDismiss = { dialog = null }) { name ->
            dialog = null; selected = emptySet()
            scope.launch { vm.rename(place, d.e, name)?.let { onMessage(it) } }
        }
        is Dialog.Info -> InfoDialog(d.e, place.title) { dialog = null }
        is Dialog.Delete -> ConfirmDeleteDialog(d.entries, onDismiss = { dialog = null }) {
            dialog = null; selected = emptySet()
            vm.delete(place, d.entries)
        }
        null -> Unit
    }
}

private fun Set<String>.toggle(p: String) = if (p in this) this - p else this + p

/** Human name for the current folder (export paths on NFS are URL-encoded internally). */
fun folderTitle(place: Place, path: String): String {
    if (place is Place.Storage && path.trimEnd('/') == place.path.trimEnd('/')) return place.title
    if (place is Place.Server && path.trim('/').isEmpty()) return place.title
    val name = Paths.name(path)
    return if (place is Place.Server && Paths.parent(path) == "/") URLDecoder.decode(name, "UTF-8") else name
}

@Composable
private fun Breadcrumbs(place: Place, path: String, onNavigate: (String) -> Unit) {
    val base = if (place is Place.Storage) place.path.trimEnd('/') else ""
    val rel = path.trimEnd('/').removePrefix(base).trim('/')
    val parts = rel.split('/').filter { it.isNotEmpty() }
    val crumbs = buildList {
        add(place.title to (if (place is Place.Storage) place.path else "/"))
        var cur = base
        parts.forEachIndexed { i, p ->
            cur = "$cur/$p"
            add((if (place is Place.Server && i == 0) URLDecoder.decode(p, "UTF-8") else p) to cur)
        }
    }
    val state = rememberLazyListState()
    LaunchedEffect(crumbs.size) { state.scrollToItem((crumbs.size - 1).coerceAtLeast(0)) }
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        itemsIndexed(crumbs) { i, (label, p) ->
            val last = i == crumbs.lastIndex
            Text(
                label, maxLines = 1,
                style = MaterialTheme.typography.labelLarge,
                color = if (last) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !last) { onNavigate(p) }.padding(horizontal = 6.dp, vertical = 6.dp),
            )
            if (!last) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Row_(vfs: Vfs, e: VfsEntry, shareLevel: Boolean, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val kind = FileTypes.kind(e.name, e.isDir)
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() })
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Preview(vfs, e, kind, 46.dp)
            if (selected) Box(
                Modifier.align(Alignment.BottomEnd).size(18.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Check, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onPrimary) }
        }
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text(if (shareLevel) URLDecoder.decode(e.name, "UTF-8") else e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            val sub = when {
                shareLevel -> "Share"
                e.isDir -> date(e.modified)
                else -> size(context, e.size) + (date(e.modified).takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "")
            }
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridTile(vfs: Vfs, e: VfsEntry, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val kind = FileTypes.kind(e.name, e.isDir)
    Column(
        Modifier.clip(RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() }),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            if (FileTypes.isMedia(kind)) MediaThumb(vfs, e, kind, Modifier.fillMaxSize())
            else FileIcon(kind, e.name, 56.dp)
        }
        Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
    }
}

/** Icon or thumbnail at a fixed size (list rows). */
@Composable
private fun Preview(vfs: Vfs, e: VfsEntry, kind: FileKind, size: Dp) {
    if (FileTypes.isMedia(kind)) MediaThumb(vfs, e, kind, Modifier.size(size).clip(RoundedCornerShape(10.dp)))
    else FileIcon(kind, e.name, size)
}

@Composable
fun MediaThumb(vfs: Vfs, e: VfsEntry, kind: FileKind, modifier: Modifier) {
    val context = LocalContext.current
    var bmp by remember(e.path, e.modified) { mutableStateOf<Bitmap?>(Thumbs.cached(vfs, e)) }
    LaunchedEffect(e.path, e.modified) { if (bmp == null) bmp = Thumbs.load(context, vfs, e, kind) }
    Box(modifier.background(kindColor(kind).copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) {
            val img = remember(b) { b.asImageBitmap() }
            Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            FileIcon(kind, e.name, 32.dp)
        }
        if (kind == FileKind.Video) Box(
            Modifier.align(Alignment.Center).size(26.dp).background(Color(0x99000000), CircleShape), contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp), tint = Color.White) }
        if (kind == FileKind.Gif) Text("GIF", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomStart).padding(3.dp).background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp))
    }
}


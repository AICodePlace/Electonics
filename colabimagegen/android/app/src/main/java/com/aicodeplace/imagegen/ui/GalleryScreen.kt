package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FolderDelete
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.aicodeplace.imagegen.AppViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(vm: AppViewModel) {
    val c = vm.client ?: return
    val items = vm.gallery
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf(false) }
    // album dialogs: "add" (put the picked items in one), "new", "rename", "delete"
    var albumDlg by remember { mutableStateOf<String?>(null) }
    var albumName by remember { mutableStateOf("") }
    val album = vm.galleryAlbum
    val current = vm.albums.firstOrNull { it.id == album }
    fun stop() { selecting = false; picked = emptySet() }
    if (selecting) androidx.activity.compose.BackHandler { stop() }
    PullToRefreshBox(vm.galleryLoading, { vm.refreshGallery() },
        Modifier.fillMaxSize()) {
        if (items.isEmpty() && !vm.galleryLoading) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(if (vm.galleryQuery.isNotBlank()) "Nothing matches." else if (album == "none") "Everything is in an album." else if (album == "today") "Nothing made today yet." else if (album == "yesterday") "Nothing made yesterday." else if (album.isNotEmpty()) "This album is empty: long-press pictures in All albums, then tap Album." else when (vm.galleryKind) { "image" -> "No photos yet."; "video" -> "No videos yet."; "fav" -> "No favourites yet: tap ♥ on a picture."; else -> "No images yet." } + " Pull down to refresh.", textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LazyVerticalGrid(
            GridCells.Adaptive(110.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("all" to "All", "image" to "Photos", "video" to "Videos", "fav" to "♥").forEach { (k, l) ->
                        FilterChip(vm.galleryKind == k, { stop(); vm.setGalleryKindTo(k) }, label = { Text(l) })
                    }
                    FilterChip(vm.gallerySort == "best", { vm.setGallerySortTo(if (vm.gallerySort == "best") "new" else "best") },
                        label = { Text("★ Best") })
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val opts = listOf("", "today", "yesterday", "none") + vm.albums.map { it.id }
                    Picker("Album", album, opts, Modifier.weight(1f), text = { id ->
                        when (id) { "" -> "All albums"; "today" -> "Today (all albums)"; "yesterday" -> "Yesterday (all albums)"; "none" -> "Not in an album"
                            else -> vm.albums.firstOrNull { it.id == id }?.let { "${it.name} (${it.count})" } ?: "…" }
                    }) { stop(); vm.setGalleryAlbumTo(it) }
                    if (current != null && !selecting) {
                        IconButton({ vm.downloadAlbum(current.id, current.name) }, enabled = !vm.actionBusy && current.count > 0) {
                            Icon(Icons.Outlined.Download, "Download album (zip)") }
                        IconButton({ albumName = current.name; albumDlg = "rename" }) { Icon(Icons.Outlined.DriveFileRenameOutline, "Rename album") }
                        IconButton({ albumDlg = "delete" }) { Icon(Icons.Outlined.FolderDelete, "Delete album (keeps the pictures)") }
                    }
                    if (!selecting) IconButton({ albumName = ""; albumDlg = "new" }) { Icon(Icons.Outlined.CreateNewFolder, "New album") }
                    if (!selecting) IconButton({ vm.sortIntoAlbums() }, enabled = vm.autoSort != "busy") {
                        Icon(Icons.Outlined.AutoAwesome, "Sort today's and yesterday's pictures into albums") }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                androidx.compose.material3.OutlinedTextField(vm.galleryQuery, vm::setGalleryQueryTo,
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp), singleLine = true,
                    placeholder = { Text("Search prompts… (e.g. beach sunset)") },
                    leadingIcon = { Icon(androidx.compose.material.icons.Icons.Outlined.Search, null) })
            }
            if (items.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (selecting) "${picked.size} selected" else "${vm.galleryTotal} " + when (vm.galleryKind) { "image" -> "photos"; "video" -> "videos"; "fav" -> "favourites"; else -> "photos and videos" },
                            Modifier.weight(1f).padding(8.dp), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (selecting) {
                            val can = picked.isNotEmpty() && !vm.actionBusy
                            IconButton({ albumName = ""; albumDlg = "add" }, enabled = can) { Icon(Icons.Outlined.DriveFileMove, "Put in an album") }
                            if (current != null) IconButton({ vm.removeFromAlbum(album, picked.toList()); stop() }, enabled = can) {
                                Icon(Icons.Outlined.FolderOff, "Take out of this album")
                            }
                            IconButton({ confirm = true }, enabled = can) { Icon(Icons.Outlined.Delete, "Delete") }
                            IconButton({ stop() }) { Icon(Icons.Outlined.Close, "Done selecting") }
                        } else IconButton({ selecting = true }) { Icon(Icons.Outlined.Checklist, "Select (albums, delete)") }
                    }
                }
            }
            itemsIndexed(items, key = { _, it -> it.name }) { i, info ->
                if (i >= items.size - 12) LaunchedEffect(items.size) { vm.loadMoreGallery() }
                Box(contentAlignment = Alignment.Center) {
                    AsyncImage(
                        model = c.thumbUrl(info.name), imageLoader = vm.imageLoader, contentDescription = info.prompt,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .then(if (info.name in picked) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier)
                            .combinedClickable(
                                onClick = {
                                    if (selecting) picked = if (info.name in picked) picked - info.name else picked + info.name
                                    else vm.viewer = items.map { it.name } to i
                                },
                                onLongClick = { selecting = true; picked = picked + info.name },
                            ),
                    )
                    if (!selecting && info.name in vm.favs) Icon(Icons.Filled.Favorite, "Favourite", tint = Color(0xFFF43F5E),
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp))
                    val stars = vm.ratings[info.name] ?: info.rating
                    if (!selecting && stars > 0) Row(Modifier.align(Alignment.BottomStart).padding(5.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50)).padding(horizontal = 6.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Star, null, tint = Color(0xFFF5B301), modifier = Modifier.size(12.dp))
                        Text("$stars", color = Color.White, style = MaterialTheme.typography.labelSmall)
                    }
                    if (selecting) Icon(if (info.name in picked) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        null, tint = if (info.name in picked) MaterialTheme.colorScheme.primary else Color.White,
                        modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(24.dp)
                            .background(Color.Black.copy(alpha = 0.35f), CircleShape))
                    if (info.isVideo) {
                        Icon(Icons.Filled.PlayCircle, "Video", tint = Color.White.copy(alpha = 0.9f),
                            modifier = Modifier.size(36.dp))
                        info.seconds?.let {
                            Text("%.0f s".format(it), color = Color.White, style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 4.dp))
                        }
                    }
                }
            }
        }
    }
    vm.autoSort?.let { r ->
        AlertDialog(
            onDismissRequest = { if (r != "busy") vm.autoSort = null },
            title = { Text("Sort into albums") },
            confirmButton = { TextButton({ vm.autoSort = null }, enabled = r != "busy") { Text("Done") } },
            dismissButton = { if (r is com.aicodeplace.imagegen.core.SortResult && r.days > 0) TextButton({ vm.sortIntoAlbums(0) }) { Text("Whole gallery") } },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (r) {
                        "busy" -> Text("Sorting…")
                        is String -> Text(r, color = MaterialTheme.colorScheme.error)
                        is com.aicodeplace.imagegen.core.SortResult -> {
                            val added = r.added
                            Text("${r.checked} pictures ${if (r.days > 0) "from today and yesterday" else "in the gallery"} checked against your rules.", style = MaterialTheme.typography.bodySmall)
                            if (added.isEmpty()) Text("No picture matched a rule.")
                            added.entries.sortedByDescending { it.value }.forEach { (k, n) ->
                                Row(Modifier.fillMaxWidth()) {
                                    Text(k, Modifier.weight(1f))
                                    Text(if (n > 0) "+$n" else "nothing new", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                                }
                            }
                            r.moved.forEach { (k, n) -> Text("$n taken out of $k", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            },
        )
    }
    when (albumDlg) {
        "add" -> {
            val others = vm.albums.filter { it.id != album }
            fun makeNew() { if (albumName.isNotBlank()) { albumDlg = null; vm.createAlbum(albumName.trim(), picked.toList()); stop() } }
            AlertDialog(
                onDismissRequest = { albumDlg = null },
                title = { Text("Put ${picked.size} item${if (picked.size == 1) "" else "s"} in an album") },
                text = {
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        others.forEach { a ->
                            OutlinedButton({ albumDlg = null; vm.addToAlbum(a.id, picked.toList()); stop() }, Modifier.fillMaxWidth()) {
                                Text("${a.name} (${a.count})")
                            }
                        }
                        OutlinedTextField(albumName, { albumName = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(if (others.isEmpty()) "New album" else "Or a new album") },
                            placeholder = { Text("e.g. Kate, Beach, Best of") })
                    }
                },
                confirmButton = { TextButton(::makeNew, enabled = albumName.isNotBlank()) { Text("New album") } },
                dismissButton = { TextButton({ albumDlg = null }) { Text("Cancel") } },
            )
        }
        "new", "rename" -> {
            val isNew = albumDlg == "new"
            AlertDialog(
                onDismissRequest = { albumDlg = null },
                title = { Text(if (isNew) "New album" else "Rename album") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(albumName, { albumName = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") })
                        if (isNew) Text("Then long-press pictures, tap the album button and pick it.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                confirmButton = { TextButton({
                    albumDlg = null
                    if (isNew) vm.createAlbum(albumName.trim(), open = true) else vm.renameAlbum(album, albumName.trim())
                }, enabled = albumName.isNotBlank()) { Text(if (isNew) "Make" else "Rename") } },
                dismissButton = { TextButton({ albumDlg = null }) { Text("Cancel") } },
            )
        }
        "delete" -> if (current != null) AlertDialog(
            onDismissRequest = { albumDlg = null },
            title = { Text("Delete the album \"${current.name}\"?") },
            text = { Text("Only the album goes: its ${current.count} pictures and videos stay in the gallery.") },
            confirmButton = { TextButton({ albumDlg = null; vm.deleteAlbum(album) }) { Text("Delete album") } },
            dismissButton = { TextButton({ albumDlg = null }) { Text("Cancel") } },
        )
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Delete ${picked.size} item${if (picked.size == 1) "" else "s"}?") },
        text = { Text("They are removed from your server for good.") },
        confirmButton = { TextButton({ confirm = false; vm.deleteImages(picked.toList()); stop() }) { Text("Delete") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
    )
}

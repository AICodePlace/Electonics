package com.aicodeplace.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aicodeplace.gallery.data.MediaItem
import com.aicodeplace.gallery.data.MediaKind
import com.aicodeplace.gallery.data.rememberMediaEditor
import com.aicodeplace.gallery.ui.AlbumsScreen
import com.aicodeplace.gallery.ui.ConfirmDeleteDialog
import com.aicodeplace.gallery.ui.DuplicatesScreen
import com.aicodeplace.gallery.ui.GalleryTheme
import com.aicodeplace.gallery.ui.InfoDialog
import com.aicodeplace.gallery.ui.ItemActionsSheet
import com.aicodeplace.gallery.ui.MediaGrid
import com.aicodeplace.gallery.ui.RenameDialog
import com.aicodeplace.gallery.ui.ViewerScreen
import com.aicodeplace.gallery.ui.buildGridModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { GalleryTheme { GalleryApp() } }
    }
}

private val fullPermissions = when {
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    Build.VERSION.SDK_INT >= 29 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    // Android 9 and older also need write access to delete and rename.
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
}
private val requestPermissions =
    if (Build.VERSION.SDK_INT >= 34) fullPermissions + Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED else fullPermissions

private enum class Access { None, Partial, Full }

private fun currentAccess(ctx: Context): Access {
    fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    return when {
        fullPermissions.all(::has) -> Access.Full
        Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.Partial
        else -> Access.None
    }
}

private data class OpenAlbum(val id: Long, val name: String)
private data class OpenViewer(val albumId: Long?, val index: Int)
private data class DupScope(val label: String, val items: List<MediaItem>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GalleryApp(vm: GalleryViewModel = viewModel()) {
    val ctx = LocalContext.current
    var access by remember { mutableStateOf(currentAccess(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = currentAccess(ctx)
        if (access != Access.None) vm.refresh()
    }
    LaunchedEffect(Unit) {
        if (access == Access.None) launcher.launch(requestPermissions) else vm.refresh()
    }

    if (access == Access.None) {
        Column(
            Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Welcome to Gallery", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Allow access to your photos and videos to get started.", textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
            )
            Button(onClick = { launcher.launch(requestPermissions) }, modifier = Modifier.padding(top = 20.dp)) {
                Text("Allow access")
            }
        }
        return
    }

    val snapshot by vm.state.collectAsStateWithLifecycle()
    val editor = rememberMediaEditor()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    fun message(text: String) { scope.launch { snackbar.showSnackbar(text) } }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var columns by rememberSaveable { mutableIntStateOf(4) }
    var album by remember { mutableStateOf<OpenAlbum?>(null) }
    var viewer by remember { mutableStateOf<OpenViewer?>(null) }
    var dupScope by remember { mutableStateOf<DupScope?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    // Long-press flow
    var sheetItem by remember { mutableStateOf<MediaItem?>(null) }
    var infoItem by remember { mutableStateOf<MediaItem?>(null) }
    var renameItem by remember { mutableStateOf<MediaItem?>(null) }
    var deleteItem by remember { mutableStateOf<MediaItem?>(null) }

    val allState = rememberLazyGridState()
    val albumsState = rememberLazyGridState()
    val albumGridStates = remember { HashMap<Long, LazyGridState>() }

    // Type filters (Photos / GIFs / Videos), shared by the Photos tab and every folder; kept across restarts.
    var showPhotos by rememberSaveable { mutableStateOf(true) }
    var showGifs by rememberSaveable { mutableStateOf(true) }
    var showVideos by rememberSaveable { mutableStateOf(true) }
    val filtering = !(showPhotos && showGifs && showVideos)

    val allItems = snapshot?.items.orEmpty()
    val items: List<MediaItem> = remember(allItems, showPhotos, showGifs, showVideos) {
        if (!filtering) allItems else allItems.filter {
            when (it.kind) {
                MediaKind.Photo -> showPhotos
                MediaKind.Gif -> showGifs
                MediaKind.Video -> showVideos
            }
        }
    }
    val albumItems: List<MediaItem> = remember(items, album) {
        album?.let { a -> items.filter { it.bucketId == a.id } } ?: emptyList()
    }
    val allModel = remember(items) { buildGridModel(items) }
    val albumModel = remember(albumItems) { buildGridModel(albumItems) }
    val onGrid = tab == 0 || album != null
    val rebuild by vm.rebuild.collectAsStateWithLifecycle()
    // Same thumbnail size the grid asks for, so a rebuild fills exactly what the grid will show.
    val screenPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    val thumbPx = ((screenPx / columns + 63) / 64 * 64).coerceIn(128, 512)
    val visibleItems = if (album != null) albumItems else items

    fun openItem(item: MediaItem) {
        val a = album
        val idx = (if (a != null) albumItems else items).indexOfFirst { it.id == item.id }
        if (idx >= 0) viewer = OpenViewer(a?.id, idx)
    }
    fun delete(item: MediaItem) = scope.launch { if (editor.delete(listOf(item))) message("Deleted ${item.name}") }

    BackHandler(enabled = album != null && viewer == null && dupScope == null) { album = null }

    dupScope?.let { d ->
        DuplicatesScreen(d.label, d.items, editor, onClose = { dupScope = null }, onMessage = ::message)
        return
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                Column(Modifier.fillMaxWidth()) {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    album?.name ?: if (tab == 0) "Photos" else "Albums",
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                if (snapshot?.complete == true) {
                                    val sub = if (onGrid) {
                                        "%,d items".format(visibleItems.size) + if (filtering) " · filtered" else ""
                                    } else {
                                        "%,d folders".format(snapshot?.albums?.size ?: 0)
                                    }
                                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        },
                        navigationIcon = {
                            if (album != null) IconButton(onClick = { album = null }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                            }
                        },
                        actions = {
                            Box {
                                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "More") }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    album?.let { a ->
                                        DropdownMenuItem(
                                            text = { Text("Find duplicates in this folder") },
                                            onClick = { menuOpen = false; dupScope = DupScope(a.name, albumItems) },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Find duplicates everywhere") },
                                        onClick = { menuOpen = false; dupScope = DupScope("All folders", items) },
                                    )
                                    if (onGrid) DropdownMenuItem(
                                        text = { Text("Rebuild thumbnails") },
                                        onClick = {
                                            menuOpen = false
                                            vm.rebuildThumbnails(album?.name ?: "All photos", visibleItems, thumbPx)
                                        },
                                    )
                                    DropdownMenuItem(text = { Text("Refresh") }, onClick = { menuOpen = false; vm.refresh() })
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    )
                    if (onGrid) {
                        FilterRow(
                            showPhotos, showGifs, showVideos, columns,
                            onPhotos = { showPhotos = !showPhotos },
                            onGifs = { showGifs = !showGifs },
                            onVideos = { showVideos = !showVideos },
                            onColumns = { columns = if (columns >= 6) 2 else columns + 1 },
                        )
                    }
                }
            },
            bottomBar = {
                if (album == null) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    val itemColors = NavigationBarItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    NavigationBarItem(
                        selected = tab == 0, onClick = { tab = 0 }, colors = itemColors,
                        icon = { Icon(Icons.Filled.Home, null) }, label = { Text("Photos") },
                    )
                    NavigationBarItem(
                        selected = tab == 1, onClick = { tab = 1 }, colors = itemColors,
                        icon = { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Albums") },
                    )
                }
            },
        ) { pad ->
          Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
                if (access == Access.Partial) {
                    TextButton(onClick = { launcher.launch(requestPermissions) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text("Showing only selected photos · Allow all")
                    }
                }
                val bottom = PaddingValues(bottom = pad.calculateBottomPadding())
                val a = album
                when {
                    snapshot == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    onGrid && visibleItems.isEmpty() && snapshot?.complete == true -> EmptyMessage(
                        when {
                            filtering -> "Nothing matches the selected types"
                            a != null -> "This folder is empty"
                            else -> "No photos or videos found"
                        },
                    )
                    a != null -> MediaGrid(
                        albumItems, albumModel, columns, albumGridStates.getOrPut(a.id) { LazyGridState() },
                        onOpen = { viewer = OpenViewer(a.id, it) }, onLongPress = { sheetItem = it },
                        contentPadding = bottom,
                    )
                    tab == 0 -> MediaGrid(
                        items, allModel, columns, allState,
                        onOpen = { viewer = OpenViewer(null, it) }, onLongPress = { sheetItem = it },
                        contentPadding = bottom,
                    )
                    snapshot?.complete != true -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    else -> AlbumsScreen(snapshot?.albums.orEmpty(), albumsState, bottom) { album = OpenAlbum(it.id, it.name) }
                }
            }
            rebuild?.let { r ->
                RebuildCard(
                    r, onCancel = vm::cancelRebuild, onDismiss = vm::dismissRebuild,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(start = 12.dp, end = 12.dp, bottom = pad.calculateBottomPadding() + 12.dp),
                )
            }
          }
        }

        // The viewer is drawn over the grid, so the grid keeps its scroll position and thumbnails.
        viewer?.let { v ->
            val list = if (v.albumId == null) items else albumItems
            if (list.isEmpty()) { viewer = null; return@let }
            ViewerScreen(list, v.index) { last ->
                viewer = null
                val state = if (v.albumId == null) allState else albumGridStates[v.albumId]
                val model = if (v.albumId == null) allModel else albumModel
                val target = model.gridIndexOfItem.getOrNull(last)
                if (state != null && target != null) {
                    val visible = state.layoutInfo.visibleItemsInfo
                    if (visible.isNotEmpty() && (target < visible.first().index || target > visible.last().index)) {
                        state.requestScrollToItem(target)
                    }
                }
            }
        }
    }

    sheetItem?.let { item ->
        ItemActionsSheet(
            item,
            onDismiss = { sheetItem = null },
            onOpen = { openItem(item) },
            onInfo = { infoItem = item },
            onRename = { renameItem = item },
            // Android 11+ shows its own confirmation dialog; older versions get ours.
            onDelete = { if (Build.VERSION.SDK_INT >= 30) delete(item) else deleteItem = item },
        )
    }
    infoItem?.let { InfoDialog(it) { infoItem = null } }
    renameItem?.let { item ->
        RenameDialog(item, onDismiss = { renameItem = null }) { newName ->
            renameItem = null
            scope.launch { if (editor.rename(item, newName)) message("Renamed to $newName") else message("Rename was cancelled or failed") }
        }
    }
    deleteItem?.let { item ->
        ConfirmDeleteDialog(1, onDismiss = { deleteItem = null }) { deleteItem = null; delete(item) }
    }
}

/** Type filters and the column switch, on their own row under the title so nothing gets squeezed. */
@Composable
private fun FilterRow(
    photos: Boolean, gifs: Boolean, videos: Boolean, columns: Int,
    onPhotos: () -> Unit, onGifs: () -> Unit, onVideos: () -> Unit, onColumns: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TypeChip("Photos", photos, onPhotos)
        TypeChip("GIFs", gifs, onGifs)
        TypeChip("Videos", videos, onVideos)
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onColumns, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("$columns cols") }
    }
}

@Composable
private fun TypeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) { { Icon(Icons.Filled.Check, null, Modifier.size(16.dp)) } } else null,
        shape = RoundedCornerShape(10.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    )
}

@Composable
private fun EmptyMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Floating progress card for "Rebuild thumbnails": live count while running, a summary when done. */
@Composable
private fun RebuildCard(r: RebuildState, onCancel: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    if (r.finished) {
        LaunchedEffect(r) { delay(6000); onDismiss() }
    }
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (r.finished) {
                    Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (r.finished) "Thumbnails rebuilt" else "Rebuilding thumbnails…",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    val detail = buildString {
                        append(r.label).append(" · ")
                        append("%,d of %,d".format(r.done, r.total))
                        if (!r.finished && r.total > 0) append(" (").append(r.done * 100 / r.total).append("%)")
                        if (r.failed > 0) append(" · %,d could not be made".format(r.failed))
                    }
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = if (r.finished) onDismiss else onCancel) { Text(if (r.finished) "OK" else "Cancel") }
            }
            if (!r.finished) {
                LinearProgressIndicator(
                    progress = { if (r.total == 0) 0f else r.done.toFloat() / r.total },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp, end = 8.dp)
                        .height(6.dp).clip(RoundedCornerShape(3.dp)),
                )
            }
        }
    }
}

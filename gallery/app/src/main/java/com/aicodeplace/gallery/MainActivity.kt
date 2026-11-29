package com.aicodeplace.gallery

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.unit.sp
import com.aicodeplace.gallery.data.MediaKind
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aicodeplace.gallery.data.MediaItem
import com.aicodeplace.gallery.ui.AlbumsScreen
import com.aicodeplace.gallery.ui.MediaGrid
import com.aicodeplace.gallery.ui.ViewerScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { GalleryTheme { GalleryApp() } }
    }
}

@Composable
private fun GalleryTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme(primary = Color(0xFF2DD4BF))
        else -> lightColorScheme(primary = Color(0xFF0F766E))
    }
    MaterialTheme(colorScheme = scheme) { Surface(Modifier.fillMaxSize(), content = content) }
}

private val fullPermissions = when {
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}
private val requestPermissions =
    if (Build.VERSION.SDK_INT >= 34) fullPermissions + Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED else fullPermissions

private enum class Access { None, Partial, Full }

private fun currentAccess(ctx: android.content.Context): Access {
    fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    return when {
        fullPermissions.all(::has) -> Access.Full
        Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.Partial
        else -> Access.None
    }
}

private data class OpenAlbum(val id: Long, val name: String)
private data class OpenViewer(val albumId: Long?, val index: Int)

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
            Text("Gallery needs access to your photos and videos.", textAlign = TextAlign.Center)
            Button(onClick = { launcher.launch(requestPermissions) }, modifier = Modifier.padding(top = 16.dp)) {
                Text("Allow access")
            }
        }
        return
    }

    val snapshot by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var columns by rememberSaveable { mutableIntStateOf(4) }
    var album by remember { mutableStateOf<OpenAlbum?>(null) }
    var viewer by remember { mutableStateOf<OpenViewer?>(null) }
    val allState = rememberLazyGridState()
    val albumsState = rememberLazyGridState()
    val albumGridStates = remember { HashMap<Long, LazyGridState>() }

    // Type filters (IMG / GIF / VID), shared by the Photos tab and every folder; kept across restarts.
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

    BackHandler(enabled = album != null && viewer == null) { album = null }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                album?.name ?: if (tab == 0) "Photos" else "Albums",
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            val n = if (album != null) albumItems.size else items.size
                            if (snapshot?.complete == true && (tab == 0 || album != null)) {
                                Text(
                                    "%,d items".format(n) + if (filtering) " (filtered)" else "",
                                    style = MaterialTheme.typography.bodySmall, maxLines = 1,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        if (album != null) IconButton(onClick = { album = null }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                        }
                    },
                    actions = {
                        if (tab == 0 || album != null) {
                            KindToggle(MediaKind.Photo.label, showPhotos) { showPhotos = !showPhotos }
                            KindToggle(MediaKind.Gif.label, showGifs) { showGifs = !showGifs }
                            KindToggle(MediaKind.Video.label, showVideos) { showVideos = !showVideos }
                            TextButton(
                                onClick = { columns = if (columns >= 6) 2 else columns + 1 },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                            ) {
                                Text("$columns cols")
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (album == null) NavigationBar {
                    NavigationBarItem(
                        selected = tab == 0, onClick = { tab = 0 },
                        icon = { Icon(Icons.Filled.Home, null) }, label = { Text("Photos") },
                    )
                    NavigationBarItem(
                        selected = tab == 1, onClick = { tab = 1 },
                        icon = { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Albums") },
                    )
                }
            },
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
                if (access == Access.Partial) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                        TextButton(onClick = { launcher.launch(requestPermissions) }) {
                            Text("Showing only selected photos · Allow all")
                        }
                    }
                }
                val bottom = PaddingValues(bottom = pad.calculateBottomPadding())
                when {
                    snapshot == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    album != null && albumItems.isEmpty() && snapshot?.complete == true ->
                        EmptyMessage(if (filtering) "Nothing here matches IMG / GIF / VID" else "This folder is empty")
                    album != null -> {
                        val a = album!!
                        MediaGrid(
                            albumItems, columns, albumGridStates.getOrPut(a.id) { LazyGridState() },
                            onOpen = { viewer = OpenViewer(a.id, it) }, contentPadding = bottom,
                        )
                    }
                    tab == 0 -> if (items.isEmpty() && snapshot?.complete == true) {
                        EmptyMessage(if (filtering) "Nothing matches IMG / GIF / VID" else "No photos or videos found")
                    } else {
                        MediaGrid(items, columns, allState, onOpen = { viewer = OpenViewer(null, it) }, contentPadding = bottom)
                    }
                    else -> if (snapshot?.complete != true) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else {
                        AlbumsScreen(snapshot!!.albums, albumsState, bottom) { album = OpenAlbum(it.id, it.name) }
                    }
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
                state?.let { s ->
                    val visible = s.layoutInfo.visibleItemsInfo
                    if (visible.isNotEmpty() && (last < visible.first().index || last > visible.last().index)) {
                        s.requestScrollToItem(last)
                    }
                }
            }
        }
    }
}

/** Small on/off pill for the top bar: filled when the type is shown, outlined when hidden. */
@Composable
private fun KindToggle(label: String, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        border = BorderStroke(1.dp, if (on) colors.primary else colors.outline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (on) colors.primary else Color.Transparent,
            contentColor = if (on) colors.onPrimary else colors.onSurfaceVariant,
        ),
        modifier = Modifier.padding(horizontal = 2.dp).height(32.dp).widthIn(min = 40.dp),
    ) {
        Text(label, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun EmptyMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center)
    }
}

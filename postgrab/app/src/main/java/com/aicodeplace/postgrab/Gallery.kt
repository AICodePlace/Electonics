package com.aicodeplace.postgrab

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class GalleryItem(val uri: Uri, val name: String, val user: String, val video: Boolean)

data class GalleryUser(val user: String, val items: List<GalleryItem>) {
    /** The newest picture, or the newest video's frame if there are no pictures. */
    val cover get() = items.firstOrNull { !it.video } ?: items.first()
}

/** Everything in Download/PostGrab/<user>/, newest first (file names start with the post's date). */
object GalleryStore {
    fun load(context: Context): List<GalleryUser> {
        val items = mutableListOf<GalleryItem>()
        for ((collection, video) in listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI to false,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to true,
        )) {
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("Download/PostGrab/%"), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    // ".../PostGrab/<user>/" or ".../PostGrab/r/<community>/" → "u/<user>" or "r/<community>"
                    val rel = c.getString(2).trimEnd('/').substringAfter("PostGrab/")
                    val user = if (rel.startsWith("r/")) rel else "u/$rel"
                    items += GalleryItem(ContentUris.withAppendedId(collection, c.getLong(0)), c.getString(1), user, video)
                }
            }
        }
        return items.groupBy { it.user.lowercase() }
            .map { (_, list) -> GalleryUser(list.first().user, list.sortedByDescending { it.name }) }
            .sortedByDescending { it.items.first().name }
    }
}

private val thumbs = object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

@Composable
private fun Thumb(item: GalleryItem, modifier: Modifier) {
    val context = LocalContext.current
    val bitmap by produceState(thumbs.get(item.uri.toString()), item.uri) {
        if (value == null) value = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(item.uri, Size(400, 400), null) }.getOrNull()
                ?.also { thumbs.put(item.uri.toString(), it) }
        }
    }
    Box(modifier.background(Color(0xFF1F2937))) {
        bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (item.video) Text("▶", color = Color.White, fontSize = 22.sp,
            modifier = Modifier.align(Alignment.Center).background(Color(0x66000000), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp))
    }
}

/** The Gallery tab: a card per user; tap one for all of that user's media; tap a file to view it. */
@Composable
fun GalleryTab(refreshKey: Any) {
    val context = LocalContext.current
    var openUser by remember { mutableStateOf<String?>(null) }
    var viewer by remember { mutableStateOf<Int?>(null) }
    val users by produceState<List<GalleryUser>?>(null, refreshKey, openUser) {
        value = withContext(Dispatchers.IO) { GalleryStore.load(context) }
    }
    val list = users ?: run { Text("Loading…", Modifier.padding(16.dp)); return }
    val user = list.firstOrNull { it.user == openUser }

    when {
        user != null && viewer != null -> {
            BackHandler { viewer = null }
            Viewer(user.items, viewer!!)
        }
        user != null -> {
            BackHandler { openUser = null }
            Column {
                Text("‹  ${user.user} · ${user.items.size} files", fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
                    modifier = Modifier.fillMaxWidth().clickable { openUser = null }.padding(16.dp))
                LazyVerticalGrid(GridCells.Adaptive(110.dp), horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    itemsIndexed(user.items, key = { _, it -> it.uri.toString() }) { i, item ->
                        Thumb(item, Modifier.aspectRatio(1f).clickable { viewer = i })
                    }
                }
            }
        }
        list.isEmpty() -> Text("Nothing downloaded yet. Download a user and their pictures and videos show up here.",
            Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> LazyVerticalGrid(GridCells.Adaptive(160.dp), Modifier.padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.user }) { u ->
                Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { openUser = u.user }) {
                    Thumb(u.cover, Modifier.fillMaxWidth().aspectRatio(1f))
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)) {
                        Text(u.user, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val v = u.items.count { it.video }
                        Text("${u.items.size - v} photos · $v videos", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Full screen, swipe between files: pictures zoom with two fingers (double-tap resets), videos play. */
@Composable
private fun Viewer(items: List<GalleryItem>, start: Int) {
    val pager = rememberPagerState(initialPage = start) { items.size }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { items[it].uri.toString() }) { page ->
            val item = items[page]
            if (item.video) {
                if (page == pager.currentPage) VideoPage(item.uri) else Thumb(item, Modifier.fillMaxSize())
            } else PhotoPage(item.uri)
        }
        Text("${pager.currentPage + 1} / ${items.size}", color = Color.White, fontSize = 13.sp,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp).background(Color(0x66000000), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

@Composable
private fun PhotoPage(uri: Uri) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                    // Big enough for the screen and some zoom, small enough for memory.
                    val max = 2560
                    val s = info.size
                    if (s.width > max || s.height > max) {
                        val k = max.toFloat() / maxOf(s.width, s.height)
                        decoder.setTargetSize((s.width * k).toInt(), (s.height * k).toInt())
                    }
                }
            }.getOrNull()
        }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scale = if (scale > 1f) 1f else 2.5f; offset = Offset.Zero }) }
            .pointerInput(Unit) {
                // Two fingers zoom; one finger pans only when zoomed in, otherwise it swipes to the next file.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 6f)
                            offset = if (scale == 1f) Offset.Zero else offset + event.calculatePan()
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        bitmap?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
            }, contentScale = ContentScale.Fit)
        } ?: Text("Loading…", color = Color.Gray)
    }
}

@Composable
private fun VideoPage(uri: Uri) {
    AndroidView(
        factory = { ctx ->
            VideoView(ctx).apply {
                val controls = MediaController(ctx)
                controls.setAnchorView(this)
                setMediaController(controls)
                setOnPreparedListener { it.isLooping = true; start() }
                setVideoURI(uri)
            }
        },
        onRelease = { it.stopPlayback() },
        modifier = Modifier.fillMaxSize(),
    )
}

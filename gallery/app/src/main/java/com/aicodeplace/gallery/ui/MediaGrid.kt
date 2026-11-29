package com.aicodeplace.gallery.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.gallery.data.MediaItem
import com.aicodeplace.gallery.data.MediaKind
import com.aicodeplace.gallery.thumbs.Thumbs
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val PlaceholderColor = Color(0xFF2A2F33)

@Composable
fun MediaGrid(
    items: List<MediaItem>,
    columns: Int,
    state: LazyGridState,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val cellPx = with(density) { (maxWidth / columns).roundToPx() }
        // Round up to a 64 px step so the cache is reused across small layout changes.
        val thumbPx = ((cellPx + 63) / 64 * 64).coerceIn(128, 512)

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = state,
            contentPadding = contentPadding,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(items.size, key = { items[it].id }, contentType = { 0 }) { i ->
                val item = items[i]
                Thumbnail(item, thumbPx, Modifier.aspectRatio(1f).clickable { onOpen(i) })
            }
        }
        Prefetcher(state, items, columns, thumbPx)
        FastScroller(state, items, Modifier.align(Alignment.TopEnd).padding(contentPadding))
    }
}

@Composable
fun Thumbnail(item: MediaItem, px: Int, modifier: Modifier = Modifier, crop: Boolean = true) {
    val resolver = LocalContext.current.contentResolver
    var bmp by remember(item.id) { mutableStateOf<Bitmap?>(Thumbs.cached(item.id, px)) }
    if (bmp == null) {
        LaunchedEffect(item.id, px) { bmp = Thumbs.load(resolver, item, px) }
    }
    Box(modifier.background(PlaceholderColor)) {
        bmp?.let { b ->
            val img = remember(b) { b.asImageBitmap() }
            Image(img, null, Modifier.fillMaxSize(), contentScale = if (crop) ContentScale.Crop else ContentScale.Fit)
        }
        if (item.kind == MediaKind.Gif) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            ) {
                Text("GIF", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (item.isVideo) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            ) {
                Text(
                    formatDuration(item.durationMs), color = Color.White, fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Icon(
                Icons.Filled.PlayArrow, null, tint = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(18.dp),
            )
        }
    }
}

/** Loads thumbnails for the next few screens (in scroll direction) and one screen back. */
@Composable
private fun Prefetcher(state: LazyGridState, items: List<MediaItem>, columns: Int, px: Int) {
    val resolver = LocalContext.current.contentResolver
    LaunchedEffect(state, items, px, columns) {
        var lastFirst = 0
        snapshotFlow {
            val v = state.layoutInfo.visibleItemsInfo
            if (v.isEmpty()) null else v.first().index to v.last().index
        }.distinctUntilChanged().collectLatest { range ->
            if (range == null || items.isEmpty()) return@collectLatest
            val (first, last) = range
            val down = first >= lastFirst
            lastFirst = first
            val screen = (last - first + 1).coerceAtLeast(columns)
            val ahead = screen * 3
            val (from, to) = if (down) (last + 1) to (last + ahead) else (first - ahead) to (first - 1)
            val slice = (from.coerceAtLeast(0)..to.coerceAtMost(items.lastIndex)).map { items[it] }
            Thumbs.prefetch(resolver, if (down) slice else slice.asReversed(), px)
        }
    }
}

/** Draggable scrollbar with a date bubble, so thousands of files can be crossed in one swipe. */
@Composable
private fun FastScroller(state: LazyGridState, items: List<MediaItem>, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val scrollFraction by remember {
        derivedStateOf {
            val info = state.layoutInfo
            val total = info.totalItemsCount
            val visible = info.visibleItemsInfo.size
            if (total <= visible || total == 0) 0f
            else (state.firstVisibleItemIndex.toFloat() / (total - visible)).coerceIn(0f, 1f)
        }
    }
    val show by remember { derivedStateOf { state.layoutInfo.totalItemsCount > 120 } }
    if (!show) return

    BoxWithConstraints(modifier.fillMaxHeight().width(120.dp)) {
        val thumbH = 52.dp
        val trackPx = with(density) { (maxHeight - thumbH).toPx() }.coerceAtLeast(1f)
        val fraction = if (dragging) dragFraction else scrollFraction
        val y = (fraction * trackPx).roundToInt()

        if (dragging && items.isNotEmpty()) {
            val idx = (fraction * (items.size - 1)).roundToInt().coerceIn(0, items.lastIndex)
            Box(
                Modifier.align(Alignment.TopEnd).offset { IntOffset(-with(density) { 44.dp.roundToPx() }, y) }
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(monthLabel(items[idx].dateMs), color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).offset { IntOffset(0, y) }
                .size(width = 36.dp, height = thumbH)
                .pointerInput(items.size) {
                    detectVerticalDragGestures(
                        onDragStart = { dragFraction = scrollFraction; dragging = true },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, dy ->
                        change.consume()
                        dragFraction = (dragFraction + dy / trackPx).coerceIn(0f, 1f)
                        val target = (dragFraction * (items.size - 1)).roundToInt()
                        scope.launch { state.scrollToItem(target) }
                    }
                },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier.padding(end = 2.dp).size(width = 8.dp, height = thumbH - 8.dp)
                    .background(
                        if (dragging) MaterialTheme.colorScheme.primary else Color(0xAAFFFFFF),
                        RoundedCornerShape(4.dp),
                    ),
            )
        }
    }
}

private val monthFmt = SimpleDateFormat("MMM yyyy", Locale.getDefault())
fun monthLabel(ms: Long): String = monthFmt.format(Date(ms))

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

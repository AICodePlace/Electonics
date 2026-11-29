package com.aicodeplace.gallery.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.gallery.data.MediaItem
import com.aicodeplace.gallery.data.MediaKind
import com.aicodeplace.gallery.thumbs.Thumbs
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val PlaceholderColor = Color(0x22FFFFFF)
private val CellShape = RoundedCornerShape(6.dp)
private val BadgeShape = RoundedCornerShape(6.dp)

/** Grid rows: a month header spanning the full width, or one media cell pointing into the item list. */
@Immutable
sealed interface GridEntry {
    data class Header(val monthKey: Int, val label: String, val count: Int) : GridEntry
    data class Cell(val index: Int) : GridEntry
}

@Immutable
class GridModel(val entries: List<GridEntry>, val gridIndexOfItem: IntArray)

/** One pass over the (newest-first) list; the calendar is only consulted when the month changes. */
fun buildGridModel(items: List<MediaItem>): GridModel {
    val cal = Calendar.getInstance()
    val keys = IntArray(items.size)
    var lo = Long.MAX_VALUE
    var hi = Long.MIN_VALUE
    var key = 0
    for (i in items.indices) {
        val t = items[i].dateMs
        if (t < lo || t >= hi) {
            cal.timeInMillis = t
            key = cal.get(Calendar.YEAR) * 12 + cal.get(Calendar.MONTH)
            cal.set(Calendar.DAY_OF_MONTH, 1); cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            lo = cal.timeInMillis
            cal.add(Calendar.MONTH, 1)
            hi = cal.timeInMillis
        }
        keys[i] = key
    }
    val entries = ArrayList<GridEntry>(items.size + 64)
    val gridIndex = IntArray(items.size)
    var i = 0
    val fmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
    while (i < items.size) {
        val k = keys[i]
        var j = i
        while (j < items.size && keys[j] == k) j++
        entries += GridEntry.Header(k, fmt.format(Date(items[i].dateMs)), j - i)
        for (x in i until j) { gridIndex[x] = entries.size; entries += GridEntry.Cell(x) }
        i = j
    }
    return GridModel(entries, gridIndex)
}

@Composable
fun MediaGrid(
    items: List<MediaItem>,
    model: GridModel,
    columns: Int,
    state: LazyGridState,
    onOpen: (Int) -> Unit,
    onLongPress: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val cellPx = with(density) { (maxWidth / columns).roundToPx() }
        // Round up to a 64 px step so the cache is reused across small layout changes.
        val thumbPx = ((cellPx + 63) / 64 * 64).coerceIn(128, 512)
        val entries = model.entries

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = state,
            contentPadding = PaddingValues(
                start = 3.dp, end = 3.dp, top = contentPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding() + 8.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(
                count = entries.size,
                key = { i ->
                    when (val e = entries[i]) {
                        is GridEntry.Header -> "h${e.monthKey}"
                        is GridEntry.Cell -> items[e.index].id
                    }
                },
                span = { i -> if (entries[i] is GridEntry.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                contentType = { i -> if (entries[i] is GridEntry.Header) 1 else 0 },
            ) { i ->
                when (val e = entries[i]) {
                    is GridEntry.Header -> MonthHeader(e)
                    is GridEntry.Cell -> {
                        val item = items[e.index]
                        GridCell(item, thumbPx, onClick = { onOpen(e.index) }, onLongClick = { onLongPress(item) })
                    }
                }
            }
        }
        Prefetcher(state, items, model, columns, thumbPx)
        FastScroller(state, items, model, Modifier.align(Alignment.TopEnd).padding(top = contentPadding.calculateTopPadding()))
    }
}

@Composable
private fun MonthHeader(h: GridEntry.Header) {
    Row(
        Modifier.fillMaxWidth().padding(start = 9.dp, end = 12.dp, top = 18.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(h.label, style = SectionHeaderStyle, color = MaterialTheme.colorScheme.onBackground)
        Text(
            "  %,d".format(h.count), fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridCell(item: MediaItem, px: Int, onClick: () -> Unit, onLongClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Thumbnail(
        item, px,
        Modifier.aspectRatio(1f).clip(CellShape).combinedClickable(
            onClick = onClick,
            onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() },
        ),
    )
}

@Composable
fun Thumbnail(item: MediaItem, px: Int, modifier: Modifier = Modifier, crop: Boolean = true, badges: Boolean = true) {
    val resolver = LocalContext.current.contentResolver
    val gen = Thumbs.generation
    val initial = remember(item.id, gen) { Thumbs.cached(item.id, px) }
    var bmp by remember(item.id, gen) { mutableStateOf<Bitmap?>(initial) }
    // Fade in only when the thumbnail had to be loaded; cached ones appear instantly.
    val alpha = remember(item.id, gen) { Animatable(if (initial != null) 1f else 0f) }
    // Always-present effect: it must outlive the moment the bitmap arrives, or the fade-in is cancelled
    // and the picture stays invisible (the old "thumbnail only shows after scrolling" bug).
    LaunchedEffect(item.id, px, gen) {
        if (bmp == null) {
            // Android sometimes fails a thumbnail while it is still generating it: retry a couple of times.
            for (attempt in 0 until 3) {
                bmp = Thumbs.load(resolver, item, px)
                if (bmp != null) break
                delay(400L * (attempt + 1))
            }
        }
        if (alpha.value < 1f) alpha.animateTo(1f, tween(160))
    }
    Box(modifier.background(if (crop) PlaceholderColor else Color.Transparent)) {
        bmp?.let { b ->
            val img = remember(b) { b.asImageBitmap() }
            Image(
                img, null, Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value },
                contentScale = if (crop) ContentScale.Crop else ContentScale.Fit,
            )
        }
        if (badges) when (item.kind) {
            MediaKind.Gif -> Badge("GIF", Modifier.align(Alignment.BottomStart))
            MediaKind.Video -> Row(Modifier.align(Alignment.BottomStart)) {
                Box(
                    Modifier.padding(5.dp).background(Color(0x99000000), BadgeShape)
                        .padding(start = 2.dp, end = 6.dp, top = 1.dp, bottom = 1.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(14.dp))
                        Text(formatDuration(item.durationMs), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            MediaKind.Photo -> Unit
        }
    }
}

@Composable
private fun Badge(text: String, modifier: Modifier) {
    Box(modifier.padding(5.dp).background(Color(0x99000000), BadgeShape).padding(horizontal = 6.dp, vertical = 1.dp)) {
        Text(text, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/** Loads thumbnails for the next few screens (in scroll direction). */
@Composable
private fun Prefetcher(state: LazyGridState, items: List<MediaItem>, model: GridModel, columns: Int, px: Int) {
    val resolver = LocalContext.current.contentResolver
    LaunchedEffect(state, model, px, columns) {
        var lastFirst = 0
        snapshotFlow {
            val v = state.layoutInfo.visibleItemsInfo
            if (v.isEmpty()) null else v.first().index to v.last().index
        }.distinctUntilChanged().collectLatest { range ->
            if (range == null || model.entries.isEmpty()) return@collectLatest
            val (first, last) = range
            val down = first >= lastFirst
            lastFirst = first
            val ahead = (last - first + 1).coerceAtLeast(columns) * 3
            val from = if (down) last + 1 else first - ahead
            val to = if (down) last + ahead else first - 1
            val slice = (from.coerceAtLeast(0)..to.coerceAtMost(model.entries.lastIndex))
                .mapNotNull { (model.entries[it] as? GridEntry.Cell)?.let { c -> items[c.index] } }
            Thumbs.prefetch(resolver, if (down) slice else slice.asReversed(), px)
        }
    }
}

/** Draggable scrollbar with a month bubble, so thousands of files can be crossed in one swipe. */
@Composable
private fun FastScroller(state: LazyGridState, items: List<MediaItem>, model: GridModel, modifier: Modifier) {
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
    val entries = model.entries

    BoxWithConstraints(modifier.fillMaxHeight().width(160.dp)) {
        val thumbH = 52.dp
        val trackPx = with(density) { (maxHeight - thumbH).toPx() }.coerceAtLeast(1f)
        val fraction = if (dragging) dragFraction else scrollFraction
        val y = (fraction * trackPx).roundToInt()

        if (dragging && entries.isNotEmpty()) {
            val gi = (fraction * (entries.size - 1)).roundToInt().coerceIn(0, entries.lastIndex)
            val label = when (val e = entries[gi]) {
                is GridEntry.Header -> e.label
                is GridEntry.Cell -> monthLabel(items[e.index].dateMs)
            }
            Box(
                Modifier.align(Alignment.TopEnd).offset { IntOffset(-with(density) { 44.dp.roundToPx() }, y) }
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Text(label, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).offset { IntOffset(0, y) }
                .size(width = 36.dp, height = thumbH)
                .pointerInput(entries.size) {
                    detectVerticalDragGestures(
                        onDragStart = { dragFraction = scrollFraction; dragging = true },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, dy ->
                        change.consume()
                        dragFraction = (dragFraction + dy / trackPx).coerceIn(0f, 1f)
                        val target = (dragFraction * (entries.size - 1)).roundToInt()
                        scope.launch { state.scrollToItem(target) }
                    }
                },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier.padding(end = 3.dp).size(width = if (dragging) 8.dp else 6.dp, height = thumbH - 8.dp)
                    .background(
                        if (dragging) MaterialTheme.colorScheme.primary else Color(0x99FFFFFF),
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

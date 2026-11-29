package com.aicodeplace.gallery.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.viewinterop.AndroidView
import com.aicodeplace.gallery.data.MediaKind
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.gallery.data.MediaItem
import com.aicodeplace.gallery.thumbs.Thumbs
import java.text.DateFormat
import java.util.Date
import kotlin.math.max

@Composable
fun ViewerScreen(items: List<MediaItem>, startIndex: Int, onClose: (Int) -> Unit) {
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))) { items.size }
    var chrome by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf(false) }
    val context = LocalContext.current
    BackHandler { onClose(pager.currentPage) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pager,
            beyondViewportPageCount = 1,
            key = { items[it].id },
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            // Only the settled page plays video, so swiping never starts neighbours.
            ViewerPage(items[page], isCurrent = page == pager.settledPage, showControls = chrome, onTap = { chrome = !chrome })
        }

        val current = items.getOrNull(pager.currentPage)
        AnimatedVisibility(chrome && current != null, enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().background(Color(0x88000000)).statusBarsPadding().padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { onClose(pager.currentPage) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                    }
                    Text(
                        current?.name.orEmpty(), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { info = !info }) { Icon(Icons.Filled.Info, "Info", tint = Color.White) }
                    IconButton(onClick = { current?.let { share(context, it) } }) {
                        Icon(Icons.Filled.Share, "Share", tint = Color.White)
                    }
                }
                Box(Modifier.weight(1f))
                if (info && current != null) {
                    Column(
                        Modifier.fillMaxWidth().background(Color(0xCC000000)).navigationBarsPadding().padding(16.dp),
                    ) {
                        val line = @Composable { s: String -> Text(s, color = Color.White) }
                        line(current.name)
                        line(DateFormat.getDateTimeInstance().format(Date(current.dateMs)))
                        line("${current.width} × ${current.height} · ${Formatter.formatShortFileSize(context, current.size)}")
                        line("Folder: ${current.bucketName}")
                        line("${pager.currentPage + 1} of ${items.size}")
                    }
                }
            }
        }
    }
}

private val ANIMATABLE_MIMES = setOf("image/webp", "image/heif", "image/heic", "image/avif")

@Composable
private fun ViewerPage(item: MediaItem, isCurrent: Boolean, showControls: Boolean, onTap: () -> Unit) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    // Decode at about the screen's long side (x1.5 for zoom), never the full-resolution file.
    val maxPx = with(density) { (max(config.screenWidthDp, config.screenHeightDp).dp.toPx() * 1.5f).toInt() }
        .coerceAtMost(4096)
    var full by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    var animated by remember(item.id) { mutableStateOf<Drawable?>(null) }
    if (!item.isVideo) LaunchedEffect(item.id) {
        // GIFs and animated WebP/HEIF play; a still image comes back null and falls through to the bitmap.
        if (item.kind == MediaKind.Gif || item.mime in ANIMATABLE_MIMES) {
            animated = Thumbs.loadAnimated(context.contentResolver, item, maxPx)
        }
        if (animated == null) full = Thumbs.loadFull(context.contentResolver, item, maxPx)
    }

    val shown = full
    val anim = animated
    if (item.isVideo && isCurrent) {
        VideoPlayer(item, showControls, onTap, onOpenExternally = { openExternally(context, item) })
    } else if (anim != null) {
        // Plays only while this page exists; the pager keeps just the neighbours alive.
        DisposableEffect(anim) {
            (anim as? Animatable)?.start()
            onDispose { (anim as? Animatable)?.stop() }
        }
        Zoomable(onTap) {
            AndroidView(
                factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                update = { it.setImageDrawable(anim) },
                modifier = Modifier.fillMaxSize(),
            )
        }
    } else if (shown != null) {
        Zoomable(onTap) {
            val img = remember(shown) { shown.asImageBitmap() }
            Image(img, item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    } else {
        // Instant placeholder from the thumbnail cache while the sharp version decodes.
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }) {
            Thumbnail(item, 512, Modifier.fillMaxSize().background(Color.Black), crop = false)
            if (item.isVideo) {
                IconButton(
                    onClick = onTap,
                    modifier = Modifier.align(Alignment.Center).size(80.dp).background(Color(0x99000000), CircleShape),
                ) { Icon(Icons.Filled.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(48.dp)) }
            }
        }
    }
}

/** Pinch / double-tap zoom that lets single-finger swipes through to the pager when not zoomed. */
@Composable
private fun Zoomable(onTap: () -> Unit, content: @Composable () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        fun clamp(o: Offset, s: Float): Offset {
            val mx = w * (s - 1) / 2
            val my = h * (s - 1) / 2
            return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
        }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { p ->
                            if (scale > 1f) { scale = 1f; offset = Offset.Zero } else {
                                scale = 2.5f
                                offset = clamp(Offset((w / 2 - p.x) * 1.5f, (h / 2 - p.y) * 1.5f), scale)
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val zoom = event.calculateZoom()
                            if (zoom != 1f || scale > 1f) {
                                scale = (scale * zoom).coerceIn(1f, 6f)
                                offset = if (scale == 1f) Offset.Zero else clamp(offset + event.calculatePan(), scale)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = offset.x; translationY = offset.y
                },
        ) { content() }
    }
}

internal fun share(context: Context, item: MediaItem) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = item.mime.ifEmpty { if (item.isVideo) "video/*" else "image/*" }
        putExtra(Intent.EXTRA_STREAM, item.uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, null))
}

internal fun openExternally(context: Context, item: MediaItem) {
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(item.uri, item.mime.ifEmpty { "video/*" })
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try { context.startActivity(view) } catch (_: ActivityNotFoundException) { }
}

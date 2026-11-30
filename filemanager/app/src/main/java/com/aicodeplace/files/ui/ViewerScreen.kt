package com.aicodeplace.files.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.aicodeplace.files.core.LocalVfs
import com.aicodeplace.files.core.Vfs
import com.aicodeplace.files.core.VfsEntry
import com.aicodeplace.files.data.FileKind
import com.aicodeplace.files.data.FileTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen viewer for photos, GIFs and videos in a folder — on the phone or on a network share.
 * Swipe between items; pinch / double-tap to zoom photos; videos play inside the app.
 */
@Composable
fun ViewerScreen(vfs: Vfs, items: List<VfsEntry>, startIndex: Int, where: String, onClose: () -> Unit) {
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))) { items.size }
    var chrome by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf<VfsEntry?>(null) }
    BackHandler(onBack = onClose)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, beyondViewportPageCount = 1, key = { items[it].path }, modifier = Modifier.fillMaxSize()) { page ->
            ViewerPage(vfs, items[page], isCurrent = page == pager.settledPage, showControls = chrome, onTap = { chrome = !chrome })
        }
        val current = items.getOrNull(pager.currentPage)
        AnimatedVisibility(chrome && current != null, enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.fillMaxWidth().background(Color(0x88000000)).statusBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(current?.name.orEmpty(), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${pager.currentPage + 1} of ${items.size}", color = Color(0xB3FFFFFF), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = { info = current }) { Icon(Icons.Filled.Info, "Details", tint = Color.White) }
            }
        }
    }
    info?.let { InfoDialog(listOf(it), where, onDismiss = { info = null }) }
}

@OptIn(UnstableApi::class)
@Composable
private fun ViewerPage(vfs: Vfs, e: VfsEntry, isCurrent: Boolean, showControls: Boolean, onTap: () -> Unit) {
    val context = LocalContext.current
    val kind = FileTypes.kind(e.name, false)
    if (kind == FileKind.Video) {
        if (isCurrent) {
            VideoPlayer(
                key = e.path, knownDurationMs = 0,
                setup = { player ->
                    if (vfs is LocalVfs) player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(e.path))))
                    else player.setMediaSource(
                        ProgressiveMediaSource.Factory { VfsDataSource(vfs, e) }.createMediaSource(MediaItem.fromUri(Uri.parse("vfs://media/" + Uri.encode(e.name)))),
                    )
                },
                showControls = showControls, onTap = onTap,
                onOpenExternally = { if (vfs is LocalVfs) openWithOtherApp(context, File(e.path)) },
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { MediaThumb(vfs, e, kind, Modifier.fillMaxSize()) }
        }
        return
    }

    val config = LocalConfiguration.current
    val maxPx = with(LocalDensity.current) { (max(config.screenWidthDp, config.screenHeightDp).dp.toPx() * 1.5f).toInt() }.coerceAtMost(4096)
    var still by remember(e.path) { mutableStateOf<Bitmap?>(null) }
    var anim by remember(e.path) { mutableStateOf<Drawable?>(null) }
    var failed by remember(e.path) { mutableStateOf<String?>(null) }
    LaunchedEffect(e.path) {
        try {
            val file = localFileFor(context, vfs, e)
            if (Build.VERSION.SDK_INT >= 28 && (kind == FileKind.Gif || e.name.endsWith(".webp", ignoreCase = true))) {
                anim = withContext(Dispatchers.IO) { decodeAnimated(file, maxPx) }
            }
            if (anim == null) still = withContext(Dispatchers.IO) { decodeStill(file, maxPx) } ?: throw IOException("Unsupported image")
        } catch (ex: Exception) {
            failed = ex.message ?: "Can't show this image"
        }
    }
    val a = anim
    val s = still
    when {
        a != null -> {
            DisposableEffect(a) { (a as? Animatable)?.start(); onDispose { (a as? Animatable)?.stop() } }
            Zoomable(onTap) {
                AndroidView(factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } }, update = { it.setImageDrawable(a) }, modifier = Modifier.fillMaxSize())
            }
        }
        s != null -> Zoomable(onTap) {
            val img = remember(s) { s.asImageBitmap() }
            Image(img, e.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        else -> Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }, contentAlignment = Alignment.Center) {
            MediaThumb(vfs, e, kind, Modifier.fillMaxSize().background(Color.Black))
            if (failed != null) Text(failed!!, color = Color.White, modifier = Modifier.background(Color(0x99000000)).padding(12.dp))
            else CircularProgressIndicator(color = Color.White)
        }
    }
}

/** Local files are used as they are; network files are fetched once into a small cache. */
private suspend fun localFileFor(context: Context, vfs: Vfs, e: VfsEntry): File = withContext(Dispatchers.IO) {
    if (vfs is LocalVfs) return@withContext File(e.path)
    val dir = File(context.cacheDir, "view").apply { mkdirs() }
    val key = MessageDigest.getInstance("SHA-1").digest((vfs.label + e.path + e.modified + e.size).toByteArray()).joinToString("") { "%02x".format(it) }
    val f = File(dir, key + "." + e.name.substringAfterLast('.', "bin"))
    if (f.exists() && f.length() == e.size) return@withContext f.also { it.setLastModified(System.currentTimeMillis()) }
    val tmp = File(dir, "$key.part")
    vfs.openRead(e.path).use { input -> FileOutputStream(tmp).use { input.copyTo(it, 256 * 1024) } }
    tmp.renameTo(f)
    // Keep the cache small: the 40 most recently viewed files.
    dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(40)?.forEach { it.delete() }
    f
}

private fun decodeAnimated(f: File, maxPx: Int): Drawable? {
    if (Build.VERSION.SDK_INT < 28) return null
    return try {
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(f)) { d, info, _ -> d.setTarget(info.size.width, info.size.height, maxPx) }
            .takeIf { it is AnimatedImageDrawable }
    } catch (_: Exception) {
        null
    }
}

private fun decodeStill(f: File, maxPx: Int): Bitmap? = try {
    if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ -> d.setTarget(info.size.width, info.size.height, maxPx) }
    } else {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (max(o.outWidth, o.outHeight) / (s * 2) >= maxPx) s *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }
} catch (_: Exception) {
    null
}

private fun ImageDecoder.setTarget(w: Int, h: Int, maxPx: Int) {
    val scale = min(1f, maxPx.toFloat() / max(w, h))
    if (scale < 1f) setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
}

/** Streams a video from SMB / NFS to ExoPlayer, opening at whatever position the player seeks to. */
@OptIn(UnstableApi::class)
class VfsDataSource(private val vfs: Vfs, private val e: VfsEntry) : BaseDataSource(true) {
    private var input: InputStream? = null
    private var uri: Uri? = null
    private var remaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        input = vfs.openRead(e.path, dataSpec.position)
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else e.size - dataSpec.position
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining <= 0) return C.RESULT_END_OF_INPUT
        val n = input!!.read(buffer, offset, min(length.toLong(), remaining).toInt())
        if (n < 0) return C.RESULT_END_OF_INPUT
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try { input?.close() } catch (_: Exception) {}
        input = null
        if (opened) { opened = false; transferEnded() }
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
            val mx = w * (s - 1) / 2; val my = h * (s - 1) / 2
            return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
        }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { onTap() }, onDoubleTap = { p ->
                        if (scale > 1f) { scale = 1f; offset = Offset.Zero } else {
                            scale = 2.5f; offset = clamp(Offset((w / 2 - p.x) * 1.5f, (h / 2 - p.y) * 1.5f), scale)
                        }
                    })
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
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
        ) { content() }
    }
}


package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.isVideoName

/** Full-screen image viewer: swipe between images, pinch or double-tap to zoom. */
@Composable
fun Viewer(vm: AppViewModel, names: List<String>, start: Int) {
    val c = vm.client ?: return
    val pager = rememberPagerState(initialPage = start.coerceIn(0, (names.size - 1).coerceAtLeast(0))) { names.size }
    var zoomed by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var saveTpl by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val current = names.getOrNull(pager.currentPage)

    // A full-screen layer over the app, not a Dialog: some phones size a dialog window behind the
    // navigation buttons, which hid the bottom bar.
    androidx.activity.compose.BackHandler { vm.viewer = null }
    // White status-bar icons over the black viewer, put back as they were when it closes.
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        val win = (view.context as? android.app.Activity)?.window
        val bars = win?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val light = bars?.isAppearanceLightStatusBars
        val lightNav = bars?.isAppearanceLightNavigationBars
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        onDispose { light?.let { bars?.isAppearanceLightStatusBars = it }; lightNav?.let { bars?.isAppearanceLightNavigationBars = it } }
    }
    run {
        Box(Modifier.fillMaxSize().background(Color.Black)
            .pointerInput(Unit) { detectTapGestures { } }) {  // taps never reach the screen underneath
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, key = { names[it] }) { page ->
                var scale by remember { mutableFloatStateOf(1f) }
                var offset by remember { mutableStateOf(Offset.Zero) }
                if (page == pager.currentPage) zoomed = scale > 1f
                if (isVideoName(names[page])) {
                    if (page == pager.currentPage) {
                        VideoPlayer(vm, names[page], Modifier.fillMaxSize())
                    } else {
                        AsyncImage(c.thumbUrl(names[page]), null, vm.imageLoader, Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit)
                    }
                    return@HorizontalPager
                }
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val e = awaitPointerEvent()
                                    if (e.changes.size > 1 || scale > 1f) {
                                        scale = (scale * e.calculateZoom()).coerceIn(1f, 6f)
                                        offset = if (scale == 1f) Offset.Zero else offset + e.calculatePan()
                                        e.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                } while (e.changes.any { it.pressed })
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = {
                                if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                            })
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(ctx).data(c.imageUrl(names[page]))
                            .placeholderMemoryCacheKey(c.thumbUrl(names[page])).build(),
                        imageLoader = vm.imageLoader, contentDescription = null, contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                        },
                    )
                }
            }

            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton({ vm.viewer = null }) { Icon(Icons.Outlined.Close, "Close", tint = Color.White) }
                Text("${pager.currentPage + 1} / ${names.size}", color = Color.White, modifier = Modifier.weight(1f))
                if (current != null) {
                    Stars(vm.ratings[current] ?: vm.info(current)?.rating ?: 0, 14.dp, pad = 6.dp) { vm.rate(current, it) }
                    TopAction(if (current in vm.favs) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, "Favourite", if (current in vm.favs) Color(0xFFF43F5E) else Color.White) { vm.toggleFav(current) }
                    TopAction(Icons.Outlined.Download, "Save", onClick = { vm.saveToPhone(current) })
                    TopAction(Icons.Outlined.Share, "Share", onClick = { vm.share(current) })
                }
            }

            if (current != null) {
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))
                        .navigationBarsPadding().padding(vertical = 6.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    if (!isVideoName(current) && vm.state?.videoModels?.isNotEmpty() == true) {
                        Action(Icons.Outlined.Movie, "Animate") { vm.animate(current) }
                    }
                    if (!isVideoName(current)) {
                        Action(Icons.Outlined.Brush, "Inpaint") { vm.openInpaint(current) }
                        Action(Icons.Outlined.ZoomIn, "Upscale") { vm.openTool("upscale", current) }
                        Action(Icons.Outlined.Face, "Fix") { vm.openTool("fix", current) }
                        Action(Icons.Outlined.Shuffle, "Vary") { vm.openTool("vary", current) }
                        Action(Icons.Outlined.OpenInFull, "Outpaint") { vm.openTool("outpaint", current) }
                        Action(Icons.Outlined.Accessibility, "Pose") { vm.openTool("pose", current) }
                    }
                    vm.info(current)?.let { info ->
                        Action(Icons.Outlined.Replay, "Reuse") { vm.reuse(info, sameSeed = false) }
                        Action(Icons.Outlined.Description, "Template") { saveTpl = true }
                        if (!isVideoName(current) && info.prompt.isNotBlank()) Action(Icons.AutoMirrored.Outlined.MenuBook, "Story") { vm.storyFromPicture(info.prompt) }
                        Action(Icons.Outlined.Info, "Info") { showInfo = true }
                    }
                    Action(Icons.Outlined.Delete, "Delete") { confirmDelete = true }
                }
            }
        }

        vm.inpaintFor?.let { InpaintScreen(vm, it) }
        vm.toolFor?.let { (op, n) -> ToolScreen(vm, op, n) }

        if (showInfo && current != null) {
            val info = vm.info(current)
            AlertDialog(
                onDismissRequest = { showInfo = false },
                title = { Text("Settings used") },
                text = {
                    SelectionContainer {
                        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                            if (info == null) Text("No details saved for this image.")
                            else {
                                Text(info.prompt, style = MaterialTheme.typography.bodyMedium)
                                listOfNotNull(
                                    info.negativePrompt?.let { "Negative: $it" },
                                    info.model?.let { "Model: $it" },
                                    info.loras.takeIf { it.isNotEmpty() }?.joinToString(prefix = "LoRAs: ") { "${it.first} ${it.second}" },
                                    info.seed?.let { "Seed: $it" },
                                    info.width?.let { "Size: ${it}×${info.height}" },
                                    info.steps?.let { "Steps: $it · CFG ${info.cfg} · ${info.scheduler ?: ""}" },
                                    info.seconds?.let { "Length: ${"%.1f".format(it)} s (${info.frames} frames, ${info.fps} fps)" },
                                    info.startImage?.let { "Start image: $it" },
                                ).forEach {
                                    Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                                }
                                Row(Modifier.padding(top = 8.dp)) {
                                    TextButton({ showInfo = false; saveTpl = true }) { Text("Save as template") }
                                    if (!isVideoName(current) && info.prompt.isNotBlank())
                                        TextButton({ showInfo = false; vm.storyFromPicture(info.prompt) }) { Text("Write a story") }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    if (info != null) TextButton({ showInfo = false; vm.reuse(info, sameSeed = true) }) { Text("Reuse with same seed") }
                },
                dismissButton = { TextButton({ showInfo = false }) { Text("Close") } },
            )
        }
        if (saveTpl && current != null) vm.info(current)?.let { info ->
            SaveTemplateDialog(vm, com.aicodeplace.imagegen.core.PromptTemplate(null, "", if (isVideoName(current)) "video" else "image",
                vm.mode, info.prompt, negative = info.negativePrompt, model = info.model, loras = info.loras.toMap())) { saveTpl = false }
        }
        if (confirmDelete && current != null) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text(if (isVideoName(current)) "Delete this video?" else "Delete this image?") },
                text = { Text("It is removed from your server. Copies saved on the phone stay.") },
                confirmButton = {
                    Button(
                        onClick = { confirmDelete = false; vm.deleteImage(current) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text("Delete") }
                },
                dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
            )
        }
    }
}

@Composable
private fun Action(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Color.White)
            Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** A small white icon in the top bar, next to the stars. */
@Composable
private fun TopAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color = Color.White, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(40.dp)) { Icon(icon, label, tint = tint) }
}

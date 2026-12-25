package com.aicodeplace.imagegen.ui

// Inpaint: paint over the part of a picture to redraw, describe it, and the GPU redraws only that part
// (cut out at full resolution, then blended back). The results are new pictures; the original stays.

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.InpaintRequest
import java.io.ByteArrayOutputStream

/** One brush stroke, in the picture's own pixels. */
private data class MaskStroke(val points: List<Offset>, val radius: Float, val erase: Boolean)

@Composable
fun InpaintScreen(vm: AppViewModel, name: String) {
    val c = vm.client ?: return
    val ctx = LocalContext.current
    var source by remember { mutableStateOf(name) }
    var bitmap by remember(source) { mutableStateOf<Bitmap?>(null) }
    val strokes = remember(source) { mutableStateListOf<MaskStroke>() }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var brush by remember { mutableFloatStateOf(6f) }  // % of the picture's width
    var erase by remember { mutableStateOf(false) }
    val info = vm.info(name)
    var prompt by remember { mutableStateOf("") }
    var negative by remember { mutableStateOf(info?.negativePrompt ?: "") }
    var strength by remember { mutableFloatStateOf(0.7f) }
    var onlyMasked by remember { mutableStateOf(true) }
    var padding by remember { mutableFloatStateOf(64f) }
    var count by remember { mutableIntStateOf(1) }
    var model by remember { mutableStateOf(info?.model) }
    var keepLoras by remember { mutableStateOf(true) }
    val job = vm.inpaintJob
    val busy = job != null && !job.finished
    val s = vm.state

    LaunchedEffect(source) {
        val r = vm.imageLoader.execute(ImageRequest.Builder(ctx).data(c.imageUrl(source)).allowHardware(false).build())
        bitmap = ((r as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
    }

    fun toPicture(o: Offset): Offset {
        val b = bitmap ?: return o
        return Offset(o.x * b.width / box.width.coerceAtLeast(1), o.y * b.height / box.height.coerceAtLeast(1))
    }

    fun radius(): Float = (bitmap?.width ?: 1000) * brush / 100f / 2f

    fun maskPng(): String {
        val b = bitmap!!
        val m = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(m)
        cv.drawColor(android.graphics.Color.BLACK)
        val p = android.graphics.Paint().apply {
            isAntiAlias = true; style = android.graphics.Paint.Style.STROKE
            strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
        }
        for (st in strokes) {
            p.color = if (st.erase) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            p.strokeWidth = st.radius * 2
            val path = android.graphics.Path()
            st.points.firstOrNull()?.let { path.moveTo(it.x, it.y); path.lineTo(it.x + 0.1f, it.y) }
            st.points.drop(1).forEach { path.lineTo(it.x, it.y) }
            cv.drawPath(path, p)
        }
        val out = ByteArrayOutputStream()
        m.compress(Bitmap.CompressFormat.PNG, 100, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    // A full-screen layer over the viewer, not a Dialog: some phones size a dialog window behind the
    // navigation buttons, which hid the bottom of this screen (the button under the options).
    androidx.activity.compose.BackHandler { vm.inpaintFor = null }
    run {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) { detectTapGestures { } }  // taps never reach the viewer underneath
            .statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ vm.inpaintFor = null }) { Icon(Icons.Outlined.Close, "Close") }
                Text("Inpaint", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                HelpButton("INPAINT")
                IconButton({ if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) }) {
                    Icon(Icons.AutoMirrored.Outlined.Undo, "Undo")
                }
                IconButton({ strokes.clear() }) { Icon(Icons.Outlined.Delete, "Clear") }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val b = bitmap
                if (b == null) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 240.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    Box(Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height).onSizeChanged { box = it }) {
                        Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        Canvas(
                            Modifier.fillMaxSize()
                                .graphicsLayer { alpha = 0.5f; compositingStrategy = CompositingStrategy.Offscreen }
                                .pointerInput(source) {
                                    detectDragGestures(
                                        onDragStart = { current = listOf(toPicture(it)) },
                                        onDrag = { ch, _ -> current = current + toPicture(ch.position) },
                                        onDragEnd = { if (current.isNotEmpty()) strokes.add(MaskStroke(current, radius(), erase)); current = emptyList() },
                                        onDragCancel = { current = emptyList() },
                                    )
                                }
                                .pointerInput(source) {
                                    detectTapGestures { o: Offset ->
                                        strokes.add(MaskStroke(listOf(toPicture(o)), radius(), erase))
                                    }
                                },
                        ) {
                            val k = size.width / b.width
                            fun draw(st: MaskStroke) {
                                val path = Path()
                                st.points.firstOrNull()?.let { path.moveTo(it.x * k, it.y * k); path.lineTo(it.x * k + 0.1f, it.y * k) }
                                st.points.drop(1).forEach { path.lineTo(it.x * k, it.y * k) }
                                drawPath(path, Color(0xFFFF2828), style = Stroke(st.radius * 2 * k, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                    blendMode = if (st.erase) BlendMode.Clear else BlendMode.SrcOver)
                            }
                            strokes.forEach { draw(it) }
                            if (current.isNotEmpty()) draw(MaskStroke(current, radius(), erase))
                        }
                    }
                }
                Text("Paint over the part to redraw, a little past its edges.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(!erase, { erase = false }, { Text("Brush") })
                    FilterChip(erase, { erase = true }, { Text("Eraser") })
                    Text("Size ${brush.toInt()}%", style = MaterialTheme.typography.bodySmall)
                }
                Slider(brush, { brush = it }, valueRange = 1f..25f)
                OutlinedTextField(prompt, { prompt = it }, Modifier.fillMaxWidth(), label = { Text("What the painted part should show") }, minLines = 2)
                OutlinedTextField(negative, { negative = it }, Modifier.fillMaxWidth(), label = { Text("Negative prompt") })
                Text("Strength ${"%.2f".format(strength)}: 0.65-0.8 redraws, 0.3-0.5 touches up", style = MaterialTheme.typography.bodySmall)
                Slider(strength, { strength = (it * 20).toInt() / 20f }, valueRange = 0.3f..0.95f)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Only the masked area")
                        Text("Drawn at full resolution (1024 px), then blended back", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(onlyMasked, { onlyMasked = it })
                }
                if (onlyMasked) {
                    Text("Padding round the mask ${padding.toInt()} px", style = MaterialTheme.typography.bodySmall)
                    Slider(padding, { padding = (it / 8).toInt() * 8f }, valueRange = 0f..256f)
                }
                if (s != null) {
                    Picker("Model", model ?: "", s.imageModelsIn(vm.mode), family = { s.familyOf(it) ?: s.models[it] }) { model = it }
                }
                if (info != null && info.loras.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Keep the picture's LoRAs (${info.loras.size})" + if (model != info.model) ": only with its own model" else "",
                            Modifier.weight(1f))
                        Switch(keepLoras, { keepLoras = it })
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..4).forEach { n -> FilterChip(count == n, { count = n }, { Text("$n") }) }
                }
                Button(
                    onClick = {
                        vm.inpaint(InpaintRequest(
                            image = source, maskPngBase64 = maskPng(), prompt = prompt.trim(), negativePrompt = negative,
                            strength = strength.toDouble(), onlyMasked = onlyMasked, padding = padding.toInt(), count = count,
                            model = model, loras = if (keepLoras && model == info?.model) info?.loras ?: emptyList() else emptyList(),
                            mode = vm.mode,
                        ))
                    },
                    enabled = !busy && bitmap != null && strokes.any { !it.erase } && prompt.isNotBlank() && model != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) job?.progress?.ifBlank { "Working…" } ?: "Working…" else "Inpaint") }
                vm.inpaintError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (job?.status == "error") Text(job.error ?: "It failed.", color = MaterialTheme.colorScheme.error)
                if (job != null && job.images.isNotEmpty()) {
                    Text("New pictures (saved to the gallery). Tap one to inpaint it again.", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        job.images.forEach { n ->
                            AsyncImage(c.thumbUrl(n), null, vm.imageLoader,
                                Modifier.size(96.dp, 144.dp).clip(RoundedCornerShape(8.dp)).clickable { source = n; vm.inpaintJob = null },
                                contentScale = ContentScale.Crop)
                        }
                    }
                }
            }
        }
    }
}

package com.aicodeplace.imagegen.ui

import androidx.compose.material.icons.outlined.*
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.Tab
import com.aicodeplace.imagegen.core.VideoShape
import java.io.File
import kotlin.math.roundToInt

private val LENGTHS = listOf(2.0, 3.0, 4.0, 5.0)

@Composable
fun VideoScreen(vm: AppViewModel) {
    val s = vm.state
    val d = vm.videoDraft
    val c = vm.client ?: return
    var more by rememberSaveable { mutableStateOf(false) }
    val videoModels = s?.videoModelsIn(vm.mode).orEmpty()
    val model = d.model?.takeIf { it in videoModels } ?: videoModels.firstOrNull()
    val arch = s?.archOf(model) ?: "wan5b"

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MediaSwitch(vm, com.aicodeplace.imagegen.Tab.VIDEO)
        if (s?.isReady != true) {
            SectionCard {
                Text(
                    if (s?.state == "starting") "The GPU is still starting. You can write your prompt meanwhile."
                    else "The GPU is not running.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (s?.state != "starting") {
                    OutlinedButton({ vm.tab = Tab.SESSION }, Modifier.fillMaxWidth()) { IconLabel(Icons.Outlined.Bolt, "Go to GPU and start it") }
                }
            }
        }
        if (s != null && videoModels.isEmpty()) {
            SectionCard { Text("There is no video model on the server yet.") }
        }

        SectionCard("Start image", icon = Icons.Outlined.Image) {
            val start = d.startImage
            if (start == null) {
                Text("None: the video is made from the prompt alone. To animate a picture, open it in the " +
                    "Gallery and tap Animate.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton({ vm.tab = Tab.GALLERY }, Modifier.fillMaxWidth()) { IconLabel(Icons.Outlined.PhotoLibrary, "Pick from the Gallery") }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(
                        model = c.thumbUrl(start), imageLoader = vm.imageLoader, contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(96.dp).clip(RoundedCornerShape(10.dp)),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("This image starts the video. Describe how it should move.", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium)
                    IconButton({ vm.updateVideoDraft(d.copy(startImage = null)) }) {
                        Icon(Icons.Outlined.Close, "Remove start image")
                    }
                }
            }
        }

        TemplatesButton(vm, "video", com.aicodeplace.imagegen.core.PromptTemplate(null, "", "video", vm.mode, d.prompt,
            negative = d.negative, model = d.model, loras = d.loras, shape = d.shape.name)) { p, t -> vm.useTemplateForVideo(p, t) }
        OutlinedTextField(
            d.prompt, { vm.updateVideoDraft(d.copy(prompt = it)) }, Modifier.fillMaxWidth(),
            label = { Text(if (d.startImage != null) "Motion" else "Prompt") }, minLines = 3,
            placeholder = {
                Text(if (d.startImage != null) "she turns to the camera and smiles, hair moving in the wind"
                else "a woman walks along a beach at sunset, waves rolling in, realistic")
            },
        )

        if (videoModels.size > 1) {
            Picker("Video model", model ?: "", videoModels) { vm.updateVideoDraft(d.copy(model = it)) }
        }

        Text("Shape", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VideoShape.entries.forEach { p ->
                FilterChip(d.shape == p, { vm.updateVideoDraft(d.copy(shape = p)) },
                    label = { Text("${p.label} ${p.width}×${p.height}") })
            }
        }
        Text("Length", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LENGTHS.forEach { sec ->
                FilterChip(d.seconds == sec, { vm.updateVideoDraft(d.copy(seconds = sec)) },
                    label = { Text("${sec.toInt()} s") })
            }
        }
        Text("Longer and HD videos take much longer to make.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)

        val loras = s?.lorasFor(model, vm.mode).orEmpty()
        if (loras.isNotEmpty()) {
            SectionCard("Video LoRAs" + if (d.loras.isEmpty()) "" else " · ${d.loras.size} on", icon = Icons.Outlined.Layers) {
                loras.forEach { l ->
                    val on = d.loras.containsKey(l.name)
                    val w = d.loras[l.name] ?: l.defaultWeight
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { checked ->
                            vm.updateVideoDraft(d.copy(loras = if (checked) d.loras + (l.name to l.defaultWeight)
                            else d.loras - l.name))
                        })
                        LoraName(l.name, l.triggerWords, on, Modifier.weight(1f))
                        if (on) Text("%.2f".format(w), style = MaterialTheme.typography.labelLarge)
                    }
                    if (on && l.triggerWords.isNotEmpty()) LoraKeywords(l.triggerWords, d.prompt) { kw ->
                        vm.updateVideoDraft(d.copy(prompt = appendKeyword(d.prompt, kw),
                            loras = if (on) d.loras else d.loras + (l.name to l.defaultWeight)))
                    }
                    if (on) {
                        Slider(
                            w.toFloat(), { v -> vm.updateVideoDraft(d.copy(loras = d.loras + (l.name to (v * 20).roundToInt() / 20.0))) },
                            valueRange = 0f..1.5f, modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
        }

        TextButton({ more = !more }) {
            Text(if (more) "Fewer options" else "More options")
            Icon(if (more) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
        }
        if (more) {
            SectionCard {
                OutlinedTextField(
                    d.negative ?: "", { vm.updateVideoDraft(d.copy(negative = it.ifBlank { null })) },
                    Modifier.fillMaxWidth(), label = { Text("Negative prompt (empty = server default)") }, minLines = 2,
                )
                val steps = d.steps ?: VIDEO_DEFAULT_STEPS
                Text("Steps: $steps")
                Slider(steps.toFloat(), { vm.updateVideoDraft(d.copy(steps = it.roundToInt())) }, valueRange = 10f..50f)
                val cfg = d.cfg ?: VIDEO_DEFAULT_CFG
                Text("Prompt strength (CFG): ${"%.1f".format(cfg)}")
                Slider(cfg.toFloat(), { vm.updateVideoDraft(d.copy(cfg = (it * 2).roundToInt() / 2.0)) }, valueRange = 1f..10f)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        if (d.seed < 0) "" else d.seed.toString(),
                        { t -> vm.updateVideoDraft(d.copy(seed = t.filter(Char::isDigit).take(10).toLongOrNull() ?: -1)) },
                        Modifier.weight(1f), label = { Text("Seed (empty = random)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    IconButton({ vm.updateVideoDraft(d.copy(seed = -1)) }) { Icon(Icons.Outlined.Casino, "Random seed") }
                }
                TextButton({ vm.updateVideoDraft(d.copy(negative = null, steps = null, cfg = null, seed = -1)) }) {
                    Text("Reset to defaults")
                }
            }
        }

        Button(
            onClick = { vm.generateVideo() },
            enabled = s?.isReady == true && d.prompt.isNotBlank() && !vm.makingVideo && videoModels.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { IconLabel(Icons.Outlined.Movie, if (vm.makingVideo) "Making the video…" else "Make video", style = MaterialTheme.typography.titleMedium) }

        vm.videoJob?.let { j ->
            if (!j.finished) {
                val p = j.progress.ifBlank { j.status }
                Text(p.replaceFirstChar { it.uppercase() } + if (p.startsWith("loading")) " (the first time takes a few minutes)" else "",
                    style = MaterialTheme.typography.bodyMedium)
                val step = Regex("""video step (\d+)/(\d+)""").find(p)
                if (step != null) {
                    val (a, b) = step.destructured
                    LinearProgressIndicator({ a.toFloat() / b.toFloat().coerceAtLeast(1f) }, Modifier.fillMaxWidth())
                } else LinearProgressIndicator(Modifier.fillMaxWidth())
            } else if (j.status == "error") {
                Text(j.error ?: "Failed", color = MaterialTheme.colorScheme.error)
            }
        }

        vm.videoResult?.let { name ->
            VideoPlayer(vm, name, Modifier.fillMaxWidth().aspectRatio(d.shape.width.toFloat() / d.shape.height)
                .clip(RoundedCornerShape(12.dp)))
            OutlinedButton({ vm.viewer = listOf(name) to 0 }, Modifier.fillMaxWidth()) { IconLabel(Icons.Outlined.OpenInFull, "Open (save, share, info)") }
        }
        Spacer(Modifier.height(24.dp).width(1.dp))
    }
}

const val VIDEO_DEFAULT_STEPS = 30
const val VIDEO_DEFAULT_CFG = 5.0

/** Downloads the video once (with the API key), then plays it on a loop. Tap to pause or play. */
@Composable
fun VideoPlayer(vm: AppViewModel, name: String, modifier: Modifier = Modifier) {
    var file by remember(name) { mutableStateOf<File?>(null) }
    var error by remember(name) { mutableStateOf<String?>(null) }
    LaunchedEffect(name) {
        try { file = vm.videoFile(name) } catch (e: Exception) { error = e.message ?: "Could not load the video" }
    }
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        val f = file
        when {
            error != null -> Text(error!!, color = Color.White, modifier = Modifier.padding(16.dp))
            f == null -> CircularProgressIndicator()
            else -> AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        setOnPreparedListener { mp -> mp.isLooping = true; start() }
                        setOnClickListener { if (isPlaying) pause() else start() }
                        tag = f.path
                        setVideoPath(f.path)
                    }
                },
                update = { v -> if (v.tag != f.path) { v.tag = f.path; v.setVideoPath(f.path) } },
                onRelease = { it.stopPlayback() },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

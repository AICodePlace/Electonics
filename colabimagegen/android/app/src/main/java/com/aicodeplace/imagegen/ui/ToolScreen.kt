package com.aicodeplace.imagegen.ui

// The picture tools from the viewer: Upscale, Fix faces & hands, Variations, Outpaint and Pose. Each makes new
// pictures from a gallery picture on the GPU; the original stays.

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.aicodeplace.imagegen.AppViewModel
import org.json.JSONArray
import org.json.JSONObject

val TOOL_TITLES = mapOf("upscale" to "Upscale", "fix" to "Fix faces & hands", "vary" to "Variations",
    "outpaint" to "Outpaint", "pose" to "Pose")
private val TOOL_NOTES = mapOf(
    "upscale" to "Makes the picture twice as big and sharper (Real-ESRGAN). Nothing in it changes.",
    "fix" to "Finds the faces and hands and redraws each one at full resolution, with the picture's prompt.",
    "vary" to "New pictures close to this one. Low strength stays close; high strength changes more.",
    "outpaint" to "Makes the canvas bigger: the picture stays and the new strips are drawn to match it.",
    "pose" to "A new picture in the same pose as this one: describe who and where.",
)

@Composable
fun ToolScreen(vm: AppViewModel, op: String, name: String) {
    val c = vm.client ?: return
    var source by remember { mutableStateOf(name) }
    val info = vm.info(source)
    var prompt by remember { mutableStateOf(if (op == "pose") "" else vm.info(name)?.prompt ?: "") }
    var strength by remember { mutableFloatStateOf(if (op == "fix") 0.4f else 0.5f) }
    var count by remember { mutableIntStateOf(if (op == "vary" || op == "pose") 2 else 1) }
    var faces by remember { mutableStateOf(true) }
    var hands by remember { mutableStateOf(true) }
    val sides = remember { mutableStateMapOf("left" to 0f, "right" to 0f, "top" to 0f, "bottom" to 0f) }
    var shape by remember { mutableStateOf("") }
    var control by remember { mutableFloatStateOf(0.8f) }
    var model by remember { mutableStateOf(vm.info(name)?.model) }
    var keepLoras by remember { mutableStateOf(op != "pose") }
    val job = vm.toolJob
    val busy = job != null && !job.finished
    val s = vm.state
    val usesModel = op != "upscale"
    val ready = !usesModel || (model != null && prompt.isNotBlank() && (op != "fix" || faces || hands) &&
        (op != "outpaint" || sides.values.any { it > 0f }))
    val close = { vm.toolFor = null }

    fun go() {
        val b = JSONObject().put("op", op).put("image", source)
        if (usesModel) {
            b.put("prompt", prompt.trim()).put("model", model).put("count", count)
            if (!keepLoras || model != info?.model) b.put("loras", JSONArray())
        }
        when (op) {
            "fix" -> b.put("strength", strength.toDouble())
                .put("parts", JSONArray().apply { if (faces) put("face"); if (hands) put("hand") })
            "vary" -> b.put("strength", strength.toDouble())
            "outpaint" -> sides.forEach { (k, v) -> b.put(k, v.toDouble()) }
            "pose" -> { b.put("control", control.toDouble()); if (shape.isNotEmpty()) b.put("shape", shape) }
        }
        vm.runTool(b)
    }

    // A full-screen layer over the viewer, not a Dialog: some phones size a dialog window behind the
    // navigation buttons, which hid the bottom of this screen (the button under the options).
    androidx.activity.compose.BackHandler { close() }
    run {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) { detectTapGestures { } }  // taps never reach the viewer underneath
            .statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(close) { Icon(Icons.Outlined.Close, "Close") }
                Text(TOOL_TITLES[op] ?: op, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                HelpButton("TOOLS")
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AsyncImage(c.imageUrl(source), null, vm.imageLoader,
                    Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
                Text(TOOL_NOTES[op] ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (op == "fix") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(faces, { faces = !faces }, { Text("Faces") })
                    FilterChip(hands, { hands = !hands }, { Text("Hands") })
                }
                if (op == "outpaint") listOf("left" to "Left", "right" to "Right", "top" to "Top", "bottom" to "Bottom").forEach { (k, l) ->
                    val v = sides[k] ?: 0f
                    Text("$l: " + if (v > 0f) "+${(v * 100).toInt()}%" else "no", style = MaterialTheme.typography.bodySmall)
                    Slider(v, { sides[k] = (it * 4).toInt() / 4f }, valueRange = 0f..1f, steps = 3)
                }
                if (op == "pose") {
                    Text("Shape", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("" to "Same", "portrait" to "Portrait", "landscape" to "Landscape", "square" to "Square").forEach { (v, l) ->
                            FilterChip(shape == v, { shape = v }, { Text(l) })
                        }
                    }
                    Text("How closely to follow the pose ${"%.2f".format(control)}", style = MaterialTheme.typography.bodySmall)
                    Slider(control, { control = (it * 20).toInt() / 20f }, valueRange = 0.3f..1.3f)
                }
                if (usesModel) OutlinedTextField(prompt, { prompt = it }, Modifier.fillMaxWidth(), minLines = 2,
                    label = { Text(if (op == "pose") "The new picture: who, clothes, place, light" else "Prompt (the picture's own; change it if you like)") })
                if (op == "fix" || op == "vary") {
                    Text("Strength ${"%.2f".format(strength)}: " + if (op == "fix") "0.3-0.5 touches up, higher redraws more" else "0.3 close, 0.7 loose",
                        style = MaterialTheme.typography.bodySmall)
                    Slider(strength, { strength = (it * 20).toInt() / 20f }, valueRange = 0.2f..(if (op == "fix") 0.7f else 0.85f))
                }
                if (usesModel && s != null) {
                    Picker("Model", model ?: "", s.imageModelsIn(vm.mode), family = { s.familyOf(it) ?: s.models[it] }) { model = it }
                }
                if (usesModel && info != null && info.loras.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Keep the picture's LoRAs (${info.loras.size})" + if (model != info.model) ": only with its own model" else "",
                            Modifier.weight(1f))
                        Switch(keepLoras, { keepLoras = it })
                    }
                }
                if (usesModel) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..(if (op == "fix") 2 else 4)).forEach { n -> FilterChip(count == n, { count = n }, { Text("$n") }) }
                }
                Button({ go() }, enabled = !busy && ready, modifier = Modifier.fillMaxWidth()) {
                    Text(if (busy) job?.progress?.ifBlank { "Working…" } ?: "Working…" else TOOL_TITLES[op] ?: op)
                }
                vm.toolError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (job?.status == "error") Text(job.error ?: "It failed.", color = MaterialTheme.colorScheme.error)
                if (job != null && job.images.isNotEmpty()) {
                    Text("New pictures (saved to the gallery). Tap one to use it here.", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        job.images.forEach { n ->
                            AsyncImage(c.thumbUrl(n), null, vm.imageLoader,
                                Modifier.size(96.dp, 144.dp).clip(RoundedCornerShape(8.dp)).clickable { source = n; vm.toolJob = null },
                                contentScale = ContentScale.Crop)
                        }
                    }
                }
            }
        }
    }
}

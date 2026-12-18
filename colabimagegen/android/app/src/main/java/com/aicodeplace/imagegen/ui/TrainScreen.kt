package com.aicodeplace.imagegen.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.ServerState
import com.aicodeplace.imagegen.core.Train
import com.aicodeplace.imagegen.core.TrainFields
import com.aicodeplace.imagegen.core.familyLabel
import kotlinx.coroutines.delay

/** Seconds per training step at 1024 px, by GPU (rough). */
private val SEC_PER_STEP = mapOf("T4" to 3.0, "L4" to 1.3, "A100" to 0.7, "A100-80" to 0.7)
private val STRENGTHS = listOf("quick" to "Quick", "normal" to "Normal", "strong" to "Strong")
private val CATEGORIES = listOf("sex" to "Sex", "bdsm" to "BDSM", "horror" to "Horror", "any" to "Any")

private fun sdxlModels(s: ServerState?) = s?.models?.filterValues { it == "sdxl" }?.keys?.toList().orEmpty()

/** Where to train: a Colab GPU of its own (stopped when done) or the main one. */
private val TRAIN_GPUS = listOf("L4" to "Own L4", "T4" to "Own T4", "A100" to "Own A100", "main" to "Main GPU")
/** Compute units per hour, the high end (as on the Server tab). */
private val CU_PER_HOUR = mapOf("T4" to 1.2, "L4" to 1.7, "A100" to 5.4, "A100-80" to 7.5)

private fun estimate(s: ServerState?, t: Train, gpu: String): String {
    val g = if (gpu == "main") s?.gpu ?: "L4" else gpu
    val per = (SEC_PER_STEP[g] ?: 1.3) * (if (t.resolution == 768) 0.6 else 1.0)
    // + loading the model and the pictures; a GPU of its own also starts and installs first
    val min = Math.round(t.steps * per / 60).toInt() + 5 + (if (gpu == "main") 0 else 8)
    val time = if (min < 60) "about $min min" else "about ${min / 60} h ${min % 60} min"
    if (gpu == "main") return "$time on ${s?.gpu ?: "the GPU"}"
    val cu = maxOf(1, Math.round((CU_PER_HOUR[gpu] ?: 1.7) * min / 60).toInt())
    return "$time on its own $gpu, about $cu CU"
}

private fun etaText(s: Double) = when {
    s < 60 -> "under a minute"
    s < 3600 -> "${Math.round(s / 60)} min"
    else -> "${(s / 3600).toInt()} h ${Math.round((s % 3600) / 60)} min"
}

/** GPU tab → Train: your own LoRAs from your pictures. They join the catalog when done. */
@Composable
fun TrainSection(vm: AppViewModel) {
    var editing by remember { mutableStateOf<Train?>(null) }
    var creating by remember { mutableStateOf(false) }
    LaunchedEffect(vm.client) {
        while (true) { vm.refreshTrains(); delay(5_000) }
    }
    SectionCard("Train your own LoRA", icon = Icons.Outlined.FitnessCenter) {
        Text("Teach an SDXL, Pony or Illustrious model a look, an outfit, a pose or an original character from your " +
            "own pictures. 20–50 sharp, varied pictures work best (at least 5). It trains on a Colab GPU of its own " +
            "(an L4 is enough, about 1–2 hours), stopped by itself when done, so you keep making pictures and stories " +
            "meanwhile; or on the main GPU. The LoRA lands in your catalog with its trigger word.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Only pictures you have the right to use, every person an adult, and no real, identifiable person " +
            "without their consent.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { creating = true }, enabled = vm.client != null, modifier = Modifier.fillMaxWidth()) {
            IconLabel(Icons.Outlined.FitnessCenter, "New LoRA")
        }
    }
    val list = vm.trains
    if (list == null) CircularProgressIndicator(Modifier.size(24.dp))
    else list.forEach { t -> TrainCard(vm, t, onEdit = { editing = t }) }

    if (creating) TrainDialog(vm, null, onClose = { creating = false })
    editing?.let { t -> TrainDialog(vm, t, onClose = { editing = null }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrainDialog(vm: AppViewModel, start: Train?, onClose: () -> Unit) {
    val s = vm.state
    val models = sdxlModels(s)
    var name by remember { mutableStateOf(start?.name ?: "") }
    var trigger by remember { mutableStateOf(start?.trigger ?: "") }
    var caption by remember { mutableStateOf(start?.caption ?: "") }
    var model by remember {
        mutableStateOf(start?.model ?: s?.defaultModel?.takeIf { it in models } ?: models.firstOrNull() ?: "")
    }
    var strength by remember { mutableStateOf(start?.strength ?: "normal") }
    var category by remember { mutableStateOf(start?.category ?: "sex") }
    var rank by remember { mutableStateOf(start?.rank ?: 16) }
    var resolution by remember { mutableStateOf(start?.resolution ?: 1024) }
    var more by remember { mutableStateOf(false) }
    val ok = name.isNotBlank() && trigger.isNotBlank() && model.isNotBlank()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (start == null) "New LoRA" else "Edit the LoRA") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name (as it shows in the catalog)") },
                    placeholder = { Text("red-latex") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(trigger, { trigger = it.filterNot(Char::isWhitespace) },
                    label = { Text("Trigger word (a made-up word that switches it on)") },
                    placeholder = { Text("r3dl4tex") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(caption, { caption = it }, label = { Text("What the pictures show (the caption every picture gets)") },
                    placeholder = { Text("a woman of 30 in a red latex catsuit") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                if (models.isNotEmpty()) {
                    Picker("Train on", model, models, text = { "$it (${familyLabel(s?.familyOf(it))})" }) { model = it }
                } else {
                    Text("There is no SDXL, Pony or Illustrious model in the catalog.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Text("The LoRA works best with models of the same kind (SDXL, Pony or Illustrious).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("How hard to train", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    STRENGTHS.forEach { (id, l) -> FilterChip(strength == id, { strength = id }, { Text(l) }) }
                }
                Text("Shows in mode", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CATEGORIES.forEach { (id, l) -> FilterChip(category == id, { category = id }, { Text(l) }) }
                }
                TextButton({ more = !more }) { Text(if (more) "Fewer options" else "More options") }
                if (more) {
                    Text("Rank (detail it can learn; bigger file)", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(8, 16, 32).forEach { r -> FilterChip(rank == r, { rank = r }, { Text("$r") }) }
                    }
                    Text("Resolution", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(768, 1024).forEach { r ->
                            FilterChip(resolution == r, { resolution = r }, { Text("$r px" + if (r == 768) " (faster)" else "") })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = ok, onClick = {
                val f = TrainFields(name.trim(), trigger.trim(), caption.trim(), model, strength, rank, resolution, category)
                if (start == null) vm.newTrain(f, onClose) else vm.editTrain(start.id, f, onClose)
            }) { Text(if (start == null) "Create" else "Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrainCard(vm: AppViewModel, t: Train, onEdit: () -> Unit) {
    val s = vm.state
    val c = vm.client ?: return
    var captionFor by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        vm.addTrainImages(t.id, uris)
    }
    val editable = !t.running
    val ready = s?.isReady == true
    val uploading = vm.trainUpload?.takeIf { it.first == t.id }?.second
    val statusText = when (t.status) {
        "draft" -> "Draft · ${t.imageCount} picture${if (t.imageCount == 1) "" else "s"}"
        "starting" -> "Starting its own GPU…"
        "uploading" -> "Sending the pictures to the GPU…"
        "preparing" -> if (t.progress.isNotBlank()) t.progress.replaceFirstChar { it.uppercase() } + "…" else "Getting ready…"
        "loading" -> "Loading the model…"
        "caching" -> "Reading the pictures…"
        "training" -> "Training: step ${t.step} of ${t.total ?: t.steps}" + (t.etaS?.let { " · ${etaText(it)} left" } ?: "")
        "saving" -> "Saving the LoRA…"
        "done" -> if (t.partial) "Stopped early, saved: ${t.lora}" else "Done: ${t.lora} is in your catalog"
        "cancelled" -> "Stopped before it learned anything"
        "error" -> "Failed: ${t.error ?: ""}"
        else -> t.status
    }
    SectionCard("${t.name} · ${t.trigger}") {
        Text(statusText, style = MaterialTheme.typography.bodyMedium, color = when (t.status) {
            "error" -> MaterialTheme.colorScheme.error
            "done" -> Ready
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        })
        if (t.running) {
            val total = t.total
            if (t.status == "training" && total != null && total > 0) {
                LinearProgressIndicator({ t.step.toFloat() / total }, Modifier.fillMaxWidth())
            } else LinearProgressIndicator(Modifier.fillMaxWidth())
            if (t.progress.isNotBlank() && t.status != "preparing") {
                Text(t.progress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            t.loss?.let {
                Text("Loss ${"%.3f".format(it)} (lower is better; it wobbles)", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (t.gpu != "main") {
                Text("On a ${t.gpu} of its own: it is stopped by itself when the training ends. Your main GPU stays " +
                    "free for pictures and stories.", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton({ vm.cancelTrain(t.id) }) { IconLabel(Icons.Outlined.Block, "Stop (keeps what it learned)") }
        }
        if (t.status == "done") {
            Text("Put ${t.trigger} in your prompt and turn on the LoRA ${t.lora} (about 0.8) in Create or Multi.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("Trains on ${t.model} · ${t.strength} (${t.steps} steps) · rank ${t.rank} · ${t.resolution} px",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (t.caption.isNotBlank()) Text("Caption: ${t.trigger}, ${t.caption}", style = MaterialTheme.typography.bodySmall)
        if (t.images.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                t.images.forEach { f ->
                    Box(Modifier.size(72.dp)) {
                        AsyncImage(c.trainImageUrl(t.id, f), null, vm.imageLoader,
                            Modifier.size(72.dp).clip(RoundedCornerShape(8.dp))
                                .then(if (editable) Modifier.clickable { captionFor = f } else Modifier),
                            contentScale = ContentScale.Crop)
                        if (t.captions[f]?.isNotBlank() == true) {
                            Text("✎", Modifier.align(Alignment.BottomStart).padding(4.dp)
                                .background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                                style = MaterialTheme.typography.labelSmall, color = Color.White)
                        }
                        if (editable) {
                            Box(Modifier.align(Alignment.TopEnd).padding(2.dp).size(22.dp).clip(RoundedCornerShape(11.dp))
                                .background(Color(0x99000000)).clickable { vm.removeTrainImage(t.id, f) },
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Close, "Remove", Modifier.size(16.dp), tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
        if (editable && t.status != "done") {
            if (uploading != null) {
                Text(uploading, style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                OutlinedButton(
                    { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    Modifier.fillMaxWidth(),
                ) { IconLabel(Icons.Outlined.AddPhotoAlternate, "Add pictures") }
            }
            Text("Tap a picture to give it its own caption (what is different in it).",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val gpu = vm.trainGpu
            val main = gpu == "main"
            Text("Train on", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TRAIN_GPUS.forEach { (id, l) -> FilterChip(gpu == id, { vm.updateTrainGpu(id) }, { Text(l) }) }
            }
            Text(if (main) "The main GPU: its image model is unloaded while it trains, so pictures, videos, stories " +
                    "and chat wait."
                else "A separate Colab $gpu just for the training (its own compute units), stopped by itself when " +
                    "done. You keep making pictures and stories on the main GPU.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!main && s?.state in setOf("ready", "starting")) {
                Text("Your main GPU is running: Colab may allow only one GPU at a time and refuse the training's " +
                    "own $gpu. Stop the main GPU on Server first, or choose Main GPU.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Button(
                onClick = { vm.startTrain(t.id) },
                enabled = (!main || (ready && !vm.actionBusy)) && t.imageCount >= 5 && uploading == null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                IconLabel(Icons.Outlined.PlayArrow, when {
                    main && !ready -> "Start the GPU to train"
                    t.imageCount < 5 -> "Add at least ${5 - t.imageCount} more"
                    else -> "Train · ${estimate(s, t, gpu)}"
                })
            }
        }
        if (editable) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (t.status != "done") TextButton(onEdit) { IconLabel(Icons.Outlined.Edit, "Edit") }
                Spacer(Modifier.weight(1f))
                TextButton({ confirmDelete = true }) {
                    IconLabel(Icons.Outlined.Delete, if (t.status == "done") "Delete the pictures" else "Delete")
                }
            }
        }
    }

    captionFor?.let { f ->
        var text by remember(f) { mutableStateOf(t.captions[f] ?: "") }
        AlertDialog(
            onDismissRequest = { captionFor = null },
            title = { Text("Caption for this picture") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AsyncImage(c.trainImageUrl(t.id, f), null, vm.imageLoader,
                        Modifier.size(120.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                    OutlinedTextField(text, { text = it }, label = { Text("Caption (empty: the shared one)") },
                        placeholder = { Text("${t.trigger}, ${t.caption}") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                    Text("Describe what is in this picture, especially what is different (pose, background, lighting). " +
                        "The trigger word is added if missing.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button({ vm.editTrain(t.id, TrainFields(captions = mapOf(f to text))) { captionFor = null } }) { Text("Save") }
            },
            dismissButton = { TextButton({ captionFor = null }) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${t.name}?") },
            text = {
                Text("The pictures uploaded for it are deleted from your server." +
                    (t.lora?.let { " The LoRA $it stays in your catalog." } ?: ""))
            },
            confirmButton = {
                Button(
                    onClick = { confirmDelete = false; vm.deleteTrain(t.id) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

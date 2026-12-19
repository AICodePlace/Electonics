package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.WfDraft
import com.aicodeplace.imagegen.core.WfImage
import com.aicodeplace.imagegen.core.WfLora
import com.aicodeplace.imagegen.core.WfRun
import com.aicodeplace.imagegen.core.WfStep
import com.aicodeplace.imagegen.core.familyLabel
import kotlinx.coroutines.delay

private fun paragraphs(t: String) = t.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
private val SHAPES = listOf("portrait" to "Portrait", "landscape" to "Landscape", "square" to "Square")

/** Workflow: story ideas (one per paragraph), then picture sets, run one after the other on the server.
 *  The lists are kept on the server, so the web app shows the same. */
@Composable
fun WorkflowScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { vm.loadWorkflow() }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.flushWorkflow() } }
    val last = vm.wfRuns.firstOrNull()
    LaunchedEffect(last?.id, last?.status) {
        while (last?.running == true) { delay(4000); vm.refreshWorkflows() }
    }
    val d = vm.wfDraft ?: run {
        Box(Modifier.fillMaxSize().padding(16.dp)) { Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    var editing by remember { mutableStateOf<Pair<Int, WfImage>?>(null) }
    val storiesAllowed = vm.mode != "horror"
    val ideas = if (storiesAllowed && d.storiesOn) paragraphs(d.stories) else emptyList()
    val sets = if (d.imagesOn) d.images else emptyList()
    val total = sets.sumOf { it.count }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (storiesAllowed) SectionCard("Stories", icon = Icons.AutoMirrored.Outlined.MenuBook,
            action = { Switch(d.storiesOn, { vm.updateWorkflow(d.copy(storiesOn = it)) }) }) {
            if (d.storiesOn) {
                Text("One story idea per paragraph. Prompt AI plans each one, then the chat model writes it into your Stories.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(d.stories, { vm.updateWorkflow(d.copy(stories = it)) }, Modifier.fillMaxWidth(), minLines = 6,
                    placeholder = { Text("Two strangers share a cabin in a snowstorm…\n\nA wedding planner and the best man…") })
                val n = paragraphs(d.stories).size
                Text("$n stor${if (n == 1) "y" else "ies"}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        SectionCard("Picture sets", icon = Icons.Outlined.Collections,
            action = { Switch(d.imagesOn, { vm.updateWorkflow(d.copy(imagesOn = it)) }) }) {
            if (d.imagesOn) {
                if (d.images.isEmpty()) Text("Each set makes a number of pictures with the model and LoRAs you pick and puts them in an album.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                d.images.forEachIndexed { i, x ->
                    val c = MaterialTheme.colorScheme
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(c.surfaceContainerHigh)
                            .border(1.dp, c.outlineVariant, MaterialTheme.shapes.small).padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${x.album} · ${x.count} picture${if (x.count == 1) "" else "s"}", fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(x.model + x.loras.joinToString("") { " · ${it.name} ${it.weight}" }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                            Text(x.prompt, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton({ editing = i to x }) { Icon(Icons.Outlined.Edit, "Edit") }
                        IconButton({ vm.updateWorkflow(d.copy(images = d.images.filterIndexed { k, _ -> k != i })) }) { Icon(Icons.Outlined.Delete, "Remove") }
                    }
                }
                OutlinedButton({ editing = -1 to (d.images.lastOrNull()?.copy(prompt = "") ?: WfImage()) }, Modifier.fillMaxWidth()) {
                    IconLabel(Icons.Outlined.Add, "Add picture set")
                }
            }
        }

        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Start the GPU if needed, stop it at the end", style = MaterialTheme.typography.bodyLarge)
                    Text("So you only pay while the workflow runs.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(d.autoGpu, { vm.updateWorkflow(d.copy(autoGpu = it)) })
            }
            val what = listOfNotNull(
                ideas.size.takeIf { it > 0 }?.let { "$it stor${if (it == 1) "y" else "ies"}" },
                total.takeIf { it > 0 }?.let { "$it picture${if (it == 1) "" else "s"}" },
            ).joinToString(", ")
            Button({ vm.runWorkflow(ideas, sets, d.autoGpu) }, Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = !vm.actionBusy && last?.running != true && (ideas.isNotEmpty() || sets.isNotEmpty())) {
                IconLabel(Icons.Outlined.PlayArrow, if (last?.running == true) "Running…" else if (what.isEmpty()) "Run" else "Run · $what")
            }
        }

        last?.let { RunCard(it) { vm.cancelWorkflow(it.id) } }
        Spacer(Modifier.size(8.dp))
    }

    editing?.let { (index, item) ->
        SetDialog(vm, item, { editing = null }) { it2 ->
            val images = if (index < 0) d.images + it2 else d.images.mapIndexed { k, x -> if (k == index) it2 else x }
            vm.updateWorkflow(d.copy(images = images)); editing = null
        }
    }
}

private val STATUS = mapOf("waiting" to "Waiting", "planning" to "Planning", "writing" to "Writing", "making" to "Making",
    "done" to "Done", "error" to "Failed", "cancelled" to "Cancelled")

@Composable
private fun RunCard(r: WfRun, onCancel: () -> Unit) {
    val title = when (r.status) { "running" -> "Running"; "done" -> "Last run: done"; "cancelled" -> "Last run: cancelled"; else -> "Last run: failed" }
    SectionCard(title, icon = Icons.Outlined.AccountTree,
        action = { if (r.running) TextButton(onCancel) { IconLabel(Icons.Outlined.Stop, "Cancel") } }) {
        if (r.step.isNotBlank()) Text(r.step, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        r.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        r.stories.forEach { StepRow(it, STATUS[it.status] ?: it.status) }
        r.images.forEach { StepRow(it, "${it.done}/${it.count} · ${STATUS[it.status] ?: it.status}") }
    }
}

@Composable
private fun StepRow(x: WfStep, right: String) {
    val color = when (x.status) { "done" -> Ready; "error" -> MaterialTheme.colorScheme.error; "planning", "writing", "making" -> Busy; else -> Off }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(10.dp))
            Text(x.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(right, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        x.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

/** Add or edit a picture set: album (one you have or a new one), model, LoRAs, how many, shape and what they show. */
@Composable
private fun SetDialog(vm: AppViewModel, item: WfImage, onClose: () -> Unit, onSave: (WfImage) -> Unit) {
    val s = vm.state
    val models = s?.imageModelsIn(vm.mode).orEmpty()
    var x by remember { mutableStateOf(item.copy(model = item.model.ifBlank { models.firstOrNull() ?: "" })) }
    val names = vm.albums.map { it.name }
    var fresh by remember { mutableStateOf(item.album.isNotBlank() && item.album !in names) }
    val loras = s?.lorasFor(x.model, vm.mode).orEmpty()
    val ok = x.album.isNotBlank() && x.model.isNotBlank() && x.prompt.isNotBlank()
    val newLabel = "New album…"
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (item.prompt.isBlank()) "Add picture set" else "Edit picture set") },
        confirmButton = {
            Button({ onSave(x.copy(album = x.album.trim(), prompt = x.prompt.trim(), loras = x.loras.filter { l -> loras.any { it.name == l.name } })) },
                enabled = ok) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Picker("Album", if (fresh) newLabel else x.album, listOf(newLabel) + names,
                    text = { n -> if (n == newLabel) n else "$n (${vm.albums.firstOrNull { it.name == n }?.count ?: 0})" }) { n ->
                    if (n == newLabel) { fresh = true; x = x.copy(album = "") } else { fresh = false; x = x.copy(album = n) }
                }
                if (fresh) OutlinedTextField(x.album, { x = x.copy(album = it) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("New album name") }, placeholder = { Text("Beach days") })
                if (s != null && models.isNotEmpty()) Picker("Model", x.model, models,
                    text = { "$it  (${familyLabel(s.familyOf(it) ?: s.models[it])})" }) { m ->
                    x = x.copy(model = m, loras = x.loras.filter { l -> s.lorasFor(m, vm.mode).any { it.name == l.name } })
                }
                if (loras.isNotEmpty()) {
                    Text("LoRAs" + (if (x.loras.isEmpty()) "" else " · ${x.loras.size} on") + " (up to 4)", style = MaterialTheme.typography.labelLarge)
                    loras.forEach { l ->
                        val on = x.loras.firstOrNull { it.name == l.name }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(on != null, { checked ->
                                x = x.copy(loras = if (checked) x.loras + WfLora(l.name, l.defaultWeight) else x.loras.filter { it.name != l.name })
                            }, enabled = on != null || x.loras.size < 4)
                            Text(l.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (on != null) Text("%.2f".format(on.weight), style = MaterialTheme.typography.labelMedium)
                        }
                        if (on != null) Slider(on.weight.toFloat(), { v ->
                            x = x.copy(loras = x.loras.map { if (it.name == l.name) it.copy(weight = Math.round(v * 20) / 20.0) else it })
                        }, valueRange = 0.2f..1.2f, modifier = Modifier.padding(start = 12.dp))
                    }
                }
                Text("Pictures: ${x.count}", style = MaterialTheme.typography.labelLarge)
                Slider(x.count.toFloat(), { x = x.copy(count = it.toInt().coerceIn(1, 50)) }, valueRange = 1f..50f)
                Text("Shape", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SHAPES.forEach { (k, l) -> FilterChip(x.shape == k, { x = x.copy(shape = k) }, label = { Text(l) }) }
                }
                OutlinedTextField(x.prompt, { x = x.copy(prompt = it) }, Modifier.fillMaxWidth(), minLines = 3,
                    label = { Text("What the pictures show") }, placeholder = { Text("summer dresses on a beach at sunset, candid") })
                Text("Prompt AI writes a different prompt for each picture from this, with your model and LoRAs.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}

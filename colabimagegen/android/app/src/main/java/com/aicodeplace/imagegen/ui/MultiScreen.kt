package com.aicodeplace.imagegen.ui

import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.Tab
import com.aicodeplace.imagegen.core.Batch
import com.aicodeplace.imagegen.core.BatchItem
import com.aicodeplace.imagegen.core.splitIdeas
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** God mode's multi generator: one idea per paragraph; each goes through Prompt AI and is then made, on
 *  the server, one after another. The app can be closed meanwhile; the pictures land in the gallery. */
@Composable
fun MultiScreen(vm: AppViewModel) {
    val s = vm.state
    val ideas = splitIdeas(vm.multiText)
    LaunchedEffect(Unit) { while (true) { vm.refreshBatches(); delay(5_000) } }
    val running = vm.batches.firstOrNull { it.isRunning }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        GpuNeeded(vm, "the multi generator")
        SectionCard("Multi generator", icon = Icons.Outlined.DynamicFeed) {
            Text("Write one idea per paragraph, with a blank line between ideas. Each idea goes to Prompt AI, " +
                "which writes the prompt and picks the model and LoRAs, then the picture is made. It all runs on " +
                "your server: close the app and come back later, the pictures are in the gallery.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TemplatesButton(vm, "image") { p, _ -> vm.updateMultiText((if (vm.multiText.isBlank()) "" else vm.multiText.trim() + "\n\n") + p) }
            OutlinedTextField(vm.multiText, vm::updateMultiText, Modifier.fillMaxWidth(), minLines = 8, maxLines = 20,
                label = { Text("Ideas") },
                placeholder = { Text("a redhead in red latex on a leather sofa\n\na zombie bride in a foggy graveyard\n\n…") })
            Text("${ideas.size} idea${if (ideas.size == 1) "" else "s"} · up to 150", style = MaterialTheme.typography.bodyMedium)
            Text("Pictures per idea", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..4).forEach { n -> FilterChip(vm.multiCount == n, { vm.updateMultiCount(n) }, label = { Text("$n") }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Print the model and LoRAs", style = MaterialTheme.typography.bodyMedium)
                    Text("in a band under each picture", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(vm.multiLabel, vm::updateMultiLabel)
            }
            vm.currentPromptModel?.let { m ->
                Text("Prompt model: ${m.name} (change it on the Prompt tab)", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button({ vm.startBatch() }, Modifier.fillMaxWidth(),
                enabled = s?.isReady == true && ideas.isNotEmpty() && running == null && !vm.actionBusy) {
                IconLabel(Icons.Outlined.AutoAwesome, if (running != null) "A multi generation is running" else "Generate ${ideas.size * vm.multiCount} pictures")
            }
        }
        vm.batches.forEach { b -> BatchCard(vm, b) }
    }
}

@Composable
private fun BatchCard(vm: AppViewModel, b: Batch) {
    val time = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date((b.created * 1000).toLong()))
    SectionCard("$time · ${b.done} of ${b.items.size} made") {
        if (b.isRunning) {
            LinearProgressIndicator({ b.finished.toFloat() / b.items.size.coerceAtLeast(1) }, Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Running: you can close the app.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton({ vm.cancelBatch(b.id) }, enabled = !vm.actionBusy) { IconLabel(Icons.Outlined.Cancel, "Cancel the rest") }
            }
        } else Text(if (b.status == "cancelled") "Cancelled" else "Finished", style = MaterialTheme.typography.bodySmall)
        b.items.forEachIndexed { i, it -> ItemRow(vm, i + 1, it) }
        OutlinedButton({ vm.tab = Tab.GALLERY; vm.refreshGallery() }, Modifier.fillMaxWidth()) { IconLabel(Icons.Outlined.PhotoLibrary, "Open the gallery") }
    }
}

@Composable
private fun ItemRow(vm: AppViewModel, n: Int, it: BatchItem) {
    val c = vm.client
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$n. ${it.idea}", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(when (it.status) {
            "waiting" -> "waiting"
            "writing" -> "Prompt AI is writing the prompt…"
            "generating" -> "making the picture with ${it.model ?: ""}…"
            "done" -> "done · ${it.model ?: ""}"
            "cancelled" -> "cancelled"
            else -> "failed: ${it.error ?: ""}"
        }, style = MaterialTheme.typography.bodySmall, color = when (it.status) {
            "done" -> Ready
            "error" -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        })
        if (c != null && it.images.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            it.images.forEachIndexed { i, name ->
                AsyncImage(c.thumbUrl(name), null, vm.imageLoader,
                    Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { vm.viewer = it.images to i }, contentScale = ContentScale.Crop)
            }
        }
    }
}

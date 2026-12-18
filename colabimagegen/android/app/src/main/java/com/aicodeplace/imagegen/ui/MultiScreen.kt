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
import androidx.compose.runtime.key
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
    val video = vm.multiVideo
    val noVideoModel = video && s != null && s.videoModelsIn(vm.mode).isEmpty()
    val total = if (video) ideas.size else ideas.size * vm.multiCount

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        MediaSwitch(vm, com.aicodeplace.imagegen.Tab.MULTI)
        GpuNeeded(vm, "the multi generator")
        SectionCard("Multi generator", icon = Icons.Outlined.DynamicFeed) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(!video, { vm.updateMultiVideo(false) }, label = { IconLabel(Icons.Outlined.Image, "Photos") })
                FilterChip(video, { vm.updateMultiVideo(true) }, label = { IconLabel(Icons.Outlined.Movie, "Videos") })
            }
            val what = if (video) "video clip" else "picture"
            Text("Write one idea per paragraph, with a blank line between ideas. Each idea goes to Prompt AI, " +
                "which writes the prompt and picks the model and LoRAs, then the $what is made. It all runs on " +
                "your server: close the app and come back later, the ${what}s are in the gallery.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            key(video) {
                TemplatesButton(vm, if (video) "video" else "image") { p, _ -> vm.updateMultiText((if (vm.multiText.isBlank()) "" else vm.multiText.trim() + "\n\n") + p) }
            }
            OutlinedTextField(vm.multiText, vm::updateMultiText, Modifier.fillMaxWidth(), minLines = 8, maxLines = 20,
                label = { Text("Ideas") },
                placeholder = { Text(if (video) "a woman of 30 dances slowly in a neon-lit room, camera circles her\n\nwaves crash on black rocks at sunset, slow motion\n\n…"
                    else "a redhead in red latex on a leather sofa\n\na zombie bride in a foggy graveyard\n\n…") })
            Text("${ideas.size} idea${if (ideas.size == 1) "" else "s"} · up to 150", style = MaterialTheme.typography.bodyMedium)
            if (video) {
                Text("Length of each clip", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 2, 3, 4, 5).forEach { n ->
                        FilterChip(vm.multiSeconds == n, { vm.updateMultiSeconds(n) }, label = { Text(if (n == 0) "Auto" else "$n s") })
                    }
                }
                Text("One clip per idea, made with the video model and its LoRAs. Auto lets Prompt AI pick 2–5 s. " +
                    "A clip takes several minutes, so a long list runs for hours.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (noVideoModel) Text("There is no video model on the server.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            } else {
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
            }
            vm.currentPromptModel?.let { m ->
                Text("Prompt model: ${m.name} (change it on the Prompt tab)", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button({ vm.startBatch() }, Modifier.fillMaxWidth(),
                enabled = s?.isReady == true && ideas.isNotEmpty() && running == null && !vm.actionBusy && !noVideoModel) {
                val noun = if (video) (if (total == 1) "video" else "videos") else (if (total == 1) "picture" else "pictures")
                IconLabel(Icons.Outlined.AutoAwesome, if (running != null) "A multi generation is running" else "Generate $total $noun")
            }
        }
        vm.batches.forEach { b -> BatchCard(vm, b) }
    }
}

@Composable
private fun BatchCard(vm: AppViewModel, b: Batch) {
    val time = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date((b.created * 1000).toLong()))
    SectionCard("$time · ${if (b.isVideo) "videos · " else ""}${b.done} of ${b.items.size} made") {
        if (b.isRunning) {
            LinearProgressIndicator({ b.finished.toFloat() / b.items.size.coerceAtLeast(1) }, Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Running: you can close the app.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton({ vm.cancelBatch(b.id) }, enabled = !vm.actionBusy) { IconLabel(Icons.Outlined.Cancel, "Cancel the rest") }
            }
        } else Text(if (b.status == "cancelled") "Cancelled" else "Finished", style = MaterialTheme.typography.bodySmall)
        b.items.forEachIndexed { i, it -> ItemRow(vm, i + 1, it, b.isVideo) }
        OutlinedButton({ vm.tab = Tab.GALLERY; vm.refreshGallery() }, Modifier.fillMaxWidth()) { IconLabel(Icons.Outlined.PhotoLibrary, "Open the gallery") }
    }
}

@Composable
private fun ItemRow(vm: AppViewModel, n: Int, it: BatchItem, video: Boolean) {
    val c = vm.client
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$n. ${it.idea}", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(when (it.status) {
            "waiting" -> "waiting"
            "writing" -> "Prompt AI is writing the prompt…"
            "generating" -> "making the ${if (video) "video" else "picture"} with ${it.model ?: ""}…"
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

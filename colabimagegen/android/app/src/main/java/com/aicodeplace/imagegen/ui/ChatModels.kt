package com.aicodeplace.imagegen.ui

import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.Tab
import com.aicodeplace.imagegen.core.LlmModel

/** "Start the GPU first" card for the tabs that need a running session. */
@Composable
fun GpuNeeded(vm: AppViewModel, what: String) {
    val s = vm.state
    if (s?.isReady == true) return
    SectionCard {
        Text(if (s?.state == "starting") "The GPU is still starting." else "The GPU is not running: $what needs it.",
            style = MaterialTheme.typography.bodyMedium)
        if (s?.state != "starting") {
            OutlinedButton({ vm.tab = Tab.SESSION }, Modifier.fillMaxWidth()) { IconLabel(Icons.Outlined.Bolt, "Go to GPU and start it") }
        }
    }
}

fun llmStateText(m: LlmModel): String = when (m.state) {
    "ready" -> "Loaded and ready"
    "starting" -> m.progress.ifBlank { "Starting…" }
    "downloading", "loading" -> m.progress.ifBlank { m.state.replaceFirstChar { it.uppercase() } + "…" }
    "error" -> "Failed: ${m.error ?: "unknown error"}"
    else -> "Not loaded"
}

/** Pick a chat model of one role, see its state, start or stop it. */
@Composable
fun LlmModelCard(vm: AppViewModel, title: String, models: List<LlmModel>, current: LlmModel?, note: String,
                 onPick: (String) -> Unit) {
    SectionCard(title) {
        if (current == null) {
            Text("No model of this kind on the server.", style = MaterialTheme.typography.bodyMedium)
            return@SectionCard
        }
        if (models.size > 1) {
            Picker("Model", current, models, enabled = !current.isBusy,
                text = { m -> m.name + (m.sizeGb?.let { "  · ${"%.1f".format(it)} GB" } ?: "") + if (m.isReady) "  ✓" else "" }
            ) { onPick(it.name) }
        } else {
            Text(current.name, style = MaterialTheme.typography.titleMedium)
        }
        if (current.title.isNotBlank()) Text(current.title, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(llmStateText(current), style = MaterialTheme.typography.bodyMedium,
            color = when (current.state) {
                "ready" -> Ready
                "error" -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurface
            })
        if (current.isBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val gpuOk = vm.state?.isReady == true
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (current.isReady || current.isBusy) {
                OutlinedButton({ vm.stopLlm(current.name) }, enabled = gpuOk) { IconLabel(Icons.Outlined.Stop, "Stop and unload") }
            } else {
                Button({ vm.startLlm(current.name) }, enabled = gpuOk) { IconLabel(Icons.Outlined.PlayArrow, "Start") }
            }
        }
        if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

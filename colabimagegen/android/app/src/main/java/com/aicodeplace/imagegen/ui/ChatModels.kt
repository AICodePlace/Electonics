package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    val starting = s?.state == "starting"
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(c.surfaceContainer)
            .border(1.dp, c.outlineVariant, MaterialTheme.shapes.small)
            .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (starting) Busy else Off))
        Spacer(Modifier.width(10.dp))
        Text(if (starting) "The GPU is starting…" else "The GPU is off", Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium)
        if (!starting) TextButton({ vm.tab = Tab.SESSION }) { IconLabel(Icons.Outlined.Bolt, "Start GPU") }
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

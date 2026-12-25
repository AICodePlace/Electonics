package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.ModelRow
import kotlinx.coroutines.delay

/** Settings, Models: every model by use (agent, chat, video, images), with Download, Start and Stop. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(vm: AppViewModel, snack: SnackbarHostState) {
    val o = vm.modelsOverview
    var q by remember { mutableStateOf("") }
    val closed = remember { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(Unit) { while (true) { vm.refreshModels(); delay(3000) } }
    val ready = o?.gpu == "ready"
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Models") },
                navigationIcon = { IconButton({ vm.showModels = false }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = {
                    HelpButton("MODELS")
                    IconButton({ vm.refreshModels() }) { Icon(Icons.Outlined.Refresh, "Refresh") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(if (ready) "Download puts a model on the GPU's disk, Start loads it, Stop frees the GPU. Models also start and stop by themselves when a job needs them."
                    else "The GPU is off: start it on the GPU tab to download, start or stop models.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Find a model") },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) })
            }
            if (o == null) item { Text("Loading…") }
            o?.groups?.forEach { g ->
                val shown = g.models.filter { q.isBlank() || it.name.contains(q.trim(), true) || it.title.contains(q.trim(), true) }
                val open = closed[g.id] != true || q.isNotBlank()
                val running = g.models.count { it.state == "ready" }
                item(key = "h-" + g.id) {
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { closed[g.id] = open }
                        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(g.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text("${if (running > 0) "$running running · " else ""}${g.models.size}",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "Hide" else "Show")
                    }
                }
                if (open) {
                    if (shown.isEmpty()) item(key = "e-" + g.id) {
                        Text(if (g.models.isEmpty()) "None in your catalog." else "Nothing matches.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(shown, key = { g.id + "/" + it.name }) { m -> ModelCard(vm, m, ready) }
                }
                item(key = "d-" + g.id) { HorizontalDivider() }
            }
        }
    }
}

private fun stateText(m: ModelRow) = when (m.state) {
    "ready" -> "Running"
    "loading", "starting" -> m.progress.ifBlank { "Starting" }.replaceFirstChar { it.uppercase() }
    "downloading", "queued" -> m.progress.ifBlank { "Downloading" }.replaceFirstChar { it.uppercase() }
    "error" -> "Failed" + (m.error?.let { ": $it" } ?: "")
    else -> if (m.downloaded) "Downloaded" else "Not downloaded"
}

private fun stateColor(m: ModelRow) = when (m.state) {
    "ready" -> Ready
    "error" -> Color(0xFFEF4444)
    "off" -> Off
    else -> Busy
}

@Composable
private fun ModelCard(vm: AppViewModel, m: ModelRow, ready: Boolean) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val info = listOfNotNull(m.title.takeIf { it.isNotBlank() && it != m.name }, m.sizeGb?.let { "$it GB" }, m.category.takeIf { it.isNotBlank() })
                if (info.isNotEmpty()) Text(info.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(stateColor(m)))
                    Spacer(Modifier.width(6.dp))
                    Text(stateText(m), style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (m.state == "error") Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurface)
                }
            }
            if (!m.downloaded && !m.busy && m.state != "ready")
                IconButton({ vm.modelAction(m, "download") }, enabled = ready) { Icon(Icons.Outlined.Download, "Download ${m.name}") }
            if (m.state == "ready" || (m.kind == "llm" && m.busy))
                IconButton({ vm.modelAction(m, "stop") }, enabled = ready) { Icon(Icons.Outlined.StopCircle, "Stop ${m.name}") }
            else
                IconButton({ vm.modelAction(m, "start") }, enabled = ready && !m.busy) { Icon(Icons.Outlined.PlayArrow, "Start ${m.name}") }
        }
    }
}

package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.Tab
import com.aicodeplace.imagegen.core.ServerState
import kotlinx.coroutines.launch

@Composable
fun SessionScreen(vm: AppViewModel) {
    val s = vm.state
    var confirmStop by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        vm.connError?.let {
            SectionCard {
                Text("Can't reach your server", style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error)
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
        }
        StatusCard(s)

        when (s?.state) {
            "ready" -> ReadyActions(vm, s, onStop = { confirmStop = true })
            "starting" -> OutlinedButton(
                onClick = { confirmStop = true }, modifier = Modifier.fillMaxWidth(), enabled = !vm.actionBusy,
            ) { Text("Cancel and delete the session") }
            "stopping" -> {}
            null -> {}
            else -> StartCard(vm, s)
        }

        if (s?.isReady == true) {
            SectionCard("Model") {
                Picker("Loaded model", s.model ?: "", s.models.keys.toList(), enabled = !vm.actionBusy,
                    text = { "$it  (${s.models[it] ?: ""})" }) { if (it != s.model) vm.loadModel(it) }
                Text("${s.loras.size} LoRAs: " + s.loras.joinToString { it.name }.ifEmpty { "none" },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { showAdd = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Add a model or LoRA")
                }
            }
        }

        if (s != null) {
            SectionCard("Auto-stop") {
                Text("Stop the GPU by itself when no image has been made for:",
                    style = MaterialTheme.typography.bodyMedium)
                val opts = listOf(0.0, 15.0, 30.0, 60.0, 120.0)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    opts.forEach { m ->
                        FilterChip(
                            selected = s.autoStopMinutes == m, enabled = !vm.actionBusy,
                            onClick = { vm.setAutoStop(m) },
                            label = { Text(if (m == 0.0) "Never" else minutesText(m)) },
                        )
                    }
                }
            }
        }

        if (s != null && s.state != "off") {
            TextButton(onClick = { scope.launch { log = "Loading…"; log = vm.fetchLog() } }) { Text("Show server log") }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Stop and delete the session?") },
            text = {
                Text("The GPU is released and stops using compute units. Your images are already copied to your " +
                    "server. Models load again next time (a few minutes).")
            },
            confirmButton = {
                Button(
                    onClick = { confirmStop = false; vm.stopSession() },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Stop & delete") }
            },
            dismissButton = { TextButton({ confirmStop = false }) { Text("Keep running") } },
        )
    }
    if (showAdd) AddModelDialog(vm) { showAdd = false }
    log?.let { text ->
        AlertDialog(
            onDismissRequest = { log = null },
            title = { Text("Server log") },
            text = {
                SelectionContainer {
                    Text(text.ifBlank { "(empty)" }, fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                        modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()))
                }
            },
            confirmButton = { TextButton({ log = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun StatusCard(s: ServerState?) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(stateColor(s)))
            Spacer(Modifier.width(10.dp))
            Text(
                when (s?.state) {
                    "ready" -> "GPU ready"
                    "starting" -> "Starting the GPU…"
                    "stopping" -> "Stopping…"
                    "error" -> "Something went wrong"
                    "off" -> "No GPU running"
                    else -> "Connecting…"
                },
                style = MaterialTheme.typography.titleLarge,
            )
        }
        if (s == null) return@SectionCard
        if (s.message.isNotBlank()) Text(s.message, style = MaterialTheme.typography.bodyMedium)
        if (s.isBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (s.state == "starting") {
            Text("The first start takes about 5 minutes: Colab installs packages and downloads the model.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (s.isReady) {
            s.gpuInfo?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            s.stopsInMinutes?.let {
                Text("Stops by itself in ${minutesText(it)} if unused.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

@Composable
private fun StartCard(vm: AppViewModel, s: ServerState) {
    SectionCard("Start a GPU") {
        val gpus = s.gpus
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            gpus.forEachIndexed { i, g ->
                SegmentedButton(
                    selected = vm.gpu == g, onClick = { vm.gpu = g },
                    shape = SegmentedButtonDefaults.itemShape(i, gpus.size),
                ) { Text(g) }
            }
        }
        Text(
            when (vm.gpu) {
                "T4" -> "T4: cheapest, about 2–3× slower. Available on the free tier."
                "L4" -> "L4: good speed for SDXL, low cost. Recommended."
                "A100" -> "A100: fast, uses many more compute units."
                else -> "H100: fastest and most expensive."
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = { vm.startSession() }, enabled = !vm.actionBusy,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text("Start ${vm.gpu} GPU", style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun ReadyActions(vm: AppViewModel, s: ServerState, onStop: () -> Unit) {
    val uri = LocalUriHandler.current
    val clip = LocalClipboardManager.current
    Button(onClick = { vm.tab = Tab.CREATE }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        Text("Create images", style = MaterialTheme.typography.titleMedium)
    }
    s.uiUrl?.let { url ->
        SectionCard("Web UI") {
            Text("The full web interface, in the browser.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("User: ${s.uiUser}", style = MaterialTheme.typography.bodyMedium)
                    Text("Password: ${s.uiPassword}", style = MaterialTheme.typography.bodyMedium)
                }
                IconButton({ clip.setText(AnnotatedString(s.uiPassword ?: "")) }) {
                    Icon(Icons.Outlined.ContentCopy, "Copy password")
                }
            }
            OutlinedButton(onClick = { runCatching { uri.openUri(url) } }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.OpenInBrowser, null)
                Spacer(Modifier.width(8.dp))
                Text("Open web UI")
            }
        }
    }
    Button(
        onClick = onStop, enabled = !vm.actionBusy, modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
    ) { Text("Stop & delete session") }
}

@Composable
private fun AddModelDialog(vm: AppViewModel, onClose: () -> Unit) {
    var lora by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("") }
    var arch by remember { mutableStateOf("sdxl") }
    var weight by remember { mutableStateOf(1f) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add a model or LoRA") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(lora, { lora = true }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("LoRA") }
                    SegmentedButton(!lora, { lora = false }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Model") }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(
                    source, { source = it }, singleLine = true,
                    label = { Text(if (lora) "Download link (.safetensors)" else "HF repo or .safetensors link") },
                )
                Text(
                    "Civitai links work when CIVITAI_TOKEN is set on the server. A model can also be a Hugging " +
                        "Face repo like owner/name.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(arch == "sdxl", { arch = "sdxl" }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("SDXL") }
                    SegmentedButton(arch == "sd15", { arch = "sd15" }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("SD 1.5") }
                }
                if (lora) {
                    Text("Default weight: ${"%.2f".format(weight)}")
                    Slider(weight, { weight = it }, valueRange = -1f..2f)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { vm.addModel(if (lora) "loras" else "models", name, source, arch, weight.toDouble(), onClose) },
                enabled = name.isNotBlank() && source.isNotBlank() && !vm.actionBusy,
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

package com.aicodeplace.imagegen.ui

import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.background
import com.aicodeplace.imagegen.core.GpuOption
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.LaunchedEffect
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
import com.aicodeplace.imagegen.core.ColabSession
import com.aicodeplace.imagegen.core.ServerState
import kotlinx.coroutines.launch

@Composable
fun SessionScreen(vm: AppViewModel) {
    val s = vm.state
    var confirmStop by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<ColabSession?>(null) }
    var confirmJoin by remember { mutableStateOf<ColabSession?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(vm.client) { if (vm.colabSessions == null) vm.refreshColabSessions() }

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
        SubTabs(vm.gpuSub) { vm.updateGpuSub(it) }
        when (vm.gpuSub) {
            "manage" -> ManageSection(vm, s)
            "train" -> {
                if (s?.isReady != true) GpuLine(s)
                TrainSection(vm)
            }
            else -> ServerSection(vm, s, onStop = { confirmStop = true }, onDelete = { confirmDelete = it },
                onJoin = { confirmJoin = it }, onLog = { scope.launch { log = "Loading…"; log = vm.fetchLog() } })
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
    confirmDelete?.let { cs ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete ${cs.label}?") },
            text = {
                Text(
                    (if (cs.ours) "This is the session ImageGen uses. Images not yet copied to your server are lost. "
                    else "This session was not started by ImageGen (maybe a notebook in your browser). ") +
                        "The ${cs.hardware ?: ""} VM is released and stops using compute units."
                )
            },
            confirmButton = {
                Button(
                    onClick = { confirmDelete = null; vm.deleteColabSession(cs.key, cs.label) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirmDelete = null }) { Text("Cancel") } },
        )
    }
    confirmJoin?.let { cs ->
        AlertDialog(
            onDismissRequest = { confirmJoin = null },
            title = { Text(if (cs.ours) "Reconnect to ${cs.label}?" else if (cs.adoptable) "Adopt ${cs.label}?" else "Join ${cs.label}?") },
            text = {
                Text("ImageGen uses this running ${cs.hardware ?: ""} VM instead of starting a new one. If the image " +
                    "server is not running on it, it is started (a few minutes)." +
                    if (cs.adoptable) " From then on it is ImageGen's session: Stop in the app deletes it." else "")
            },
            confirmButton = {
                Button(onClick = { confirmJoin = null; vm.joinColabSession(cs.key, cs.label) }) {
                    Text(if (cs.ours) "Reconnect" else if (cs.adoptable) "Adopt" else "Join")
                }
            },
            dismissButton = { TextButton({ confirmJoin = null }) { Text("Cancel") } },
        )
    }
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
private fun SubTabs(sub: String, onPick: (String) -> Unit) {
    val tabs = listOf(Triple("server", "Server", Icons.Outlined.Dns), Triple("manage", "Manage", Icons.Outlined.Layers),
        Triple("train", "Train", Icons.Outlined.FitnessCenter))
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        tabs.forEachIndexed { i, (id, label, icon) ->
            SegmentedButton(
                selected = sub == id, onClick = { onPick(id) },
                shape = SegmentedButtonDefaults.itemShape(i, tabs.size),
                icon = { Icon(icon, null, Modifier.size(18.dp)) },
            ) { Text(label) }
        }
    }
}

/** One line on the GPU, for the tabs that need it running. */
@Composable
private fun GpuLine(s: ServerState?) {
    Text(
        when (s?.state) {
            "ready" -> "GPU ready"
            "starting" -> "Starting the GPU…"
            null -> "Connecting…"
            else -> "No GPU running: start one on Server"
        },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ServerSection(vm: AppViewModel, s: ServerState?, onStop: () -> Unit, onDelete: (ColabSession) -> Unit,
                          onJoin: (ColabSession) -> Unit, onLog: () -> Unit) {
    StatusCard(s)
    if (s?.stuck == true) StuckCard(vm, s)

    when (s?.state) {
        "ready" -> ReadyActions(vm, s, onStop = onStop)
        "starting" -> OutlinedButton(
            onClick = onStop, modifier = Modifier.fillMaxWidth(), enabled = !vm.actionBusy,
        ) { IconLabel(Icons.Outlined.Cancel, "Cancel and delete the session") }
        "stopping" -> {}
        null -> {}
        else -> StartCard(vm, s)
    }

    ColabSessionsCard(vm, onDelete = onDelete, onJoin = onJoin)

    if (s != null) {
        SectionCard("Start with and GPU options", icon = Icons.Outlined.Layers) {
            Text("What a new GPU loads first:", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = s.startWith == "pictures", enabled = !vm.actionBusy,
                    onClick = { vm.setStartWith("pictures") }, label = { Text("Picture model") })
                FilterChip(selected = s.startWith == "agent", enabled = !vm.actionBusy,
                    onClick = { vm.setStartWith("agent") }, label = { Text("Agent model only") })
            }
            if (s.startWith == "agent") {
                Text("No picture model at start: the agent's chat model downloads and loads. The first picture loads its model then.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("High RAM")
                    Text("A machine with more memory (Colab Pro or Pro+). Not for L4, which has one size.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.material3.Switch(s.highMem, { vm.setGpuSettings(highMem = it) }, enabled = !vm.actionBusy)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Try a smaller GPU if it isn't free")
                    Text("G4 → A100 80GB → A100 → L4 → T4: when Colab has none of the one you picked, the next one is tried. Events says which one started.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.material3.Switch(s.fallback, { vm.setGpuSettings(fallback = it) }, enabled = !vm.actionBusy)
            }
        }
        SectionCard("Auto-stop", icon = Icons.Outlined.Timer) {
            Text("Stop the GPU by itself when no image has been made for:",
                style = MaterialTheme.typography.bodyMedium)
            val opts = listOf(0.0, 15.0, 30.0, 60.0, 120.0, 240.0)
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
        TextButton(onClick = onLog) { IconLabel(Icons.Outlined.Description, "Show server log") }
    }
}

@Composable
private fun ManageSection(vm: AppViewModel, s: ServerState?) {
    if (s?.isReady != true) GpuLine(s)
    if (s != null) {
        SectionCard("Models & LoRAs", icon = Icons.Outlined.Layers) {
            if (s.isReady) {
                Picker("Loaded model", s.model ?: "", s.models.keys.toList(), enabled = !vm.actionBusy,
                    family = { s.familyOf(it) ?: s.models[it] }) { if (it != s.model) vm.loadModel(it) }
                if (s.model != null) {
                    OutlinedButton(onClick = { vm.unloadModel() }, enabled = !vm.actionBusy, modifier = Modifier.fillMaxWidth()) {
                        Text("Unload picture model (free the GPU)")
                    }
                }
            } else {
                Text("Starts with: ${s.defaultModel ?: "?"}", style = MaterialTheme.typography.bodyMedium)
            }
            Text("${s.models.size} models · ${s.loras.size} LoRAs, kept on your server",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { vm.openCatalog() }, modifier = Modifier.fillMaxWidth()) {
                IconLabel(Icons.Outlined.Tune, "Manage models & LoRAs")
            }
            OutlinedButton(onClick = { vm.openRules() }, modifier = Modifier.fillMaxWidth()) {
                IconLabel(Icons.Outlined.Rule, "Rules & keywords")
            }
        }
    }

    if (s?.isReady == true) DownloadCard(vm, s)
    else if (s != null) {
        Text("Start the GPU to put models and LoRAs on it ahead of time.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            s.gpuOptions.firstOrNull { it.id == s.gpu }?.let {
                Text("${it.label} VM: about ${it.cuPerHour} compute units per hour while it runs.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            s.stopsInMinutes?.let {
                Text("Stops by itself in ${minutesText(it)} if unused.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

@Composable
private fun StartCard(vm: AppViewModel, s: ServerState) {
    val options = s.gpuOptions.filter { it.id in s.gpus }.ifEmpty { s.gpuOptions }
    // A saved choice the server no longer offers falls back to L4.
    val chosen = options.firstOrNull { it.id == vm.gpu } ?: options.firstOrNull { it.id == "L4" } ?: options.first()
    SectionCard("Start a GPU", icon = Icons.Outlined.Memory) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { g -> GpuRow(g, g.id == chosen.id) { vm.gpu = g.id } }
        }
        Text("CU = Colab compute units. You pay while the VM runs, also when idle: stop it when done.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(
            onClick = { vm.gpu = chosen.id; vm.startSession() }, enabled = !vm.actionBusy,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { IconLabel(Icons.Outlined.PlayArrow, "Start ${chosen.label} · ${chosen.cuPerHour} CU/hr", style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun GpuRow(g: GpuOption, selected: Boolean, onClick: () -> Unit) {
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .border(if (selected) 2.dp else 1.dp, border, RoundedCornerShape(12.dp))
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(g.label + if (g.id == "L4") "  (default)" else "", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium)
                Text("${g.cuPerHour} CU/hr", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
            }
            Text((if (g.vramGb > 0) "${g.vramGb} GB GPU · " else "") + g.note,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ReadyActions(vm: AppViewModel, s: ServerState, onStop: () -> Unit) {
    val uri = LocalUriHandler.current
    val clip = LocalClipboardManager.current
    Button(onClick = { vm.tab = Tab.CREATE }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        IconLabel(Icons.Outlined.AutoAwesome, "Create images", style = MaterialTheme.typography.titleMedium)
    }
    s.uiUrl?.let { url ->
        SectionCard("Web UI", icon = Icons.Outlined.Language) {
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
    ) { IconLabel(Icons.Outlined.PowerSettingsNew, "Stop & delete session") }
}

@Composable
private fun StuckCard(vm: AppViewModel, s: ServerState) {
    val secs = s.colabCalls.maxOfOrNull { it.seconds }?.toInt() ?: 0
    SectionCard {
        Text("The GPU is not answering", style = MaterialTheme.typography.titleMedium, color = Busy)
        Text("A Colab call has had no answer for $secs s. ImageGen stops it and tries again at 60 s by itself; " +
            "you can stop it now. If it keeps happening, delete the session below and start a new one.",
            style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.cancelStuck() }, enabled = !vm.actionBusy) { IconLabel(Icons.Outlined.Cancel, "Cancel stuck call") }
            OutlinedButton(onClick = { vm.tab = Tab.EVENTS }) { IconLabel(Icons.Outlined.Notifications, "Events") }
        }
    }
}

@Composable
private fun ColabSessionsCard(vm: AppViewModel, onDelete: (ColabSession) -> Unit, onJoin: (ColabSession) -> Unit) {
    val list = vm.colabSessions
    val canJoin = vm.state?.state in setOf("off", "error")
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Colab sessions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (vm.sessionsLoading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else IconButton({ vm.refreshColabSessions() }) { Icon(Icons.Outlined.Refresh, "Refresh sessions") }
        }
        if (list != null && list.balance != null) {
            Text("Balance ${"%.1f".format(list.balance)} units" +
                (list.ratePerHour?.let { " · using ${"%.2f".format(it)}/h now" } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        vm.sessionsError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        when {
            list == null -> Text(if (vm.sessionsLoading) "Asking Colab…" else "Tap refresh to list them.",
                style = MaterialTheme.typography.bodyMedium)
            list.sessions.isEmpty() -> Text("No sessions running on your account: nothing is using compute units.",
                style = MaterialTheme.typography.bodyMedium)
            else -> list.sessions.forEachIndexed { i, cs ->
                if (i > 0) HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(if (cs.ours || cs.training) Ready else Off))
                        Spacer(Modifier.width(8.dp))
                        Text("${cs.hardware ?: "?"} · ${cs.label}", style = MaterialTheme.typography.bodyLarge)
                    }
                    Text(
                        when {
                            cs.ours -> "Used by ImageGen"
                        cs.training -> "Training a LoRA: stopped by itself when the training ends"
                            cs.joinable -> "Started by this server, not in use"
                            cs.adoptable -> "Started outside ImageGen (e.g. on the Colab website): Adopt to use it in ImageGen"
                            else -> "Started outside ImageGen: can only be deleted"
                        } + (cs.shape?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if ((cs.joinable || cs.adoptable) && canJoin) {
                            OutlinedButton(onClick = { onJoin(cs) }, enabled = !vm.actionBusy) {
                                IconLabel(Icons.Outlined.Link, if (cs.ours) "Reconnect" else if (cs.adoptable) "Adopt" else "Join")
                            }
                        }
                        OutlinedButton(
                            onClick = { onDelete(cs) }, enabled = !vm.sessionsLoading,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) { IconLabel(Icons.Outlined.Delete, "Delete") }
                    }
                }
            }
        }
    }
}

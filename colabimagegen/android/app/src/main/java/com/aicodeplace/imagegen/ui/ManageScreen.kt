package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Surface
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.ManagedLlm

private val VIEWS = listOf("models" to "Picture models", "loras" to "LoRAs", "chat" to "Chat models", "find" to "Find")
private val ROLES = listOf("chat" to "Chat, role play & stories", "prompt" to "Agent & Prompt AI")

/** Manage: picture models and LoRAs (edit, remove, add), chat models (rename, remove, put back) and Find. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageScreen(vm: AppViewModel, snack: SnackbarHostState) {
    LaunchedEffect(Unit) { vm.refreshCatalog() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VIEWS.forEach { (id, label) -> FilterChip(vm.manageView == id, { vm.manageView = id }, label = { Text(label) }) }
            }
            HelpButton("MANAGE")
        }
        Column(Modifier.weight(1f)) {
            when (vm.manageView) {
                "loras" -> CatalogScreen(vm, snack, embedded = true, show = "loras")
                "chat" -> ChatModelList(vm)
                "find" -> SearchScreen(vm, snack, embedded = true)
                else -> CatalogScreen(vm, snack, embedded = true, show = "models")
            }
        }
        AgentPickBar(vm)
    }
    ChooseModel(vm)
}

/** What is gathered for the Agent: the model, its LoRAs, and the button that opens the Agent with them. */
@Composable
private fun AgentPickBar(vm: AppViewModel) {
    val p = vm.agentPick ?: return
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 2.dp) {
        Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.SmartToy, null)
            Column(Modifier.weight(1f)) {
                Text(p.model, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (p.loras.isEmpty()) "No LoRAs yet: tap the robot on a LoRA to add it (up to 4)"
                    else p.loras.joinToString(", ") { "${it.name} ${it.weight}" + if (it.words.isEmpty()) "" else " (${it.words.joinToString(", ")})" },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            IconButton({ vm.agentPickClear() }) { Icon(Icons.Outlined.Close, "Clear") }
            Button({ vm.agentPickSend() }) { IconLabel(Icons.AutoMirrored.Outlined.Send, "Agent") }
        }
    }
}

/** The robot on a LoRA: a model it works with (a drop-down list) and the keywords to use (tap several; none: the
 *  agent picks). Add puts it with the others gathered for the Agent. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChooseModel(vm: AppViewModel) {
    val c = vm.agentChoosing ?: return
    val families = vm.state?.modelFamilies.orEmpty()
    var model by remember(c) { mutableStateOf(c.model) }
    var words by remember(c) { mutableStateOf(c.picked) }
    AlertDialog(
        onDismissRequest = { vm.agentChoosing = null },
        title = { Text("${c.lora} for the Agent") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Picker("Model (${c.models.size} work with it)", model, c.models, Modifier.fillMaxWidth(),
                    text = { it }, family = { families[it] }) { model = it }
                Text(if (words.isEmpty()) "Keywords (none picked: the agent picks)" else "Keywords · ${words.size} picked",
                    style = MaterialTheme.typography.labelLarge)
                if (c.words.isEmpty()) Text("This LoRA has no keywords.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    c.words.forEach { w ->
                        FilterChip(w in words, { words = if (w in words) words - w else words + w }, label = { Text(w) })
                    }
                }
                Text("Then tap the robot on more LoRAs (up to 4), and Agent in the bar to write what to make.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button({ vm.agentAddLora(model, AppViewModel.AgentLora(c.lora, c.weight, words)) }) { Text("Add") } },
        dismissButton = { TextButton({ vm.agentChoosing = null }) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatModelList(vm: AppViewModel) {
    LaunchedEffect(Unit) { vm.loadManagedLlms() }
    var editing by remember { mutableStateOf<ManagedLlm?>(null) }
    var removing by remember { mutableStateOf<ManagedLlm?>(null) }
    val list = vm.managedLlms
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("The chat models the server offers. Rename one, or remove it from every list (Settings, the agent, " +
                "stories, Models on the GPU). Removed keeps it, so you can put it back.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            OutlinedButton({ vm.showModels = true }, Modifier.fillMaxWidth()) { IconLabel(Icons.Outlined.Memory, "Models on the GPU: download, start, stop") }
        }
        if (list == null) item { CircularProgressIndicator(Modifier.padding(24.dp)) } else {
            ROLES.forEach { (role, title) ->
                val rows = list.filter { !it.removed && it.role == role }
                if (rows.isNotEmpty()) item {
                    SectionCard(title) {
                        rows.forEach { m ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(m.name + (m.sizeGb?.let { " · $it GB" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                                    if (m.title.isNotBlank()) Text(m.title, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton({ editing = m }) { Icon(Icons.Outlined.Edit, "Edit") }
                                IconButton({ removing = m }) { Icon(Icons.Outlined.Delete, "Remove") }
                            }
                        }
                    }
                }
            }
            val removed = list.filter { it.removed }
            if (removed.isNotEmpty()) item {
                SectionCard("Removed (${removed.size})") {
                    removed.forEach { m ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.name, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(ROLES.toMap()[m.role] ?: m.role, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton({ vm.editLlm(m.name, removed = false) }) { IconLabel(Icons.Outlined.Restore, "Put back") }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.padding(24.dp)) }
    }
    editing?.let { m ->
        var title by remember(m.name) { mutableStateOf(m.title) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit ${m.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), minLines = 2,
                        label = { Text("Description shown with it") }, supportingText = { Text("Empty brings back the original text.") })
                    Text("Source: ${m.source.ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { Button({ editing = null; vm.editLlm(m.name, title = title) }) { Text("Save") } },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } },
        )
    }
    removing?.let { m ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${m.name}?") },
            text = { Text("It leaves every list and is stopped if it is on the GPU. It stays under Removed, so you can put it back.") },
            confirmButton = {
                Button({ removing = null; vm.editLlm(m.name, removed = true) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Remove") }
            },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } },
        )
    }
}

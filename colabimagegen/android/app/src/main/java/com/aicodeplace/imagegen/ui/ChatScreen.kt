package com.aicodeplace.imagegen.ui

import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.Character
import com.aicodeplace.imagegen.core.ChatMsg

/** Roleplay chat with a character, run by the big chat model (which has the GPU to itself). */
@Composable
fun ChatScreen(vm: AppViewModel) {
    val m = vm.currentChatModel
    val c = vm.character
    var showModel by remember { mutableStateOf(m?.isReady != true) }
    var editing by remember { mutableStateOf<Character?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val shown = buildList {
        if (!c?.greeting.isNullOrBlank()) add(ChatMsg("assistant", c!!.greeting))
        addAll(vm.chatMessages)
        if (vm.replying) add(ChatMsg("assistant", vm.replyText.ifBlank { "…" }))
    }
    // Keep the newest message in view, also when the keyboard opens and the list gets shorter.
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(shown.size, vm.replyText.length, keyboard) { if (shown.isNotEmpty()) list.animateScrollToItem(shown.size - 1) }
    val context = LocalContext.current
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.exportChat(context, uri)
    }
    LaunchedEffect(m?.name, m?.isReady) { if (m?.isReady == true) showModel = false }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GpuNeeded(vm, "the chat")
            // Model: a one-line summary, unfolds to pick, start and stop.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (m?.name ?: "No chat model") + " · " + (m?.let { llmStateText(it) } ?: ""),
                    Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    color = if (m?.isReady == true) Ready else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton({ showModel = !showModel }) {
                    Icon(if (showModel) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, "Chat model")
                }
            }
            if (showModel || m?.isBusy == true) Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                LlmModelCard(
                    vm, "Chat model", vm.llmsFor("chat"), m,
                    "Uses the whole GPU: images and videos wait until you stop it. The first start in a " +
                        "GPU session downloads it (a few minutes).",
                ) { vm.selectChatModel(it) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Picker("Character", c, vm.characters, enabled = !vm.replying, text = { it?.name ?: "" }) {
                        if (it != null) vm.selectCharacter(it.id)
                    }
                }
                IconButton({ editing = c }, enabled = c != null && !vm.replying) { Icon(Icons.Outlined.Edit, "Edit character") }
                IconButton({ editing = Character(name = "") }, enabled = !vm.replying) { Icon(Icons.Outlined.Add, "New character") }
            }
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = list,
            contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (shown.isEmpty()) item {
                Text("Say something to start the scene.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(shown) { msg -> Bubble(msg, if (msg.role == "user") c?.userName ?: "You" else c?.name ?: "") }
        }

        if (vm.replying) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("${c?.name ?: ""} is ${vm.replyStatus.ifBlank { "writing" }}…".replace("……", "…"),
                Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ vm.regenerate() }, enabled = !vm.replying && vm.chatMessages.lastOrNull()?.role == "assistant") {
                Icon(Icons.Outlined.Refresh, "Write the reply again")
            }
            IconButton({ vm.undoChat() }, enabled = !vm.replying && vm.chatMessages.isNotEmpty()) {
                Icon(Icons.Outlined.Undo, "Take back the last message")
            }
            IconButton({ confirmClear = true }, enabled = !vm.replying && vm.chatMessages.isNotEmpty()) {
                Icon(Icons.Outlined.Delete, "Start the chat over")
            }
            IconButton({ exporter.launch(vm.chatFileName()) }, enabled = vm.chatMessages.isNotEmpty()) {
                Icon(Icons.Outlined.FileDownload, "Save the chat as a text file")
            }
            Text(if (m?.isReady == true) "" else "Start the chat model to talk.", Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.padding(start = 12.dp, end = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), maxLines = 5,
                placeholder = { Text("Message ${c?.name ?: ""} (empty: let them go on)") })
            IconButton(
                { vm.sendChat(input); input = "" },
                enabled = m?.isReady == true && !vm.replying,
            ) { Icon(Icons.AutoMirrored.Outlined.Send, "Send") }
        }
    }

    editing?.let { e -> CharacterDialog(vm, e) { editing = null } }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Start over?") },
        text = { Text("This deletes the conversation with ${c?.name}. The character stays.") },
        confirmButton = { Button({ vm.clearChat(); confirmClear = false }) { Text("Start over") } },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Bubble(msg: ChatMsg, who: String) {
    val mine = msg.role == "user"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(14.dp))
                .background(if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(who, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(msg.content, style = MaterialTheme.typography.bodyMedium,
                fontStyle = if (msg.content.startsWith("*") && msg.content.endsWith("*")) FontStyle.Italic else FontStyle.Normal)
        }
    }
}

@Composable
private fun CharacterDialog(vm: AppViewModel, start: Character, onClose: () -> Unit) {
    var c by remember { mutableStateOf(start) }
    val isNew = vm.characters.none { it.id == start.id }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (isNew) "New character" else "Edit ${start.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(c.name, { c = c.copy(name = it) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Name") })
                OutlinedTextField(c.persona, { c = c.copy(persona = it) }, Modifier.fillMaxWidth(), minLines = 3,
                    label = { Text("Who they are (looks, personality, age 21+)") })
                OutlinedTextField(c.scenario, { c = c.copy(scenario = it) }, Modifier.fillMaxWidth(), minLines = 2,
                    label = { Text("Scenario (where, what is happening)") })
                OutlinedTextField(c.greeting, { c = c.copy(greeting = it) }, Modifier.fillMaxWidth(), minLines = 2,
                    label = { Text("First message (optional)") })
                OutlinedTextField(c.userName, { c = c.copy(userName = it) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Your name in the story") })
                if (!isNew) TextButton({ vm.deleteCharacter(start.id); onClose() }) {
                    Text("Delete this character", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button({ vm.saveCharacter(c.copy(name = c.name.trim())); onClose() },
                enabled = c.name.isNotBlank() && c.persona.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

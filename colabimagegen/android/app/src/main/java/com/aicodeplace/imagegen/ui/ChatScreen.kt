package com.aicodeplace.imagegen.ui

import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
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
import com.aicodeplace.imagegen.Tab
import com.aicodeplace.imagegen.Character
import com.aicodeplace.imagegen.core.ChatMsg
import com.aicodeplace.imagegen.core.noStories

/** Chat: plain chat, role play and stories, one switch apart (one icon in the bottom bar). */
@Composable
fun ChatHub(vm: AppViewModel) {
    val views = buildList {
        add("Chat"); add("Role play")
        if (!noStories(vm.mode)) add("Story")
    }
    val now = if (vm.tab == Tab.STORY) "Story" else if (vm.chatPlain) "Chat" else "Role play"
    Column(Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            views.forEachIndexed { i, label ->
                SegmentedButton(now == label, { vm.openChatView(label) }, SegmentedButtonDefaults.itemShape(i, views.size),
                    enabled = !vm.replying || label == now) { Text(label, maxLines = 1) }
            }
        }
        Box(Modifier.weight(1f)) {
            if (vm.tab == Tab.STORY) StoryScreen(vm) else ChatScreen(vm)
        }
    }
}

/** Roleplay chat with a character, run by the big chat model (which has the GPU to itself). */
@Composable
fun ChatScreen(vm: AppViewModel) {
    val m = vm.currentChatModel
    val c = vm.character
    var editing by remember { mutableStateOf<Character?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var toStory by remember { mutableStateOf(false) }
    var storyTitle by remember { mutableStateOf("") }
    var storyNotes by remember { mutableStateOf("") }
    var sessions by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveTitle by remember { mutableStateOf("") }
    val savedTitle = vm.savedChats.firstOrNull { it.id == vm.chatSavedId }?.title
    val list = rememberLazyListState()
    val plain = vm.chatPlain
    val them = if (plain) m?.name ?: "Model" else c?.name ?: ""
    val shown = buildList {
        if (!plain && !c?.greeting.isNullOrBlank()) add(ChatMsg("assistant", c!!.greeting))
        addAll(vm.chatMessages)
        if (vm.replying) add(ChatMsg("assistant", vm.replyText.ifBlank { "…" }))
    }
    // Keep the newest message in view, also when the keyboard opens and the list gets shorter.
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(Unit) { vm.syncCharacters() }
    LaunchedEffect(shown.size, vm.replyText.length, keyboard) { if (shown.isNotEmpty()) list.animateScrollToItem(shown.size - 1) }
    val context = LocalContext.current
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.exportChat(context, uri)
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // One line: model and its state, whether the chat is saved, then the actions as icons.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (m?.isReady == true) Ready else Off))
                Spacer(Modifier.width(8.dp))
                Text(
                    (m?.name ?: "No chat model") + (if (m != null && !m.isReady) " · " + llmStateText(m) else "") +
                        " · " + (if (vm.chatSavedId != null) "☁ ${savedTitle ?: "Saved chat"}" else "not saved"),
                    Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton({ vm.refreshSavedChats(); sessions = true }, enabled = !vm.replying) { Icon(Icons.Outlined.FolderOpen, "Saved chats") }
                IconButton({ confirmClear = true }, enabled = !vm.replying && vm.chatMessages.isNotEmpty()) { Icon(Icons.Outlined.AddComment, "New chat") }
                IconButton({ vm.showSettings = true }) { Icon(Icons.Outlined.Settings, "Chat model (Settings)") }
            }
            GpuNeeded(vm, "the chat")
            if (!plain) Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Picker("Character", c, vm.characters, enabled = !vm.replying, text = { it?.name ?: "" }) {
                        if (it != null) vm.selectCharacter(it.id)
                    }
                }
                SmallAction(Icons.Outlined.Edit, "Edit", c != null && !vm.replying) { editing = c }
                SmallAction(Icons.Outlined.Add, "New", !vm.replying) { editing = Character(name = "") }
            }
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = list,
            contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (shown.isEmpty()) item {
                Text(if (plain) "Ask anything." else "Say something to start the scene.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(shown) { msg ->
                Bubble(msg, if (msg.role == "user") (if (plain) "You" else c?.userName ?: "You") else them) { t ->
                    input = (if (input.isBlank()) "" else input.trimEnd() + "\n") + t
                }
            }
        }

        if (vm.replying) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("$them is ${vm.replyStatus.ifBlank { "writing" }}…".replace("……", "…"),
                Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (m != null && !m.isReady && !vm.replying) Text("The model starts by itself when you send.",
            Modifier.padding(horizontal = 14.dp), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            SmallAction(Icons.Outlined.Refresh, "Again",
                !vm.replying && vm.chatMessages.lastOrNull()?.role == "assistant") { vm.regenerate() }
            SmallAction(Icons.Outlined.Undo, "Undo", !vm.replying && vm.chatMessages.isNotEmpty()) { vm.undoChat() }
            SmallAction(Icons.Outlined.Delete, "Start over", !vm.replying && vm.chatMessages.isNotEmpty()) { confirmClear = true }
            if (vm.chatSavedId == null) SmallAction(Icons.Outlined.CloudUpload, "Save",
                vm.chatMessages.isNotEmpty() && !vm.actionBusy) { saveTitle = ""; saving = true }
            SmallAction(Icons.Outlined.FileDownload, "Save .txt", vm.chatMessages.isNotEmpty()) {
                exporter.launch(vm.chatFileName())
            }
            if (!plain) SmallAction(Icons.AutoMirrored.Outlined.MenuBook, "Make story",
                !vm.replying && !vm.actionBusy && vm.chatMessages.isNotEmpty()) { storyTitle = ""; toStory = true }
        }
        Row(Modifier.padding(start = 12.dp, end = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), maxLines = 5,
                placeholder = { Text(if (plain) "Message" else "Message ${c?.name ?: ""} (empty: let them go on)") })
            IconButton(
                { vm.sendChat(input); input = "" },
                enabled = m != null && !vm.replying,
            ) { Icon(Icons.AutoMirrored.Outlined.Send, "Send") }
        }
    }

    editing?.let { e -> CharacterDialog(vm, e) { editing = null } }
    if (toStory) AlertDialog(
        onDismissRequest = { toStory = false },
        title = { Text("Make it a story") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The chat model turns the whole roleplay with ${c?.name ?: ""} into a story in prose, part by part, " +
                    "in order. It opens on the Story tab; this chat stays as it is.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(storyTitle, { storyTitle = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Title") }, placeholder = { Text("A night with ${c?.name ?: ""}") })
                OutlinedTextField(storyNotes, { storyNotes = it }, Modifier.fillMaxWidth(), minLines = 2,
                    label = { Text("Extra instructions (optional)") },
                    placeholder = { Text("First person, from my side; slow build-up…") })
            }
        },
        confirmButton = { Button({ toStory = false; vm.chatToStory(storyTitle, storyNotes) }, enabled = storyTitle.isNotBlank()) { Text("Write it") } },
        dismissButton = { TextButton({ toStory = false }) { Text("Cancel") } },
    )
    val saved = vm.chatSavedId != null
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(if (saved) "Start a new chat?" else "Start over?") },
        text = { Text(when {
            saved -> "\"${savedTitle ?: "This chat"}\" stays in Saved chats: open it there to go on with it."
            plain -> "This deletes the conversation. Tap Save first to keep it."
            else -> "This deletes the conversation with ${c?.name} (tap Save first to keep it). The character stays."
        }) },
        confirmButton = { Button({ vm.clearChat(); confirmClear = false }) { Text(if (saved) "New chat" else "Start over") } },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel") } },
    )
    if (saving) AlertDialog(
        onDismissRequest = { saving = false },
        title = { Text("Save this chat") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("It is kept on the server: open it later from Saved chats, here or on the web, and go on where you " +
                    "left off. Once saved, it saves itself after every message.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(saveTitle, { saveTitle = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Title (optional)") })
            }
        },
        confirmButton = { Button({ saving = false; vm.saveChatSession(saveTitle) }) { Text("Save") } },
        dismissButton = { TextButton({ saving = false }) { Text("Cancel") } },
    )
    if (sessions) SavedChatsDialog(vm) { sessions = false }
}

/** Saved chats on the server: open one to go on with it; rename or delete them. */
@Composable
private fun SavedChatsDialog(vm: AppViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) { vm.importChatFile(context, uri); onClose() }
    }
    var renaming by remember { mutableStateOf<com.aicodeplace.imagegen.core.SavedChatInfo?>(null) }
    var title by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<com.aicodeplace.imagegen.core.SavedChatInfo?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Saved chats") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (vm.savedChats.isEmpty()) Text("No saved chats yet. Tap Save under a conversation to keep it here, " +
                    "or import a chat you saved as .txt.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                vm.savedChats.forEach { x ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { vm.openSavedChat(x.id); onClose() }.padding(vertical = 6.dp)) {
                            Text(x.title, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                                color = if (x.id == vm.chatSavedId) Ready else MaterialTheme.colorScheme.onSurface)
                            Text("${if (x.plain) "Chat" else x.character ?: "Role play"} · ${x.count} messages · " +
                                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                                    .format(java.util.Date((x.updated * 1000).toLong())),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ title = x.title; renaming = x }) { Icon(Icons.Outlined.Edit, "Rename") }
                        IconButton({ deleting = x }) { Icon(Icons.Outlined.Delete, "Delete") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close") } },
        dismissButton = { TextButton({ importer.launch("text/*") }) { Text("Import .txt") } },
    )
    renaming?.let { r -> AlertDialog(
        onDismissRequest = { renaming = null },
        title = { Text("Rename") },
        text = { OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Title") }) },
        confirmButton = { Button({ vm.renameSavedChat(r.id, title); renaming = null }, enabled = title.isNotBlank()) { Text("Rename") } },
        dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } },
    ) }
    deleting?.let { d -> AlertDialog(
        onDismissRequest = { deleting = null },
        title = { Text("Delete this saved chat?") },
        text = { Text("\"${d.title}\" is removed from the server.") },
        confirmButton = { TextButton({ vm.deleteSavedChat(d.id); deleting = null }) { Text("Delete") } },
        dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
    ) }
}

@Composable
private fun Bubble(msg: ChatMsg, who: String, onReuse: (String) -> Unit) {
    val mine = msg.role == "user"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(14.dp))
                .background(if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(who, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(msg.content, style = MaterialTheme.typography.bodyMedium,
                    fontStyle = if (msg.content.startsWith("*") && msg.content.endsWith("*")) FontStyle.Italic else FontStyle.Normal)
            }
            MsgTools(msg.content, onReuse)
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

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MapsUgc
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.search
import com.aicodeplace.imagegen.core.AgentMsg
import com.aicodeplace.imagegen.core.MODES
import com.aicodeplace.imagegen.core.modeLabel
import com.aicodeplace.imagegen.core.AgentStep
import kotlinx.coroutines.delay

private val EXAMPLES = listOf(
    "Make 10 pictures with juggernaut-xl of a woman in a red summer dress in Paris, into a new album Paris",
    "How is my workflow going?",
    "Which LoRAs can I use with lustify-v9?",
    "Put my 5 best rated pictures into an album Favourites",
)
private val TOOL = mapOf(
    "list_models" to "Models", "list_loras" to "LoRAs", "list_albums" to "Albums", "run_workflow" to "Started work",
    "add_to_draft" to "Added to Workflow", "workflow_status" to "Workflow status", "cancel_workflow" to "Cancelled workflow",
    "list_saved_workflows" to "Saved workflows", "run_saved_workflow" to "Ran saved workflow", "search_gallery" to "Searched gallery",
    "add_to_album" to "Album", "rate" to "Stars", "list_stories" to "Stories", "gpu_status" to "GPU", "stop_gpu" to "Stop GPU",
)

/** Agent: chat with your own chat model, which works the app for you (on the server, under the agent rules). */
@Composable
fun AgentScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { if (vm.agentChat == null) vm.loadAgent() }
    val chat = vm.agentChat
    val thinking = chat?.thinking == true
    LaunchedEffect(chat?.id, thinking) { while (thinking) { delay(1500); vm.refreshAgent() } }
    var field by remember { mutableStateOf(TextFieldValue("")) }
    // Manage → "Use with the Agent": the model and LoRAs gathered there go into the message box, to add what to make.
    LaunchedEffect(vm.agentInsert) {
        vm.agentInsert?.let { t ->
            vm.agentInsert = null
            val n = (if (field.text.isBlank()) "" else field.text.trimEnd() + " ") + t
            field = TextFieldValue(n, TextRange(n.length))
        }
    }
    val input = field.text
    var picking by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val msgs = chat?.messages.orEmpty()
    val lastSteps = msgs.lastOrNull()?.steps?.size ?: 0
    LaunchedEffect(msgs.size, lastSteps, msgs.lastOrNull()?.content) { if (msgs.isNotEmpty()) list.animateScrollToItem(msgs.size - 1) }
    val llms = vm.state?.llms.orEmpty()
    val brain = vm.agentBrain

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Picker("Agent model", brain ?: "", llms.map { it.name }, enabled = !thinking, text = { n ->
                        val m = llms.firstOrNull { it.name == n }
                        if (m == null) n else n + if (m.exclusive) " (whole GPU)" else " (beside pictures)"
                    }) { vm.setAgentModelTo(it) }
                }
                IconButton({ open = true; vm.loadAgentChats() }) { Icon(Icons.Outlined.FolderOpen, "Agent chats") }
                IconButton({ vm.newAgentChat() }, enabled = !thinking && chat != null) { Icon(Icons.Outlined.MapsUgc, "New chat") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(vm.agentAutoGpu, vm::setAgentAutoGpuTo)
                Text("Start the GPU if it is off (the agent thinks on the GPU)", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (msgs.isEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tell the agent what to do: it picks models and LoRAs, makes pictures and clips into albums, writes " +
                        "stories, runs or schedules workflows, and searches, rates and files your gallery. It keeps the agent rules.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    EXAMPLES.forEach { t -> AssistChip({ field = TextFieldValue(t, TextRange(t.length)) }, label = { Text(t, modifier = Modifier.padding(vertical = 6.dp)) }) }
                }
            }
            itemsIndexed(msgs) { i, m ->
                AgentBubble(m, last = i == msgs.size - 1, thinking = thinking) { t ->
                    val v = field.text.trimEnd()
                    val n = (if (v.isEmpty()) "" else v + "\n") + t
                    field = TextFieldValue(n, TextRange(n.length))
                }
            }
            chat?.error?.let { e -> item { Text(e, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
        }
        if (thinking) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("The agent is ${chat?.progress?.ifBlank { null } ?: "thinking"}…", Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton({ vm.agentCancel() }) { IconLabel(Icons.Outlined.Stop, "Stop") }
            }
        }
        Row(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ picking = true }) { Icon(Icons.Outlined.Add, "Add model and LoRAs to the message") }
            OutlinedTextField(field, { field = it }, Modifier.weight(1f), maxLines = 5, placeholder = { Text("Tell the agent what to do") })
            IconButton({ vm.agentSay(input) { field = TextFieldValue("") } }, enabled = input.isNotBlank() && !thinking && !vm.agentSending && brain != null) {
                Icon(Icons.AutoMirrored.Outlined.Send, "Send")
            }
        }
    }

    if (picking) PickDialog(vm, { picking = false }, onInsert = { text ->
        val sel = field.selection
        val before = field.text.substring(0, sel.min)
        val after = field.text.substring(sel.max)
        val piece = (if (before.isNotEmpty() && !before.last().isWhitespace()) " " else "") + text +
            (if (after.isEmpty() || !after.first().isWhitespace()) " " else "")
        field = TextFieldValue(before + piece + after, TextRange(before.length + piece.length))
        picking = false
    })

    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Agent chats") },
        confirmButton = { TextButton({ open = false }) { Text("Close") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val l = vm.agentChats
                when {
                    l == null -> Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    l.isEmpty() -> Text("No chats yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> l.forEach { x ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable { open = false; vm.openAgentChat(x.id) }.padding(vertical = 4.dp)) {
                                Text(x.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                                    .format(java.util.Date((x.updated * 1000).toLong())) + if (x.thinking) " · answering" else "",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton({ vm.agentDelete(x.id) }, enabled = !x.thinking) { Icon(Icons.Outlined.Delete, "Delete") }
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun AgentBubble(m: AgentMsg, last: Boolean, thinking: Boolean, onReuse: (String) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.user) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 330.dp).clip(RoundedCornerShape(14.dp))
                .background(if (m.user) c.primaryContainer else c.surfaceVariant).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            m.steps.forEach { StepLine(it) }
            when {
                m.content.isNotBlank() -> {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(m.content, style = MaterialTheme.typography.bodyMedium)
                    }
                    MsgTools(m.content, onReuse)
                }
                !m.user && !(last && thinking) -> Text("No answer.", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun StepLine(s: AgentStep) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.clickable { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (s.ok) Icons.Outlined.Check else Icons.Outlined.Close, null, Modifier.size(14.dp),
                tint = if (s.ok) Color(0xFF4ADE80) else MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(6.dp))
            Text((TOOL[s.action] ?: s.action) + if (s.message.isNotBlank()) " · ${s.message}" else "", maxLines = if (open) 4 else 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
        }
        if (open && s.result.isNotBlank()) Text(s.result, Modifier.padding(start = 20.dp, top = 2.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The + picker: a model and up to 4 LoRAs (only the selected model's), put into the message with their exact names,
 *  and for each LoRA the keywords to use, if the owner ticks some (none: Prompt AI picks, as before). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun PickDialog(vm: AppViewModel, onClose: () -> Unit, onInsert: (String) -> Unit = {},
                        /** Prompt AI → Complex: the kind is fixed ([fixedVideo]), the app's mode only, and the pick comes back here. */
                        fixedVideo: Boolean? = null, start: com.aicodeplace.imagegen.core.CxPick? = null,
                        onPick: ((com.aicodeplace.imagegen.core.CxPick) -> Unit)? = null) {
    val s = vm.state
    // Which mode's models and LoRAs the lists show (only a filter here: the app's mode is not changed).
    var mode by remember { mutableStateOf(vm.mode) }
    fun modelsFor(video: Boolean, m: String = mode) = (if (video) s?.videoModelsIn(m) else s?.imageModelsIn(m)).orEmpty()
    var video by remember { mutableStateOf(fixedVideo ?: false) }
    val begin = start?.takeIf { it.video == video && it.model in modelsFor(video) }
    var model by remember { mutableStateOf(begin?.model ?: modelsFor(video).firstOrNull() ?: "") }
    var picked by remember { mutableStateOf<List<Pair<String, Double>>>(begin?.loras?.map { it.name to it.weight } ?: listOf()) }
    var words by remember { mutableStateOf<Map<String, List<String>>>(begin?.loras?.associate { it.name to it.keywords } ?: mapOf()) }  // LoRA -> the keywords ticked
    val models = modelsFor(video)
    val loras = if (s != null && model.isNotBlank()) s.lorasFor(model, mode) else emptyList()
    var q by remember { mutableStateOf("") }
    fun text() = "(" + (if (video) "video model" else "model") + ": " + model +
        (if (picked.isEmpty()) "" else "; LoRAs: " + picked.joinToString(", ") { (n, w) -> "$n ${"%.2f".format(java.util.Locale.US, w).trimEnd('0').trimEnd('.')}" +
            words[n].orEmpty().let { k -> if (k.isEmpty()) "" else " [keywords: ${k.joinToString(", ")}]" } }) + ")"
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add model and LoRAs") },
        confirmButton = { Button({
            if (onPick != null) onPick(com.aicodeplace.imagegen.core.CxPick(video, model,
                picked.map { (n, w) -> com.aicodeplace.imagegen.core.WfLora(n, w, words[n].orEmpty()) }))
            else onInsert(text())
        }, enabled = model.isNotBlank()) { Text(if (onPick != null) "Use" else "Insert") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (fixedVideo == null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(false to "Pictures", true to "Video clips").forEach { (v, l) ->
                        FilterChip(video == v, {
                            if (video != v) { video = v; model = modelsFor(v).firstOrNull() ?: ""; picked = emptyList() }
                        }, label = { Text(l) })
                    }
                }
                if (onPick == null) Text("Show models and LoRAs of", style = MaterialTheme.typography.labelLarge)
                if (onPick == null) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MODES.forEach { m ->
                        FilterChip(mode == m, {
                            if (mode != m && s != null) {
                                mode = m
                                val ms = modelsFor(video, m)
                                if (model !in ms) model = ms.firstOrNull() ?: ""
                                picked = picked.filter { (n, _) -> model.isNotBlank() && s.lorasFor(model, m).any { it.name == n } }
                            }
                        }, label = { Text(modeLabel(m)) })
                    }
                }
                if (s == null) Text("Not connected to the server.", style = MaterialTheme.typography.bodySmall)
                else if (models.isEmpty()) Text("No ${if (video) "video" else "picture"} models on the server for this mode.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else Picker("Model", model, models, family = { s.familyOf(it) ?: s.models[it] }) { m ->
                    model = m
                    picked = picked.filter { (n, _) -> s.lorasFor(m, mode).any { it.name == n } }
                }
                if (model.isNotBlank() && loras.isEmpty()) Text("No LoRAs on the server for this model.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (loras.isNotEmpty()) {
                    Text("LoRAs" + (if (picked.isEmpty()) "" else " · ${picked.size} on") + " (up to 4)", style = MaterialTheme.typography.labelLarge)
                    val shown = loras.search(q) { n -> picked.any { it.first == n } }
                    LoraSearch(q, { q = it }, shown.size, loras.size)
                    shown.forEach { l ->
                        val on = picked.firstOrNull { it.first == l.name }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(on != null, { checked ->
                                picked = if (checked) picked + (l.name to l.defaultWeight) else picked.filter { it.first != l.name }
                            }, enabled = on != null || picked.size < 4)
                            Text(l.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (on != null) Text("%.2f".format(on.second), style = MaterialTheme.typography.labelMedium)
                        }
                        if (on != null) Slider(on.second.toFloat(), { v ->
                            picked = picked.map { if (it.first == l.name) it.first to Math.round(v * 20) / 20.0 else it }
                        }, valueRange = 0.2f..1.2f, modifier = Modifier.padding(start = 12.dp))
                        if (on != null && l.triggerWords.isNotEmpty()) Column(Modifier.padding(start = 12.dp)) {
                            Text("Keywords to use (none ticked: picked for you, as now)", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                l.triggerWords.forEach { w ->
                                    val sel = w in words[l.name].orEmpty()
                                    FilterChip(sel, {
                                        val cur = words[l.name].orEmpty()
                                        words = words + (l.name to if (sel) cur - w else cur + w)
                                    }, { Text(w) })
                                }
                            }
                        }
                    }
                }
                if (model.isNotBlank() && onPick == null) Text("Goes into your message: " + text(), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}

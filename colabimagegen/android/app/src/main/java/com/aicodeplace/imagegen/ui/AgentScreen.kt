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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MapsUgc
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.AgentMsg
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
    var input by remember { mutableStateOf("") }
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
                        if (m == null) n else n + if (m.role == "prompt") " (beside pictures)" else " (whole GPU)"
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
                    EXAMPLES.forEach { t -> AssistChip({ input = t }, label = { Text(t, modifier = Modifier.padding(vertical = 6.dp)) }) }
                }
            }
            itemsIndexed(msgs) { i, m -> AgentBubble(m, last = i == msgs.size - 1, thinking = thinking) }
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
        Row(Modifier.padding(start = 12.dp, end = 4.dp, bottom = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), maxLines = 5, placeholder = { Text("Tell the agent what to do") })
            IconButton({ vm.agentSay(input) { input = "" } }, enabled = input.isNotBlank() && !thinking && !vm.agentSending && brain != null) {
                Icon(Icons.AutoMirrored.Outlined.Send, "Send")
            }
        }
    }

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
private fun AgentBubble(m: AgentMsg, last: Boolean, thinking: Boolean) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.user) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 330.dp).clip(RoundedCornerShape(14.dp))
                .background(if (m.user) c.primaryContainer else c.surfaceVariant).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            m.steps.forEach { StepLine(it) }
            when {
                m.content.isNotBlank() -> Text(m.content, style = MaterialTheme.typography.bodyMedium)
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

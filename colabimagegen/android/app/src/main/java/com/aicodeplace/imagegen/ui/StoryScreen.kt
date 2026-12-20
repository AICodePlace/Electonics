package com.aicodeplace.imagegen.ui

import androidx.compose.material.icons.outlined.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import com.aicodeplace.imagegen.Tab
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.Story
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Sex stories: describe the woman or women, the man or men and the plot, pick a length, and the chat model
 *  writes it on the server (in parts of about 1000 words). Each story can be read here and saved as a .txt. */
@Composable
fun StoryScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { while (true) { vm.refreshStories(); delay(4_000) } }
    val open = vm.openStory
    if (open != null) {
        StoryReader(vm, open)
        return
    }
    val s = vm.state
    val running = vm.stories.firstOrNull { it.isRunning }
    val chat = vm.currentChatModel
    var deleting by remember { mutableStateOf<Story?>(null) }
    val filled = vm.storyWomen.isNotBlank() || vm.storyMen.isNotBlank() || vm.storyPlot.isNotBlank()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        GpuNeeded(vm, "stories")
        SectionCard("New story", icon = Icons.Outlined.EditNote) {
            Text("All characters are adults (21+) and everything is consensual.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(vm.storyWomen, vm::updateStoryWomen, Modifier.fillMaxWidth(), minLines = 3, maxLines = 8,
                label = { Text("Woman / women") }, leadingIcon = { Icon(Icons.Outlined.Female, null) },
                placeholder = { Text("Elena, 32, tall brunette, green eyes, confident hotel manager…") })
            Row(Modifier.fillMaxWidth()) { Spacer(Modifier.weight(1f)); CastPickerButton(vm, "woman", vm.storyWomen, vm::updateStoryWomen) }
            OutlinedTextField(vm.storyMen, vm::updateStoryMen, Modifier.fillMaxWidth(), minLines = 3, maxLines = 8,
                label = { Text("Man / men") }, leadingIcon = { Icon(Icons.Outlined.Male, null) },
                placeholder = { Text("Marco, 35, broad shoulders, quiet, a chef at the hotel…") })
            Row(Modifier.fillMaxWidth()) { Spacer(Modifier.weight(1f)); CastPickerButton(vm, "man", vm.storyMen, vm::updateStoryMen) }
            OutlinedTextField(vm.storyPlot, vm::updateStoryPlot, Modifier.fillMaxWidth(), minLines = 4, maxLines = 12,
                label = { Text("Plot") }, leadingIcon = { Icon(Icons.Outlined.AutoStories, null) },
                placeholder = { Text("A storm closes the hotel for the night; they share a bottle of wine in the empty bar…") },
                supportingText = { Text("To say what happens in each part, number the lines: 1. … 2. … 3. … (2 to 12). " +
                    "The story is then written in exactly those parts, in that order.") })
            OutlinedTextField(vm.storyNotes, vm::updateStoryNotes, Modifier.fillMaxWidth(), minLines = 2, maxLines = 8,
                label = { Text("Extra instructions (optional)") }, leadingIcon = { Icon(Icons.Outlined.Tune, null) },
                placeholder = { Text("Told by her, in first person. Slow build, lots of dialogue, a happy ending…") })
            PresetRow(vm, vm.storyNotes, vm::updateStoryNotes)
            Text("Length", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Story.LENGTHS.forEach { (id, label, words) ->
                    FilterChip(vm.storyLength == id, { vm.updateStoryLength(id) }, label = { Text(label) })
                }
            }
            Story.LENGTHS.firstOrNull { it.first == vm.storyLength }?.let { (_, _, words) ->
                Text("About ${"%,d".format(words)} words. Longer stories take longer: a Long one can take 20–40 " +
                    "minutes on a T4.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            chat?.let { m ->
                Text("Writer: ${m.name}" + (if (m.isReady) " (ready)" else " (starts by itself; change it on the Chat tab)") +
                    ". It uses the whole GPU while it writes.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button({ vm.startStory() }, Modifier.fillMaxWidth(),
                enabled = s?.isReady == true && filled && running == null && !vm.actionBusy) {
                IconLabel(Icons.Outlined.AutoAwesome, if (running != null) "A story is being written" else "Create the story")
            }
        }
        if (vm.stories.isNotEmpty()) SectionCard("Your stories", icon = Icons.Outlined.LibraryBooks) {
            // Kept stories live in Files → Stories; this list is the new and unsorted ones.
            val kept = vm.stories.count { it.kept }
            if (kept > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$kept kept ${if (kept == 1) "story is" else "stories are"} in Files → Stories.", Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton({ vm.openFilesView(Tab.LIBRARY) }) { Text("Open") }
            }
            vm.stories.filter { !it.kept }.forEach { st -> StoryRow(vm, st) { deleting = st } }
        }
    }
    deleting?.let { st ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this story?") },
            text = { Text("\"${st.title}\" is removed from the server. Save it first if you want to keep it.") },
            confirmButton = { TextButton({ deleting = null; vm.deleteStory(st.id) }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun StoryRow(vm: AppViewModel, st: Story, onDelete: () -> Unit) {
    val time = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date((st.created * 1000).toLong()))
    Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).clickable { vm.showStory(st.id) }.padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(st.title.ifBlank { "Story" }, style = MaterialTheme.typography.titleSmall, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        Stars(st.rating, 14.dp)
        Text("$time · ${statusText(st)}", style = MaterialTheme.typography.bodySmall, color = when (st.status) {
            "done" -> Ready
            "error" -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        })
        if (st.isRunning) LinearProgressIndicator({ progressOf(st) }, Modifier.fillMaxWidth())
    }
    SmallAction(Icons.Outlined.Delete, "Delete", !st.isRunning, onDelete)
    }
}

internal fun progressOf(st: Story) =
    if (st.status != "writing") 0.02f else ((st.part - 1).toFloat() / st.parts.coerceAtLeast(1)).coerceAtLeast(0.02f)

internal fun statusText(st: Story) = when (st.status) {
    "waiting" -> "waiting"
    "starting" -> st.progress.ifBlank { "starting ${st.model}" }
    "writing" -> if (st.part == 0 || st.progress.startsWith("writing the")) st.progress.ifBlank { "writing" }
        else "writing part ${st.part} of ${st.parts}"
    "done" -> (Story.LENGTHS.firstOrNull { it.first == st.length }?.second ?: "${st.words} words asked") + " · ${st.model}"
    "cancelled" -> "cancelled"
    else -> "failed: ${st.error ?: ""}"
}

@Composable
private fun StoryReader(vm: AppViewModel, st: Story) {
    BackHandler { vm.openStory = null }
    val context = LocalContext.current
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.exportStory(context, uri, st)
    }
    var confirmDelete by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ vm.openStory = null }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
            Text(st.title.ifBlank { "Story" }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            SmallAction(Icons.Outlined.FileDownload, "Save .txt", st.text.isNotBlank()) { exporter.launch(vm.storyFileName(st)) }
            SmallAction(Icons.Outlined.Delete, "Delete", !st.isRunning) { confirmDelete = true }
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${statusText(st)} · ${st.wordCount} words", style = MaterialTheme.typography.bodySmall,
                color = if (st.status == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (st.isRunning) {
                LinearProgressIndicator({ progressOf(st) }, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Writing: you can close the app.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton({ vm.cancelStory(st.id) }, enabled = !vm.actionBusy) { IconLabel(Icons.Outlined.Stop, "Stop") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (st.rating != null) "Your rating" else "Rate it, so you know which stories are good", Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Stars(st.rating, 22.dp) { vm.rateStory(st.id, it) }
            }
            ContinueRow(vm, st)
            if (!st.isRunning && st.text.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (st.kept) "Saved in Files → Stories: read, edit and bookmark it there."
                    else "Keep it in Files → Stories to edit, bookmark and keep it for good.", Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton({ vm.patchStory(st.id, kept = !st.kept, done = if (st.kept) "Removed from Files → Stories" else "Saved to Files → Stories") },
                    enabled = !vm.actionBusy) {
                    IconLabel(if (st.kept) Icons.Outlined.BookmarkAdded else Icons.Outlined.CollectionsBookmark,
                        if (st.kept) "Saved" else "Keep")
                }
            }
        }
        if (st.text.isNotBlank()) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            Spacer(Modifier.weight(1f))
            MsgTools(st.text)
        }
        SelectionContainer(Modifier.weight(1f)) {
            Text(st.text.ifBlank { if (st.isRunning) "The story appears here as it is written…" else "" },
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                style = MaterialTheme.typography.bodyLarge)
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this story?") },
        text = { Text("It is removed from the server. Save it first if you want to keep it.") },
        confirmButton = { TextButton({ confirmDelete = false; vm.deleteStory(st.id) }) { Text("Delete") } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
    )
}

/** "Did it stop too early?" + Continue: the AI goes on from where the text stops (Story tab and Library). */
@Composable
internal fun ContinueRow(vm: AppViewModel, st: Story) {
    if (st.isRunning || st.text.isBlank()) return
    var more by remember { mutableStateOf(false) }
    var moreLength by remember { mutableStateOf("medium") }
    var moreNotes by remember { mutableStateOf("") }
    val ready = vm.state?.isReady == true
    val otherRunning = vm.stories.any { it.id != st.id && it.isRunning }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (ready) "Did it stop too early? The AI can go on from where it ends."
            else "Start the GPU session to continue this story.", Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ more = true }, enabled = ready && !otherRunning && !vm.actionBusy) {
            IconLabel(Icons.Outlined.EditNote, "Continue")
        }
    }
    if (more) AlertDialog(
        onDismissRequest = { more = false },
        title = { Text("Continue the story") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The AI goes on from exactly where the text stops and brings the story to an ending.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("How much more", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Story.MORE.forEach { (id, label, words) ->
                        FilterChip(moreLength == id, { moreLength = id }, label = { Text("$label (~$words)") })
                    }
                }
                OutlinedTextField(moreNotes, { moreNotes = it }, Modifier.fillMaxWidth(), minLines = 2, maxLines = 6,
                    label = { Text("What should happen next (optional)") },
                    placeholder = { Text("They move to the balcony; end with them watching the sunrise…") })
            }
        },
        confirmButton = { TextButton({ more = false; vm.continueStory(st.id, moreLength, moreNotes) }) { Text("Continue") } },
        dismissButton = { TextButton({ more = false }) { Text("Cancel") } },
    )
}

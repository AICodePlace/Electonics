package com.aicodeplace.imagegen.ui

import com.aicodeplace.imagegen.core.noStories
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.search
import com.aicodeplace.imagegen.core.WfDraft
import com.aicodeplace.imagegen.core.WfImage
import com.aicodeplace.imagegen.core.WfLora
import com.aicodeplace.imagegen.core.WfRun
import com.aicodeplace.imagegen.core.WfSaved
import com.aicodeplace.imagegen.core.WfStep
import kotlinx.coroutines.delay

private fun paragraphs(t: String) = t.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
private val SHAPES = listOf("portrait" to "Portrait", "landscape" to "Landscape", "square" to "Square")
private val WHEN = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
private fun whenText(ms: Long): String = WHEN.format(java.util.Date(ms))

@Composable
private fun SwitchLine(on: Boolean, label: String, hint: String? = null, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(on, onChange)
    }
}

/** Workflow: story ideas (one per paragraph), then picture sets, run one after the other on the server.
 *  The lists are kept on the server, so the web app shows the same. */
@Composable
fun WorkflowScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { vm.loadWorkflow() }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.flushWorkflow() } }
    val active = vm.wfRuns.filter { it.active }
    LaunchedEffect(active.map { it.id to it.status }) {
        while (active.isNotEmpty()) { delay(if (active.any { it.running }) 4000 else 30_000); vm.refreshWorkflows() }
    }
    LaunchedEffect(vm.wfView) { if (vm.wfView == "tasks") vm.refreshWorkflows() }
    val d = vm.wfDraft ?: run {
        Box(Modifier.fillMaxSize().padding(16.dp)) { Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    var editing by remember { mutableStateOf<Pair<Int, WfImage>?>(null) }
    var runSet by remember { mutableStateOf<Pair<WfRun, Int>?>(null) }
    var copying by remember { mutableStateOf(false) }
    var lists by remember { mutableStateOf(false) }
    var later by remember { mutableStateOf(false) }
    var atMs by remember { mutableStateOf(System.currentTimeMillis() + 3_600_000L) }
    val atOk = atMs > System.currentTimeMillis() - 60_000 && atMs < System.currentTimeMillis() + 7 * 86_400_000L
    val ctx = LocalContext.current
    fun pickTime() {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = atMs }
        android.app.DatePickerDialog(ctx, { _, y, m, day ->
            android.app.TimePickerDialog(ctx, { _, h, min ->
                atMs = java.util.Calendar.getInstance().apply { set(y, m, day, h, min, 0) }.timeInMillis
            }, cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(ctx)).show()
        }, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH)).apply {
            datePicker.minDate = System.currentTimeMillis() - 60_000
            datePicker.maxDate = System.currentTimeMillis() + 7 * 86_400_000L
        }.show()
    }
    val storiesAllowed = !noStories(vm.mode)
    val ideas = if (storiesAllowed && d.storiesOn) paragraphs(d.stories) else emptyList()
    val sets = if (d.imagesOn) d.images else emptyList()
    val pics = sets.filter { !it.video }.sumOf { it.count }
    val clips = sets.filter { it.video }.sumOf { it.count }
    fun move(i: Int, by: Int) {
        val k = i + by
        if (k !in d.images.indices) return
        val l = d.images.toMutableList(); val t = l[i]; l[i] = l[k]; l[k] = t
        vm.updateWorkflow(d.copy(images = l))
    }

    Column(Modifier.fillMaxSize()) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        listOf("build" to "Workflow", "tasks" to ("Tasks" + if (active.isEmpty()) "" else " (${active.size})")).forEachIndexed { i, (v, label) ->
            SegmentedButton(vm.wfView == v, { vm.openWfView(v) },
                SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
        }
    }
    if (vm.wfView == "tasks") {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (vm.wfRuns.isEmpty()) Text("No workflow has run yet. Build one in the Workflow tab, then Run.",
                Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            byStatus(vm.wfRuns).forEach { r -> RunCard(r, { vm.cancelWorkflow(r.id) }, { vm.pauseWorkflow(r) }, { vm.resumeWorkflow(r.id) },
                { vm.rerunWorkflow(r.id) }, { vm.copyRunToNew(r) }) { i -> runSet = r to i } }
        }
    } else
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (active.isNotEmpty()) TextButton({ vm.openWfView("tasks") }) {
            IconLabel(Icons.Outlined.AccountTree, (if (active.size > 1) "${active.size} workflows are running or waiting"
                else if (active[0].running) "A workflow is running" else if (active[0].queued) "A workflow is waiting its turn"
                else "A workflow is set for later") + ": see Tasks. A new run waits its turn.")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton({ lists = true; vm.loadSavedWorkflows() }) { IconLabel(Icons.Outlined.FolderOpen, "Saved workflows") }
        }
        if (storiesAllowed) SectionCard("Stories", icon = Icons.AutoMirrored.Outlined.MenuBook,
            action = { Switch(d.storiesOn, { vm.updateWorkflow(d.copy(storiesOn = it)) }) }) {
            if (d.storiesOn) {
                Text("One story idea per paragraph. Prompt AI plans each one, then the chat model writes it into your Stories.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(d.stories, { vm.updateWorkflow(d.copy(stories = it)) }, Modifier.fillMaxWidth(), minLines = 6,
                    placeholder = { Text("Two strangers share a cabin in a snowstorm…\n\nA wedding planner and the best man…") })
                val n = paragraphs(d.stories).size
                Text("$n stor${if (n == 1) "y" else "ies"}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                SwitchLine(d.storyCover, "Make a cover for each story") { vm.updateWorkflow(d.copy(storyCover = it)) }
                SwitchLine(d.storyPictures, "Make pictures for each story", "Pictures for the story's scenes, as in the Stories tab.") {
                    vm.updateWorkflow(d.copy(storyPictures = it)) }
            }
        }

        SectionCard("Picture and video sets", icon = Icons.Outlined.Collections,
            action = { Switch(d.imagesOn, { vm.updateWorkflow(d.copy(imagesOn = it)) }) }) {
            if (d.imagesOn) {
                if (d.images.isEmpty()) Text("Each set makes a number of pictures or clips with the model and LoRAs you pick and puts them in an album.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                d.images.forEachIndexed { i, x ->
                    val c = MaterialTheme.colorScheme
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(c.surfaceContainerHigh)
                            .border(1.dp, c.outlineVariant, MaterialTheme.shapes.small).padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${x.album.ifBlank { "No album" }} · " + (if (x.video) "${x.count} clip${if (x.count == 1) "" else "s"} of ${x.seconds} s"
                                else "${x.count} picture${if (x.count == 1) "" else "s"}"), fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(x.model + x.loras.joinToString("") { " · ${it.name} ${it.weight}" + if (it.keywords.isEmpty()) "" else " (${it.keywords.joinToString(", ")})" }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                            Text((if (x.exact) "Exact prompt: " else "") + x.prompt, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton({ copying = false; editing = i to x }) { Icon(Icons.Outlined.Edit, "Edit") }
                        IconButton({ copying = true; editing = i to x }) { Icon(Icons.Outlined.ContentCopy, "Copy into a new set") }
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                if (i > 0) DropdownMenuItem({ Text("Move up") }, { menu = false; move(i, -1) },
                                    leadingIcon = { Icon(Icons.Outlined.ArrowUpward, null) })
                                if (i < d.images.size - 1) DropdownMenuItem({ Text("Move down") }, { menu = false; move(i, 1) },
                                    leadingIcon = { Icon(Icons.Outlined.ArrowDownward, null) })
                                DropdownMenuItem({ Text("Remove") }, { menu = false
                                    vm.updateWorkflow(d.copy(images = d.images.filterIndexed { k, _ -> k != i })) },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, null) })
                            }
                        }
                    }
                }
                OutlinedButton({ copying = false; editing = -1 to (d.images.lastOrNull()?.copy(prompt = "", exact = false, negative = "") ?: WfImage()) }, Modifier.fillMaxWidth()) {
                    IconLabel(Icons.Outlined.Add, "Add set")
                }
            }
        }

        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Start the GPU if needed, stop it at the end", style = MaterialTheme.typography.bodyLarge)
                    Text("So you only pay while the workflow runs.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(d.autoGpu, { vm.updateWorkflow(d.copy(autoGpu = it)) })
            }
            SwitchLine(later, "Start at a set time", "The server starts it then, with the GPU, even with the phone off.") { later = it }
            if (later) OutlinedButton(::pickTime, Modifier.fillMaxWidth()) {
                IconLabel(Icons.Outlined.Schedule, whenText(atMs) + if (atOk) "" else "  (pick a time within 7 days)")
            }
            val what = listOfNotNull(
                ideas.size.takeIf { it > 0 }?.let { "$it stor${if (it == 1) "y" else "ies"}" },
                pics.takeIf { it > 0 }?.let { "$it picture${if (it == 1) "" else "s"}" },
                clips.takeIf { it > 0 }?.let { "$it clip${if (it == 1) "" else "s"}" },
            ).joinToString(", ")
            Button({ vm.runWorkflow(ideas, sets, d.autoGpu, if (later) atMs / 1000.0 else null) }, Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = !vm.actionBusy && (ideas.isNotEmpty() || sets.isNotEmpty()) && (!later || atOk)) {
                IconLabel(if (later) Icons.Outlined.Schedule else Icons.Outlined.PlayArrow,
                    (if (later) "Set" else if (active.isNotEmpty()) "Add to the queue" else "Run") + if (what.isEmpty()) "" else " · $what")
            }
        }

        Spacer(Modifier.size(8.dp))
    }
    }

    runSet?.let { (r, i) ->
        val item = r.sets.getOrNull(i)
        val editable = r.images.getOrNull(i)?.status == "waiting" && (r.active || r.paused)
        if (item != null) SetDialog(vm, item, false, { runSet = null }, readOnly = !editable,
            onDelete = if (editable) ({ vm.deleteWorkflowSet(r.id, i) { runSet = null } }) else null) { n ->
            vm.editWorkflowSet(r.id, i, n) { runSet = null }
        }
    }
    if (lists) SavedDialog(vm, { lists = false }) { x -> vm.updateWorkflow(x); lists = false; vm.say("Loaded: change it as you like, then Run.") }
    editing?.let { (index, item) ->
        SetDialog(vm, item, copying, { editing = null }) { it2 ->
            val images = when {
                index < 0 -> d.images + it2
                copying -> d.images.take(index + 1) + it2 + d.images.drop(index + 1)
                else -> d.images.mapIndexed { k, x -> if (k == index) it2 else x }
            }
            vm.updateWorkflow(d.copy(images = images)); editing = null
        }
    }
}

private val STATUS = mapOf("paused" to "Paused", "scheduled" to "Set for later", "queued" to "Waiting its turn", "waiting" to "Waiting", "planning" to "Planning", "writing" to "Writing", "making" to "Making",
    "done" to "Done", "error" to "Failed", "cancelled" to "Cancelled")

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RunCard(r: WfRun, onCancel: () -> Unit, onPause: () -> Unit, onStart: () -> Unit, onRerun: () -> Unit, onCopy: () -> Unit,
                    onSet: (Int) -> Unit) {
    val title = when (r.status) { "scheduled" -> "Starts " + (r.at?.let { whenText((it * 1000).toLong()) } ?: "later"); "running" -> "Running"; "queued" -> "Waiting its turn"
        "paused" -> "Paused"
        else -> (when (r.status) { "done" -> "Done"; "cancelled" -> "Cancelled"; else -> "Failed" }) +
            if (r.created > 0) " · " + whenText((r.created * 1000).toLong()) else "" }
    SectionCard(title, icon = Icons.Outlined.AccountTree,
        action = { if (r.active || r.paused) TextButton(onCancel) { IconLabel(Icons.Outlined.Stop, "Cancel") } }) {
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (r.active) TextButton(onPause) { IconLabel(Icons.Outlined.Pause, "Pause") }
            if (r.paused || r.scheduled) TextButton(onStart) { IconLabel(Icons.Outlined.PlayArrow, if (r.scheduled) "Start now" else "Start") }
            TextButton(onRerun) { IconLabel(Icons.Outlined.Replay, "Rerun") }
            TextButton(onCopy) { IconLabel(Icons.Outlined.ContentCopy, "Copy to new") }
        }
        if (r.images.size > 1) {
            fun sum(v: Boolean) = r.images.filter { it.video == v }.let { l -> l.sumOf { it.done } to l.sumOf { it.count } }
            val (pd, pc) = sum(false); val (vd, vc) = sum(true)
            Text(listOfNotNull(if (pc > 0) "$pd/$pc pictures" else null, if (vc > 0) "$vd/$vc clips" else null, "${r.images.size} sets").joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }
        if (r.step.isNotBlank()) Text(r.step, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        r.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        r.stories.forEach { StepRow(it, STATUS[it.status] ?: it.status) }
        r.images.forEachIndexed { i, it ->
            Box(Modifier.clickable { onSet(i) }) { StepRow(it, "${it.done}/${it.count} · ${STATUS[it.status] ?: it.status}") }
        }
    }
}

@Composable
private fun StepRow(x: WfStep, right: String) {
    val color = when (x.status) { "done" -> Ready; "error" -> MaterialTheme.colorScheme.error; "planning", "writing", "making" -> Busy; else -> Off }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(10.dp))
            Text(x.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(right, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        x.extras?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        x.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

/** Add or edit a picture set: album (one you have or a new one), model, LoRAs (and the keywords to use), how many,
 *  shape and what they show. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SetDialog(vm: AppViewModel, item: WfImage, copy: Boolean, onClose: () -> Unit, readOnly: Boolean = false,
                      onDelete: (() -> Unit)? = null, onSave: (WfImage) -> Unit) {
    var askDelete by remember { mutableStateOf(false) }
    if (askDelete && onDelete != null) AlertDialog(onDismissRequest = { askDelete = false },
        title = { Text("Delete this set from the workflow?") },
        confirmButton = { Button({ askDelete = false; onDelete() }) { Text("Delete") } },
        dismissButton = { TextButton({ askDelete = false }) { Text("Cancel") } })
    val s = vm.state
    fun modelsFor(video: Boolean) = (if (video) s?.videoModelsIn(vm.mode) else s?.imageModelsIn(vm.mode)).orEmpty()
    var x by remember { mutableStateOf(modelsFor(item.video).let { ms -> item.copy(model = if (item.model in ms || readOnly) item.model else ms.firstOrNull() ?: "") }) }
    val models = modelsFor(x.video)
    val names = vm.albums.map { it.name }
    var fresh by remember { mutableStateOf(item.album.isNotBlank() && item.album !in names) }
    val loras = s?.lorasFor(x.model, vm.mode).orEmpty()
    var q by remember { mutableStateOf("") }
    val ok = (!fresh || x.album.isNotBlank()) && x.model.isNotBlank() && x.prompt.isNotBlank()
    val newLabel = "New album…"
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (readOnly) "Set (started: it can't be changed)" else if (copy) "Copy of set" else if (item.prompt.isBlank()) "Add set" else "Edit set") },
        confirmButton = {
            if (readOnly) TextButton(onClose) { Text("Close") } else Button({ onSave(x.copy(album = x.album.trim(), prompt = x.prompt.trim(), loras = x.loras.filter { l -> loras.any { it.name == l.name } })) },
                enabled = ok) { Text(if (copy) "Add as new set" else "Save") }
        },
        dismissButton = {
            if (!readOnly) Row {
                if (onDelete != null) TextButton({ askDelete = true }) { Text("Delete set", color = MaterialTheme.colorScheme.error) }
                TextButton(onClose) { Text("Cancel") }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (readOnly) Text("${item.model} · ${item.count} · ${item.shape}" +
                    (if (item.loras.isEmpty()) "" else "\nLoRAs: " + item.loras.joinToString(", ") { "${it.name} ${"%.2f".format(it.weight)}" }) +
                    "\nAlbum: ${item.album.ifBlank { "none" }}\n\n${item.prompt}", style = MaterialTheme.typography.bodyMedium)
                else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(false to "Pictures", true to "Video clips").forEach { (v, l) ->
                        FilterChip(x.video == v, {
                            if (x.video != v && s != null) {
                                val m = modelsFor(v).firstOrNull() ?: ""
                                x = x.copy(kind = if (v) "video" else "image", model = m,
                                    loras = x.loras.filter { q -> s.lorasFor(m, vm.mode).any { it.name == q.name } })
                            }
                        }, label = { Text(l) })
                    }
                }
                if (x.video && models.isEmpty()) Text("No video model on the server yet.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
                val noAlbum = "No album (Sort files them later)"
                Picker("Album", if (fresh) newLabel else x.album.ifBlank { noAlbum }, listOf(noAlbum, newLabel) + names,
                    text = { n -> if (n == newLabel || n == noAlbum) n else "$n (${vm.albums.firstOrNull { it.name == n }?.count ?: 0})" }) { n ->
                    if (n == newLabel) { fresh = true; x = x.copy(album = "") } else { fresh = false; x = x.copy(album = if (n == noAlbum) "" else n) }
                }
                if (fresh) OutlinedTextField(x.album, { x = x.copy(album = it) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("New album name") }, placeholder = { Text("Beach days") })
                if (s != null && models.isNotEmpty()) Picker("Model", x.model, models,
                    family = { s.familyOf(it) ?: s.models[it] }) { m ->
                    x = x.copy(model = m, loras = x.loras.filter { l -> s.lorasFor(m, vm.mode).any { it.name == l.name } })
                }
                if (x.model.isNotBlank() && loras.isEmpty()) Text("No LoRAs on the server for this model" +
                    (if (x.video) " (video LoRAs are made for one video model)." else "."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (loras.isNotEmpty()) {
                    Text("LoRAs" + (if (x.loras.isEmpty()) "" else " · ${x.loras.size} on") + " (up to 4)", style = MaterialTheme.typography.labelLarge)
                    val shown = loras.search(q) { n -> x.loras.any { it.name == n } }
                    LoraSearch(q, { q = it }, shown.size, loras.size)
                    shown.forEach { l ->
                        val on = x.loras.firstOrNull { it.name == l.name }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(on != null, { checked ->
                                x = x.copy(loras = if (checked) x.loras + WfLora(l.name, l.defaultWeight) else x.loras.filter { it.name != l.name })
                            }, enabled = on != null || x.loras.size < 4)
                            Text(l.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (on != null) Text("%.2f".format(on.weight), style = MaterialTheme.typography.labelMedium)
                        }
                        if (on != null) Slider(on.weight.toFloat(), { v ->
                            x = x.copy(loras = x.loras.map { if (it.name == l.name) it.copy(weight = Math.round(v * 20) / 20.0) else it })
                        }, valueRange = 0.2f..1.2f, modifier = Modifier.padding(start = 12.dp))
                        if (on != null && l.triggerWords.isNotEmpty()) Column(Modifier.padding(start = 12.dp)) {
                            Text("Keywords to use (none ticked: picked for you)", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                l.triggerWords.forEach { w ->
                                    val sel = w in on.keywords
                                    FilterChip(sel, {
                                        x = x.copy(loras = x.loras.map {
                                            if (it.name == l.name) it.copy(keywords = if (sel) it.keywords - w else it.keywords + w) else it
                                        })
                                    }, { Text(w) }, enabled = !readOnly)
                                }
                            }
                        }
                    }
                }
                Text("${if (x.video) "Clips" else "Pictures"}: ${x.count}", style = MaterialTheme.typography.labelLarge)
                Slider(x.count.toFloat(), { x = x.copy(count = it.toInt().coerceIn(1, 50)) }, valueRange = 1f..50f)
                if (x.video) {
                    Text("Length: ${x.seconds} s", style = MaterialTheme.typography.labelLarge)
                    Slider(x.seconds.toFloat(), { x = x.copy(seconds = Math.round(it).coerceIn(2, 5)) }, valueRange = 2f..5f, steps = 2)
                }
                Text("Shape", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SHAPES.forEach { (k, l) -> FilterChip(x.shape == k, { x = x.copy(shape = k) }, label = { Text(l) }) }
                }
                if (x.exact) {
                    OutlinedTextField(x.prompt, { x = x.copy(prompt = it) }, Modifier.fillMaxWidth(), minLines = 4,
                        label = { Text("Prompt (made as it is)") })
                    OutlinedTextField(x.negative, { x = x.copy(negative = it) }, Modifier.fillMaxWidth(), minLines = 2,
                        label = { Text("Avoid (negative prompt)") })
                    Text("A finished prompt from Prompt AI → Complex: each ${if (x.video) "clip" else "picture"} is made from it as it is, with a new seed.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    OutlinedTextField(x.prompt, { x = x.copy(prompt = it) }, Modifier.fillMaxWidth(), minLines = 3,
                        label = { Text(if (x.video) "What the clips show" else "What the pictures show") }, placeholder = { Text("summer dresses on a beach at sunset, candid") })
                    Text("Prompt AI writes a different prompt for each ${if (x.video) "clip" else "picture"} from this, with your model and LoRAs.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                }
            }
        },
    )
}

/** Named Workflow lists kept on the server: save what is on the screen, load one back, delete. */
@Composable
private fun SavedDialog(vm: AppViewModel, onClose: () -> Unit, onLoad: (WfDraft) -> Unit) {
    var name by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<WfSaved?>(null) }
    fun count(x: WfDraft): String {
        val n = paragraphs(x.stories).size
        return listOfNotNull(n.takeIf { it > 0 }?.let { "$it stor${if (it == 1) "y" else "ies"}" },
            x.images.size.takeIf { it > 0 }?.let { "$it set${if (it == 1) "" else "s"}" }).joinToString(", ").ifEmpty { "empty" }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Saved workflows") },
        confirmButton = { TextButton(onClose) { Text("Close") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Save what is on the screen as") }, placeholder = { Text("Weekend batch") })
                Button({ vm.saveWorkflowAs(name); name = "" }, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { Text("Save") }
                Text("A name you already used replaces that one.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                val list = vm.wfSaved
                when {
                    list == null -> Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    list.isEmpty() -> Text("Nothing saved yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> list.forEach { x ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(x.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(count(x.draft) + " · " + java.text.DateFormat.getDateInstance().format(java.util.Date((x.updated * 1000).toLong())),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton({ onLoad(x.draft) }) { Text("Load") }
                            IconButton({ confirm = x }) { Icon(Icons.Outlined.Delete, "Delete") }
                        }
                    }
                }
            }
        },
    )
    confirm?.let { x ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("Delete \"${x.name}\"?") },
            confirmButton = { TextButton({ vm.deleteSavedWorkflow(x.id); confirm = null }) { Text("Delete") } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }
}

/** Running first, then waiting (the next to start first), set for later, paused, and the finished ones (newest first). */
private fun byStatus(runs: List<WfRun>): List<WfRun> {
    fun rank(r: WfRun) = when (r.status) { "running" -> 0; "queued" -> 1; "scheduled" -> 2; "paused" -> 3; else -> 4 }
    return runs.withIndex().sortedWith(compareBy<IndexedValue<WfRun>> { rank(it.value) }
        .thenBy { if (rank(it.value) == 1) -it.index else it.index }).map { it.value }
}

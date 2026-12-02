package com.aicodeplace.smartlist.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicodeplace.smartlist.ListViewModel
import com.aicodeplace.smartlist.core.AISLES
import com.aicodeplace.smartlist.core.ListItem
import com.aicodeplace.smartlist.core.Predictor
import com.aicodeplace.smartlist.core.State
import com.aicodeplace.smartlist.core.Trip
import com.aicodeplace.smartlist.core.aisleIcon
import com.aicodeplace.smartlist.core.humanDays
import com.aicodeplace.smartlist.core.keyOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val dateFmt = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
private fun LocalDate.nice(today: LocalDate = LocalDate.now()) = when (this) {
    today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> format(dateFmt)
}

@Composable
fun Panel(title: String? = null, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = color), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            content()
        }
    }
}

// ---------------------------------------------------------------- list tab

@Composable
fun ListTab(vm: ListViewModel, pad: PaddingValues, snackbar: SnackbarHostState, onSuggestions: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by vm.state.collectAsStateWithLifecycle()
    var text by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<ListItem?>(null) }
    var finishing by remember { mutableStateOf(false) }
    val list = state.list
    val due = remember(state) { vm.due() }
    val completions = remember(text, state) { vm.complete(text) }
    val favourites = remember(state) { vm.favourites() }

    fun add(name: String = text) { vm.add(name); text = "" }
    fun remove(it: ListItem) {
        vm.remove(it)
        scope.launch {
            val r = snackbar.showSnackbar("Removed ${it.name}" + if (it.auto) " — won't be suggested again for a while" else "", "Undo", duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) vm.restore(it)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it }, Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Add an item, e.g. milk") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }))
                IconButton(onClick = { add() }) { Icon(Icons.Filled.Add, "Add") }
            }
        }
        // Type-ahead from your history, or quick chips of things you often buy.
        val chips = if (text.isNotBlank()) completions else favourites.take(8)
        if (chips.isNotEmpty()) item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                chips.forEach { r -> AssistChip(onClick = { add(r.name) }, label = { Text("${aisleIcon(r.aisle)} ${r.name}") }) }
            }
        }
        if (due.isNotEmpty()) item {
            Card(Modifier.fillMaxWidth().clickable(onClick = onSuggestions), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${due.size} running out soon", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(due.joinToString(", ") { it.rhythm.name }, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    TextButton(onClick = { due.forEach { vm.addSuggestion(it.rhythm) } }) { Text("Add all") }
                }
            }
        }
        if (list.isEmpty()) item {
            Text("Your list is empty. Add items above — SmartList learns how often you buy things and adds them for you before they run out.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
        }
        val (todo, done) = list.partition { !it.done }
        todo.groupBy { it.aisle }.toSortedMap(compareBy { AISLES.keys.indexOf(it).let { i -> if (i < 0) 99 else i } }).forEach { (aisle, items) ->
            item(key = "a$aisle") { Text("${aisleIcon(aisle)}  $aisle", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp)) }
            items(items, key = { it.id }) { ItemRow(it, vm, onEdit = { editing = it }, onRemove = { remove(it) }) }
        }
        if (done.isNotEmpty()) {
            item(key = "done") { Text("In the basket (${done.size})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp)) }
            items(done, key = { it.id }) { ItemRow(it, vm, onEdit = { editing = it }, onRemove = { remove(it) }) }
        }
        if (list.isNotEmpty()) item {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = done.isNotEmpty(), onClick = { finishing = true }) { Text("Finish shopping") }
                OutlinedButton(onClick = {
                    val t = todo.groupBy { it.aisle }.entries.joinToString("\n\n") { (a, l) -> "$a:\n" + l.joinToString("\n") { "• " + it.name + if (it.quantity.isNotBlank()) " (${it.quantity})" else "" } }
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Shopping list\n\n$t"), "Share list"))
                }) { Icon(Icons.Filled.Share, null, Modifier.size(18.dp)); Text(" Share") }
            }
        }
    }

    editing?.let { e -> EditDialog(e, onDismiss = { editing = null }) { n, q, a -> vm.edit(e, n, q, a); editing = null } }
    if (finishing) {
        val doneCount = list.count { it.done }
        val left = list.count { !it.done }
        AlertDialog(
            onDismissRequest = { finishing = false },
            title = { Text("Finish shopping?") },
            text = { Text("$doneCount ticked items are saved as today's trip, so SmartList learns how often you buy them." + if (left > 0) "\n\n$left items weren't ticked." else "") },
            confirmButton = { TextButton(onClick = { val n = vm.finish(keepUnticked = true); finishing = false; scope.launch { snackbar.showSnackbar("Saved $n items to history") } }) { Text(if (left > 0) "Save, keep the rest" else "Save") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { finishing = false }) { Text("Cancel") }
                    if (left > 0) TextButton(onClick = { val n = vm.finish(keepUnticked = false); finishing = false; scope.launch { snackbar.showSnackbar("Saved $n items; list cleared") } }) { Text("Save, clear all") }
                }
            },
        )
    }
}

@Composable
private fun ItemRow(item: ListItem, vm: ListViewModel, onEdit: () -> Unit, onRemove: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val rhythm = remember(item.name, state.trips) { if (item.auto) Predictor.rhythms(state.trips).firstOrNull { it.key == keyOf(item.name) } else null }
    Card(Modifier.fillMaxWidth().clickable { vm.toggle(item) }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(item.done, { vm.toggle(item) })
            Column(Modifier.weight(1f).clickable(onClick = onEdit).padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.name, textDecoration = if (item.done) TextDecoration.LineThrough else null,
                        color = if (item.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (item.quantity.isNotBlank()) Text("  ${item.quantity}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (item.auto && !item.done) Text("auto · " + (rhythm?.explain(LocalDate.now()) ?: "due by your usual rhythm"),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, "Remove", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun EditDialog(item: ListItem, onDismiss: () -> Unit, onSave: (String, String, String) -> Unit) {
    var name by remember { mutableStateOf(item.name) }
    var qty by remember { mutableStateOf(item.quantity) }
    var aisle by remember { mutableStateOf(item.aisle) }
    var menu by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit item") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(qty, { qty = it }, label = { Text("Amount, e.g. 2 or 1 kg") }, singleLine = true)
                Box {
                    OutlinedButton(onClick = { menu = true }) { Text("Aisle: ${aisleIcon(aisle)} $aisle") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) { AISLES.forEach { (a, i) -> DropdownMenuItem(text = { Text("$i  $a") }, onClick = { aisle = a; menu = false }) } }
                }
                Text("The aisle you pick is remembered for this item.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name, qty, aisle) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- suggestions tab

@Composable
fun SuggestionsTab(vm: ListViewModel, pad: PaddingValues, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val state by vm.state.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val due = remember(state) { vm.due() }
    val rhythms = remember(state) { Predictor.rhythms(state.trips).filter { it.everyDays != null }.sortedBy { it.daysUntilDue(today) } }
    val onList = remember(state) { vm.repo.onList() }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Panel(color = MaterialTheme.colorScheme.primaryContainer) {
                Text(if (due.isEmpty()) "Nothing running out right now" else "${due.size} running out soon", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text("Worked out from ${state.trips.size} past trips: how often you buy each thing, and when you last did.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                if (due.isNotEmpty()) Button(onClick = { due.forEach { vm.addSuggestion(it.rhythm) }; scope.launch { snackbar.showSnackbar("Added ${due.size} to your list") } }) { Text("Add all to list") }
            }
        }
        items(due, key = { "d" + it.rhythm.key }) { s ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${aisleIcon(s.rhythm.aisle)}  ${s.rhythm.name}", style = MaterialTheme.typography.titleSmall)
                        Text(s.rhythm.explain(today), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(when { s.daysUntil < 0 -> "probably run out ${-s.daysUntil} days ago"; s.daysUntil == 0L -> "due today"; else -> "due in ${s.daysUntil} day${if (s.daysUntil == 1L) "" else "s"}" },
                            style = MaterialTheme.typography.labelMedium, color = if (s.overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    }
                    FilledTonalButton(onClick = { vm.addSuggestion(s.rhythm) }) { Text("Add") }
                }
            }
        }
        if (rhythms.isNotEmpty()) {
            item { Text("Your buying rhythm", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 10.dp)) }
            items(rhythms, key = { "r" + it.key }) { r ->
                val until = r.daysUntilDue(today) ?: 0
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(aisleIcon(r.aisle), Modifier.padding(end = 10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("every ${humanDays(r.everyDays!!)} · bought ${r.timesBought}×" + if (r.regularity >= 0.75) " · very regular" else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(if (r.key in onList) "on list" else if (until < 0) "overdue" else "in $until d", style = MaterialTheme.typography.labelMedium,
                        color = if (until <= 2 && r.key !in onList) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (state.trips.size < 2) item {
            Panel("Getting started") {
                Text("Suggestions appear once an item has been bought at least twice. Tick items and tap Finish shopping after each trip — or add a few past trips in History to start straight away.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

// ---------------------------------------------------------------- history tab

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryTab(vm: ListViewModel, pad: PaddingValues, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val state by vm.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<Trip?>(null) }
    var addPast by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${state.trips.size} past lists", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { addPast = true }) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Text(" Add a past trip") }
            }
        }
        if (state.trips.isEmpty()) item {
            Text("Every finished shopping list is kept here. Open one to shop it again.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
        }
        items(state.trips, key = { it.id }) { t ->
            Card(Modifier.fillMaxWidth().clickable { open = t }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Row { Text(t.date.nice(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f)); Text("${t.items.size} items", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                    Text(t.items.joinToString(", ") { it.name }, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    open?.let { t ->
        val checks = remember(t.id) { mutableStateListOf(*t.items.map { true }.toTypedArray()) }
        var confirmDelete by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { open = null },
            title = { Text(t.date.nice()) },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(t.items.indices.toList()) { i ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { checks[i] = !checks[i] }) {
                            Checkbox(checks[i], { checks[i] = it })
                            Text("${aisleIcon(t.items[i].aisle)} ${t.items[i].name}" + if (t.items[i].quantity.isNotBlank()) "  (${t.items[i].quantity})" else "")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                val n = vm.shopAgain(t.items.filterIndexed { i, _ -> checks[i] }); open = null
                scope.launch { snackbar.showSnackbar(if (n == 0) "Those are already on your list" else "Added $n to your list") }
            }) { Text("Shop again (${checks.count { it }})") } },
            dismissButton = { Row { TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }; TextButton(onClick = { open = null }) { Text("Close") } } },
        )
        if (confirmDelete) AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this trip?") },
            text = { Text("It's also removed from the buying-rhythm calculations.") },
            confirmButton = { TextButton(onClick = { vm.deleteTrip(t); confirmDelete = false; open = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    if (addPast) PastTripDialog(onDismiss = { addPast = false }) { date, text ->
        val n = vm.addPastTrip(date, text); addPast = false
        scope.launch { snackbar.showSnackbar("Saved a trip with $n items on ${date.nice()}") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PastTripDialog(onDismiss: () -> Unit, onSave: (LocalDate, String) -> Unit) {
    var date by remember { mutableStateOf(LocalDate.now().minusDays(7)) }
    var text by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a past trip") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter what you bought on an earlier day, so SmartList can learn your rhythm straight away. Add 2–3 past trips for the best start.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { pick = true }) { Text("Date: ${date.format(dateFmt)}") }
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 140.dp), label = { Text("One item per line") })
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onSave(date, text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (pick) {
        val s = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pick = false },
            confirmButton = { TextButton(onClick = { s.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }; pick = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { pick = false }) { Text("Cancel") } },
        ) { DatePicker(s) }
    }
}

// ---------------------------------------------------------------- settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: ListViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var autoAdd by remember { mutableStateOf(vm.repo.autoAdd) }
    var notify by remember { mutableStateOf(vm.repo.notify) }
    var lead by remember { mutableIntStateOf(vm.repo.leadDays) }
    var pending by remember { mutableStateOf<State?>(null) }
    var clear by remember { mutableStateOf(false) }
    val fileName = "smartlist-backup-${LocalDate.now()}.json"
    BackHandler(onBack = onBack)

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val msg = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(vm.exportBackup().toByteArray()) }; "Saved $fileName" }.getOrElse { "Couldn't save: ${it.message}" } }
            snackbar.showSnackbar(msg)
        }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { vm.readBackup(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }) } }
                .fold({ pending = it }, { snackbar.showSnackbar(it.message ?: "Couldn't read that file") })
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Panel("Recommendations") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Add due items automatically")
                        Text("Puts things on your list just before they usually run out", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(autoAdd, { autoAdd = it; vm.repo.autoAdd = it; if (it) vm.autoAddNow() })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Daily \"running out soon\" notification")
                        Text("Shown when something you buy regularly is due", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(notify, { notify = it; vm.repo.notify = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Remind me", Modifier.weight(1f))
                    TextButton(onClick = { if (lead > 0) { lead--; vm.repo.leadDays = lead } }) { Text("−") }
                    Text(if (lead == 0) "on the day" else "$lead day${if (lead == 1) "" else "s"} before")
                    TextButton(onClick = { if (lead < 7) { lead++; vm.repo.leadDays = lead } }) { Text("+") }
                }
            }
            Panel("Backup & transfer") {
                Text("Your list, all past trips and what you've taught SmartList, in one file — to move to another phone or keep a copy.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { saver.launch(fileName) }) { Text("Save to file") }
                    FilledTonalButton(onClick = {
                        scope.launch {
                            val f = withContext(Dispatchers.IO) { File(ctx.cacheDir, fileName).apply { writeText(vm.exportBackup()) } }
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json")
                                .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Send backup"))
                        }
                    }) { Text("Share…") }
                }
                OutlinedButton(onClick = { opener.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }) { Text("Import from file…") }
            }
            Panel("History") {
                OutlinedButton(onClick = { clear = true }) { Text("Delete all past trips") }
            }
        }
    }
    pending?.let { b ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Import backup?") },
            text = { Text("${b.trips.size} past trips and ${b.list.size} items on the list.\n\nReplace: this phone becomes exactly like the backup.\nMerge: adds trips and items you don't have (no duplicates).") },
            confirmButton = { TextButton(onClick = { vm.importBackup(b, true); pending = null; scope.launch { snackbar.showSnackbar("Replaced with the backup") } }) { Text("Replace", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { Row { TextButton(onClick = { pending = null }) { Text("Cancel") }; TextButton(onClick = { vm.importBackup(b, false); pending = null; scope.launch { snackbar.showSnackbar("Merged") } }) { Text("Merge") } } },
        )
    }
    if (clear) AlertDialog(
        onDismissRequest = { clear = false },
        title = { Text("Delete all past trips?") },
        text = { Text("Suggestions start learning again from scratch.") },
        confirmButton = { TextButton(onClick = { vm.clearHistory(); clear = false }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("Cancel") } },
    )
}


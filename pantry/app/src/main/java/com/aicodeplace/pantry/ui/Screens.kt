package com.aicodeplace.pantry.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicodeplace.pantry.PantryViewModel
import com.aicodeplace.pantry.core.CATEGORIES
import com.aicodeplace.pantry.core.categoryIcon
import com.aicodeplace.pantry.core.ClaudeVision
import com.aicodeplace.pantry.core.GeminiVision
import com.aicodeplace.pantry.core.Item
import com.aicodeplace.pantry.core.LOCATIONS
import com.aicodeplace.pantry.core.Prompts
import com.aicodeplace.pantry.core.Recipe
import com.aicodeplace.pantry.data.Provider
import com.aicodeplace.pantry.data.toJpeg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

// ---------------------------------------------------------------- shared

@Composable
fun Panel(title: String? = null, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = color), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            content()
        }
    }
}

private val dateFmt = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

/** "Expired 2 days ago" / "Today" / "3 days" / date, with a colour. */
@Composable
fun ExpiryBadge(item: Item) {
    val d = item.daysLeft() ?: return
    val (text, bg) = when {
        d < 0 -> "Expired" to MaterialTheme.colorScheme.error
        d == 0L -> "Today" to MaterialTheme.colorScheme.error
        d <= 3 -> "$d day${if (d == 1L) "" else "s"}" to Color(0xFFF59E0B)
        d <= 14 -> "$d days" to MaterialTheme.colorScheme.primary
        else -> item.expires!!.format(dateFmt) to MaterialTheme.colorScheme.outline
    }
    Text(text, color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
        modifier = Modifier.background(bg, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
}

private fun copy(ctx: Context, t: String) = ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("AIChef", t))

/** No key: send prompt (+ photo) to the Claude / Gemini app; the user pastes the reply back. */
fun askInApp(ctx: Context, prompt: String, jpeg: ByteArray?, pkg: String) {
    copy(ctx, prompt)
    val send = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, prompt).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (jpeg != null) {
        val f = File(ctx.cacheDir, "share.jpg").apply { writeBytes(jpeg) }
        send.setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f))
    } else send.type = "text/plain"
    val installed = runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess
    try { ctx.startActivity(if (installed) send.setPackage(pkg) else Intent.createChooser(send, "Ask an AI app")) }
    catch (_: Exception) { ctx.startActivity(Intent.createChooser(send.setPackage(null), "Ask an AI app")) }
}

@Composable
fun PasteDialog(title: String, onDismiss: () -> Unit, onPaste: (String) -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The instructions were sent to your AI app and copied. When it answers, copy its whole reply and paste it here.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 110.dp, max = 220.dp), textStyle = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { text = ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty() }) { Text("Paste from clipboard") }
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onPaste(text) }) { Text("Use answer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- pantry tab

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantryTab(vm: PantryViewModel, pad: PaddingValues, snackbar: SnackbarHostState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by vm.items.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var location by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Item?>(null) }
    var addMenu by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<List<Item>?>(null) }
    var pastePhoto by remember { mutableStateOf<ByteArray?>(null) }

    val cameraFile = remember { File(ctx.cacheDir, "camera.jpg") }
    val cameraUri = remember { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", cameraFile) }
    fun usePhoto(uri: Uri) = scope.launch {
        val jpeg = withContext(Dispatchers.IO) { runCatching { toJpeg(ctx, uri) }.getOrNull() } ?: run { snackbar.showSnackbar("Couldn't read that photo"); return@launch }
        if (vm.ai() == null) { askInApp(ctx, Prompts.manualScan(vm.settings.language), jpeg, "com.anthropic.claude"); pastePhoto = jpeg; return@launch }
        scanning = true
        vm.scan(jpeg).fold({ if (it.isEmpty()) snackbar.showSnackbar("No food found in that photo") else review = it }, { snackbar.showSnackbar(it.message ?: "Failed") })
        scanning = false
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { if (it) usePhoto(cameraUri) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::usePhoto) }

    val shown = items.filter { (location == null || it.location == location) && (query.isBlank() || it.name.contains(query.trim(), true) || it.category.contains(query.trim(), true)) }
    val soon = shown.filter { (it.daysLeft() ?: Long.MAX_VALUE) <= 3 }.sortedBy { it.daysLeft() }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Search your pantry") }, leadingIcon = { Icon(Icons.Filled.Search, null) })
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FilterChip(location == null, { location = null }, { Text("All ${items.size}") }) }
                    items(LOCATIONS.filter { l -> items.any { it.location == l } }) { l -> FilterChip(location == l, { location = if (location == l) null else l }, { Text("$l ${items.count { it.location == l }}") }) }
                }
            }
            if (scanning) item { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { CircularProgressIndicator(Modifier.size(22.dp)); Text("Reading the photo…") } }
            if (items.isEmpty()) item {
                Panel(color = MaterialTheme.colorScheme.primaryContainer) {
                    Text("Your pantry is empty", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text("Tap Add to type items, or photograph your shopping, fridge or spice rack and let AI list them.", color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            if (soon.isNotEmpty()) {
                item { Text("Use soon", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp)) }
                items(soon, key = { "soon" + it.id }) { ItemRow(it) { editing = it } }
            }
            shown.groupBy { it.category }.toSortedMap(compareBy { CATEGORIES.indexOf(it).let { i -> if (i < 0) 99 else i } }).forEach { (cat, list) ->
                item(key = "h$cat") { Text(cat, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp)) }
                items(list, key = { it.id }) { ItemRow(it) { editing = it } }
            }
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = pad.calculateBottomPadding() + 16.dp)) {
            ExtendedFloatingActionButton(onClick = { addMenu = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add") }, containerColor = MaterialTheme.colorScheme.primaryContainer)
            DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                DropdownMenuItem(text = { Text("Type an item") }, onClick = { addMenu = false; editing = Item(name = "") })
                DropdownMenuItem(text = { Text("Take a photo (AI lists items)") }, onClick = { addMenu = false; camera.launch(cameraUri) })
                DropdownMenuItem(text = { Text("Choose a photo") }, onClick = { addMenu = false; gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
            }
        }
    }

    editing?.let { e -> ItemDialog(e, isNew = items.none { it.id == e.id }, onDismiss = { editing = null }, onDelete = { vm.delete(e); editing = null }) { vm.upsert(it); editing = null } }
    review?.let { found -> ReviewDialog(found, onDismiss = { review = null }) { vm.addAll(it); review = null; scope.launch { snackbar.showSnackbar("Added ${it.size} items") } } }
    pastePhoto?.let {
        PasteDialog("Paste the list from your AI app", onDismiss = { pastePhoto = null }) { text ->
            val j = Prompts.extractJson(text)
            val list = j?.let { Prompts.parseScan(it) }.orEmpty()
            if (list.isEmpty()) scope.launch { snackbar.showSnackbar("No items found in that text") } else { review = list; pastePhoto = null }
        }
    }
}

@Composable
private fun ItemRow(item: Item, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(item.quantity, item.location).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ExpiryBadge(item)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemDialog(item: Item, isNew: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Item) -> Unit) {
    var name by remember { mutableStateOf(item.name) }
    var category by remember { mutableStateOf(item.category) }
    var location by remember { mutableStateOf(item.location) }
    var quantity by remember { mutableStateOf(item.quantity) }
    var expires by remember { mutableStateOf(item.expires) }
    var notes by remember { mutableStateOf(item.notes) }
    var catMenu by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Add item" else "Edit item") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name, e.g. Basil") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(quantity, { quantity = it }, label = { Text("Amount (optional), e.g. 500 g") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Box {
                    OutlinedButton(onClick = { catMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Category: $category") }
                    DropdownMenu(expanded = catMenu, onDismissRequest = { catMenu = false }) { CATEGORIES.forEach { c -> DropdownMenuItem(text = { Text(c) }, onClick = { category = c; catMenu = false }) } }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { LOCATIONS.forEach { l -> FilterChip(location == l, { location = l }, { Text(l) }) } }
                Text("Best before: " + (expires?.format(dateFmt) ?: "not set"), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("3 days" to 3L, "1 week" to 7L, "2 weeks" to 14L, "1 month" to 30L).forEach { (t, d) -> OutlinedButton(onClick = { expires = LocalDate.now().plusDays(d) }) { Text(t) } }
                    OutlinedButton(onClick = { pickDate = true }) { Text("Pick date") }
                    TextButton(onClick = { expires = null }) { Text("None") }
                }
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes (optional)") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(item.copy(name = name.trim(), category = category, location = location, quantity = quantity.trim(), expires = expires, notes = notes.trim())) }) { Text("Save") } },
        dismissButton = { Row { if (!isNew) TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }; TextButton(onClick = onDismiss) { Text("Cancel") } } },
    )
    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (expires ?: LocalDate.now().plusDays(7)).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { expires = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }; pickDate = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

/** Items the AI found in a photo: untick or rename before adding. */
@Composable
private fun ReviewDialog(found: List<Item>, onDismiss: () -> Unit, onAdd: (List<Item>) -> Unit) {
    val rows = remember { mutableStateListOf(*found.map { true to it }.toTypedArray()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Found ${found.size} items") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                itemsIndexed(rows) { i, (on, it) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { c -> rows[i] = c to it })
                        Column(Modifier.weight(1f)) {
                            OutlinedTextField(it.name, { n -> rows[i] = on to it.copy(name = n) }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium)
                            Text(listOf(it.category, it.location, it.expires?.let { d -> "keeps until ${d.format(dateFmt)}" } ?: "").filter { s -> s.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(rows.filter { it.first && it.second.name.isNotBlank() }.map { it.second }) }) { Text("Add ${rows.count { it.first }}") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- "At home" index

/**
 * An index of everything at home: category tiles (with counts and the first few names) or an A–Z
 * list. Tap a category to see its items; each item can be marked running low (→ shopping list) or
 * used up (removed, with Undo).
 */
@Composable
fun AtHomeTab(vm: PantryViewModel, pad: PaddingValues, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val items by vm.items.collectAsStateWithLifecycle()
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var az by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Item?>(null) }
    BackHandler(enabled = category != null) { category = null }

    fun usedUp(it: Item) {
        vm.delete(it)
        scope.launch { if (snackbar.showSnackbar("${it.name} used up", actionLabel = "Undo", duration = androidx.compose.material3.SnackbarDuration.Short) == androidx.compose.material3.SnackbarResult.ActionPerformed) vm.upsert(it) }
    }
    fun low(it: Item) { vm.addToShopping(listOf(it.name to "running low")); scope.launch { snackbar.showSnackbar("${it.name} added to " + if (vm.usesSmartList()) "SmartList" else "shopping list") } }

    val cat = category
    Box(Modifier.fillMaxSize()) {
        if (cat == null) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${items.size} things at home in ${items.map { it.category }.distinct().size} categories", Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SingleChoiceSegmentedButtonRow {
                            SegmentedButton(!az, { az = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Categories") }
                            SegmentedButton(az, { az = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("A–Z") }
                        }
                    }
                }
                if (!az) {
                    // Two tiles per row; categories with items first, then the empty ones (faded) so you can add to them.
                    val ordered = CATEGORIES.sortedBy { c -> if (items.any { it.category == c }) 0 else 1 }
                    items(ordered.chunked(2)) { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { c ->
                                val inCat = items.filter { it.category == c }.sortedBy { it.name.lowercase() }
                                val soon = inCat.count { (it.daysLeft() ?: 99) <= 3 }
                                Card(
                                    Modifier.weight(1f).clickable { category = c },
                                    colors = CardDefaults.cardColors(containerColor = if (inCat.isEmpty()) MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceContainer),
                                    shape = RoundedCornerShape(18.dp),
                                ) {
                                    Column(Modifier.padding(14.dp).heightIn(min = 96.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(categoryIcon(c), style = MaterialTheme.typography.headlineSmall)
                                            Spacer(Modifier.weight(1f))
                                            Text("${inCat.size}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                                                color = if (inCat.isEmpty()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary)
                                        }
                                        Text(c, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(if (inCat.isEmpty()) "None at home" else inCat.joinToString(", ") { it.name }, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (soon > 0) Text("$soon to use soon", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else {
                    if (items.isEmpty()) item { Text("Nothing at home yet — add items in the Pantry tab or here.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items.sortedBy { it.name.lowercase() }.groupBy { it.name.first().uppercaseChar() }.forEach { (letter, list) ->
                        item(key = "L$letter") { Text("$letter", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp)) }
                        items(list, key = { "az" + it.id }) { IndexRow(it, showCategory = true, onEdit = { editing = it }, onLow = { low(it) }, onUsed = { usedUp(it) }) }
                    }
                }
            }
        } else {
            val inCat = items.filter { it.category == cat }.sortedBy { it.name.lowercase() }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { category = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "All categories") }
                        Text("${categoryIcon(cat)}  $cat", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        Text("${inCat.size}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (inCat.isEmpty()) item { Text("Nothing here yet. Tap Add to add something you have.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp)) }
                items(inCat, key = { it.id }) { IndexRow(it, showCategory = false, onEdit = { editing = it }, onLow = { low(it) }, onUsed = { usedUp(it) }) }
                if (inCat.isNotEmpty()) item {
                    Text("🛒 = running low (adds to shopping list) · ✓ = used up", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { editing = Item(name = "", category = cat ?: "Other", location = defaultLocation(cat)) },
            icon = { Icon(Icons.Filled.Add, null) }, text = { Text(if (cat != null) "Add to $cat" else "Add") },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = pad.calculateBottomPadding() + 16.dp),
        )
    }
    editing?.let { e -> ItemDialog(e, isNew = items.none { it.id == e.id }, onDismiss = { editing = null }, onDelete = { vm.delete(e); editing = null }) { vm.upsert(it); editing = null } }
}

/** Where things in a category are usually kept, to pre-fill new items. */
private fun defaultLocation(cat: String?) = when (cat) {
    "Meat", "Fish & seafood", "Cheeses", "Milk, butter & yogurt", "Eggs", "Fresh herbs", "Vegetables" -> "Fridge"
    "Frozen" -> "Freezer"
    "Dried herbs & spices" -> "Spice rack"
    "Fruit" -> "Fruit bowl"
    else -> "Cupboard"
}

@Composable
private fun IndexRow(item: Item, showCategory: Boolean, onEdit: () -> Unit, onLow: () -> Unit, onUsed: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onEdit), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showCategory) Text(categoryIcon(item.category), Modifier.padding(end = 10.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(item.quantity, item.location).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            ExpiryBadge(item)
            IconButton(onClick = onLow) { Text("🛒") }
            IconButton(onClick = onUsed) { Text("✓", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
        }
    }
}

// ---------------------------------------------------------------- recipes tab

private val MEALS = listOf("Any", "Breakfast", "Lunch", "Dinner", "Snack", "Dessert")

@Composable
fun RecipesTab(vm: PantryViewModel, pad: PaddingValues, snackbar: SnackbarHostState, onOpen: (JSONObject) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val recipes by vm.recipes.collectAsStateWithLifecycle()
    val favourites by vm.favourites.collectAsStateWithLifecycle()
    val items by vm.items.collectAsStateWithLifecycle()
    var meal by rememberSaveable { mutableStateOf("Any") }
    var minutes by rememberSaveable { mutableIntStateOf(0) }
    var onlyMine by rememberSaveable { mutableStateOf(false) }
    var cuisine by rememberSaveable { mutableStateOf("") }
    var wishes by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf(false) }
    val soon = items.count { (it.daysLeft() ?: 99) in 0..3 }

    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Panel(color = MaterialTheme.colorScheme.primaryContainer) {
                Text("What can I cook?", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text("From ${vm.usable().size} items in your pantry" + if (soon > 0) " — $soon to use soon come first" else "", color = MaterialTheme.colorScheme.onPrimaryContainer)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { MEALS.forEach { m -> FilterChip(meal == m, { meal = m }, { Text(m) }) } }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "Any time", 15 to "≤ 15 min", 30 to "≤ 30 min", 60 to "≤ 1 hour").forEach { (m, t) -> FilterChip(minutes == m, { minutes = m }, { Text(t) }) }
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(onlyMine, { onlyMine = true }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Only what I have") }
                    SegmentedButton(!onlyMine, { onlyMine = false }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("May buy 1–2 things") }
                }
                OutlinedTextField(cuisine, { cuisine = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Cuisine (optional), e.g. Greek, Italian") })
                OutlinedTextField(wishes, { wishes = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Wishes (optional), e.g. something warm, kid-friendly") })
                val req = vm.request(meal, minutes, cuisine.trim(), if (onlyMine) 0 else 2, wishes.trim())
                if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp)); Text("Thinking of recipes…", color = MaterialTheme.colorScheme.onPrimaryContainer)
                } else if (vm.ai() != null) Button(onClick = {
                    busy = true
                    scope.launch { vm.generate(req).onFailure { snackbar.showSnackbar(it.message ?: "Failed") }; busy = false }
                }, modifier = Modifier.fillMaxWidth()) { Text("Suggest recipes") }
                else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { askInApp(ctx, Prompts.manualRecipes(vm.usable(), req), null, "com.anthropic.claude"); paste = true }) { Text("Ask Claude app") }
                    FilledTonalButton(onClick = { askInApp(ctx, Prompts.manualRecipes(vm.usable(), req), null, "com.google.android.apps.bard"); paste = true }) { Text("Gemini app") }
                }
                if (vm.settings.diet.isNotBlank()) Text("Diet: ${vm.settings.diet}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        if (recipes.isNotEmpty()) item { Text("Suggestions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp)) }
        items(recipes) { j -> RecipeCard(vm.recipe(j), vm.isFavourite(j)) { onOpen(j) } }
        if (favourites.isNotEmpty()) item { Text("Favourites", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
        items(favourites, key = { it.id }) { f -> RecipeCard(vm.recipe(f.json), true) { onOpen(f.json) } }
    }
    if (paste) PasteDialog("Paste the recipes from your AI app", onDismiss = { paste = false }) { text ->
        val j = Prompts.extractJson(text)
        if (j != null && vm.usePasted(j)) paste = false else scope.launch { snackbar.showSnackbar("No recipes found in that text") }
    }
}

@Composable
private fun RecipeCard(r: Recipe, fav: Boolean, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (fav) Icon(Icons.Filled.Favorite, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }
            Text(r.summary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                listOf(if (r.minutes > 0) "${r.minutes} min" else "", r.cuisine, if (r.missing.isEmpty()) "✓ you have everything" else "🛒 ${r.missing.size} to buy").filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = if (r.missing.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------- recipe page

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecipeScreen(vm: PantryViewModel, json: JSONObject, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val items by vm.items.collectAsStateWithLifecycle()
    val favs by vm.favourites.collectAsStateWithLifecycle()
    val r = remember(json, items) { vm.recipe(json) }
    val fav = remember(json, favs) { vm.isFavourite(json) }
    var cooked by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { vm.toggleFavourite(json) }) { Icon(if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favourite") }
                    IconButton(onClick = { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, r.asText()), null)) }) { Icon(Icons.Filled.Share, "Share") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Panel(color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(r.title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(r.summary, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(listOf(if (r.minutes > 0) "⏱ ${r.minutes} min" else "", "🍽 ${r.servings}", r.difficulty, if (r.calories.isNotBlank()) "~${r.calories} kcal" else "").filter { it.isNotBlank() }.joinToString("  ·  "),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            item {
                Panel("Ingredients") {
                    r.ingredients.forEach { i ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (i.have) "✓" else "🛒", Modifier.width(28.dp), color = if (i.have) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            Text(i.name, Modifier.weight(1f), fontWeight = if (i.have) FontWeight.Normal else FontWeight.SemiBold)
                            Text(i.amount, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (r.missing.isNotEmpty()) FilledTonalButton(onClick = {
                        vm.addToShopping(r.missing.map { it.name to "for ${r.title}" }); scope.launch { snackbar.showSnackbar("Added ${r.missing.size} to " + if (vm.usesSmartList()) "SmartList" else "your shopping list") }
                    }) { Text("Add ${r.missing.size} missing to shopping list") }
                }
            }
            item {
                Panel("Steps") {
                    r.steps.forEachIndexed { i, s ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            Text("${i + 1}", Modifier.width(28.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Text(s, Modifier.weight(1f))
                        }
                    }
                }
            }
            if (r.tips.isNotBlank()) item { Panel("Tips") { Text(r.tips) } }
            item { Button(onClick = { cooked = true }, modifier = Modifier.fillMaxWidth()) { Text("I cooked this — update my pantry") } }
        }
    }
    if (cooked) {
        val used = r.ingredients.mapNotNull { i -> items.firstOrNull { it.id == i.pantryItemId } }.distinct()
        val checks = remember { mutableStateListOf(*used.map { false }.toTypedArray()) }
        AlertDialog(
            onDismissRequest = { cooked = false },
            title = { Text("Anything used up?") },
            text = {
                Column {
                    if (used.isEmpty()) Text("None of your pantry items were used.")
                    used.forEachIndexed { i, it -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { checks[i] = !checks[i] }) { Checkbox(checks[i], { c -> checks[i] = c }); Text(it.name) } }
                    Text("Ticked items are removed from your pantry.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = {
                val ids = used.filterIndexed { i, _ -> checks[i] }.map { it.id }.toSet()
                vm.removeIds(ids); cooked = false; scope.launch { snackbar.showSnackbar(if (ids.isEmpty()) "Enjoy your meal!" else "Removed ${ids.size} from your pantry") }
            }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { cooked = false }) { Text("Cancel") } },
        )
    }
}

// ---------------------------------------------------------------- shopping tab

@Composable
fun ShoppingTab(vm: PantryViewModel, pad: PaddingValues, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val list by vm.shopping.collectAsStateWithLifecycle()
    var text by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    val smart = vm.usesSmartList()
    fun add() { if (text.isNotBlank()) { vm.addToShopping(listOf(text.trim() to "")); if (smart) scope.launch { snackbar.showSnackbar("Added ${text.trim()} to SmartList") }; text = "" } }
    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (smart) item {
            Panel(color = MaterialTheme.colorScheme.primaryContainer) {
                Text("Your shopping list is in SmartList", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text("\"Running low\" and missing recipe ingredients go there, and what you buy comes back into your pantry when you finish shopping.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Button(onClick = { com.aicodeplace.pantry.data.SmartListBridge.open(ctx) }) { Text("Open SmartList") }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Add to shopping list") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }))
                IconButton(onClick = ::add) { Icon(Icons.Filled.Add, "Add") }
            }
        }
        if (list.isEmpty()) item { Text("Nothing to buy. Missing recipe ingredients appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp)) }
        items(list, key = { it.name }) { s ->
            Row(Modifier.fillMaxWidth().clickable { vm.toggle(s) }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(s.done, { vm.toggle(s) })
                Column(Modifier.weight(1f)) {
                    Text(s.name, textDecoration = if (s.done) TextDecoration.LineThrough else null, color = if (s.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                    if (s.note.isNotBlank()) Text(s.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { vm.removeShop(s) }) { Icon(Icons.Filled.Close, "Remove") }
            }
        }
        if (list.any { it.done }) item {
            Spacer(Modifier.size(6.dp))
            Button(onClick = { val n = vm.boughtToPantry(); scope.launch { snackbar.showSnackbar("Moved $n to your pantry — set their dates there") } }, modifier = Modifier.fillMaxWidth()) {
                Text("Bought — move ticked to pantry")
            }
        }
    }
}

// ---------------------------------------------------------------- backup & transfer

/** Export the whole database to a file, or import one (replace or merge) — e.g. to move to a new phone. */
@Composable
private fun BackupPanel(vm: PantryViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<com.aicodeplace.pantry.core.Backup?>(null) }
    val fileName = "aichef-backup-${LocalDate.now()}.json"

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            status = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(vm.exportBackup().toByteArray()) }; "Saved $fileName" }
                    .getOrElse { "Couldn't save: ${it.message}" }
            }
        }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { vm.readBackup(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }) } }
            r.fold({ pending = it }, { status = it.message ?: "Couldn't read that file" })
        }
    }

    Panel("Backup & transfer") {
        Text("Move everything to another phone, or keep a copy: your items, shopping list, favourite recipes and preferences, in one file. API keys are not included.",
            style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { saver.launch(fileName) }) { Text("Save to file") }
            FilledTonalButton(onClick = {
                scope.launch {
                    val f = withContext(Dispatchers.IO) { File(ctx.cacheDir, fileName).apply { writeText(vm.exportBackup()) } }
                    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Send backup"))
                }
            }) { Text("Share…") }
        }
        OutlinedButton(onClick = { opener.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }) { Text("Import from file…") }
        status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
    }

    pending?.let { b ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Import backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("From ${b.exportedAt.replace('T', ' ').ifBlank { "an AIChef backup" }}:")
                    Text("• ${b.items.size} items at home\n• ${b.shopping.length()} on the shopping list\n• ${b.favourites.length()} favourite recipes")
                    Text("Replace: this phone becomes exactly like the backup (for a new phone).\nMerge: adds what's missing, no duplicates.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = { val r = vm.importBackup(b, replace = true); pending = null; status = "Replaced: ${r.items} items, ${r.shopping} to buy, ${r.favourites} favourites" }) {
                    Text("Replace everything", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { pending = null }) { Text("Cancel") }
                    TextButton(onClick = { val r = vm.importBackup(b, replace = false); pending = null; status = "Merged: ${r.items} items added or updated, ${r.shopping} shopping, ${r.favourites} favourites" }) { Text("Merge") }
                }
            },
        )
    }
}

// ---------------------------------------------------------------- settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: PantryViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val s = vm.settings
    var provider by remember { mutableStateOf(s.provider) }
    var claudeKey by remember { mutableStateOf(s.claudeKey) }
    var claudeModel by remember { mutableStateOf(s.claudeModel) }
    var geminiKey by remember { mutableStateOf(s.geminiKey) }
    var geminiModel by remember { mutableStateOf(s.geminiModel) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var language by remember { mutableStateOf(s.language) }
    var diet by remember { mutableStateOf(s.diet) }
    var servings by remember { mutableIntStateOf(s.servings) }
    var useSmart by remember { mutableStateOf(s.useSmartList) }
    var shareDessert by remember { mutableStateOf(s.shareWithDessert) }
    fun save() {
        s.provider = provider; s.claudeKey = claudeKey.trim(); s.claudeModel = claudeModel.trim().ifEmpty { ClaudeVision.DEFAULT_MODEL }
        s.geminiKey = geminiKey.trim(); s.geminiModel = geminiModel.trim().ifEmpty { GeminiVision.DEFAULT_MODEL }
        s.language = language.trim().ifEmpty { "English" }; s.diet = diet.trim(); s.servings = servings
    }
    BackHandler { save(); onBack() }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = { save(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BackupPanel(vm)
            Panel("Shopping list") {
                val ctx = LocalContext.current
                val installed = remember { com.aicodeplace.pantry.data.SmartListBridge.installed(ctx) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Link with SmartList")
                        Text(if (installed) "On: missing and running-low items go to SmartList, and what you buy there comes back into your pantry. Off: AIChef uses its own shopping list and ignores SmartList. (SmartList has its own switch too — both must be on.)"
                            else "Install SmartList to share one shopping list with AIChef.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(useSmart && installed, { useSmart = it; s.useSmartList = it }, enabled = installed)
                }
            }
            Panel("AIDessert") {
                val ctx = LocalContext.current
                val installed = remember { com.aicodeplace.pantry.data.SharedAiProvider.dessertInstalled(ctx) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Share with AIDessert")
                        Text(if (installed) "On: AIDessert uses the AI key and model set here, plus your diet and language, and can see what you have at home. Only AIDessert can read it. Off: AIDessert needs its own key."
                            else "AIDessert (the dessert-recipe app) can use the AI key set here, so you don't type it twice.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(shareDessert, { shareDessert = it; s.shareWithDessert = it })
                }
            }
            Panel("Cooking") {
                OutlinedTextField(diet, { diet = it }, Modifier.fillMaxWidth(), label = { Text("Diet & allergies, e.g. vegetarian, no nuts") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Servings", Modifier.weight(1f))
                    TextButton(onClick = { if (servings > 1) servings-- }) { Text("−") }; Text("$servings"); TextButton(onClick = { if (servings < 12) servings++ }) { Text("+") }
                }
                OutlinedTextField(language, { language = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Language for recipes, e.g. English, Greek") })
            }
            Panel("AI") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Provider.entries.forEachIndexed { i, p -> SegmentedButton(provider == p, { provider = p; save() }, SegmentedButtonDefaults.itemShape(i, Provider.entries.size)) { Text(if (p == Provider.Manual) "No key" else p.name) } }
                }
                when (provider) {
                    Provider.Claude -> {
                        OutlinedTextField(claudeKey, { claudeKey = it }, Modifier.fillMaxWidth(), label = { Text("Claude API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                        OutlinedTextField(claudeModel, { claudeModel = it }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
                        Text("Get a key at console.anthropic.com. A set of recipes usually costs a few cents with Claude Opus 5.5.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Provider.Gemini -> {
                        OutlinedTextField(geminiKey, { geminiKey = it }, Modifier.fillMaxWidth(), label = { Text("Gemini API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                        OutlinedTextField(geminiModel, { geminiModel = it }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
                        TextButton(enabled = geminiKey.isNotBlank(), onClick = { scope.launch { vm.geminiModels(geminiKey.trim()).fold({ models = it }, { snackbar.showSnackbar(it.message ?: "Couldn't list models") }) } }) { Text("Show available models") }
                        if (models.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(models) { m -> FilterChip(geminiModel == m, { geminiModel = m; save() }, { Text(m) }) } }
                        Text("Get a key at aistudio.google.com.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Provider.Manual -> Text("Without a key, the request goes to your Claude or Gemini app and you paste the answer back. Free.", style = MaterialTheme.typography.bodySmall)
                }
                if (provider != Provider.Manual) Text("Keys are stored encrypted on this phone. Your pantry list (not your name or location) is sent to the AI to get recipes.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}


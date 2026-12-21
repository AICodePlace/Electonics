package com.aicodeplace.desserts.ui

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicodeplace.desserts.DessertViewModel
import com.aicodeplace.desserts.core.CATEGORIES
import com.aicodeplace.desserts.core.ClaudeVision
import com.aicodeplace.desserts.core.Dessert
import com.aicodeplace.desserts.core.GeminiVision
import com.aicodeplace.desserts.core.Item
import com.aicodeplace.desserts.core.KINDS
import com.aicodeplace.desserts.core.Prompts
import com.aicodeplace.desserts.core.STAPLES
import com.aicodeplace.desserts.core.categoryIcon
import com.aicodeplace.desserts.core.guessCategory
import com.aicodeplace.desserts.data.AichefLink
import com.aicodeplace.desserts.data.AichefState
import com.aicodeplace.desserts.data.Provider
import com.aicodeplace.desserts.data.toJpeg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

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

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Badge(text: String, bg: Color) = Text(text, color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
    modifier = Modifier.background(bg, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp))

@Composable
private fun ExpiryBadge(item: Item) {
    val d = item.daysLeft() ?: return
    when {
        d < 0 -> Badge("Expired", MaterialTheme.colorScheme.error)
        d == 0L -> Badge("Today", MaterialTheme.colorScheme.error)
        d <= 3 -> Badge("$d day${if (d == 1L) "" else "s"}", Color(0xFFF59E0B))
        d <= 14 -> Badge("$d days", MaterialTheme.colorScheme.primary)
    }
}

private fun copy(ctx: Context, t: String) = ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("AIDessert", t))

/** No key: send the prompt (+ photo) to the Claude / Gemini app; the user pastes the reply back. */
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
                Hint("The request was sent to your AI app and copied. When it answers, copy its whole reply and paste it here.")
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 110.dp, max = 220.dp), textStyle = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { text = ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty() }) { Text("Paste from clipboard") }
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onPaste(text) }) { Text("Use answer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Where the AI comes from, shown at the top of the first two tabs. */
@Composable
fun LinkCard(vm: DessertViewModel, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val st by vm.aichef.collectAsStateWithLifecycle()
    val from by vm.fromAichef.collectAsStateWithLifecycle()
    if (!vm.settings.useAichef) return
    val (title, text) = when (st) {
        is AichefState.Linked -> "Using AIChef's AI · ${vm.aiLabel()}" to
            (if (from.isNotEmpty()) "Also using ${from.size} things from AIChef's \"At home\" list." else "AIChef's \"At home\" list has nothing for desserts right now.")
        AichefState.NeedsUpdate -> "Update AIChef" to "Install the latest AIChef (1.0.17 or newer) to share its AI key with AIDessert."
        AichefState.Off -> "AIChef isn't sharing" to "Turn on \"Share with AIDessert\" in AIChef → Settings, or add a key here in Settings."
        AichefState.NotInstalled -> return
    }
    Panel(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Hint(text)
        if (st !is AichefState.Linked) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { AichefLink.open(ctx) }) { Text("Open AIChef") }
            TextButton(onClick = onSettings) { Text("Settings") }
        }
    }
}

private fun listPadding(pad: PaddingValues) = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp)

// ---------------------------------------------------------------- cupboard tab

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CupboardTab(vm: DessertViewModel, pad: PaddingValues, snackbar: SnackbarHostState, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by vm.items.collectAsStateWithLifecycle()
    val from by vm.fromAichef.collectAsStateWithLifecycle()
    var text by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Item?>(null) }
    var found by remember { mutableStateOf<List<Item>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var showAllStaples by rememberSaveable { mutableStateOf(false) }
    var paste by remember { mutableStateOf(false) }

    fun scanUri(uri: Uri) {
        scope.launch {
            val jpeg = withContext(Dispatchers.IO) { runCatching { toJpeg(ctx, uri) }.getOrNull() } ?: return@launch snackbar.showSnackbar("Couldn't read that photo").let { }
            if (vm.ai() == null) { askInApp(ctx, Prompts.manualScan(vm.language()), jpeg, "com.anthropic.claude"); paste = true; return@launch }
            scanning = true
            vm.scan(jpeg).fold({ found = it; if (it.isEmpty()) snackbar.showSnackbar("Nothing found in that photo") }, { snackbar.showSnackbar(it.message ?: "Failed") })
            scanning = false
        }
    }
    val camFile = remember { File(ctx.cacheDir, "camera.jpg") }
    val camUri = remember { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", camFile) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) scanUri(camUri) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(::scanUri) }

    fun add() { vm.addName(text); text = "" }
    val have = items.map { it.name.lowercase() }.toSet() + from.map { it.name.lowercase() }
    val staples = STAPLES.filter { it.lowercase() !in have }

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = listPadding(pad), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { LinkCard(vm, onSettings) }
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(text, { text = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Add an ingredient") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }))
                    IconButton(onClick = ::add) { Icon(Icons.Filled.Add, "Add") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { camera.launch(camUri) }, enabled = !scanning) { Text("📷 Photo") }
                    OutlinedButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !scanning) { Text("From gallery") }
                    if (scanning) CircularProgressIndicator(Modifier.size(22.dp))
                }
                if (staples.isNotEmpty()) {
                    Hint("Tap to add:")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (if (showAllStaples) staples else staples.take(12)).forEach { s -> FilterChip(false, { vm.addName(s) }, { Text(s) }) }
                        if (staples.size > 12) TextButton(onClick = { showAllStaples = !showAllStaples }) { Text(if (showAllStaples) "Less" else "More…") }
                    }
                }
            }
        }
        if (items.isEmpty() && from.isEmpty()) item { Hint("Your sweet cupboard is empty. Add what you have — flour, sugar, eggs, chocolate… — and AIDessert suggests desserts from it.") }
        CATEGORIES.forEach { cat ->
            val inCat = items.filter { it.category == cat }
            if (inCat.isNotEmpty()) {
                item(key = "h-$cat") { Text("${categoryIcon(cat)}  $cat", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp, start = 4.dp)) }
                items(inCat, key = { it.id }) { i -> ItemRow(i) { editing = i } }
            }
        }
        if (from.isNotEmpty()) {
            item(key = "h-aichef") {
                Column(Modifier.padding(top = 12.dp, start = 4.dp)) {
                    Text("🏠  From AIChef · At home", style = MaterialTheme.typography.titleSmall)
                    Hint("Used for desserts too. Change these in AIChef.")
                }
            }
            items(from, key = { it.id }) { i -> ItemRow(i, onClick = null) }
        }
    }

    editing?.let { e -> ItemDialog(e, onDismiss = { editing = null }, onDelete = { vm.delete(e); editing = null }) { vm.upsert(it); editing = null } }
    found?.let { list ->
        val checks = remember(list) { mutableStateListOf(*list.map { true }.toTypedArray()) }
        AlertDialog(
            onDismissRequest = { found = null },
            title = { Text("Found ${list.size}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    list.forEachIndexed { i, it ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { checks[i] = !checks[i] }) {
                            Checkbox(checks[i], { c -> checks[i] = c }); Text("${categoryIcon(it.category)} ${it.name}" + if (it.quantity.isNotBlank()) " · ${it.quantity}" else "")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { val add = list.filterIndexed { i, _ -> checks[i] }; vm.addAll(add); found = null; scope.launch { snackbar.showSnackbar("Added ${add.size}") } }) { Text("Add ticked") } },
            dismissButton = { TextButton(onClick = { found = null }) { Text("Cancel") } },
        )
    }
    if (paste) PasteDialog("Paste the list from your AI app", onDismiss = { paste = false }) { t ->
        val j = Prompts.extractJson(t)
        val list = j?.let { Prompts.parseScan(it) }.orEmpty()
        if (list.isNotEmpty()) { paste = false; found = list } else scope.launch { snackbar.showSnackbar("No ingredients found in that text") }
    }
}

@Composable
private fun ItemRow(item: Item, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (item.fromAichef) Text(categoryIcon(item.category))
        Column(Modifier.weight(1f)) {
            Text(item.name, color = if (item.fromAichef) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            if (item.quantity.isNotBlank()) Hint(item.quantity)
        }
        ExpiryBadge(item)
    }
}

private val KEEPS = listOf(0 to "No date", 3 to "3 days", 7 to "1 week", 14 to "2 weeks", 30 to "1 month", 90 to "3 months")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemDialog(item: Item, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Item) -> Unit) {
    var name by remember { mutableStateOf(item.name) }
    var qty by remember { mutableStateOf(item.quantity) }
    var cat by remember { mutableStateOf(item.category) }
    var expires by remember { mutableStateOf(item.expires) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it; if (cat == guessCategory(item.name)) cat = guessCategory(it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") })
                OutlinedTextField(qty, { qty = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Amount (optional), e.g. 500 g") })
                Text("Section", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { CATEGORIES.forEach { c -> FilterChip(cat == c, { cat = c }, { Text("${categoryIcon(c)} $c") }) } }
                Text("Use within" + (expires?.let { " · until $it" } ?: ""), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KEEPS.forEach { (d, t) -> FilterChip(if (d == 0) expires == null else false, { expires = if (d == 0) null else LocalDate.now().plusDays(d.toLong()) }, { Text(t) }) }
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(item.copy(name = name.trim(), quantity = qty.trim(), category = cat, expires = expires)) }) { Text("Save") } },
        dismissButton = { Row { TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }; TextButton(onClick = onDismiss) { Text("Cancel") } } },
    )
}

// ---------------------------------------------------------------- desserts tab

@Composable
fun DessertsTab(vm: DessertViewModel, pad: PaddingValues, snackbar: SnackbarHostState, onSettings: () -> Unit, onOpen: (JSONObject) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val recipes by vm.recipes.collectAsStateWithLifecycle()
    val items by vm.items.collectAsStateWithLifecycle()
    val from by vm.fromAichef.collectAsStateWithLifecycle()
    vm.favourites.collectAsStateWithLifecycle().value
    var kind by rememberSaveable { mutableStateOf("Any") }
    var minutes by rememberSaveable { mutableIntStateOf(0) }
    var noOven by rememberSaveable { mutableStateOf(false) }
    var lighter by rememberSaveable { mutableStateOf(false) }
    var onlyMine by rememberSaveable { mutableStateOf(false) }
    var style by rememberSaveable { mutableStateOf("") }
    var wishes by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf(false) }
    val usable = remember(items, from) { vm.usable() }
    val soon = usable.count { (it.daysLeft() ?: 99) in 0..3 }

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = listPadding(pad), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { LinkCard(vm, onSettings) }
        item {
            Panel(color = MaterialTheme.colorScheme.primaryContainer) {
                val on = MaterialTheme.colorScheme.onPrimaryContainer
                Text("What sweet can I make?", style = MaterialTheme.typography.titleLarge, color = on)
                Text("From ${usable.size} ingredients" + if (soon > 0) " — $soon to use soon come first" else "", color = on)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { KINDS.forEach { k -> FilterChip(kind == k, { kind = k }, { Text(k) }) } }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "Any time", 30 to "≤ 30 min", 60 to "≤ 1 hour", 120 to "≤ 2 hours").forEach { (m, t) -> FilterChip(minutes == m, { minutes = m }, { Text(t) }) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(noOven, { noOven = !noOven }, { Text("No oven") })
                    FilterChip(lighter, { lighter = !lighter }, { Text("Lighter, less sugar") })
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(onlyMine, { onlyMine = true }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Only what I have") }
                    SegmentedButton(!onlyMine, { onlyMine = false }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("May buy 1–2 things") }
                }
                OutlinedTextField(style, { style = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Style (optional), e.g. Greek, French, grandma's") })
                OutlinedTextField(wishes, { wishes = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Wishes (optional), e.g. for a birthday, kids") })
                val req = vm.request(kind, minutes, noOven, lighter, style.trim(), if (onlyMine) 0 else 2, wishes.trim())
                if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp)); Text("Thinking of desserts…", color = on)
                } else if (vm.ai() != null) Button(onClick = {
                    busy = true
                    scope.launch { vm.generate(req).onFailure { snackbar.showSnackbar(it.message ?: "Failed") }; busy = false }
                }, modifier = Modifier.fillMaxWidth()) { Text("Suggest desserts") }
                else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { askInApp(ctx, Prompts.manualRecipes(usable, req), null, "com.anthropic.claude"); paste = true }) { Text("Ask Claude app") }
                    FilledTonalButton(onClick = { askInApp(ctx, Prompts.manualRecipes(usable, req), null, "com.google.android.apps.bard"); paste = true }) { Text("Gemini app") }
                }
                vm.diet().takeIf { it.isNotBlank() }?.let { Text("Diet: $it", style = MaterialTheme.typography.bodySmall, color = on) }
            }
        }
        if (recipes.isNotEmpty()) item { Text("Suggestions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp)) }
        items(recipes) { j -> DessertCard(vm.dessert(j), vm.isFavourite(j)) { onOpen(j) } }
    }
    if (paste) PasteDialog("Paste the desserts from your AI app", onDismiss = { paste = false }) { text ->
        val j = Prompts.extractJson(text)
        if (j != null && vm.usePasted(j)) paste = false else scope.launch { snackbar.showSnackbar("No desserts found in that text") }
    }
}

@Composable
fun FavouritesTab(vm: DessertViewModel, pad: PaddingValues, onOpen: (JSONObject) -> Unit) {
    val favourites by vm.favourites.collectAsStateWithLifecycle()
    vm.items.collectAsStateWithLifecycle().value
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(pad), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (favourites.isEmpty()) item { Hint("Tap ♡ on a dessert to keep it here. Favourites show what you'd need to buy, checked against your cupboard each time.") }
        items(favourites.reversed(), key = { it.id }) { f -> DessertCard(vm.dessert(f.json), true) { onOpen(f.json) } }
    }
}

@Composable
private fun DessertCard(d: Dessert, fav: Boolean, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (fav) Icon(Icons.Filled.Favorite, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }
            Text(d.summary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                listOf(d.timeText(), d.equipment, if (d.missing.isEmpty()) "✓ you have everything" else "🛒 ${d.missing.size} to buy").filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = if (d.missing.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------- recipe page

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DessertScreen(vm: DessertViewModel, json: JSONObject, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val items by vm.items.collectAsStateWithLifecycle()
    val from by vm.fromAichef.collectAsStateWithLifecycle()
    val favs by vm.favourites.collectAsStateWithLifecycle()
    val d = remember(json, items, from) { vm.dessert(json) }
    val fav = remember(json, favs) { vm.isFavourite(json) }
    var made by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(d.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { vm.toggleFavourite(json) }) { Icon(if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favourite") }
                    IconButton(onClick = { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, d.asText()), null)) }) { Icon(Icons.Filled.Share, "Share") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Panel(color = MaterialTheme.colorScheme.primaryContainer) {
                    val on = MaterialTheme.colorScheme.onPrimaryContainer
                    Text(d.title, style = MaterialTheme.typography.headlineSmall, color = on)
                    Text(d.summary, color = on)
                    Text(listOf(d.timeText().let { if (it.isNotBlank()) "⏱ $it" else "" }, "🍰 ${d.servings}", d.equipment, d.difficulty, if (d.calories.isNotBlank()) "~${d.calories} kcal" else "")
                        .filter { it.isNotBlank() }.joinToString("  ·  "), style = MaterialTheme.typography.labelLarge, color = on)
                }
            }
            item {
                Panel("Ingredients") {
                    d.ingredients.forEach { i ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (i.have) "✓" else "🛒", Modifier.width(28.dp), color = if (i.have) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            Text(i.name, Modifier.weight(1f), fontWeight = if (i.have) FontWeight.Normal else FontWeight.SemiBold)
                            Text(i.amount, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (d.missing.isNotEmpty()) {
                        val names = d.missing.map { it.name }
                        if (vm.smartListInstalled()) FilledTonalButton(onClick = {
                            vm.sendToSmartList(names); scope.launch { snackbar.showSnackbar("Sent ${names.size} to SmartList") }
                        }) { Text("Add ${names.size} missing to SmartList") }
                        else FilledTonalButton(onClick = {
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, "To buy for ${d.title}:\n" + d.missing.joinToString("\n") { "• ${it.name} ${it.amount}".trim() }), "Shopping list"))
                        }) { Text("Share the ${names.size} to buy") }
                    }
                }
            }
            item {
                Panel("Steps") {
                    d.steps.forEachIndexed { i, s ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            Text("${i + 1}", Modifier.width(28.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Text(s, Modifier.weight(1f))
                        }
                    }
                }
            }
            if (d.tips.isNotBlank()) item { Panel("Tips") { Text(d.tips) } }
            item { Button(onClick = { made = true }, modifier = Modifier.fillMaxWidth()) { Text("I made this — update my cupboard") } }
        }
    }
    if (made) {
        val used = d.ingredients.mapNotNull { i -> items.firstOrNull { it.id == i.itemId } }.distinct()
        val fromChef = d.ingredients.mapNotNull { i -> from.firstOrNull { it.id == i.itemId } }.distinct()
        val checks = remember { mutableStateListOf(*used.map { false }.toTypedArray()) }
        AlertDialog(
            onDismissRequest = { made = false },
            title = { Text("Anything used up?") },
            text = {
                Column {
                    if (used.isEmpty()) Text("Nothing from this app's cupboard was used.")
                    used.forEachIndexed { i, it -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { checks[i] = !checks[i] }) { Checkbox(checks[i], { c -> checks[i] = c }); Text(it.name) } }
                    Hint("Ticked items are removed from your cupboard." + if (fromChef.isNotEmpty()) " ${fromChef.joinToString { it.name }} came from AIChef: update them there." else "")
                }
            },
            confirmButton = { TextButton(onClick = {
                val ids = used.filterIndexed { i, _ -> checks[i] }.map { it.id }.toSet()
                vm.removeIds(ids); made = false; scope.launch { snackbar.showSnackbar(if (ids.isEmpty()) "Enjoy!" else "Removed ${ids.size} from your cupboard") }
            }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { made = false }) { Text("Cancel") } },
        )
    }
}

// ---------------------------------------------------------------- settings

@Composable
private fun BackupPanel(vm: DessertViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<com.aicodeplace.desserts.core.Backup?>(null) }
    val fileName = "aidessert-backup-${LocalDate.now()}.json"
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            status = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(vm.exportBackup().toByteArray()) }; "Saved $fileName" }.getOrElse { "Couldn't save: ${it.message}" }
            }
        }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { vm.readBackup(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }) } }
                .fold({ pending = it }, { status = it.message ?: "Couldn't read that file" })
        }
    }
    Panel("Backup & transfer") {
        Hint("Your cupboard, favourite desserts and preferences in one file, to move to another phone or keep a copy. API keys are not included.")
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
        status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
    }
    pending?.let { b ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Import backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("From ${b.exportedAt.replace('T', ' ')}:\n• ${b.items.size} ingredients\n• ${b.favourites.length()} favourite desserts")
                    Hint("Replace: this phone becomes exactly like the backup.\nMerge: adds what's missing, no duplicates.")
                }
            },
            confirmButton = { TextButton(onClick = { val n = vm.importBackup(b, true); pending = null; status = "Replaced ($n things)" }) { Text("Replace everything", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { Row {
                TextButton(onClick = { pending = null }) { Text("Cancel") }
                TextButton(onClick = { val n = vm.importBackup(b, false); pending = null; status = "Merged: $n added" }) { Text("Merge") }
            } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(vm: DessertViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val s = vm.settings
    val st by vm.aichef.collectAsStateWithLifecycle()
    var useAichef by remember { mutableStateOf(s.useAichef) }
    var provider by remember { mutableStateOf(s.provider) }
    var claudeKey by remember { mutableStateOf(s.claudeKey) }
    var claudeModel by remember { mutableStateOf(s.claudeModel) }
    var geminiKey by remember { mutableStateOf(s.geminiKey) }
    var geminiModel by remember { mutableStateOf(s.geminiModel) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var language by remember { mutableStateOf(s.language) }
    var diet by remember { mutableStateOf(s.diet) }
    var servings by remember { mutableIntStateOf(s.servings) }
    fun save() {
        s.provider = provider; s.claudeKey = claudeKey.trim(); s.claudeModel = claudeModel.trim().ifEmpty { ClaudeVision.DEFAULT_MODEL }
        s.geminiKey = geminiKey.trim(); s.geminiModel = geminiModel.trim().ifEmpty { GeminiVision.DEFAULT_MODEL }
        s.language = language.trim().ifEmpty { "English" }; s.diet = diet.trim(); s.servings = servings
        vm.refreshAichef()
    }
    BackHandler { save(); onBack() }
    val linked = useAichef && st is AichefState.Linked
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = { save(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Panel("AIChef") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Use AIChef's settings")
                        Hint("On: uses the AI key and model you set in AIChef, its diet and language, and what you have \"At home\" there. Nothing to type twice. (AIChef has its own \"Share with AIDessert\" switch — both must be on.)")
                    }
                    Switch(useAichef, { useAichef = it; s.useAichef = it; vm.refreshAichef() })
                }
                if (useAichef) Text(
                    when (st) {
                        is AichefState.Linked -> "✓ Linked · ${vm.aiLabel()}"
                        AichefState.NeedsUpdate -> "AIChef needs updating to 1.0.17 or newer."
                        AichefState.Off -> "AIChef isn't sharing: turn on \"Share with AIDessert\" in AIChef → Settings."
                        AichefState.NotInstalled -> "AIChef isn't installed. Add a key below instead."
                    },
                    style = MaterialTheme.typography.bodySmall, color = if (linked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                if (useAichef && !linked && st !is AichefState.NotInstalled) TextButton(onClick = { AichefLink.open(ctx) }) { Text("Open AIChef") }
            }
            Panel("Desserts") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Servings", Modifier.weight(1f))
                    TextButton(onClick = { if (servings > 1) servings-- }) { Text("−") }; Text("$servings"); TextButton(onClick = { if (servings < 24) servings++ }) { Text("+") }
                }
                OutlinedTextField(diet, { diet = it }, Modifier.fillMaxWidth(), label = { Text(if (linked) "Extra rules for sweets, e.g. no gelatine" else "Diet & allergies, e.g. no nuts, gluten-free") })
                if (linked) Hint("AIChef's diet${(st as AichefState.Linked).diet.let { if (it.isNotBlank()) " ($it)" else "" }} and language (${vm.language()}) are used too.")
                else OutlinedTextField(language, { language = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Language for recipes, e.g. English, Greek") })
            }
            Panel(if (linked) "Own AI key (not used while linked to AIChef)" else "AI") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Provider.entries.forEachIndexed { i, p -> SegmentedButton(provider == p, { provider = p; save() }, SegmentedButtonDefaults.itemShape(i, Provider.entries.size)) { Text(if (p == Provider.Manual) "No key" else p.name) } }
                }
                when (provider) {
                    Provider.Claude -> {
                        OutlinedTextField(claudeKey, { claudeKey = it }, Modifier.fillMaxWidth(), label = { Text("Claude API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                        OutlinedTextField(claudeModel, { claudeModel = it }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
                        Hint("Get a key at console.anthropic.com.")
                    }
                    Provider.Gemini -> {
                        OutlinedTextField(geminiKey, { geminiKey = it }, Modifier.fillMaxWidth(), label = { Text("Gemini API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                        OutlinedTextField(geminiModel, { geminiModel = it }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
                        TextButton(enabled = geminiKey.isNotBlank(), onClick = { scope.launch { vm.geminiModels(geminiKey.trim()).fold({ models = it }, { snackbar.showSnackbar(it.message ?: "Couldn't list models") }) } }) { Text("Show available models") }
                        if (models.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(models) { m -> FilterChip(geminiModel == m, { geminiModel = m; save() }, { Text(m) }) } }
                        Hint("Get a key at aistudio.google.com.")
                    }
                    Provider.Manual -> Hint("Without a key, the request goes to your Claude or Gemini app and you paste the answer back. Free.")
                }
                Hint("Keys are stored encrypted on this phone. Only your ingredient list (not your name or location) is sent to the AI.")
            }
            BackupPanel(vm)
            Spacer(Modifier.size(8.dp))
        }
    }
}

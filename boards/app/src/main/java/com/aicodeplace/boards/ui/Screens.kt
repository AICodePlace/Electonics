package com.aicodeplace.boards.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicodeplace.boards.BoardsViewModel
import com.aicodeplace.boards.core.Board
import com.aicodeplace.boards.core.BoardAi
import com.aicodeplace.boards.core.ClaudeIdentifier
import com.aicodeplace.boards.core.GeminiIdentifier
import com.aicodeplace.boards.data.BoardStore
import com.aicodeplace.boards.data.Provider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ---------------------------------------------------------------- shared bits

/** Loads a board photo scaled down for display; reloads when [version] changes. */
@Composable
fun BoardPhoto(file: File?, version: Int, maxPx: Int, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val bmp by produceState<Bitmap?>(null, file?.path, version) {
        value = file?.let { f ->
            withContext(Dispatchers.IO) {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, o)
                var s = 1
                while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= maxPx) s *= 2
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
            }
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(remember(b) { b.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = contentScale)
        else ChipGlyph(Modifier.size(40.dp))
    }
}

@Composable
private fun ChipGlyph(modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize(0.55f).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), RoundedCornerShape(3.dp)))
    }
}

private fun copy(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun splitList(s: String) = s.split(';', '\n').map { it.trim() }.filter { it.isNotEmpty() }

// ---------------------------------------------------------------- list

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardsListScreen(vm: BoardsViewModel, onOpen: (String) -> Unit, onAdd: () -> Unit, onSettings: () -> Unit) {
    val boards by vm.boards.collectAsStateWithLifecycle()
    val photoVersion by vm.photoVersion.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    val categories = remember(boards) { boards.map { it.category }.filter { it.isNotBlank() }.distinct().sorted() }
    val shown = remember(boards, query, category) { boards.filter { (category == null || it.category == category) && it.matches(query) } }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Column { Text("Boards", style = MaterialTheme.typography.headlineSmall); Text("${boards.size} in your database", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                actions = { IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onAdd, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add board") },
                containerColor = MaterialTheme.colorScheme.primaryContainer)
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = pad.calculateBottomPadding() + 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Search name, chip, pin, tag…") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
                )
            }
            if (categories.isNotEmpty()) item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FilterChip(category == null, { category = null }, { Text("All") }) }
                    items(categories) { c -> FilterChip(category == c, { category = if (category == c) null else c }, { Text(c) }) }
                }
            }
            if (boards.isEmpty()) item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(18.dp)) {
                        Text("Your board database is empty", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text("Tap Add board and photograph one — AI fills in the details. Or load the boards from your website in Settings.",
                            color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }
            items(shown, key = { it.id }) { b ->
                Card(
                    Modifier.fillMaxWidth().clickable { onOpen(b.id) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(18.dp),
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        BoardPhoto(vm.store.photoFile(b), photoVersion, 256, Modifier.size(68.dp).clip(RoundedCornerShape(12.dp)))
                        Column(Modifier.padding(start = 14.dp).weight(1f)) {
                            Text(b.name.ifBlank { b.id }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOf(b.manufacturer, b.mcu).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (b.category.isNotBlank()) Text(b.category, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- detail

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardDetailScreen(vm: BoardsViewModel, id: String, onEdit: () -> Unit, onBack: () -> Unit) {
    val boards by vm.boards.collectAsStateWithLifecycle()
    val photoVersion by vm.photoVersion.collectAsStateWithLifecycle()
    val b = boards.firstOrNull { it.id == id } ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(b.name.ifBlank { b.id }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = {
                        val text = buildString {
                            append(b.name).append('\n')
                            listOf("manufacturer", "category", "mcu", "voltage", "description", "usage").forEach { f -> b.get(f).takeIf { it.isNotBlank() }?.let { append("\n$f: $it") } }
                            if (b.pinout.isNotBlank()) append("\n\nPinout:\n").append(b.pinout)
                            if (b.specs.isNotBlank()) append("\n\nSpecs:\n").append(b.specs)
                        }
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                    }) { Icon(Icons.Filled.Share, "Share") }
                    IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "Edit") }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            vm.store.photoFile(b)?.let { f ->
                BoardPhoto(f, photoVersion, 1600, Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(20.dp)), ContentScale.Fit)
            }
            Column {
                Text(b.name, style = MaterialTheme.typography.headlineSmall)
                Text(listOf(b.manufacturer, b.category).filter { it.isNotBlank() }.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val tags = splitList(b.tags)
            if (tags.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tags.forEach { Text(it, style = MaterialTheme.typography.labelMedium, modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onPrimaryContainer) }
            }
            val overview = listOf("Main chip" to b.mcu, "Voltage" to b.voltage, "Interfaces" to splitList(b.interfaces).joinToString(", ")).filter { it.second.isNotBlank() }
            if (overview.isNotEmpty()) Section("Overview") { overview.forEach { (k, v) -> KeyValue(k, v) } }
            if (b.description.isNotBlank()) Section("Description") { Text(b.description) }
            if (b.usage.isNotBlank()) Section("Usage") { Text(b.usage) }
            val pins = b.pinRows()
            if (pins.isNotEmpty()) Section("Pinout · ${pins.size} pins") {
                Column(Modifier.horizontalScroll(rememberScrollState())) {
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text("Pin", Modifier.width(120.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Function", Modifier.width(200.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Notes", Modifier.width(220.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    pins.forEach { r ->
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.padding(vertical = 6.dp)) {
                            Text(r.getOrElse(0) { "" }, Modifier.width(120.dp), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                            Text(r.getOrElse(1) { "" }, Modifier.width(200.dp))
                            Text(r.getOrElse(2) { "" }, Modifier.width(220.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            val specs = b.specRows()
            if (specs.isNotEmpty()) Section("Specs") { specs.forEach { (k, v) -> KeyValue(k, v) } }
            if (b.datasheet.isNotBlank()) Section("Datasheet") {
                Text(b.datasheet, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { runCatching { uri.openUri(b.datasheet) } })
            }
            if (b.notes.isNotBlank()) Section("Notes") { Text(b.notes) }
            Text("ID ${b.id}" + if (b.updated.isNotBlank()) " · updated ${b.updated}" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete ${b.name}?") },
        text = { Text("Removes the board and its photo from the database on this phone.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete(b); onBack() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun KeyValue(k: String, v: String) {
    Row { Text(k, Modifier.width(120.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(v, Modifier.weight(1f)) }
}

// ---------------------------------------------------------------- editor (add / edit, AI identify)

private val EDIT_FIELDS = listOf(
    "name" to "Name", "manufacturer" to "Manufacturer", "category" to "Category", "mcu" to "Main chip / MCU", "voltage" to "Voltage",
    "description" to "Description", "usage" to "Usage", "pinout" to "Pinout — one pin per line: PIN | Function | Notes",
    "specs" to "Specs — one per line: Key: Value", "interfaces" to "Interfaces (separate with ;)", "tags" to "Tags (separate with ;)",
    "datasheet" to "Datasheet link", "notes" to "Notes", "id" to "ID (lowercase-with-dashes)",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardEditorScreen(vm: BoardsViewModel, id: String?, onDone: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val original = remember(id) { id?.let { vm.board(it) } }
    var board by remember { mutableStateOf(original ?: Board()) }
    var photo by remember { mutableStateOf<ByteArray?>(null) }
    var hint by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(false) }
    var leave by remember { mutableStateOf(false) }
    val provider = vm.ai.provider
    val ready = vm.identifier() != null

    BackHandler { if (dirty) leave = true else onBack() }

    // Camera writes into a cache file we own; gallery returns a URI.
    val cameraFile = remember { File(context.cacheDir, "camera.jpg") }
    val cameraUri = remember { FileProvider.getUriForFile(context, context.packageName + ".files", cameraFile) }
    fun usePhoto(uri: Uri) = scope.launch {
        photo = withContext(Dispatchers.IO) { runCatching { BoardStore.toJpeg(context, uri) }.getOrNull() }
        if (photo == null) snackbar.showSnackbar("Couldn't read that photo") else dirty = true
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) usePhoto(cameraUri) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(::usePhoto) }

    fun applyAi(result: Board) {
        // Keep the user's own id/photo when editing; AI fills / improves the rest.
        board = (original ?: board).mergedWith(result).let { if (original != null) it.copy(id = original.id) else it }
        dirty = true
    }

    fun identify() {
        val jpeg = photo ?: vm.store.photoFile(board)?.readBytes()
        if (jpeg == null) { scope.launch { snackbar.showSnackbar("Take or choose a photo first") }; return }
        busy = true
        scope.launch {
            vm.identify(jpeg, hint, original).fold(
                onSuccess = { applyAi(it); snackbar.showSnackbar("Filled in by ${vm.identifier()?.label ?: "AI"} — check it, then Save") },
                onFailure = { snackbar.showSnackbar(it.message ?: "AI failed") },
            )
            busy = false
        }
    }

    /** No API key: send photo + prompt to the Claude or Gemini app, user pastes the reply back. */
    fun askInApp(pkg: String?) {
        val jpeg = photo ?: vm.store.photoFile(board)?.readBytes()
        val prompt = BoardAi.manualPrompt(hint)
        copy(context, "AI prompt", prompt)
        val send = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, prompt).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (jpeg != null) {
            val f = File(context.cacheDir, "board.jpg").apply { writeBytes(jpeg) }
            send.type = "image/jpeg"
            send.putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(context, context.packageName + ".files", f))
        } else send.type = "text/plain"
        val installed = pkg != null && runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        try {
            if (installed) context.startActivity(send.setPackage(pkg)) else context.startActivity(Intent.createChooser(send, "Ask an AI app"))
        } catch (_: Exception) { context.startActivity(Intent.createChooser(send.setPackage(null), "Ask an AI app")) }
        scope.launch { snackbar.showSnackbar("Prompt copied too. When the AI answers, copy its reply and tap Paste answer.") }
        paste = true
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(if (original == null) "Add board" else "Edit ${original.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { if (dirty) leave = true else onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    TextButton(enabled = !busy, onClick = {
                        val err = vm.save(board, original?.id, photo)
                        if (err != null) scope.launch { snackbar.showSnackbar(err) } else onDone(Board.slug(board.id.ifBlank { board.name }))
                    }) { Text("Save") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Photo
            val existing = vm.store.photoFile(board)
            val preview = photo
            Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                when {
                    preview != null -> {
                        val bmp = remember(preview) { BitmapFactory.decodeByteArray(preview, 0, preview.size) }
                        Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    }
                    existing != null -> BoardPhoto(existing, 0, 1600, Modifier.fillMaxSize(), ContentScale.Fit)
                    else -> Text("No photo yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (busy) Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Color.White)
                        Text("Identifying with ${vm.identifier()?.label ?: "AI"}…", color = Color.White, modifier = Modifier.padding(top = 10.dp))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { camera.launch(cameraUri) }, enabled = !busy) { Text("Take photo") }
                OutlinedButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !busy) { Text("Choose photo") }
            }

            // AI
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Fill in with AI", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    OutlinedTextField(hint, { hint = it }, Modifier.fillMaxWidth(), label = { Text("Hint (optional), e.g. \"ESP32 board from AliExpress\"") }, singleLine = true)
                    if (ready) {
                        Button(onClick = ::identify, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(if (original == null) "Identify with ${if (provider == Provider.Claude) "Claude" else "Gemini"}" else "Re-check with ${if (provider == Provider.Claude) "Claude" else "Gemini"}")
                        }
                    } else {
                        Text("No API key set — use your Claude or Gemini app instead (free), or add a key in Settings for one-tap identify.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { askInApp("com.anthropic.claude") }, enabled = !busy) { Text("Ask in Claude app") }
                        OutlinedButton(onClick = { askInApp("com.google.android.apps.bard") }, enabled = !busy) { Text("Gemini app") }
                    }
                    TextButton(onClick = { paste = true }) { Text("Paste answer…") }
                }
            }

            // Fields
            EDIT_FIELDS.forEach { (f, label) ->
                val multi = f in setOf("description", "usage", "pinout", "specs", "notes")
                OutlinedTextField(
                    value = board.get(f), onValueChange = { board = board.with(f, it); dirty = true },
                    label = { Text(label) }, modifier = Modifier.fillMaxWidth().then(if (multi) Modifier.heightIn(min = if (f == "pinout") 200.dp else 96.dp) else Modifier),
                    singleLine = !multi,
                    textStyle = if (f == "pinout" || f == "specs") MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge,
                    keyboardOptions = if (f == "datasheet") KeyboardOptions(keyboardType = KeyboardType.Uri) else KeyboardOptions.Default,
                )
            }
        }
    }

    if (paste) PasteDialog(onDismiss = { paste = false }) { text ->
        val found = BoardAi.parsePasted(text, vm.today())
        if (found.isEmpty()) scope.launch { snackbar.showSnackbar("Couldn't find a board in that text. Copy the AI's whole reply.") }
        else { applyAi(found.first()); paste = false; scope.launch { snackbar.showSnackbar("Filled in from the AI answer — check it, then Save") } }
    }
    if (leave) AlertDialog(
        onDismissRequest = { leave = false },
        title = { Text("Discard changes?") },
        confirmButton = { TextButton(onClick = { leave = false; onBack() }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { leave = false }) { Text("Keep editing") } },
    )
}

@Composable
private fun PasteDialog(onDismiss: () -> Unit, onPaste: (String) -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste the AI's answer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Copy the whole reply from the Claude or Gemini app and paste it here (JSON or CSV).", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 260.dp), textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                TextButton(onClick = {
                    text = context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                }) { Text("Paste from clipboard") }
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onPaste(text) }) { Text("Use answer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: BoardsViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var provider by remember { mutableStateOf(vm.ai.provider) }
    var claudeKey by remember { mutableStateOf(vm.ai.claudeKey) }
    var claudeModel by remember { mutableStateOf(vm.ai.claudeModel) }
    var geminiKey by remember { mutableStateOf(vm.ai.geminiKey) }
    var geminiModel by remember { mutableStateOf(vm.ai.geminiModel) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var webStatus by remember { mutableStateOf<String?>(null) }
    fun msg(t: String) { scope.launch { snackbar.showSnackbar(t) } }
    fun saveAll() {
        vm.ai.provider = provider; vm.ai.claudeKey = claudeKey.trim(); vm.ai.claudeModel = claudeModel.trim().ifEmpty { ClaudeIdentifier.DEFAULT_MODEL }
        vm.ai.geminiKey = geminiKey.trim(); vm.ai.geminiModel = geminiModel.trim().ifEmpty { GeminiIdentifier.DEFAULT_MODEL }
    }
    BackHandler { saveAll(); onBack() }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { vm.importFile(uri).fold({ (a, u) -> msg("Imported: $a added, $u updated") }, { msg(it.message ?: "Import failed") }) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = { saveAll(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Section("AI for identifying boards") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Provider.entries.forEachIndexed { i, p ->
                        SegmentedButton(provider == p, { provider = p; saveAll() }, SegmentedButtonDefaults.itemShape(i, Provider.entries.size)) {
                            Text(if (p == Provider.Manual) "No key" else p.name)
                        }
                    }
                }
                when (provider) {
                    Provider.Claude -> {
                        OutlinedTextField(claudeKey, { claudeKey = it }, Modifier.fillMaxWidth(), label = { Text("Claude API key") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation())
                        OutlinedTextField(claudeModel, { claudeModel = it }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
                        Text("Get a key at console.anthropic.com → API keys. Billed per use by Anthropic (a board is usually a few cents with Claude Opus 5.5).",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Provider.Gemini -> {
                        OutlinedTextField(geminiKey, { geminiKey = it }, Modifier.fillMaxWidth(), label = { Text("Gemini API key") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation())
                        OutlinedTextField(geminiModel, { geminiModel = it }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
                        TextButton(enabled = geminiKey.isNotBlank(), onClick = {
                            scope.launch { vm.geminiModels(geminiKey.trim()).fold({ models = it; if (it.isEmpty()) msg("No models returned") }, { msg(it.message ?: "Couldn't list models") }) }
                        }) { Text("Show available models") }
                        if (models.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(models) { m -> FilterChip(geminiModel == m, { geminiModel = m; saveAll() }, { Text(m) }) }
                        }
                        Text("Get a key at aistudio.google.com → Get API key.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Provider.Manual -> Text("Without a key, use \"Ask in Claude app\" / \"Gemini app\" when adding a board, then paste the answer back. Free with your normal Claude or Gemini account.",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (provider != Provider.Manual) Text("Keys are stored encrypted on this phone (Android Keystore) and only sent to that AI company.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Section("Database") {
                Text("Load the boards from your website (aicodeplace.github.io/electonics), import a CSV / ZIP, or export everything as a ZIP (boards.csv + photos) to back up or to put in the repo's docs/data folder.",
                    style = MaterialTheme.typography.bodySmall)
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = {
                        webStatus = "Downloading…"
                        vm.importFromWeb({ webStatus = it }) { r -> webStatus = null; r.fold({ (a, u) -> msg("From website: $a added, $u updated") }, { msg("Couldn't load: ${it.message}") }) }
                    }, enabled = webStatus == null) { Text("Load from website") }
                    OutlinedButton(onClick = { importer.launch(arrayOf("text/*", "application/zip", "application/octet-stream")) }) { Text("Import…") }
                }
                webStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                OutlinedButton(onClick = {
                    scope.launch {
                        val zip = withContext(Dispatchers.IO) { vm.exportZip() }
                        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", zip)
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Export database"))
                    }
                }) { Text("Export ZIP (share / save)") }
            }
        }
    }
}


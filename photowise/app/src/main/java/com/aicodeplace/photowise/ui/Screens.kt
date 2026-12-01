package com.aicodeplace.photowise.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.speech.tts.TextToSpeech
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicodeplace.photowise.PhotoViewModel
import com.aicodeplace.photowise.core.ClaudeVision
import com.aicodeplace.photowise.core.Explain
import com.aicodeplace.photowise.core.GeminiVision
import com.aicodeplace.photowise.core.LANGUAGES
import com.aicodeplace.photowise.core.Manual
import com.aicodeplace.photowise.core.Translate
import com.aicodeplace.photowise.data.Entry
import com.aicodeplace.photowise.data.Mode
import com.aicodeplace.photowise.data.Provider
import com.aicodeplace.photowise.data.toJpeg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------- helpers

/** Text-to-speech that lives as long as the screen. */
class Speaker(context: Context) {
    private var ready = false
    private val tts = TextToSpeech(context.applicationContext) { ready = it == TextToSpeech.SUCCESS }
    fun speak(text: String, languageCode: String) {
        if (!ready) return
        tts.language = Locale.forLanguageTag(languageCode.ifBlank { Locale.getDefault().toLanguageTag() })
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pw")
    }
    fun stop() = tts.stop()
    fun shutdown() = tts.shutdown()
}

@Composable
fun rememberSpeaker(): Speaker {
    val ctx = LocalContext.current
    val s = remember { Speaker(ctx) }
    DisposableEffect(Unit) { onDispose { s.shutdown() } }
    return s
}

private fun copy(ctx: Context, text: String) = ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("PhotoWise", text))

@Composable
fun PhotoThumb(file: File, maxPx: Int, modifier: Modifier, scale: ContentScale = ContentScale.Crop) {
    val bmp by produceState<Bitmap?>(null, file.path) {
        value = withContext(Dispatchers.IO) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, o)
            var s = 1
            while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= maxPx) s *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s })
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        bmp?.let { Image(remember(it) { it.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = scale) }
    }
}

@Composable
private fun Section(title: String? = null, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = color), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            title?.let { Text(it.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
            content()
        }
    }
}

// ---------------------------------------------------------------- home

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: PhotoViewModel, onResult: (String) -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val entries by vm.entries.collectAsStateWithLifecycle()
    var mode by remember { mutableStateOf(vm.settings.mode) }
    var language by remember { mutableStateOf(vm.settings.language) }
    var langMenu by remember { mutableStateOf(false) }
    var hint by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<ByteArray?>(null) } // photo waiting for a pasted answer (no-key mode)
    var paste by remember { mutableStateOf(false) }

    val cameraFile = remember { File(ctx.cacheDir, "camera.jpg") }
    val cameraUri = remember { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", cameraFile) }

    fun askInApp(jpeg: ByteArray, pkg: String?) {
        val prompt = if (mode == Mode.Translate) Manual.translatePrompt(language.name, hint) else Manual.explainPrompt(language.name, hint)
        copy(ctx, prompt)
        val f = File(ctx.cacheDir, "share.jpg").apply { writeBytes(jpeg) }
        val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_TEXT, prompt)
            .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val installed = pkg != null && runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        try { ctx.startActivity(if (installed) send.setPackage(pkg) else Intent.createChooser(send, "Ask an AI app")) }
        catch (_: Exception) { ctx.startActivity(Intent.createChooser(send.setPackage(null), "Ask an AI app")) }
        paste = true
    }

    fun run(jpeg: ByteArray) {
        if (vm.ai() == null) { pending = jpeg; return } // no key: offer the app route
        busy = true
        scope.launch {
            vm.analyze(mode, jpeg, hint).fold({ hint = ""; onResult(it) }, { snackbar.showSnackbar(it.message ?: "Failed") })
            busy = false
        }
    }
    fun use(uri: Uri) = scope.launch {
        val jpeg = withContext(Dispatchers.IO) { runCatching { toJpeg(ctx, uri) }.getOrNull() }
        if (jpeg == null) snackbar.showSnackbar("Couldn't read that photo") else run(jpeg)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) use(cameraUri) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::use) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("PhotoWise", style = MaterialTheme.typography.headlineSmall) },
                actions = { IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()).imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = pad.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Section(color = MaterialTheme.colorScheme.primaryContainer) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        Mode.entries.forEachIndexed { i, m ->
                            SegmentedButton(mode == m, { mode = m; vm.settings.mode = m }, SegmentedButtonDefaults.itemShape(i, 2)) {
                                Text(if (m == Mode.Translate) "Translate text" else "Explain this")
                            }
                        }
                    }
                    Text(
                        if (mode == Mode.Translate) "Point at signs, menus, labels or documents — every piece of text is translated."
                        else "Point at anything — a plant, a warning light, a form, a gadget — and get a plain explanation.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Box {
                        TextButton(onClick = { langMenu = true }) { Text((if (mode == Mode.Translate) "Into: " else "Answer in: ") + language.name + "  ▾") }
                        DropdownMenu(expanded = langMenu, onDismissRequest = { langMenu = false }, modifier = Modifier.heightIn(max = 420.dp)) {
                            LANGUAGES.forEach { l -> DropdownMenuItem(text = { Text(l.name) }, onClick = { language = l; vm.settings.language = l; langMenu = false }) }
                        }
                    }
                    OutlinedTextField(hint, { hint = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(if (mode == Mode.Translate) "Note (optional), e.g. \"only the prices\"" else "Question (optional), e.g. \"is it safe for cats?\"") })
                    if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(26.dp)); Text("Asking ${vm.ai()?.label ?: "AI"}…")
                    } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { camera.launch(cameraUri) }) { Text("Take photo") }
                        FilledTonalButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Choose photo") }
                    }
                    if (vm.ai() == null) Text("No API key set — you'll be offered the free Claude / Gemini app route. Add a key in Settings for one-tap answers.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            if (entries.isNotEmpty()) item {
                Text("Recent", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
            }
            items(entries, key = { it.id }) { e ->
                Card(Modifier.fillMaxWidth().clickable { onResult(e.id) }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(18.dp)) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        PhotoThumb(vm.history.photo(e.id), 256, Modifier.size(60.dp).clip(RoundedCornerShape(12.dp)))
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(e.title.ifBlank { if (e.mode == Mode.Translate) "Translation" else "Explanation" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text((if (e.mode == Mode.Translate) "Translated to ${e.language}" else "Explained") + " · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(e.createdAt)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    // No key: choose how to ask
    pending?.let { jpeg ->
        if (!paste) AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Ask with your AI app") },
            text = { Text("The photo and the instructions go to the Claude or Gemini app (instructions are also copied). When it answers, copy its whole reply and come back to paste it.") },
            confirmButton = { TextButton(onClick = { askInApp(jpeg, "com.anthropic.claude") }) { Text("Claude app") } },
            dismissButton = { TextButton(onClick = { askInApp(jpeg, "com.google.android.apps.bard") }) { Text("Gemini app") } },
        )
        if (paste) PasteDialog(onDismiss = { paste = false; pending = null }) { text ->
            val json = Manual.extractJson(text)
            if (json == null) scope.launch { snackbar.showSnackbar("No answer found in that text. Copy the AI's whole reply.") }
            else { val id = vm.savePasted(mode, json, jpeg); paste = false; pending = null; onResult(id) }
        }
    }
}

@Composable
private fun PasteDialog(onDismiss: () -> Unit, onPaste: (String) -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste the AI's answer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp), textStyle = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { text = ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty() }) { Text("Paste from clipboard") }
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onPaste(text) }) { Text("Show") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- result

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultScreen(vm: PhotoViewModel, id: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val speaker = rememberSpeaker()
    var entry by remember(id) { mutableStateOf(vm.history.load(id)) }
    var question by rememberSaveable { mutableStateOf("") }
    var asking by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    BackHandler { speaker.stop(); onBack() }
    val e: Entry = entry ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val tr = remember(e) { if (e.mode == Mode.Translate) Translate.parse(e.result) else null }
    val ex = remember(e) { if (e.mode == Mode.Explain) Explain.parse(e.result) else null }
    val fullText = remember(e) {
        tr?.let { t -> t.summary + "\n\n" + t.items.joinToString("\n") { "${it.original} → ${it.translation}" + if (it.note.isNotBlank()) " (${it.note})" else "" } }
            ?: ex?.let { Explain.asText(it) } ?: ""
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(e.title.ifBlank { if (tr != null) "Translation" else "Explanation" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { speaker.stop(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, fullText), null)) }) { Icon(Icons.Filled.Share, "Share") }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(question, { question = it }, Modifier.weight(1f), placeholder = { Text("Ask a follow-up question…") }, maxLines = 3)
                if (asking) CircularProgressIndicator(Modifier.padding(start = 12.dp).size(28.dp))
                else IconButton(enabled = question.isNotBlank(), onClick = {
                    val q = question.trim(); asking = true
                    scope.launch {
                        vm.ask(id, q).fold({ entry = it; question = ""; listState.animateScrollToItem(Int.MAX_VALUE.coerceAtMost(200)) }, { snackbar.showSnackbar(it.message ?: "Failed") })
                        asking = false
                    }
                }) { Icon(Icons.AutoMirrored.Filled.Send, "Ask") }
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad), state = listState,
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { PhotoThumb(vm.history.photo(id), 1600, Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(20.dp)), ContentScale.Fit) }
            tr?.let { t ->
                item {
                    Section(color = MaterialTheme.colorScheme.primaryContainer) {
                        Text("${t.sourceLanguage.ifBlank { "?" }} → ${t.targetLanguage}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        if (t.summary.isNotBlank()) Text(t.summary, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        if (t.items.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { speaker.speak(t.items.joinToString(". ") { it.translation }, t.targetCode) }) { Icon(Icons.Filled.PlayArrow, null); Text(" Speak all") }
                            OutlinedButton(onClick = { copy(ctx, t.items.joinToString("\n") { it.translation }); scope.launch { snackbar.showSnackbar("Copied") } }) { Text("Copy all") }
                        }
                    }
                }
                if (t.items.isEmpty()) item { Text("No text found in this photo.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(t.items) { item ->
                    Section {
                        Text(item.original, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(item.translation, style = MaterialTheme.typography.titleMedium)
                        if (item.note.isNotBlank()) Text(item.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        Row {
                            TextButton(onClick = { speaker.speak(item.translation, t.targetCode) }) { Text("🔊 Speak") }
                            TextButton(onClick = { copy(ctx, item.translation); scope.launch { snackbar.showSnackbar("Copied") } }) { Text("Copy") }
                        }
                    }
                }
            }
            ex?.let { x ->
                item {
                    Section(color = MaterialTheme.colorScheme.primaryContainer) {
                        Text(x.title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(x.whatItIs, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        if (x.confidence.isNotBlank() && x.confidence != "high") Text("Confidence: ${x.confidence} — the AI isn't certain", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                if (x.warnings.isNotEmpty()) item {
                    Section("⚠ Warnings", MaterialTheme.colorScheme.errorContainer) { x.warnings.forEach { Text("• $it", color = MaterialTheme.colorScheme.onErrorContainer, fontWeight = FontWeight.SemiBold) } }
                }
                item { Section("Explanation") { Text(x.explanation) ; TextButton(onClick = { speaker.speak(x.whatItIs + ". " + x.explanation, vm.settings.language.code) }) { Text("🔊 Read aloud") } } }
                if (x.keyPoints.isNotEmpty()) item { Section("Key points") { x.keyPoints.forEach { Text("• $it") } } }
                if (x.nextSteps.isNotEmpty()) item { Section("What you can do") { x.nextSteps.forEach { Text("• $it") } } }
            }
            if (e.chat.isNotEmpty()) item { Text("Follow-up", style = MaterialTheme.typography.titleMedium) }
            items(e.chat) { t ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (t.fromUser) Arrangement.End else Arrangement.Start) {
                    Text(
                        t.text,
                        Modifier.fillMaxWidth(0.88f)
                            .background(if (t.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp))
                            .clickable { copy(ctx, t.text) }.padding(12.dp),
                        color = if (t.fromUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this result?") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete(id); onBack() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: PhotoViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val s = vm.settings
    var provider by remember { mutableStateOf(s.provider) }
    var claudeKey by remember { mutableStateOf(s.claudeKey) }
    var claudeModel by remember { mutableStateOf(s.claudeModel) }
    var geminiKey by remember { mutableStateOf(s.geminiKey) }
    var geminiModel by remember { mutableStateOf(s.geminiModel) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var clear by remember { mutableStateOf(false) }
    fun save() {
        s.provider = provider; s.claudeKey = claudeKey.trim(); s.claudeModel = claudeModel.trim().ifEmpty { ClaudeVision.DEFAULT_MODEL }
        s.geminiKey = geminiKey.trim(); s.geminiModel = geminiModel.trim().ifEmpty { GeminiVision.DEFAULT_MODEL }
    }
    BackHandler { save(); onBack() }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = { save(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Section("AI") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Provider.entries.forEachIndexed { i, p ->
                        SegmentedButton(provider == p, { provider = p; save() }, SegmentedButtonDefaults.itemShape(i, Provider.entries.size)) { Text(if (p == Provider.Manual) "No key" else p.name) }
                    }
                }
                when (provider) {
                    Provider.Claude -> {
                        OutlinedTextField(claudeKey, { claudeKey = it }, Modifier.fillMaxWidth(), label = { Text("Claude API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                        OutlinedTextField(claudeModel, { claudeModel = it }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
                        Text("Get a key at console.anthropic.com. Billed per use by Anthropic — usually about a cent or two per photo with Claude Opus 5.5.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Provider.Gemini -> {
                        OutlinedTextField(geminiKey, { geminiKey = it }, Modifier.fillMaxWidth(), label = { Text("Gemini API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                        OutlinedTextField(geminiModel, { geminiModel = it }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
                        TextButton(enabled = geminiKey.isNotBlank(), onClick = {
                            scope.launch { vm.geminiModels(geminiKey.trim()).fold({ models = it }, { snackbar.showSnackbar(it.message ?: "Couldn't list models") }) }
                        }) { Text("Show available models") }
                        if (models.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(models) { m -> FilterChip(geminiModel == m, { geminiModel = m; save() }, { Text(m) }) } }
                        Text("Get a key at aistudio.google.com.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Provider.Manual -> Text("Without a key, each photo goes to your Claude or Gemini app and you paste the answer back. Free, but follow-up questions need a key.",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (provider != Provider.Manual) Text("Keys are stored encrypted on this phone and only sent to that AI company. Photos are sent to it to be analysed.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Section("History") {
                Text("The last 60 photos and answers are kept on this phone only.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { clear = true }) { Text("Clear history") }
            }
        }
    }
    if (clear) AlertDialog(
        onDismissRequest = { clear = false }, title = { Text("Delete all saved photos and answers?") },
        confirmButton = { TextButton(onClick = { clear = false; vm.clearHistory(); scope.launch { snackbar.showSnackbar("History cleared") } }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("Cancel") } },
    )
}

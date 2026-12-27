package com.aicodeplace.imagegen.ui

import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.aicodeplace.imagegen.core.CatalogEntry
import com.aicodeplace.imagegen.core.categoriesOf
import com.aicodeplace.imagegen.core.categoryText
import com.aicodeplace.imagegen.core.familiesFor
import com.aicodeplace.imagegen.core.nextCategories
import com.aicodeplace.imagegen.core.loraMatches
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.aicodeplace.imagegen.core.manualSource
import com.aicodeplace.imagegen.core.MANUAL_SITES
import com.aicodeplace.imagegen.core.familyLabel
import com.aicodeplace.imagegen.core.CATEGORIES
import com.aicodeplace.imagegen.core.modeLabel
import com.aicodeplace.imagegen.core.isVideoArch

/** The server's models and LoRAs: add from Civitai or by link, remove, set default, tokens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
/** [embedded]: the body of the Manage tab (no top bar); [show]: "all", "models" or "loras". */
fun CatalogScreen(vm: AppViewModel, snack: SnackbarHostState, embedded: Boolean = false, show: String = "all") {
    var civitai by remember { mutableStateOf(false) }
    var byLink by remember { mutableStateOf(false) }
    var tokenFor by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<CatalogEntry?>(null) }
    var loraQuery by remember { mutableStateOf("") }

    val body: @Composable (Modifier) -> Unit = { mod -> CatalogList(vm, mod, show, loraQuery, { loraQuery = it },
        { civitai = true }, { byLink = true }, { tokenFor = it }, { deleting = it }) }
    if (embedded) body(Modifier.fillMaxSize()) else Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Models & LoRAs") },
                navigationIcon = {
                    IconButton({ vm.showCatalog = false }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                },
                actions = { HelpButton("CATALOG") },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad -> body(Modifier.fillMaxSize().padding(pad)) }

    if (civitai) CivitaiDialog(vm) { civitai = false }
    if (byLink) ManualAddDialog(vm) { byLink = false }
    tokenFor?.let { which -> TokenDialog(vm, which) { tokenFor = null } }
    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Remove ${e.name}?") },
            text = { Text("It is removed from the server's list. You can add it again later.") },
            confirmButton = {
                Button(
                    onClick = { deleting = null; vm.removeEntry(e) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Remove") }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
        )
    }
}

/** The search box over a list: it stays at the top while the list scrolls. */
@Composable
private fun SearchHeader(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CatalogList(vm: AppViewModel, mod: Modifier, show: String, query: String, onQuery: (String) -> Unit,
                        onCivitai: () -> Unit, onByLink: () -> Unit, onToken: (String) -> Unit, onDelete: (CatalogEntry) -> Unit) {
    val cat = vm.catalog
        LazyColumn(
            mod,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (show == "all") item {
                SectionCard("Download tokens", icon = Icons.Outlined.Key) {
                    TokenRow("Civitai", vm.tokens["civitai_token"] == true,
                        "Needed for many Civitai downloads.") { onToken("civitai") }
                    TokenRow("civitai.red", vm.tokens["civitai_red_token"] == true,
                        "Civitai's adult site. Optional: the Civitai key is used if not set.") { onToken("civitai_red") }
                    TokenRow("Hugging Face", vm.tokens["hf_token"] == true,
                        "Only for gated Hugging Face models.") { onToken("hf") }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ vm.civitaiPreview = null; onCivitai() }, Modifier.weight(1f)) { IconLabel(Icons.Outlined.Add, "Add from Civitai") }
                    OutlinedButton({ onByLink() }, Modifier.weight(1f)) { IconLabel(Icons.Outlined.Edit, "Add by hand") }
                }
            }
            if (cat == null) {
                item { CircularProgressIndicator(Modifier.padding(24.dp)) }
            } else {
                if (show != "loras") {
                    val shownModels = vm.sortByCivitai(if (show == "models") cat.models.filter { loraMatches(it.name, it.triggerWords, query) } else cat.models) { it.name }
                    item { Text(if (show == "models") "Models (${cat.models.size})" else "Models", style = MaterialTheme.typography.titleMedium) }
                    if (show == "models") stickyHeader { SearchHeader { LoraSearch(query, onQuery, shownModels.size, cat.models.size); SortChips(vm) } }
                    items(shownModels, key = { "m/" + it.name }) { e ->
                        EntryCard(e, isDefault = e.name == cat.defaultModel, vm = vm, onDelete = { onDelete(e) }, agent = show != "all")
                    }
                }
                if (show != "models") {
                    item { Text(if (show == "loras") "LoRAs (${cat.loras.size})" else "LoRAs", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
                    if (cat.loras.isEmpty()) item { Text("None yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    val shownLoras = vm.sortByCivitai(cat.loras.filter { loraMatches(it.name, it.triggerWords, query) }) { it.name }
                    if (cat.loras.isNotEmpty()) { if (show == "loras") stickyHeader { SearchHeader { LoraSearch(query, onQuery, shownLoras.size, cat.loras.size); SortChips(vm) } }
                        else item { LoraSearch(query, onQuery, shownLoras.size, cat.loras.size) } }
                    items(shownLoras, key = { "l/" + it.name }) { e ->
                        EntryCard(e, isDefault = false, vm = vm, onDelete = { onDelete(e) }, agent = show != "all")
                    }
                }
            }
            item { Spacer(Modifier.padding(24.dp)) }
        }
}

@Composable
private fun TokenRow(label: String, set: Boolean, hint: String, onEdit: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("$label: " + if (set) "set ✓" else "not set", style = MaterialTheme.typography.bodyMedium,
                color = if (set) Ready else MaterialTheme.colorScheme.onSurface)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onEdit) { Text(if (set) "Change" else "Set") }
    }
}

@Composable
private fun Tag(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** Sort order of the Manage lists: as added, most thumbs up (likes) on Civitai, or most downloads. */
@Composable
private fun SortChips(vm: AppViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("default" to "As added", "likes" to "Most likes", "downloads" to "Most downloads").forEach { (k, l) ->
            FilterChip(vm.manageSort == k, { vm.chooseManageSort(k) }, label = { Text(l) })
        }
    }
}

@Composable
private fun CivitaiNumbers(st: com.aicodeplace.imagegen.core.CivitaiStats) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(Icons.Outlined.FileDownload to st.downloads, Icons.Outlined.ThumbUp to st.up, Icons.Outlined.ThumbDown to st.down)
            .forEach { (icon, n) ->
                if (n != null) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(com.aicodeplace.imagegen.core.shortCount(n), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
    }
}

@Composable
private fun EntryCard(e: CatalogEntry, isDefault: Boolean, vm: AppViewModel, onDelete: () -> Unit, agent: Boolean = false) {
    val uri = LocalUriHandler.current
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(e.name, style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag(familyLabel(e.family ?: e.arch))
                    Tag(categoryLabel(e.category))
                    if (isDefault) Tag("default")
                    e.sizeMb?.takeIf { it > 0 }?.let { Tag(if (it >= 1024) "%.1f GB".format(it / 1024.0) else "$it MB") }
                }
                e.title?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                vm.civitaiStats[e.name]?.let { CivitaiNumbers(it) }
            }
            if (e.kind == "models") {
                IconButton({ if (!isDefault) vm.setDefaultModel(e.name) }) {
                    Icon(if (isDefault) Icons.Outlined.Star else Icons.Outlined.StarBorder, "Make default",
                        tint = if (isDefault) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            e.civitaiUrl?.let { url -> IconButton({ runCatching { uri.openUri(url) } }) { Icon(Icons.Outlined.OpenInBrowser, "Open on Civitai") } }
            if (agent && !isVideoArch(e.arch)) IconButton({ if (e.kind == "loras") vm.agentPickLora(e.name, e.defaultWeight, e.triggerWords) else vm.agentPickModel(e.name) }) {
                Icon(Icons.Outlined.SmartToy, "Use with the Agent")
            }
            IconButton(onDelete, enabled = !isDefault) { Icon(Icons.Outlined.Delete, "Remove") }
        }
        if (e.civitaiUrl != null) LoraPictures(e, 220.dp)
        FamilyPicker(e, vm)
        if (e.kind == "models") CategoryChips(e.category) { if (it != e.category) vm.setModelCategory(e.name, it) }
        if (e.kind == "loras") {
            var editing by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Keywords: " + (e.triggerWords.joinToString(", ").ifEmpty { "none" }),
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton({ editing = true }) { Text("Edit") }
            }
            if (editing) KeywordsDialog(e.name, e.triggerWords.joinToString(", "),
                onSave = { vm.setLoraKeywords(e.name, it); editing = false }, onClose = { editing = false })
        } else if (e.triggerWords.isNotEmpty()) {
            Text("Trigger words: " + e.triggerWords.joinToString(", "), style = MaterialTheme.typography.bodySmall)
        }
        if (e.kind == "loras") {
            var w by remember(e.defaultWeight) { mutableFloatStateOf(e.defaultWeight.toFloat()) }
            Text("Default weight: ${"%.2f".format(w)}", style = MaterialTheme.typography.bodySmall)
            Slider(w, { w = (it * 20).toInt() / 20f }, valueRange = -1f..2f,
                onValueChangeFinished = { vm.setLoraWeight(e.name, w.toDouble()) })
            CategoryChips(e.category) { if (it != e.category) vm.setLoraCategory(e.name, it) }
        }
    }
}

private fun categoryLabel(c: String) = categoryText(c)

/** The words a LoRA needs in the prompt, comma-separated. */
@Composable
fun KeywordsField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text("Keywords (comma-separated)") },
        placeholder = { Text("e.g. shibari, rope") }, maxLines = 3,
        supportingText = { Text("Tap-to-add chips on Create, and Prompt AI puts them in the prompt.") })
}

@Composable
private fun KeywordsDialog(name: String, initial: String, onSave: (String) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Keywords for $name") },
        text = { KeywordsField(text) { text = it } },
        confirmButton = { Button({ onSave(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

/** Where something added in [mode] goes: that mode; in God mode, Sex. */
fun defaultCategory(mode: String) = if (mode == "god") "sex" else mode

/** Which mode a LoRA shows in: Sex, BDSM, Hentai, PixG, Gore, or every mode (helpers such as hands or detail). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryChips(selected: String, onSelect: (String) -> Unit) {
    val cs = categoriesOf(selected)
    Text("Shows in (tap several for more than one mode)", style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CATEGORIES.forEach { c ->
            FilterChip(selected = c in cs, onClick = { nextCategories(selected, c)?.let(onSelect) },
                label = { Text(if (c == "any") "Every mode" else modeLabel(c)) })
        }
    }
}

/** The family a model or LoRA is made for: which LoRAs and models go together. Auto: from Civitai's base model. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FamilyPicker(e: CatalogEntry, vm: AppViewModel) {
    val fams = familiesFor(e.arch, e.kind)
    if (fams.isEmpty()) return
    val cur = e.family ?: fams.first()
    Text("Family (which ${if (e.kind == "loras") "models it works with" else "LoRAs go with it"})", style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        fams.forEach { f ->
            FilterChip(selected = cur == f, onClick = { if (f != cur) vm.setFamily(e.kind, e.name, f) },
                label = { Text(if (f == "any") "Every family" else familyLabel(f)) })
        }
        FilterChip(selected = false, onClick = { vm.setFamily(e.kind, e.name, "auto") }, label = { Text("Auto (from Civitai)") })
    }
}

@Composable
private fun CivitaiDialog(vm: AppViewModel, onClose: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var weight by remember { mutableFloatStateOf(1f) }
    var category by remember { mutableStateOf(defaultCategory(vm.mode)) }
    var keywords by remember { mutableStateOf("") }
    val p = vm.civitaiPreview
    LaunchedEffect(p) { if (p != null) { name = p.name; weight = p.defaultWeight.toFloat(); keywords = p.triggerWords.joinToString(", ") } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add from Civitai") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(url, { url = it; vm.civitaiPreview = null }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Civitai link") }, placeholder = { Text("https://civitai.com or civitai.red/models/…") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                if (p == null) {
                    Text("Paste the page link of a checkpoint or a LoRA (SDXL, Pony, Illustrious or SD 1.5), or of a " +
                        "Wan 2.2 TI2V-5B video LoRA. Links from civitai.red work too, and a model Civitai only " +
                        "shows on civitai.red is found there. Add ?modelVersionId=… for a specific version.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(if (p.kind == "models") "Checkpoint (model)" else "LoRA", style = MaterialTheme.typography.titleMedium)
                    p.title?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    Text("${p.baseModel ?: ""} → ${when { p.arch == "sd15" -> "SD 1.5"; isVideoArch(p.arch) -> "video (Wan 2.2)"; else -> "SDXL" }}" +
                        (p.sizeMb?.takeIf { it > 0 }?.let { " · ${it} MB" } ?: ""),
                        style = MaterialTheme.typography.bodySmall)
                    if (vm.tokens["civitai_token"] != true && vm.tokens["civitai_red_token"] != true) Text("No Civitai token is set: the download may be refused.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") })
                    if (p.kind == "loras") {
                        Text("Default weight: ${"%.2f".format(weight)}")
                        Slider(weight, { weight = (it * 20).toInt() / 20f }, valueRange = -1f..2f)
                        KeywordsField(keywords) { keywords = it }
                        CategoryChips(category) { category = it }
                    }
                }
            }
        },
        confirmButton = {
            if (p == null) Button({ vm.lookupCivitai(url) }, enabled = url.isNotBlank() && !vm.actionBusy) {
                if (vm.actionBusy) CircularProgressIndicator(Modifier.width(18.dp), strokeWidth = 2.dp) else Text("Look up")
            } else Button({ vm.addFromCivitai(url, name, weight.toDouble(), category, if (p.kind == "loras") keywords else null, onClose) },
                enabled = name.isNotBlank() && !vm.actionBusy) { Text("Add") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

/** Add a LoRA or model by hand: where it is (Hugging Face, Civitai, civitai.red or any link), its name,
 *  group, base model, keywords and weight. */
@Composable
private fun ManualAddDialog(vm: AppViewModel, onClose: () -> Unit) {
    var lora by remember { mutableStateOf(true) }
    var site by remember { mutableStateOf("hf") }
    var link by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(defaultCategory(vm.mode)) }
    var family by remember { mutableStateOf("sdxl") }
    var keywords by remember { mutableStateOf("") }
    var weight by remember { mutableFloatStateOf(0.8f) }
    val families = if (lora) listOf("sdxl", "pony", "illustrious", "sd15", "wan5b", "wan14b") else listOf("sdxl", "pony", "illustrious", "sd15")
    val source = manualSource(site, link, lora)
    val siteLabel = MANUAL_SITES.first { it.first == site }.second
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add by hand") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(lora, { lora = true }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("LoRA") }
                    SegmentedButton(!lora, { lora = false; if (family == "wan5b" || family == "wan14b") family = "sdxl" },
                        SegmentedButtonDefaults.itemShape(1, 2)) { Text("Model") }
                }
                Picker("From", site, MANUAL_SITES.map { it.first }, text = { k -> MANUAL_SITES.first { it.first == k }.second }) { site = it }
                OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Link on $siteLabel") },
                    placeholder = { Text(when (site) {
                        "hf" -> if (lora) "huggingface.co/owner/repo/blob/main/file.safetensors" else "owner/repo or a .safetensors link"
                        "link" -> "https://…/file.safetensors"
                        else -> "…/models/123?modelVersionId=456"
                    }) },
                    isError = link.isNotBlank() && source.isFailure,
                    supportingText = { if (link.isNotBlank()) Text(source.fold({ "→ $it" }, { it.message ?: "" }), maxLines = 3) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") },
                    placeholder = { Text("e.g. latex-catsuit-pony") })
                Picker("Group", category, CATEGORIES, text = { if (it == "any") "Every mode" else modeLabel(it) }) { category = it }
                Picker("Made for", family, families, text = { familyLabel(it) + when (it) { "wan5b" -> " (Wan 2.2 5B)"; "wan14b" -> " (Wan 2.2 14B)"; else -> "" } }) { family = it }
                if (lora) {
                    KeywordsField(keywords) { keywords = it }
                    Text("Default weight: ${"%.2f".format(weight)}")
                    Slider(weight, { weight = (it * 20).toInt() / 20f }, valueRange = -1f..2f)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val arch = when (family) { "sd15" -> "sd15"; "wan5b" -> "wan5b"; "wan14b" -> "wan14b"; else -> "sdxl" }
                    vm.addByLink(if (lora) "loras" else "models", name.trim(), source.getOrThrow(), arch, weight.toDouble(),
                        if (lora) keywords else "", family, category, onClose)
                },
                enabled = name.isNotBlank() && source.isSuccess && !vm.actionBusy,
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
private fun TokenDialog(vm: AppViewModel, which: String, onClose: () -> Unit) {
    var value by remember { mutableStateOf("") }
    val label = when (which) { "civitai" -> "Civitai API key"; "civitai_red" -> "civitai.red API key"; else -> "Hugging Face token" }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    when (which) {
                        "civitai" -> "civitai.com → your avatar → Settings → API Keys → Add API key."
                        "civitai_red" -> "civitai.red → your avatar → Settings → API Keys → Add API key."
                        else -> "huggingface.co → Settings → Access Tokens (read access)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Text("It is stored only on your server and never shown again.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button({ vm.setToken(which, value); onClose() }, enabled = value.isNotBlank()) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (vm.tokens["${which}_token"] == true) TextButton({ vm.setToken(which, ""); onClose() }) { Text("Remove") }
                TextButton(onClose) { Text("Cancel") }
            }
        },
    )
}

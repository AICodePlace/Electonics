package com.aicodeplace.imagegen.ui

import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.SearchItem
import com.aicodeplace.imagegen.core.familyLabel

private val SOURCES = listOf("civitai_red" to "civitai.red", "civitai" to "Civitai", "hf" to "Hugging Face")

private fun count(n: Long) = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1e6)
    n >= 1_000 -> "%.0fk".format(n / 1e3)
    else -> "$n"
}

/** The catalog name for a version: the model's name plus its family (-xl, -pony, -il...), as in the catalog. */
private fun nameFor(item: SearchItem, family: String?): String {
    val suffix = when (family) { "sdxl" -> "xl"; "pony" -> "pony"; "illustrious" -> "il"; "sd15" -> "sd15"; "wan5b" -> "wan"; "wan14b" -> "wan14"; else -> "" }
    val base = item.suggestedName.take(40).trimEnd('-')
    return if (suffix.isEmpty() || base.endsWith("-$suffix")) base else "$base-$suffix"
}

/** Find LoRAs and checkpoints on civitai.red, Civitai or Hugging Face and add them to a group's catalog. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
/** [embedded]: the Find view of the Manage tab (no top bar of its own). */
fun SearchScreen(vm: AppViewModel, snack: SnackbarHostState, embedded: Boolean = false) {
    var group by remember { mutableStateOf(defaultCategory(vm.mode)) }
    val body: @Composable (Modifier) -> Unit = { mod -> SearchList(vm, mod, group) { group = it } }
    if (embedded) body(Modifier.fillMaxSize()) else Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Find models & LoRAs") },
                navigationIcon = {
                    IconButton({ vm.showSearch = false }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                },
                actions = { HelpButton("SEARCH") },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad -> body(Modifier.fillMaxSize().padding(pad)) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchList(vm: AppViewModel, mod: Modifier, group: String, onGroup: (String) -> Unit) {
        LazyColumn(
            mod,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionCard {
                    OutlinedTextField(vm.searchQuery, { vm.searchQuery = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Search") }, placeholder = { Text("e.g. shibari, latex, zombie, realistic") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { vm.search() }))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SOURCES.forEach { (id, label) ->
                            FilterChip(vm.searchSource == id, { vm.searchSource = id }, label = { Text(label) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(vm.searchKind == "loras", { vm.searchKind = "loras" }, label = { Text("LoRAs") })
                        FilterChip(vm.searchKind == "models", { vm.searchKind = "models" }, label = { Text("Checkpoints") })
                        FilterChip(vm.searchKind.startsWith("video"), { vm.searchKind = "video" }, label = { Text("Video LoRAs") })
                    }
                    if (vm.searchKind.startsWith("video")) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("video" to "All video", "video5b" to "Small (5B)", "video14b" to "Big (14B)").forEach { (id, label) ->
                                FilterChip(vm.searchKind == id, { vm.searchKind = id }, label = { Text(label) })
                            }
                        }
                    }
                    CategoryChips(group, onGroup)
                    Button({ vm.search() }, Modifier.fillMaxWidth(), enabled = !vm.searching) {
                        if (vm.searching) CircularProgressIndicator(Modifier.width(18.dp), strokeWidth = 2.dp) else IconLabel(Icons.Outlined.Search, "Search")
                    }
                    Text("Only what your server can run is listed (SDXL, Pony, Illustrious, SD 1.5, Wan 2.2 5B video " +
                        "LoRAs). Real people, characters, minors and non-consent themes are left out.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            vm.searchError?.let { e ->
                item { Text(e, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
            if (!vm.searching && vm.searchResults.isEmpty() && vm.searchError == null) {
                item { Text("Search to see results.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(vm.searchResults, key = { "${it.source}/${it.kind}/${it.id}" }) { item -> ResultCard(vm, item, group) }
            if (vm.searchNext != null) {
                item {
                    OutlinedButton({ vm.search(more = true) }, Modifier.fillMaxWidth(), enabled = !vm.searching) {
                        IconLabel(Icons.Outlined.ExpandMore, if (vm.searching) "Loading…" else "Load more")
                    }
                }
            }
        }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultCard(vm: AppViewModel, item: SearchItem, group: String) {
    val uri = LocalUriHandler.current
    var vIndex by remember(item.id) { mutableStateOf(0) }
    val v = item.versions.getOrNull(vIndex) ?: return
    var name by remember(item.id, vIndex) { mutableStateOf(nameFor(item, v.family)) }
    var keywords by remember(item.id, vIndex) { mutableStateOf(v.triggerWords.joinToString(", ")) }
    val added = "${item.kind}/${item.id}/${v.id}" in vm.addedFromSearch
    val s = vm.state
    val exists = s != null && (if (item.kind == "loras") s.loras.any { it.name == name } else name in s.models)
    SectionCard {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            (v.thumb ?: item.thumb)?.let { t ->
                AsyncImage(t, null, Modifier.size(96.dp).clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(item.creator?.let { "by $it" }, "${count(item.downloads)} downloads",
                    if (item.likes > 0) "♥ ${count(item.likes)}" else null).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (item.tags.isNotEmpty()) Text(item.tags.take(5).joinToString(", "), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton({ runCatching { uri.openUri(item.page) } }) { Icon(Icons.Outlined.OpenInBrowser, "Open the page") }
        }
        if (item.versions.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item.versions.take(8).forEachIndexed { i, x ->
                    FilterChip(i == vIndex, { vIndex = i },
                        label = { Text("${familyLabel(x.family)} · ${x.name}".take(32), style = MaterialTheme.typography.labelSmall) })
                }
            }
        }
        Text(listOfNotNull(familyLabel(v.family), v.baseModel.takeIf { item.source != "hf" },
            v.sizeMb?.takeIf { it > 0 }?.let { if (it >= 1024) "%.1f GB".format(it / 1024.0) else "$it MB" })
            .joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        if (item.kind == "loras") KeywordsField(keywords) { keywords = it }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, Modifier.weight(1f), singleLine = true, label = { Text("Name") })
            Button({ vm.addFromSearch(item, v, name.trim(), group, if (item.kind == "loras") keywords else null) },
                enabled = !added && !exists && name.isNotBlank() && !vm.actionBusy) {
                Text(when { added -> "Added ✓"; exists -> "In catalog"; else -> "Add to ${if (group == "any") "all" else com.aicodeplace.imagegen.core.modeLabel(group)}" })
            }
        }
    }
}

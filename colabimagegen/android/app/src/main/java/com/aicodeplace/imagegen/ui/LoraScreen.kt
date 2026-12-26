package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.CatalogEntry
import com.aicodeplace.imagegen.core.categoryText
import com.aicodeplace.imagegen.core.civitaiPictures
import com.aicodeplace.imagegen.core.familyLabel
import com.aicodeplace.imagegen.core.inMode
import com.aicodeplace.imagegen.core.modeLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Pictures already looked up, by Civitai page link (kept while the app runs). */
private val pictureCache = ConcurrentHashMap<String, List<String>>()

private val knownFamilies = setOf("pony", "illustrious", "sdxl", "sd15", "wan5b", "wan14b", "any")
private fun familyKey(f: String?) = if (f != null && f in knownFamilies) f else "sdxl"

/** LoRA explorer: every LoRA on the server, the model family it works with, its Civitai page and pictures. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoraScreen(vm: AppViewModel) {
    val cat = vm.catalog
    LaunchedEffect(Unit) { if (vm.catalog == null) vm.refreshCatalog() }
    var q by rememberSaveable { mutableStateOf("") }
    var family by rememberSaveable { mutableStateOf<String?>(null) }
    var allModes by rememberSaveable { mutableStateOf(false) }
    if (cat == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val loras = cat.loras.filter { allModes || inMode(it.category, vm.mode) }
    val families = loras.map { familyKey(it.family) }.distinct().sorted()
    val words = q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val shown = loras.filter { l ->
        (family == null || familyKey(l.family) == family) &&
            words.all { w -> "${l.name} ${l.title ?: ""} ${l.triggerWords.joinToString(" ")}".lowercase().contains(w) }
    }
    LazyVerticalGrid(GridCells.Adaptive(160.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), label = { Text("Search LoRAs") },
                    placeholder = { Text("name or keyword") }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(family == null, { family = null }, { Text("All families") })
                    families.forEach { f -> FilterChip(family == f, { family = if (family == f) null else f }, { Text(familyLabel(f)) }) }
                    FilterChip(allModes, { allModes = !allModes }, { Text(if (vm.mode == "god") "Every mode" else "Every mode, not only ${modeLabel(vm.mode)}") })
                }
                Text("${shown.size} of ${loras.size} LoRAs", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(shown, key = { it.name }) { LoraCard(it) }
    }
}

@Composable
private fun LoraCard(l: CatalogEntry) {
    val uri = LocalUriHandler.current
    val url = l.civitaiUrl
    Card {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LoraPictures(l)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(l.title?.takeIf { it.isNotBlank() } ?: l.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                FamilyTag(familyKey(l.family))
            }
            Text("${l.name} · ${categoryText(l.category)}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (l.triggerWords.isNotEmpty()) Text(l.triggerWords.joinToString(", "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (url != null) TextButton({ runCatching { uri.openUri(url) } }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Icon(Icons.Outlined.OpenInBrowser, null, Modifier.size(16.dp)); Text("  Open page")
            }
        }
    }
}

/** The sample pictures of a LoRA's or model's Civitai page, with arrows; they load when the card is on screen. */
@Composable
fun LoraPictures(l: CatalogEntry, height: androidx.compose.ui.unit.Dp = 200.dp) {
    val url = l.civitaiUrl
    var pics by remember(url) { mutableStateOf(url?.let { pictureCache[it] }) }
    var i by remember(url) { mutableIntStateOf(0) }
    LaunchedEffect(url) {  // the grid composes only the cards on screen, so pictures load as you scroll
        if (url != null && pics == null) {
            val p = withContext(Dispatchers.IO) { runCatching { civitaiPictures(url) }.getOrDefault(emptyList()) }
            pictureCache[url] = p
            pics = p
        }
    }
    val n = pics?.size ?: 0
    Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        when {
            url == null -> Text("No Civitai page", style = MaterialTheme.typography.bodySmall)
            pics == null -> CircularProgressIndicator(Modifier.size(24.dp))
            n == 0 -> Text("No pictures", style = MaterialTheme.typography.bodySmall)
            else -> AsyncImage(pics!![i % n], "${l.title ?: l.name}, picture ${i % n + 1} of $n",
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        if (n > 1) {
            val shade = Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f))
            IconButton({ i = (i - 1 + n) % n }, Modifier.align(Alignment.CenterStart).then(shade).size(36.dp)) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Previous picture", tint = Color.White)
            }
            IconButton({ i = (i + 1) % n }, Modifier.align(Alignment.CenterEnd).then(shade).size(36.dp)) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Next picture", tint = Color.White)
            }
            Text("${i % n + 1}/$n", style = MaterialTheme.typography.labelSmall, color = Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).then(shade).padding(horizontal = 8.dp))
        }
    }
}

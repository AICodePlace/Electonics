package com.aicodeplace.gallery.ui

import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.gallery.data.DuplicateFinder
import com.aicodeplace.gallery.data.DuplicateGroup
import com.aicodeplace.gallery.data.MediaEditor
import com.aicodeplace.gallery.data.MediaItem
import com.aicodeplace.gallery.data.dupliName
import kotlinx.coroutines.launch

private sealed interface Pending {
    data class Delete(val items: List<MediaItem>) : Pending
    data class RenameAll(val items: List<MediaItem>) : Pending
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicatesScreen(
    scopeLabel: String,
    items: List<MediaItem>,
    editor: MediaEditor,
    onClose: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var groups by remember { mutableStateOf<List<DuplicateGroup>?>(null) }
    var done by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<Pending?>(null) }
    var renaming by remember { mutableStateOf<Pair<MediaItem, String>?>(null) }
    var info by remember { mutableStateOf<MediaItem?>(null) }
    BackHandler(onBack = onClose)

    // Scan once for the items in scope when the screen opens.
    LaunchedEffect(Unit) {
        groups = DuplicateFinder.find(context.contentResolver, items) { d, t -> done = d; total = t }
    }

    fun extras(g: DuplicateGroup) = g.items.drop(1)

    // Apply results locally so the list updates at once (the gallery reloads in the background).
    fun removeFromGroups(gone: Set<Long>) {
        groups = groups?.mapNotNull { g ->
            g.items.filter { it.id !in gone }.takeIf { it.size > 1 }?.let { DuplicateGroup(it) }
        }
    }
    fun renameInGroups(renamed: Map<Long, String>) {
        // A renamed extra is no longer a "duplicate name" problem: drop it from the list.
        removeFromGroups(renamed.keys)
    }

    fun doDelete(list: List<MediaItem>) = scope.launch {
        if (editor.delete(list)) {
            removeFromGroups(list.map { it.id }.toSet())
            onMessage(if (list.size == 1) "Deleted" else "Deleted ${list.size} files")
        }
    }
    fun doRenameAll(list: List<MediaItem>) = scope.launch {
        // Number copies per group so names in one folder never collide.
        val pairs = groups.orEmpty().flatMap { g ->
            extras(g).mapIndexedNotNull { i, m -> if (list.any { it.id == m.id }) m to dupliName(m.name, i + 1) else null }
        }
        if (editor.renameAll(pairs)) {
            renameInGroups(pairs.associate { it.first.id to it.second })
            onMessage("Renamed ${pairs.size} file${if (pairs.size == 1) "" else "s"}")
        } else onMessage("Rename was cancelled or failed")
    }
    fun requestDelete(list: List<MediaItem>) {
        // Android 11+ shows its own confirmation; older versions get ours.
        if (Build.VERSION.SDK_INT >= 30) doDelete(list) else pending = Pending.Delete(list)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Duplicates")
                        Text(scopeLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        val g = groups
        when {
            g == null -> Column(
                Modifier.fillMaxSize().padding(pad).padding(32.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Looking for duplicates…", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(
                    progress = { if (total == 0) 0f else done.toFloat() / total },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    if (total == 0) "Comparing file sizes…" else "Checking %,d of %,d files with matching sizes".format(done, total),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
            g.isEmpty() -> Column(
                Modifier.fillMaxSize().padding(pad).padding(32.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
                Spacer(Modifier.height(12.dp))
                Text("No duplicates", style = MaterialTheme.typography.titleLarge)
                Text("Every file here is unique.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    val extraCount = g.sumOf { it.items.size - 1 }
                    val bytes = g.sumOf { it.wastedBytes }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Column(Modifier.padding(18.dp)) {
                            Text(
                                Formatter.formatShortFileSize(context, bytes) + " can be freed",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Text(
                                "%,d extra copies in %,d groups. The oldest copy in each group is kept.".format(extraCount, g.size),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Spacer(Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { requestDelete(g.flatMap(::extras)) },
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                ) { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Delete all extras") }
                                FilledTonalButton(onClick = { pending = Pending.RenameAll(g.flatMap(::extras)) }) {
                                    Icon(Icons.Filled.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Rename all")
                                }
                            }
                        }
                    }
                }
                items(g, key = { it.items.first().id }) { group ->
                    GroupCard(
                        group,
                        onInfo = { info = it },
                        onDelete = { requestDelete(listOf(it)) },
                        onRename = { m -> renaming = m to dupliName(m.name, group.items.indexOf(m).coerceAtLeast(1)) },
                        onDeleteExtras = { requestDelete(extras(group)) },
                        onRenameExtras = { doRenameAll(extras(group)) },
                    )
                }
            }
        }
    }

    when (val p = pending) {
        is Pending.Delete -> ConfirmDeleteDialog(p.items.size, onDismiss = { pending = null }) { pending = null; doDelete(p.items) }
        is Pending.RenameAll -> AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Rename ${p.items.size} copies?") },
            text = { Text("Each extra copy gets a \"dupli-\" prefix, for example dupli-${p.items.firstOrNull()?.name ?: "photo.jpg"}. The kept copies are not changed.") },
            confirmButton = { TextButton(onClick = { pending = null; doRenameAll(p.items) }) { Text("Rename") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
        null -> Unit
    }
    renaming?.let { (item, suggestion) ->
        RenameDialog(item, initial = suggestion, onDismiss = { renaming = null }) { newName ->
            renaming = null
            scope.launch {
                if (editor.rename(item, newName)) { renameInGroups(mapOf(item.id to newName)); onMessage("Renamed to $newName") }
                else onMessage("Rename was cancelled or failed")
            }
        }
    }
    info?.let { InfoDialog(it) { info = null } }
}

@Composable
private fun GroupCard(
    group: DuplicateGroup,
    onInfo: (MediaItem) -> Unit,
    onDelete: (MediaItem) -> Unit,
    onRename: (MediaItem) -> Unit,
    onDeleteExtras: () -> Unit,
    onRenameExtras: () -> Unit,
) {
    val context = LocalContext.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(vertical = 14.dp)) {
            Text(
                "${group.items.size} copies · ${Formatter.formatShortFileSize(context, group.items.first().size)} each",
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(10.dp))
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(group.items, key = { it.id }) { m ->
                    val keep = m.id == group.items.first().id
                    Column(Modifier.width(120.dp)) {
                        Box {
                            Thumbnail(m, 256, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).clickable { onInfo(m) })
                            if (keep) {
                                Text(
                                    "KEEP", color = MaterialTheme.colorScheme.onPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                        Text(m.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp))
                        Text(m.bucketName, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!keep) Row {
                            IconButton(onClick = { onRename(m) }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.Edit, "Rename", Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onDelete(m) }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.Delete, "Delete", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton(onClick = onDeleteExtras) { Text("Delete extras", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onRenameExtras) { Text("Rename extras to dupli-") }
            }
        }
    }
}

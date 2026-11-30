package com.aicodeplace.files.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.files.core.Paths
import com.aicodeplace.files.data.Bookmark
import com.aicodeplace.files.data.Place
import com.aicodeplace.files.data.Protocol
import com.aicodeplace.files.data.ServerConfig
import com.aicodeplace.files.data.Storage
import kotlinx.coroutines.launch
import java.io.File

private val QuickFolders = listOf("DCIM" to "Camera", "Pictures" to "Pictures", "Download" to "Downloads", "Movies" to "Movies", "Documents" to "Documents", "Music" to "Music")

@Composable
fun HomeScreen(
    storages: List<Place.Storage>,
    servers: List<ServerConfig>,
    hasAccess: Boolean,
    contentPadding: PaddingValues,
    onGrantAccess: () -> Unit,
    onOpen: (Place, String) -> Unit,
    onAddServer: () -> Unit,
    onEditServer: (ServerConfig) -> Unit,
    onDeleteServer: (ServerConfig) -> Unit,
    onScan: () -> Unit,
    bookmarks: List<Bookmark> = emptyList(),
    onOpenBookmark: (Bookmark) -> Unit = {},
    onRemoveBookmark: (Bookmark) -> Unit = {},
) {
    val context = LocalContext.current
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding() + 4.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!hasAccess) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Text("Allow access to your files", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text("A file manager needs \"All files access\" to show, copy and delete files anywhere on the phone.",
                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Button(onClick = onGrantAccess, modifier = Modifier.padding(top = 12.dp)) { Text("Allow") }
                }
            }
        }

        item { SectionTitle("Storage") }
        items(storages, key = { it.id }) { s ->
            val space = remember(s.path) { Storage.space(s.path) }
            Card(
                Modifier.fillMaxWidth().clickable(enabled = hasAccess) { onOpen(s, s.path) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(20.dp),
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    StorageGlyph(s.removable, MaterialTheme.colorScheme.primary)
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Text(s.title, style = MaterialTheme.typography.titleMedium)
                        if (space != null && space.total > 0) {
                            val used = space.total - space.free
                            Text("${size(context, space.free)} free of ${size(context, space.total)}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            LinearProgressIndicator(
                                progress = { used.toFloat() / space.total },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(6.dp).clip(RoundedCornerShape(3.dp)),
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        storages.firstOrNull()?.let { primary ->
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                    items(QuickFolders.filter { File(primary.path, it.first).isDirectory }) { (dir, label) ->
                        Card(
                            Modifier.clickable(enabled = hasAccess) { onOpen(primary, Paths.join(primary.path, dir)) },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(14.dp),
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                FolderGlyph(MaterialTheme.colorScheme.primary, Modifier.size(22.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(label, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }

        if (bookmarks.isNotEmpty()) {
            item { SectionTitle("Bookmarks", Modifier.padding(top = 10.dp)) }
            items(bookmarks, key = { "bm:" + it.placeId + it.path }) { b ->
                var menu by remember { mutableStateOf(false) }
                Card(
                    Modifier.fillMaxWidth().clickable { onOpenBookmark(b) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(16.dp),
                ) {
                    Row(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        FolderGlyph(Color(0xFFFBBF24), Modifier.size(30.dp))
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(b.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val where = storages.firstOrNull { it.id == b.placeId }?.title ?: servers.firstOrNull { "srv:" + it.id == b.placeId }?.title ?: ""
                            Text(where, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Remove bookmark") }, onClick = { menu = false; onRemoveBookmark(b) })
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 14.dp)) {
                SectionTitle("Network", Modifier.weight(1f))
                TextButton(onClick = onScan) { Icon(Icons.Filled.Search, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Scan") }
                TextButton(onClick = onAddServer) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add") }
            }
        }
        if (servers.isEmpty()) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Text("No network shares yet", style = MaterialTheme.typography.titleSmall)
                    Text("Scan your Wi-Fi network for Windows / Samba (SMB) and NFS shares, or add a server by address.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = onScan) { Text("Scan network") }
                        FilledTonalButton(onClick = onAddServer) { Text("Add server") }
                    }
                }
            }
        }
        items(servers, key = { it.id }) { s ->
            var menu by remember { mutableStateOf(false) }
            Card(
                Modifier.fillMaxWidth().clickable { onOpen(Place.Server(s), "/") },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(20.dp),
            ) {
                Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    LabelTile(s.protocol.name, if (s.protocol == Protocol.SMB) Color(0xFF60A5FA) else Color(0xFFF59E0B))
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Text(s.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.url + if (s.user.isNotEmpty()) " · ${s.user}" else " · guest",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEditServer(s) })
                            DropdownMenuItem(text = { Text("Remove") }, onClick = { menu = false; onDeleteServer(s) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = modifier.padding(top = 6.dp, bottom = 2.dp, start = 4.dp))
}

/** Add or edit a server, with a "Test connection" button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerDialog(
    initial: ServerConfig,
    onDismiss: () -> Unit,
    onSave: (ServerConfig) -> Unit,
    onTest: suspend (ServerConfig) -> String?,
) {
    var protocol by remember { mutableStateOf(initial.protocol) }
    var name by remember { mutableStateOf(initial.name) }
    var host by remember { mutableStateOf(initial.host) }
    var user by remember { mutableStateOf(initial.user) }
    var password by remember { mutableStateOf(initial.password) }
    var domain by remember { mutableStateOf(initial.domain) }
    var smb1 by remember { mutableStateOf(initial.allowSmb1) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun current() = initial.copy(
        protocol = protocol, name = name.trim(), host = host.trim().removePrefix("smb://").removePrefix("nfs://").trimEnd('/'),
        user = if (protocol == Protocol.SMB) user.trim() else "", password = if (protocol == Protocol.SMB) password else "",
        domain = if (protocol == Protocol.SMB) domain.trim() else "", allowSmb1 = protocol == Protocol.SMB && smb1,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.host.isEmpty()) "Add server" else "Edit server") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Protocol.entries.forEachIndexed { i, p ->
                        SegmentedButton(
                            selected = protocol == p, onClick = { protocol = p; testResult = null },
                            shape = SegmentedButtonDefaults.itemShape(i, Protocol.entries.size),
                        ) { Text(if (p == Protocol.SMB) "SMB (Windows/Samba)" else "NFS") }
                    }
                }
                OutlinedTextField(host, { host = it; testResult = null }, label = { Text("Address (IP or name)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(name, { name = it }, label = { Text("Display name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (protocol == Protocol.SMB) {
                    OutlinedTextField(user, { user = it; testResult = null }, label = { Text("User (empty = guest)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(password, { password = it; testResult = null }, label = { Text("Password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(domain, { domain = it }, label = { Text("Domain / workgroup (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { smb1 = !smb1 }) {
                        Checkbox(smb1, { smb1 = it })
                        Text("Allow old SMB1 (only for very old NAS devices)", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text("The NFS server must allow connections from non-privileged ports (Linux: add \"insecure\" to the export in /etc/exports).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = host.isNotBlank() && !testing, onClick = {
                        testing = true; testResult = null
                        scope.launch { testResult = onTest(current()) ?: "OK"; testing = false }
                    }) { Text("Test connection") }
                    if (testing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
                testResult?.let {
                    Text(
                        if (it == "OK") "✓ Connected" else "✗ $it",
                        color = if (it == "OK") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = host.isNotBlank(), onClick = { onSave(current()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

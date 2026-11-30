package com.aicodeplace.files.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.aicodeplace.files.ScanState
import com.aicodeplace.files.core.FoundHost
import com.aicodeplace.files.data.Protocol

/** Results of the network scan; tap SMB or NFS on a host to open it (and save it as a server). */
@Composable
fun ScanScreen(
    state: ScanState?,
    contentPadding: PaddingValues,
    onRescan: () -> Unit,
    onStop: () -> Unit,
    onPick: (FoundHost, Protocol) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding() + 4.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp).fillMaxWidth()) {
                    val s = state
                    Text(
                        when {
                            s == null -> "Scan your network"
                            s.running -> "Scanning ${s.network}…"
                            else -> "Found ${s.found.size} file server${if (s.found.size == 1) "" else "s"}"
                        },
                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        if (s == null) "Looks for Windows / Samba (SMB) and NFS shares on your Wi-Fi."
                        else if (s.total > 0) "Checked %,d of %,d addresses on %s".format(s.done, s.total, s.network) else s.network,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    if (s != null && s.running && s.total > 0) {
                        LinearProgressIndicator(
                            progress = { s.done.toFloat() / s.total },
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(6.dp).clip(RoundedCornerShape(3.dp)),
                        )
                    }
                    Row(Modifier.padding(top = 10.dp)) {
                        if (s?.running == true) TextButton(onClick = onStop) { Text("Stop") }
                        else FilledTonalButton(onClick = onRescan) { Text(if (s == null) "Start scan" else "Scan again") }
                    }
                }
            }
        }
        items(state?.found.orEmpty(), key = { it.ip }) { h ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(20.dp)) {
                Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(h.name ?: h.ip, style = MaterialTheme.typography.titleMedium)
                        if (h.name != null) Text(h.ip, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (h.smb) ProtoButton("SMB", Color(0xFF60A5FA)) { onPick(h, Protocol.SMB) }
                    if (h.smb && h.nfs) Spacer(Modifier.width(8.dp))
                    if (h.nfs) ProtoButton("NFS", Color(0xFFF59E0B)) { onPick(h, Protocol.NFS) }
                }
            }
        }
        if (state != null && !state.running && state.found.isEmpty() && state.total > 0) item {
            Text("No SMB or NFS servers answered. Check that the phone is on the same Wi-Fi and that file sharing is on.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
        }
    }
}

@Composable
private fun ProtoButton(label: String, color: Color, onClick: () -> Unit) {
    Card(
        Modifier.clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.18f)), shape = RoundedCornerShape(12.dp),
    ) {
        Text(label, color = color, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
    }
}

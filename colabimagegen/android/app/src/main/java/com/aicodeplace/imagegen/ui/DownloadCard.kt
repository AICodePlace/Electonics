package com.aicodeplace.imagegen.ui

import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.MODES
import com.aicodeplace.imagegen.core.ServerState
import com.aicodeplace.imagegen.core.familyLabel
import com.aicodeplace.imagegen.core.inMode
import com.aicodeplace.imagegen.core.modeLabel

private fun sizeText(mb: Int) = if (mb >= 1024) "%.1f GB".format(mb / 1024.0) else "$mb MB"

/** Put a group's models and LoRAs on the GPU VM's disk while it is running, so they load without waiting
 *  later. Chat and Prompt AI models are not here: they download the first time they are used. */
@Composable
fun DownloadCard(vm: AppViewModel, s: ServerState) {
    var group by remember { mutableStateOf(vm.mode) }
    val models = s.models.keys.filter { inMode(s.modelCategory(it), group) }
        .sortedWith(compareBy({ com.aicodeplace.imagegen.core.isVideoArch(s.models[it]) }, { it }))
    val loras = s.loras.filter { inMode(it.category, group) }.map { it.name }
    fun key(kind: String, n: String) = "$kind/$n"
    val pending = { k: String -> k !in s.onDisk && s.downloads[k]?.state != "done" }
    var selected by remember(group) {
        mutableStateOf(loras.map { key("loras", it) }.filter(pending).toSet())
    }
    var showLoras by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    val shownLoras = s.loras.filter { inMode(it.category, group) && com.aicodeplace.imagegen.core.loraMatches(it.name, it.triggerWords, q) }.map { it.name }

    SectionCard("Download to the VM", icon = Icons.Outlined.CloudDownload) {
        Text("Put a group's models and LoRAs on the VM's disk now, so they start without a download later. " +
            "They are not loaded on the GPU. Chat and Prompt AI models download when you first use them.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.diskFreeGb?.let { free ->
            Text("VM disk: %.0f GB free of %.0f GB".format(free, s.diskTotalGb ?: 0.0),
                style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MODES.forEach { m ->
                FilterChip(m == group, { group = m },
                    label = { Text(if (m == "god") "God (all)" else modeLabel(m)) })
            }
        }

        val active = s.downloads.filterValues { it.state == "queued" || it.state == "downloading" }
        if (active.isNotEmpty()) {
            val running = s.downloads.entries.firstOrNull { it.value.state == "downloading" }
            Text("Downloading: ${active.size} left" + (running?.let { " · now ${it.key.substringAfter('/')}" } ?: ""),
                style = MaterialTheme.typography.bodyMedium)
            running?.value?.let { d ->
                val total = d.totalMb
                if (total != null && total > 0) LinearProgressIndicator(
                    progress = { (d.doneMb.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            TextButton({ vm.cancelDownloads() }, enabled = !vm.actionBusy) { IconLabel(Icons.Outlined.Cancel, "Cancel the queued ones") }
        }

        Section("Models (${models.size})", models.map { key("models", it) }.filter(pending), selected) { selected = it }
        models.forEach { n ->
            ItemRow(s, key("models", n), "$n  (${familyLabel(s.familyOf(n) ?: s.models[n] ?: "")})", selected) { selected = it }
        }

        Section("LoRAs (${loras.size})", loras.map { key("loras", it) }.filter(pending), selected) { selected = it }
        val onVm = loras.count { !pending(key("loras", it)) }
        Text("$onVm on the VM · ${loras.size - onVm} to download", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ showLoras = !showLoras }) { Text(if (showLoras) "Hide the LoRAs" else "Show the LoRAs") }
        if (showLoras && loras.isNotEmpty()) LoraSearch(q, { q = it }, shownLoras.size, loras.size)
        if (showLoras) shownLoras.forEach { n -> ItemRow(s, key("loras", n), n, selected) { selected = it } }

        val chosen = selected.filter(pending)
        val knownMb = chosen.sumOf { s.sizes[it] ?: 0 }
        val unknown = chosen.count { s.sizes[it] == null }
        Text("Selected: ${chosen.count { it.startsWith("models/") }} models, ${chosen.count { it.startsWith("loras/") }} LoRAs" +
            (if (knownMb > 0) " · about ${sizeText(knownMb)}" else "") + (if (unknown > 0) " (+$unknown of unknown size)" else ""),
            style = MaterialTheme.typography.bodyMedium)
        Button(
            onClick = { vm.startDownloads(chosen.map { it.substringBefore('/') to it.substringAfter('/') }) },
            enabled = chosen.isNotEmpty() && !vm.actionBusy, modifier = Modifier.fillMaxWidth(),
        ) { IconLabel(Icons.Outlined.Download, "Download selected") }
    }
}

@Composable
private fun Section(title: String, keys: List<String>, selected: Set<String>, onChange: (Set<String>) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        TextButton({ onChange(selected + keys) }) { Text("All") }
        TextButton({ onChange(selected - keys.toSet()) }) { Text("None") }
    }
}

@Composable
private fun ItemRow(s: ServerState, key: String, label: String, selected: Set<String>, onChange: (Set<String>) -> Unit) {
    val d = s.downloads[key]
    val done = key in s.onDisk || d?.state == "done"
    val status = when {
        done -> "on the VM ✓"
        d?.state == "downloading" -> "downloading " + (d.totalMb?.let { "${sizeText(d.doneMb)} of ${sizeText(it)}" } ?: "…")
        d?.state == "queued" -> "queued"
        d?.state == "error" -> "failed: ${d.error ?: ""}".take(90)
        else -> s.sizes[key]?.let { sizeText(it) } ?: ""
    }
    val busy = d?.state == "downloading" || d?.state == "queued"
    Row(
        Modifier.fillMaxWidth().clickable(enabled = !done && !busy) {
            onChange(if (key in selected) selected - key else selected + key)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(done || busy || key in selected, null, enabled = !done && !busy)
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall,
                color = when {
                    done -> Ready
                    d?.state == "error" -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                })
        }
    }
}

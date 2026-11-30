package com.aicodeplace.files.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.aicodeplace.files.core.SizeInfo
import com.aicodeplace.files.core.TransferProgress
import com.aicodeplace.files.core.VfsEntry
import com.aicodeplace.files.data.FileTypes
import com.aicodeplace.files.ops.Op
import com.aicodeplace.files.ops.OpStatus
import kotlinx.coroutines.delay
import java.io.File
import java.text.DateFormat
import java.util.Date

fun size(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

fun date(ms: Long): String = if (ms <= 0) "" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Text field dialog for "New folder", "Rename" and "Compress"; the base name (without extension) is pre-selected. */
@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, allowSame: Boolean = false, onConfirm: (String) -> Unit) {
    val dot = initial.lastIndexOf('.').let { if (it <= 0) initial.length else it }
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, dot))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val name = value.text.trim()
    val valid = name.isNotEmpty() && name != "." && name != ".." && name.none { it in "/\\:*?\"<>|" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value, onValueChange = { value = it }, singleLine = true, isError = name.isNotEmpty() && !valid,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                supportingText = { if (name.isNotEmpty() && !valid) Text("Names can't contain / \\ : * ? \" < > |") },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = valid && (allowSame || name != initial)) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDeleteDialog(entries: List<VfsEntry>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val folders = entries.count { it.isDir }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (entries.size == 1) "Delete \"${entries[0].name}\"?" else "Delete ${entries.size} items?") },
        text = {
            Text(
                "This permanently deletes " + (if (folders > 0) "the selected items, including everything inside the folders." else "the selected files.") +
                    " It cannot be undone.",
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Delete", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Details for one item; for folders (or several items) it counts files and adds up sizes live. */
@Composable
fun InfoDialog(entries: List<VfsEntry>, where: String, onDismiss: () -> Unit, measure: (suspend ((SizeInfo) -> Unit) -> SizeInfo?)? = null) {
    val context = LocalContext.current
    val e = entries.singleOrNull()
    var sizeInfo by remember { mutableStateOf<SizeInfo?>(null) }
    var measuring by remember { mutableStateOf(false) }
    val needsMeasure = measure != null && (e == null || e.isDir)
    if (needsMeasure) LaunchedEffect(Unit) {
        measuring = true
        sizeInfo = measure!!.invoke { sizeInfo = it } ?: sizeInfo
        measuring = false
    }
    val rows = buildList {
        if (e != null) {
            add("Name" to e.name)
            add("Type" to if (e.isDir) "Folder" else FileTypes.mime(e.name))
            if (!e.isDir) add("Size" to Formatter.formatFileSize(context, e.size) + " (%,d bytes)".format(e.size))
            if (e.modified > 0) add("Modified" to date(e.modified))
        } else {
            add("Selected" to "${entries.size} items")
        }
        if (needsMeasure) {
            val s = sizeInfo
            add(
                "Contains" to (if (s == null) "Counting…" else
                    "%,d files, %,d folders · %s".format(s.files, (s.folders - entries.count { it.isDir }).coerceAtLeast(0), Formatter.formatFileSize(context, s.bytes)) +
                        if (measuring) " …" else ""),
            )
        }
        add("Location" to where)
        if (e != null) add("Path" to e.path)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Row(verticalAlignment = Alignment.CenterVertically) { Text("Details"); if (measuring) { Spacer(Modifier.width(10.dp)); CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) } } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEach { (k, v) ->
                    Column {
                        Text(k, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(v, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
    )
}

/**
 * Floating card for the operation queue: the running one with progress and Cancel, how many are
 * waiting, then a short result. The same progress is in the notification while the app is closed.
 */
@Composable
fun OperationsCard(ops: List<Op>, onCancel: (Op) -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val running = ops.firstOrNull { it.status == OpStatus.Running } ?: ops.firstOrNull { it.active }
    val waiting = ops.count { it.status == OpStatus.Waiting } - if (running?.status == OpStatus.Waiting) 1 else 0
    val finished = ops.filter { !it.active }
    if (running == null && finished.isEmpty()) return
    if (running == null) LaunchedEffect(finished) { delay(if (finished.any { it.status == OpStatus.Failed }) 10000 else 4000); onDismiss() }
    val failed = finished.lastOrNull { it.status == OpStatus.Failed }
    val p = running?.progress
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 8.dp) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (running == null) {
                    Icon(
                        if (failed == null) Icons.Filled.CheckCircle else Icons.Filled.Warning, null,
                        tint = if (failed == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            running != null -> running.title + "…"
                            failed != null -> "${failed.title} failed: ${failed.error}"
                            finished.all { it.status == OpStatus.Cancelled } -> "Cancelled"
                            finished.size == 1 -> finished[0].title + " — done"
                            else -> "${finished.size} operations done"
                        },
                        style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (p != null && (p.totalFiles > 0 || p.totalBytes > 0)) {
                        val bytes = if (p.totalBytes > 0) "${size(context, p.doneBytes)} of ${size(context, p.totalBytes)}" else ""
                        val files = if (p.totalFiles > 0) "%,d of %,d files".format(p.doneFiles, p.totalFiles) else ""
                        val pct = progressFraction(p)?.let { " (${(it * 100).toInt()}%)" } ?: ""
                        Text(listOf(files, bytes).filter { it.isNotEmpty() }.joinToString(" · ") + pct,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (p != null && p.currentName.isNotEmpty()) {
                        Text(p.currentName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (waiting > 0) Text("$waiting more waiting", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                if (running != null) TextButton(onClick = { onCancel(running) }) { Text("Cancel") }
                else TextButton(onClick = onDismiss) { Text("OK") }
            }
            if (running != null) {
                val f = p?.let(::progressFraction)
                val mod = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp, end = 8.dp).height(6.dp).clip(RoundedCornerShape(3.dp))
                if (f == null) LinearProgressIndicator(mod) else LinearProgressIndicator(progress = { f }, modifier = mod)
            }
        }
    }
}

private fun progressFraction(p: TransferProgress): Float? = when {
    p.totalBytes > 0 -> (p.doneBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f)
    p.totalFiles > 0 -> (p.doneFiles.toFloat() / p.totalFiles).coerceIn(0f, 1f)
    else -> null
}

private fun uriFor(context: Context, file: File) = FileProvider.getUriForFile(context, context.packageName + ".files", file)

/** Hands a local file to another app (PDFs, documents, APKs, …). */
fun openWithOtherApp(context: Context, file: File) {
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(uriFor(context, file), FileTypes.mime(file.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try { context.startActivity(Intent.createChooser(i, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) {}
}

fun shareFiles(context: Context, files: List<File>) {
    if (files.isEmpty()) return
    val uris = ArrayList(files.map { uriFor(context, it) })
    val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]).setType(FileTypes.mime(files[0].name))
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).setType("*/*")
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun CenterMessage(text: String, modifier: Modifier = Modifier, action: @Composable (() -> Unit)? = null) {
    Box(modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
            action?.let { Spacer(Modifier.height(14.dp)); it() }
        }
    }
}

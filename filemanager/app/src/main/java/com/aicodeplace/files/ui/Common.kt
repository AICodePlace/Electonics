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
import com.aicodeplace.files.OpState
import com.aicodeplace.files.core.VfsEntry
import com.aicodeplace.files.data.FileTypes
import kotlinx.coroutines.delay
import java.io.File
import java.text.DateFormat
import java.util.Date

fun size(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

fun date(ms: Long): String = if (ms <= 0) "" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

/** Text field dialog for "New folder" and "Rename"; the base name (without extension) is pre-selected. */
@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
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
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = valid && name != initial) { Text(confirm) } },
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

@Composable
fun InfoDialog(e: VfsEntry, where: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val rows = buildList {
        add("Name" to e.name)
        add("Type" to if (e.isDir) "Folder" else FileTypes.mime(e.name))
        if (!e.isDir) add("Size" to Formatter.formatFileSize(context, e.size) + " (%,d bytes)".format(e.size))
        if (e.modified > 0) add("Modified" to date(e.modified))
        add("Location" to where)
        add("Path" to e.path)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Details") },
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

/** Floating card for the running copy / move / delete / download, with Cancel, then a result. */
@Composable
fun OperationCard(op: OpState, onCancel: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    if (op.finished) LaunchedEffect(op) { delay(if (op.error == null) 4000 else 10000); onDismiss() }
    val p = op.progress
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 8.dp) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (op.finished) {
                    Icon(
                        if (op.error == null) Icons.Filled.CheckCircle else Icons.Filled.Warning, null,
                        tint = if (op.error == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            !op.finished -> op.title + "…"
                            op.error == null -> op.title + " finished"
                            else -> op.title + ": " + op.error
                        },
                        style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (p != null && p.totalFiles > 0) {
                        val bytes = if (p.totalBytes > 0) " · ${size(context, p.doneBytes)} of ${size(context, p.totalBytes)}" else ""
                        val pct = progressFraction(p)?.let { " (${(it * 100).toInt()}%)" } ?: ""
                        Text(
                            "%,d of %,d files".format(p.doneFiles, p.totalFiles) + bytes + pct,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!op.finished && p.currentName.isNotEmpty()) {
                            Text(p.currentName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                TextButton(onClick = if (op.finished) onDismiss else onCancel) { Text(if (op.finished) "OK" else "Cancel") }
            }
            if (!op.finished) {
                val f = p?.let(::progressFraction)
                val mod = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp, end = 8.dp).height(6.dp).clip(RoundedCornerShape(3.dp))
                if (f == null) LinearProgressIndicator(mod) else LinearProgressIndicator(progress = { f }, modifier = mod)
            }
        }
    }
}

private fun progressFraction(p: com.aicodeplace.files.core.TransferProgress): Float? = when {
    p.totalBytes > 0 -> (p.doneBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f)
    p.totalFiles > 0 -> (p.doneFiles.toFloat() / p.totalFiles).coerceIn(0f, 1f)
    else -> null
}

/** Hands a local file to another app (PDFs, documents, APKs, …). */
fun openWithOtherApp(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, FileTypes.mime(file.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try { context.startActivity(Intent.createChooser(i, "Open with")) } catch (_: ActivityNotFoundException) {}
}

fun shareFiles(context: Context, files: List<File>) {
    val uris = ArrayList(files.map { FileProvider.getUriForFile(context, context.packageName + ".files", it) })
    val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]).setType(FileTypes.mime(files[0].name))
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).setType("*/*")
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(i, null))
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


fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

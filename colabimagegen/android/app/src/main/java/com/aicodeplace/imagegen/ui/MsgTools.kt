package com.aicodeplace.imagegen.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardReturn
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

/** Under a chat message: Copy it, or put it into the message box again (to change and send). */
@Composable
fun MsgTools(text: String, onReuse: ((String) -> Unit)? = null) {
    if (text.isBlank()) return
    val clip = LocalClipboardManager.current
    val ctx = LocalContext.current
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Row {
        IconButton({ clip.setText(AnnotatedString(text)); Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show() },
            Modifier.size(32.dp)) { Icon(Icons.Outlined.ContentCopy, "Copy", Modifier.size(16.dp), tint = tint) }
        if (onReuse != null) IconButton({ onReuse(text) }, Modifier.size(32.dp)) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardReturn, "Use again", Modifier.size(16.dp), tint = tint)
        }
    }
}

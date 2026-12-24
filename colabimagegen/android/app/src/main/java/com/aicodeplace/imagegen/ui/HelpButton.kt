package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.core.HELP

/** The i button: opens this screen's help (help/help.json, made into core/Help.kt). */
@Composable
fun HelpButton(topic: String, tint: Color = LocalContentColor.current) {
    val h = HELP[topic] ?: return
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }) { Icon(Icons.Outlined.Info, "Help: ${h.title}", tint = tint) }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(h.title) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                h.text.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text("Close") } },
    )
}

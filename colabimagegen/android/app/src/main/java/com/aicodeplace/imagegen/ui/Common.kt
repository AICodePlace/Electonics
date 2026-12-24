package com.aicodeplace.imagegen.ui

import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Card
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Alignment
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Icon
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.border

@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, icon: ImageVector? = null,
                action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title != null) Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                }
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                action?.invoke()
            }
            content()
        }
    }
}

/** A button's content: an icon, then the words, so every button says what it does. */
@Composable
fun IconLabel(icon: ImageVector, text: String, style: TextStyle = LocalTextStyle.current) {
    Icon(icon, null, Modifier.size(ButtonDefaults.IconSize))
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
    Text(text, style = style)
}

/** A small button: an icon with its name under it, for rows of actions where a full button won't fit. */
@Composable
fun SmallAction(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, label, Modifier.size(22.dp))
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** A read-only dropdown: shows [label(value)], lets the user pick one of [options]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Picker(
    label: String,
    value: T,
    options: List<T>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    text: (T) -> String = { it.toString() },
    family: ((T) -> String?)? = null,  // a model's family: shown as a coloured capsule on the field and in the list
    onPick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { if (enabled) open = it }, modifier) {
        OutlinedTextField(
            value = text(value), onValueChange = {}, readOnly = true, enabled = enabled, singleLine = true,
            label = { Text(label) },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (family != null && text(value).isNotEmpty()) FamilyTag(family(value))
                    ExposedDropdownMenuDefaults.TrailingIcon(open)
                }
            },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled),
        )
        ExposedDropdownMenu(open, { open = false }) {
            options.forEach { o ->
                DropdownMenuItem(text = { Text(text(o), maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = { open = false; onPick(o) },
                    trailingIcon = if (family != null) ({ FamilyTag(family(o)) }) else null)
            }
        }
    }
}

/** The capsule colour for a model family (the same in the web app). */
fun familyColor(family: String?): androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color(when (family) {
    "pony" -> 0xFFE8590C; "illustrious" -> 0xFF7C3AED; "sd15" -> 0xFF0D9488; "wan5b" -> 0xFFDB2777; "wan14b" -> 0xFFBE123C
    "any" -> 0xFF6B7280; else -> 0xFF2563EB
})

/** A small coloured capsule with a model family ("Pony", "Illustrious"...). */
@Composable
fun FamilyTag(family: String?, modifier: Modifier = Modifier) {
    val c = familyColor(family)
    Text(com.aicodeplace.imagegen.core.familyLabel(family), style = MaterialTheme.typography.labelSmall, color = c, maxLines = 1,
        modifier = modifier
            .border(1.dp, c.copy(alpha = 0.5f), androidx.compose.foundation.shape.RoundedCornerShape(50))
            .background(c.copy(alpha = 0.16f), androidx.compose.foundation.shape.RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.dp))
}

fun minutesText(m: Double): String = when {
    m < 1 -> "less than a minute"
    m < 60 -> "${m.toInt()} min"
    else -> "${(m / 60).toInt()} h" + ((m % 60).toInt().takeIf { it > 0 }?.let { " $it min" } ?: "")
}


/** A LoRA's keywords as chips: tap one to add it to the prompt. Chips of words already in the prompt are ticked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoraKeywords(words: List<String>, prompt: String, onAdd: (String) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Keywords (tap to add):", Modifier.padding(top = 14.dp, end = 2.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // One chip per keyword, also when the server stored "a, b, c" as one entry.
        words.flatMap { it.split(",") }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { w ->
            val inPrompt = prompt.contains(w, ignoreCase = true)
            FilterChip(inPrompt, { if (!inPrompt) onAdd(w) }, label = { Text(w, style = MaterialTheme.typography.labelSmall) })
        }
    }
}

/** A LoRA's name; when it is not ticked, its keywords in one faint line below, as a hint. */
@Composable
fun LoraName(name: String, words: List<String>, on: Boolean, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        if (!on && words.isNotEmpty()) Text(words.joinToString(", "), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The prompt with one more comma-separated keyword at the end. */
fun appendKeyword(prompt: String, word: String) =
    prompt.trimEnd().removeSuffix(",").let { if (it.isBlank()) word else "$it, $word" }


/** Create's Photo / Video switch at the top of both screens: they share one bottom-bar icon. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MediaSwitch(vm: com.aicodeplace.imagegen.AppViewModel, kind: com.aicodeplace.imagegen.Tab) {
    // Photo / Video / Multi under one Create icon; Multi stays a God-mode feature.
    val god = vm.mode == "god"
    val n = if (god) 3 else 2
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(kind == com.aicodeplace.imagegen.Tab.CREATE, { vm.tab = com.aicodeplace.imagegen.Tab.CREATE },
            SegmentedButtonDefaults.itemShape(0, n),
            icon = { Icon(androidx.compose.material.icons.Icons.Outlined.Image, null) }) { Text("Photo") }
        SegmentedButton(kind == com.aicodeplace.imagegen.Tab.VIDEO, { vm.tab = com.aicodeplace.imagegen.Tab.VIDEO },
            SegmentedButtonDefaults.itemShape(1, n),
            icon = { Icon(androidx.compose.material.icons.Icons.Outlined.Movie, null) }) { Text("Video") }
        if (god) SegmentedButton(kind == com.aicodeplace.imagegen.Tab.MULTI, { vm.tab = com.aicodeplace.imagegen.Tab.MULTI },
            SegmentedButtonDefaults.itemShape(2, n),
            icon = { Icon(androidx.compose.material.icons.Icons.Outlined.DynamicFeed, null) }) { Text("Multi") }
    }
}

/** 1-5 stars. With onRate: tap a star to rate, tap the same star again to clear. */
@Composable
fun Stars(value: Int?, size: androidx.compose.ui.unit.Dp = 18.dp, pad: androidx.compose.ui.unit.Dp = 14.dp, onRate: ((Int) -> Unit)? = null) {
    if (onRate == null && value == null) return
    val gold = androidx.compose.ui.graphics.Color(0xFFF5B301)
    Row(verticalAlignment = Alignment.CenterVertically) {
        (1..5).forEach { n ->
            val on = n <= (value ?: 0)
            val icon = if (on) androidx.compose.material.icons.Icons.Filled.Star else androidx.compose.material.icons.Icons.Outlined.StarOutline
            val tint = if (on) gold else MaterialTheme.colorScheme.onSurfaceVariant
            if (onRate != null) IconButton({ onRate(if (n == value) 0 else n) }, Modifier.size(size + pad)) {
                Icon(icon, "$n star" + if (n > 1) "s" else "", Modifier.size(size), tint = tint)
            } else Icon(icon, null, Modifier.size(size), tint = tint)
        }
    }
}

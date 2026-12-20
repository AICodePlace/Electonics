package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Search box over a LoRA list: words in the name or keywords, any case. */
@Composable
fun LoraSearch(value: String, onChange: (String) -> Unit, shown: Int, total: Int) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true,
        placeholder = { Text("Search LoRAs by name or keyword") },
        leadingIcon = { Icon(Icons.Outlined.Search, null) },
        supportingText = if (value.isBlank()) null else ({ Text("$shown of $total") }),
        trailingIcon = if (value.isEmpty()) null else ({ IconButton({ onChange("") }) { Icon(Icons.Outlined.Close, "Clear search") } }),
        textStyle = MaterialTheme.typography.bodyMedium)
}

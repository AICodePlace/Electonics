package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Rule
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.TextSnippet
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.RuleList

/** Rules & keywords: add words to each rule (built-in words are locked) and write extra instructions for
 *  Prompt AI's modes and the story writer. Nothing is saved until Save is tapped. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesScreen(vm: AppViewModel, snack: SnackbarHostState) {
    val r = vm.rules
    val words = remember { mutableStateMapOf<String, List<String>>() }
    val texts = remember { mutableStateMapOf<String, String>() }
    LaunchedEffect(r) {
        if (r != null) {
            words.clear(); r.lists.forEach { words[it.id] = it.words }
            texts.clear(); r.texts.forEach { texts[it.id] = it.text }
        }
    }
    val changed = r != null && (r.lists.any { words[it.id] != it.words } || r.texts.any { texts[it.id] != it.text })
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Rules & keywords") },
                navigationIcon = { IconButton({ vm.showRules = false }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = {
                    HelpButton("RULES")
                    TextButton({ vm.saveRules(words.toMap(), texts.toMap()) }, enabled = changed && !vm.actionBusy) {
                        IconLabel(Icons.Outlined.Save, "Save")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text("Add your own words to any rule, or remove the ones you added. The built-in words (with a lock) " +
                    "keep minors, non-consent, relatives and sex mixed with gore out of everything. They can't be " +
                    "changed here: they are in backend/builtin_rules.py on the server. A word ending in * matches any ending: stab* = stab, stabs, stabbing.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (r == null) item { Text("Loading…", style = MaterialTheme.typography.bodyMedium) }
            items(r?.lists.orEmpty(), key = { it.id }) { l ->
                WordRule(l, words[l.id].orEmpty()) { words[l.id] = it }
            }
            if (r != null) item {
                Text("Extra instructions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                Text("Added to what the AI is told: style, lighting, wording, tone. The rules above still apply.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(r?.texts.orEmpty(), key = { "t_" + it.id }) { t ->
                SectionCard(t.title, icon = Icons.Outlined.TextSnippet) {
                    OutlinedTextField(texts[t.id].orEmpty(), { texts[t.id] = it }, Modifier.fillMaxWidth(),
                        minLines = 2, maxLines = 8, placeholder = { Text(placeholderFor(t.id)) })
                }
            }
            if (r != null) item {
                Button({ vm.saveRules(words.toMap(), texts.toMap()) }, Modifier.fillMaxWidth(), enabled = changed && !vm.actionBusy) {
                    IconLabel(Icons.Outlined.Save, if (changed) "Save the changes" else "No changes to save")
                }
            }
        }
    }
}

private fun placeholderFor(id: String) = when (id) {
    "story" -> "e.g. British spelling, more dialogue, always a happy ending"
    "gore" -> "e.g. prefer fog and candlelight, 1970s film look"
    else -> "e.g. prefer warm natural light and real skin texture"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordRule(l: RuleList, words: List<String>, onChange: (List<String>) -> Unit) {
    var input by remember { mutableStateOf("") }
    var showBuiltin by remember { mutableStateOf(false) }
    fun add() {
        val new = input.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() && it !in words }
        if (new.isNotEmpty()) onChange(words + new)
        input = ""
    }
    SectionCard(l.title, icon = Icons.Outlined.Rule) {
        Text(l.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(if (words.isEmpty()) "Your words: none yet" else "Your words (${words.size})",
            style = MaterialTheme.typography.labelLarge)
        if (words.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            words.forEach { w ->
                InputChip(true, { onChange(words - w) }, label = { Text(w) },
                    trailingIcon = { Icon(Icons.Outlined.Close, "Remove $w", Modifier.size(16.dp)) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("Add a word or phrase") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }))
            IconButton({ add() }, enabled = input.isNotBlank()) { Icon(Icons.Outlined.Add, "Add") }
        }
        TextButton({ showBuiltin = !showBuiltin }) {
            IconLabel(Icons.Outlined.Lock, if (showBuiltin) "Hide the built-in words" else "Show the ${l.builtin.size} built-in words")
        }
        if (showBuiltin) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            l.builtin.forEach { w -> SuggestionChip({}, label = { Text(w, style = MaterialTheme.typography.labelSmall) }, enabled = false) }
        }
    }
}

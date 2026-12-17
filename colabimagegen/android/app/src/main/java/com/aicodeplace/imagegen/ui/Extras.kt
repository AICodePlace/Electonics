package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.CastMember
import com.aicodeplace.imagegen.core.PromptTemplate
import com.aicodeplace.imagegen.core.fillTemplate
import com.aicodeplace.imagegen.core.templateSlots

/** Files → Cast: the characters you reuse in stories, pictures and videos (kept on the server). */
@Composable
fun CastScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { vm.loadExtras() }
    var edit by remember { mutableStateOf<CastMember?>(null) }
    var del by remember { mutableStateOf<CastMember?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        SectionCard("Cast", icon = Icons.Outlined.Groups) {
            Text("Save a character once and use it everywhere: \"From Cast\" on the Story tab, and the {character} " +
                "blank of a prompt template. Everyone is 21 or older.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val cast = vm.cast
            if (cast == null) Text("Loading…", style = MaterialTheme.typography.bodySmall)
            else if (cast.isEmpty()) Text("No characters yet.", style = MaterialTheme.typography.bodySmall)
            cast.orEmpty().forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { edit = c }.padding(vertical = 6.dp)) {
                        Text("${c.name}, ${c.age}", style = MaterialTheme.typography.titleSmall)
                        Text(c.gender + if (c.looks.isNotBlank()) " · ${c.looks}" else "", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton({ edit = c }) { Icon(Icons.Outlined.Edit, "Edit") }
                    IconButton({ del = c }) { Icon(Icons.Outlined.Delete, "Delete") }
                }
            }
            OutlinedButton({ edit = CastMember(null, "", "woman", 30) }, Modifier.fillMaxWidth()) {
                IconLabel(Icons.Outlined.PersonAdd, "New character")
            }
        }
    }
    edit?.let { c -> CharacterDialog(vm, c) { edit = null } }
    del?.let { c ->
        AlertDialog({ del = null }, title = { Text("Delete ${c.name}?") },
            text = { Text("Stories that already use this character keep it.") },
            confirmButton = { TextButton({ c.id?.let(vm::deleteCastMember); del = null }) { Text("Delete") } },
            dismissButton = { TextButton({ del = null }) { Text("Cancel") } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CharacterDialog(vm: AppViewModel, c: CastMember, onClose: () -> Unit) {
    var name by remember { mutableStateOf(c.name) }
    var gender by remember { mutableStateOf(c.gender) }
    var age by remember { mutableStateOf(c.age.toString()) }
    var looks by remember { mutableStateOf(c.looks) }
    var personality by remember { mutableStateOf(c.personality) }
    var style by remember { mutableStateOf(c.style) }
    val ageN = age.toIntOrNull() ?: 0
    AlertDialog(onClose, title = { Text(if (c.id == null) "New character" else "Edit character") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(gender == "woman", { gender = "woman" }, label = { Text("Woman") })
                    FilterChip(gender == "man", { gender = "man" }, label = { Text("Man") })
                }
                OutlinedTextField(age, { age = it.filter(Char::isDigit).take(2) }, Modifier.fillMaxWidth(), label = { Text("Age (21 or older)") },
                    singleLine = true, isError = age.isNotEmpty() && ageN < 21, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(looks, { looks = it }, Modifier.fillMaxWidth(), label = { Text("Looks") }, minLines = 2)
                OutlinedTextField(personality, { personality = it }, Modifier.fillMaxWidth(), label = { Text("Personality and voice") }, minLines = 2)
                OutlinedTextField(style, { style = it }, Modifier.fillMaxWidth(), label = { Text("Clothing style") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton({ vm.saveCastMember(CastMember(c.id, name.trim(), gender, ageN, looks.trim(), personality.trim(), style.trim()), onClose) },
                enabled = name.isNotBlank() && ageN in 21..99) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } })
}

/** "From Cast" under a story's Woman / Man field: picks a character and adds its description. */
@Composable
fun CastPickerButton(vm: AppViewModel, gender: String, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton({ vm.loadExtras(); open = true }) { IconLabel(Icons.Outlined.Groups, "From Cast") }
    if (open) {
        val mine = vm.cast.orEmpty().filter { it.gender == gender }
        AlertDialog({ open = false }, title = { Text(if (gender == "woman") "Pick a woman" else "Pick a man") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (mine.isEmpty()) Text("No ${if (gender == "woman") "women" else "men"} in the Cast yet: add them in Files → Cast.")
                    mine.forEach { c ->
                        Column(Modifier.fillMaxWidth().clickable {
                            onChange(if (value.isBlank()) c.text else value.trim() + "\n" + c.text); open = false
                        }.padding(vertical = 8.dp)) {
                            Text("${c.name}, ${c.age}", style = MaterialTheme.typography.titleSmall)
                            if (c.looks.isNotBlank()) Text(c.looks, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ open = false }) { Text("Close") } },
            dismissButton = { TextButton({ open = false; vm.openFilesView(com.aicodeplace.imagegen.Tab.CAST) }) { Text("Edit the Cast") } })
    }
}

/** Saved story instructions as chips under Extra instructions; a tap adds (or removes) the text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PresetRow(vm: AppViewModel, value: String, onChange: (String) -> Unit) {
    LaunchedEffect(Unit) { vm.loadExtras() }
    var saving by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
        vm.presets.orEmpty().forEach { p ->
            val on = value.contains(p.text)
            FilterChip(on, {
                onChange(if (on) value.replace(p.text, "").replace(Regex("\n{2,}"), "\n").trim()
                else (if (value.isBlank()) "" else value.trim() + "\n") + p.text)
            }, label = { Text(p.name) })
        }
        TextButton({ name = ""; saving = true }, enabled = value.isNotBlank()) { IconLabel(Icons.Outlined.BookmarkAdd, "Save as preset") }
        if (vm.presets.orEmpty().isNotEmpty()) TextButton({ manage = true }) { IconLabel(Icons.Outlined.Edit, "Presets") }
    }
    if (saving) AlertDialog({ saving = false }, title = { Text("Save as preset") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(value.trim(), style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
            }
        },
        confirmButton = { TextButton({ vm.savePreset(name.trim(), value.trim()) { saving = false } }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton({ saving = false }) { Text("Cancel") } })
    if (manage) AlertDialog({ manage = false }, title = { Text("Story presets") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                vm.presets.orEmpty().forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleSmall)
                            Text(p.text, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton({ p.id?.let(vm::deletePreset) }) { Icon(Icons.Outlined.Delete, "Delete") }
                    }
                }
            }
        },
        confirmButton = { TextButton({ manage = false }) { Text("Close") } })
}

/** "Templates" on Create, Video and Multi: pick one, fill its blanks, use the prompt. [current] can be saved. */
@Composable
fun TemplatesButton(vm: AppViewModel, kind: String, current: PromptTemplate? = null, onUse: (String, PromptTemplate) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth()) {
        Spacer(Modifier.weight(1f))
        TextButton({ vm.loadExtras(); open = true }) { IconLabel(Icons.Outlined.Description, "Templates") }
    }
    if (open) TemplatesDialog(vm, kind, current, { open = false }) { p, t -> open = false; onUse(p, t) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TemplatesDialog(vm: AppViewModel, kind: String, current: PromptTemplate?, onClose: () -> Unit,
                            onUse: (String, PromptTemplate) -> Unit) {
    var pick by remember { mutableStateOf<PromptTemplate?>(null) }
    var saving by remember { mutableStateOf(false) }
    val vals = remember { mutableStateMapOf<String, String>() }
    val list = vm.templates.orEmpty().filter { it.kind == kind && (it.mode == "any" || it.mode == vm.mode) }
    val cast = vm.cast.orEmpty()
    if (saving && current != null) return SaveTemplateDialog(vm, current.copy(kind = kind, mode = vm.mode), onClose)
    val p = pick
    if (p == null) {
        AlertDialog(onClose, title = { Text("Prompt templates") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (vm.templates == null) Text("Loading…")
                    else if (list.isEmpty()) Text("No $kind templates for this mode yet. Save one from a picture (viewer → Template) or with \"Save this prompt\".")
                    list.forEach { t ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable { pick = t; vals.clear() }.padding(vertical = 8.dp)) {
                                Text(t.name, style = MaterialTheme.typography.titleSmall)
                                Text(t.prompt, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton({ t.id?.let(vm::deleteTemplate) }) { Icon(Icons.Outlined.Delete, "Delete") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClose) { Text("Close") } },
            dismissButton = { if (current?.prompt?.isNotBlank() == true) TextButton({ saving = true }) { Text("Save this prompt") } })
        return
    }
    val filled = fillTemplate(p.prompt, vals)
    AlertDialog(onClose, title = { Text(p.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                templateSlots(p.prompt).forEach { k ->
                    val opts = if (k == "character") cast.map { it.text } else p.slots[k].orEmpty()
                    Text(if (k == "character") "Character (from the Cast)" else k, style = MaterialTheme.typography.labelLarge)
                    if (opts.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        opts.forEachIndexed { i, o ->
                            FilterChip(vals[k] == o, { vals[k] = if (vals[k] == o) "" else o },
                                label = { Text(if (k == "character") cast[i].name else o) })
                        }
                    }
                    OutlinedTextField(vals[k] ?: "", { vals[k] = it }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text(if (k == "character" && cast.isEmpty()) "Describe someone, or add people in Files → Cast" else "or type your own") })
                }
                Text(filled.ifEmpty { "Fill in the blanks." }, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton({ onUse(filled, p) }, enabled = filled.isNotEmpty()) { Text("Use") } },
        dismissButton = { TextButton({ pick = null }) { Text("Back") } })
}

/** Saves a prompt (with its model, LoRAs and negative) as a template: from the viewer or the Templates dialog. */
@Composable
fun SaveTemplateDialog(vm: AppViewModel, t: PromptTemplate, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf(t.prompt) }
    AlertDialog(onClose, title = { Text("Save as template") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                OutlinedTextField(prompt, { prompt = it }, Modifier.fillMaxWidth(), label = { Text("Prompt") }, minLines = 3)
                val blanks = templateSlots(prompt)
                Text("Tip: turn a part into a blank by writing it in braces, e.g. {place} or {character} (from the Cast)." +
                    if (blanks.isNotEmpty()) " Blanks: " + blanks.joinToString() else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton({ vm.saveTemplate(t.copy(id = null, name = name.trim(), prompt = prompt.trim(), slots = emptyMap()), onClose) },
                enabled = name.isNotBlank() && prompt.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } })
}

package com.aicodeplace.imagegen.ui

import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.Tab
import com.aicodeplace.imagegen.core.familyLabel
import com.aicodeplace.imagegen.core.modeLabel
import com.aicodeplace.imagegen.core.SizePreset
import kotlin.math.roundToInt

@Composable
fun CreateScreen(vm: AppViewModel) {
    val s = vm.state
    val d = vm.draft
    var more by rememberSaveable { mutableStateOf(false) }
    val imageModels = s?.imageModelsIn(vm.mode).orEmpty()
    val model = d.model?.takeIf { it in imageModels } ?: s?.model?.takeIf { it in imageModels }
        ?: s?.defaultModel?.takeIf { it in imageModels } ?: imageModels.firstOrNull() ?: s?.defaultModel
    val arch = s?.archOf(model) ?: "sdxl"
    val defaults = s?.defaults

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MediaSwitch(vm, com.aicodeplace.imagegen.Tab.CREATE)
        if (s?.isReady != true) {
            SectionCard {
                Text(
                    if (s?.state == "starting") "The GPU is still starting. You can write your prompt meanwhile."
                    else "The GPU is not running.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (s?.state != "starting") {
                    OutlinedButton({ vm.tab = Tab.SESSION }, Modifier.fillMaxWidth()) { IconLabel(Icons.Outlined.Bolt, "Go to GPU and start it") }
                }
            }
        }

        TemplatesButton(vm, "image", com.aicodeplace.imagegen.core.PromptTemplate(null, "", "image", vm.mode, d.prompt,
            negative = d.negative, model = d.model, loras = d.loras, size = d.size.name)) { p, t -> vm.useTemplateForImage(p, t) }
        OutlinedTextField(
            d.prompt, { vm.updateDraft(d.copy(prompt = it)) }, Modifier.fillMaxWidth(),
            label = { Text("Prompt") }, minLines = 4,
            placeholder = { Text("photo of an old fisherman mending a net, golden hour, 85mm, film grain") },
        )

        if (s != null && imageModels.isNotEmpty()) {
            Picker("Model", model ?: "", imageModels, text = { "$it  (${familyLabel(s.familyOf(it) ?: s.models[it])})" }) {
                vm.updateDraft(d.copy(model = it))
            }
        }

        Text("Shape", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SizePreset.entries.forEach { p ->
                val (w, h) = p.size(arch)
                FilterChip(
                    selected = d.size == p, onClick = { vm.updateDraft(d.copy(size = p)) },
                    label = { Text("${p.label} ${w}×$h") },
                )
            }
        }

        Text("Images", style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            (1..4).forEach { n ->
                SegmentedButton(d.count == n, { vm.updateDraft(d.copy(count = n)) },
                    SegmentedButtonDefaults.itemShape(n - 1, 4)) { Text("$n") }
            }
        }

        val loras = s?.lorasFor(model, vm.mode).orEmpty()
        if (loras.isNotEmpty()) {
            SectionCard("${modeLabel(vm.mode)} LoRAs for ${familyLabel(s?.familyOf(model) ?: arch)}" +
                    if (d.loras.isEmpty()) "" else " · ${d.loras.size} on", icon = Icons.Outlined.Layers) {
                Text("Tick a LoRA to use it; its keywords then show, tap one to add it to the prompt.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                loras.forEach { l ->
                    val on = d.loras.containsKey(l.name)
                    val w = d.loras[l.name] ?: l.defaultWeight
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { checked ->
                            vm.updateDraft(d.copy(loras = if (checked) d.loras + (l.name to l.defaultWeight) else d.loras - l.name))
                        })
                        LoraName(l.name, l.triggerWords, on, Modifier.weight(1f))
                        if (on) Text("%.2f".format(w), style = MaterialTheme.typography.labelLarge)
                    }
                    if (on && l.triggerWords.isNotEmpty()) LoraKeywords(l.triggerWords, d.prompt) { kw ->
                        vm.updateDraft(d.copy(prompt = appendKeyword(d.prompt, kw),
                            loras = if (on) d.loras else d.loras + (l.name to l.defaultWeight)))
                    }
                    if (on) {
                        Slider(
                            w.toFloat(), { v -> vm.updateDraft(d.copy(loras = d.loras + (l.name to (v * 20).roundToInt() / 20.0))) },
                            valueRange = -1f..2f, modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
        }

        TextButton({ more = !more }) {
            Text(if (more) "Fewer options" else "More options")
            Icon(if (more) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
        }
        if (more) {
            SectionCard {
                OutlinedTextField(
                    d.negative ?: defaults?.negativePrompt ?: "", { vm.updateDraft(d.copy(negative = it)) },
                    Modifier.fillMaxWidth(), label = { Text("Negative prompt (what to avoid)") }, minLines = 2,
                )
                val steps = d.steps ?: defaults?.steps ?: 30
                Text("Steps: $steps")
                Slider(steps.toFloat(), { vm.updateDraft(d.copy(steps = it.roundToInt())) }, valueRange = 10f..60f)
                val cfg = d.cfg ?: defaults?.cfg ?: 5.5
                Text("Prompt strength (CFG): ${"%.1f".format(cfg)}")
                Slider(cfg.toFloat(), { vm.updateDraft(d.copy(cfg = (it * 2).roundToInt() / 2.0)) }, valueRange = 1f..12f)
                if (!s?.schedulers.isNullOrEmpty()) {
                    Picker("Sampler", d.scheduler ?: defaults?.scheduler ?: s!!.schedulers.first(), s!!.schedulers) {
                        vm.updateDraft(d.copy(scheduler = it))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        if (d.seed < 0) "" else d.seed.toString(),
                        { t -> vm.updateDraft(d.copy(seed = t.filter(Char::isDigit).take(10).toLongOrNull() ?: -1)) },
                        Modifier.weight(1f), label = { Text("Seed (empty = random)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    IconButton({ vm.updateDraft(d.copy(seed = -1)) }) { Icon(Icons.Outlined.Casino, "Random seed") }
                }
                TextButton({ vm.updateDraft(d.copy(negative = null, steps = null, cfg = null, scheduler = null, seed = -1)) }) {
                    Text("Reset to defaults")
                }
            }
        }

        Button(
            onClick = { vm.generate() },
            enabled = s?.isReady == true && d.prompt.isNotBlank() && !vm.generating,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { IconLabel(Icons.Outlined.AutoAwesome, if (vm.generating) "Generating…" else "Generate", style = MaterialTheme.typography.titleMedium) }

        vm.job?.let { j ->
            if (!j.finished) {
                Text(j.progress.ifBlank { j.status }.replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else if (j.status == "error") {
                Text(j.error ?: "Failed", color = MaterialTheme.colorScheme.error)
            } else if (j.seed != null) {
                Text("Seed ${j.seed} · ${j.model}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        val results = vm.results
        if (results.isNotEmpty() && vm.client != null) {
            results.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { name ->
                        AsyncImage(
                            model = vm.client!!.thumbUrl(name), imageLoader = vm.imageLoader, contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.weight(1f).aspectRatio(
                                d.size.size(arch).let { (w, h) -> w.toFloat() / h }
                            ).clip(RoundedCornerShape(12.dp)).clickable { vm.viewer = results to results.indexOf(name) },
                        )
                    }
                    if (row.size == 1 && results.size > 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.height(24.dp).width(1.dp))
    }
}

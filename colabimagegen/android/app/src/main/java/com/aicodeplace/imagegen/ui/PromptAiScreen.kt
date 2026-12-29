package com.aicodeplace.imagegen.ui

import com.aicodeplace.imagegen.core.noStories
import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel

/** Prompt AI: describe an idea, get a finished prompt with the right model and LoRAs, sent to Create or Video. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PromptAiScreen(vm: AppViewModel) {
    val stories = !noStories(vm.mode)
    val sub = if (vm.aiTab == "story" && !stories) "simple" else vm.aiTab
    val n = if (stories) 3 else 2
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GpuNeeded(vm, "Prompt AI")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(sub == "simple", { vm.updateCx(tab = "simple") }, SegmentedButtonDefaults.itemShape(0, n),
                icon = { Icon(Icons.Outlined.Lightbulb, null) }) { Text("Simple", maxLines = 1) }
            SegmentedButton(sub == "complex", { vm.updateCx(tab = "complex") }, SegmentedButtonDefaults.itemShape(1, n),
                icon = { Icon(Icons.Outlined.AutoAwesome, null) }) { Text("Complex", maxLines = 1) }
            if (stories) SegmentedButton(sub == "story", { vm.updateCx(tab = "story") }, SegmentedButtonDefaults.itemShape(2, n),
                icon = { Icon(Icons.AutoMirrored.Outlined.MenuBook, null) }) { Text("Story", maxLines = 1) }
        }
        when (sub) {
            "complex" -> ComplexPrompt(vm)
            "story" -> StoryPrompt(vm)
            else -> SimplePrompt(vm)
        }
        vm.currentPromptModel?.let { pm ->  // picked, started and stopped in Settings
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Prompt model: ${pm.name} · ${llmStateText(pm)}" + if (pm.state == "off") " (loads by itself)" else "",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                androidx.compose.material3.IconButton({ vm.showSettings = true }) {
                    Icon(Icons.Outlined.Settings, "Prompt model (Settings)")
                }
            }
        }
    }
}

@Composable
private fun TargetSwitch(vm: AppViewModel) {
    val video = vm.aiTarget == "video"
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(!video, { vm.updateAi(target = "image") }, SegmentedButtonDefaults.itemShape(0, 2),
            icon = { Icon(Icons.Outlined.Image, null) }) { Text("Image") }
        SegmentedButton(video, { vm.updateAi(target = "video") }, SegmentedButtonDefaults.itemShape(1, 2),
            icon = { Icon(Icons.Outlined.Movie, null) }) { Text("Video") }
    }
}

/** Complex: plans many different prompts from one idea (or one carefully written prompt), then makes them all. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComplexPrompt(vm: AppViewModel) {
    val clipboard = LocalClipboardManager.current
    val video = vm.aiTarget == "video"
    val ready = vm.state?.isReady == true
    val plan = vm.plan
    val running = plan?.isRunning == true
    val items = vm.planItems
    val batch = vm.batches.firstOrNull { it.id == vm.planBatch }
    val batchOn = batch?.isRunning == true
    androidx.compose.runtime.LaunchedEffect(batchOn) {
        while (batchOn) { kotlinx.coroutines.delay(5000); vm.refreshBatches() }
    }
    TargetSwitch(vm)
    var picking by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val pick = vm.cxPick?.takeIf { it.video == video }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (vm.cxAuto) "LoRAs: auto" else "LoRAs: manual", style = MaterialTheme.typography.bodyLarge)
            Text(if (vm.cxAuto) "The AI picks the model and the LoRAs that fit your idea. Turn off to pick them yourself."
                else "Your model and LoRAs go in every prompt. Turn on to let the AI pick them from your idea.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(vm.cxAuto, { vm.updateCxPick(auto = it) })
    }
    if (!vm.cxAuto) Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (pick != null) {
                Text("Model: ${pick.model}", style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(if (pick.loras.isEmpty()) "No LoRA" else pick.loras.joinToString(", ") { l ->
                    "${l.name} ${"%.2f".format(java.util.Locale.US, l.weight)}" + if (l.keywords.isEmpty()) "" else " (${l.keywords.joinToString(", ")})" },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            } else Text("Pick a ${if (video) "video" else "picture"} model and LoRAs with +.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.IconButton({ picking = true }) { Icon(Icons.Outlined.Add, "Pick model and LoRAs") }
        if (pick != null) androidx.compose.material3.IconButton({ vm.updateCxPick(pick = null) }) { Icon(Icons.Outlined.Close, "Clear the pick") }
    }
    if (picking) PickDialog(vm, { picking = false }, fixedVideo = video, start = pick,
        onPick = { p -> vm.updateCxPick(pick = p); picking = false })
    OutlinedTextField(
        vm.cxIdea, { vm.updateCx(idea = it) }, Modifier.fillMaxWidth(), minLines = 5,
        label = { Text("Your idea") },
        placeholder = {
            Text(if (video) "a woman in a summer dress on a beach at sunset, different moves and camera angles"
            else "deskate2 in underwear of different colours, in bed, living room and kitchen, relaxed poses")
        },
        supportingText = { Text(if (vm.cxAuto) "Name a LoRA (e.g. deskate2) or a model to use it in every prompt. Say what should change between them."
            else "Say what should change between them.") },
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Multiple prompts", style = MaterialTheme.typography.bodyLarge)
            Text("The AI plans different variations of the idea, then writes each one with the model and LoRAs that fit.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(vm.cxMulti, { vm.updateCx(multi = it) })
    }
    if (vm.cxMulti) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("How many", style = MaterialTheme.typography.labelLarge)
        androidx.compose.material3.Slider(vm.cxCount.toFloat(), { vm.updateCx(count = it.toInt()) }, Modifier.weight(1f).padding(horizontal = 8.dp),
            valueRange = 2f..30f, steps = 27)
        Text("${vm.cxCount}", style = MaterialTheme.typography.labelLarge)
    }
    if (running) OutlinedButton({ vm.cancelPlan() }, Modifier.fillMaxWidth().height(56.dp)) { IconLabel(Icons.Outlined.Stop, "Stop writing") }
    else Button({ vm.writePlan() }, Modifier.fillMaxWidth().height(56.dp), enabled = ready && vm.cxIdea.isNotBlank() && (vm.cxAuto || pick != null)) {
        IconLabel(Icons.Outlined.AutoFixHigh, if (vm.cxMulti) "Write ${vm.cxCount} prompts" else "Write the prompt",
            style = MaterialTheme.typography.titleMedium)
    }
    if (running && plan != null) {
        Text((plan.progress.ifBlank { if (plan.status == "planning") "planning the variations" else "writing" }).replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.bodyMedium)
        if (plan.status == "planning" || plan.count == 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator({ items.size.toFloat() / plan.count }, Modifier.fillMaxWidth())
    }
    if (items.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${items.size} prompt${if (items.size == 1) "" else "s"}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            TextButton({ clipboard.setText(AnnotatedString(items.joinToString("\n\n") { it.result.prompt })) }) {
                IconLabel(Icons.Outlined.ContentCopy, "Copy all")
            }
            if (!running) TextButton({ vm.clearPlan() }) { IconLabel(Icons.Outlined.Clear, "Clear") }
        }
        items.forEachIndexed { i, it ->
            val r = it.result
            SectionCard("${i + 1}. " + if (it.idea.length > 90) it.idea.take(90) + "…" else it.idea) {
                SelectionContainer { Text(r.prompt, style = MaterialTheme.typography.bodyLarge) }
                r.negativePrompt?.takeIf { n -> n.isNotBlank() }?.let { n ->
                    Text("Avoid: $n", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Model: ${r.model}" + (r.seconds?.let { s -> " · ${s.toInt()} s" } ?: "") + " · ${r.shape}",
                    style = MaterialTheme.typography.labelLarge)
                if (r.loras.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    r.loras.forEach { (n, w) -> AssistChip({}, { Text("$n  ${"%.2f".format(w)}") }) }
                } else Text("No LoRA needed.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ vm.applyPrompt(r, open = true) }, Modifier.weight(1f)) {
                        IconLabel(Icons.Outlined.Check, if (r.isVideo) "Use in Video" else "Use in Create")
                    }
                    OutlinedButton({ clipboard.setText(AnnotatedString(r.prompt)) }, Modifier.weight(1f)) {
                        IconLabel(Icons.Outlined.ContentCopy, "Copy")
                    }
                }
                OutlinedButton({ vm.planToWorkflow(listOf(it)) }, Modifier.fillMaxWidth(), enabled = !vm.actionBusy) {
                    IconLabel(Icons.AutoMirrored.Outlined.PlaylistAdd, "Add to Workflow")
                }
                if (!running) TextButton({ vm.removePlanItem(i) }) { IconLabel(Icons.Outlined.Close, "Remove") }
            }
        }
        if (!running) SectionCard("Make them all") {
            if (!items.first().result.isVideo) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Pictures of each", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                (1..4).forEach { n ->
                    androidx.compose.material3.FilterChip(vm.cxPer == n, { vm.updateCx(per = n) }, { Text("$n") },
                        Modifier.padding(start = 4.dp))
                }
            }
            Button({ vm.runPlan() }, Modifier.fillMaxWidth().height(56.dp), enabled = ready && !vm.actionBusy && !batchOn) {
                IconLabel(Icons.Outlined.PlayArrow, if (items.size == 1) "Make it" else "Make all ${items.size}",
                    style = MaterialTheme.typography.titleMedium)
            }
            OutlinedButton({ vm.planToWorkflow(items) }, Modifier.fillMaxWidth(), enabled = !vm.actionBusy) {
                IconLabel(Icons.AutoMirrored.Outlined.PlaylistAdd, if (items.size == 1) "Add it to the Workflow" else "Add all ${items.size} to the Workflow")
            }
            Text("Each prompt becomes its own Workflow set, made as it is" + (if (!items.first().result.isVideo) ", with the pictures-of-each number above" else "") +
                ". Add more ideas, models or LoRAs the same way, then run them on the Workflow tab.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (batch != null) {
                val made = batch.done
                val failed = batch.items.count { b -> b.status == "error" }
                Text(if (batchOn) "Making: $made of ${batch.items.size} done. It goes on with the app closed; everything lands in the gallery."
                    else "Finished: $made of ${batch.items.size} made" + (if (failed > 0) " ($failed failed)." else "."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Story: the reader writes what they want in their own words; the AI fills in the Story creator for them. */
@Composable
private fun StoryPrompt(vm: AppViewModel) {
    val ready = vm.state?.isReady == true
    val p = vm.stPlan
    OutlinedTextField(
        vm.stText, { vm.updateSt(text = it) }, Modifier.fillMaxWidth(), minLines = 8,
        label = { Text("What should the story be?") },
        placeholder = { Text("Who the characters are, how they meet, what happens and how it ends. Write as much as you like, in your own words.") },
        supportingText = { Text("The AI turns it into the Story tab's characters and a plot of numbered parts, which the story then follows part by part.") },
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Parts", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        listOf(0, 3, 4, 5, 6, 8).forEach { k ->
            androidx.compose.material3.FilterChip(vm.stParts == k, { vm.updateSt(parts = k) }, { Text(if (k == 0) "Auto" else "$k") },
                Modifier.padding(start = 4.dp))
        }
    }
    Button({ vm.planStory() }, Modifier.fillMaxWidth().height(56.dp), enabled = ready && vm.stText.isNotBlank() && !vm.stBusy) {
        IconLabel(Icons.Outlined.AutoFixHigh, if (vm.stBusy) "Planning…" else if (p != null) "Plan it again" else "Plan the story",
            style = MaterialTheme.typography.titleMedium)
    }
    if (vm.stBusy) {
        Text(vm.stStatus.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (p != null && !vm.stBusy) SectionCard("The story plan (edit anything)") {
        OutlinedTextField(p.title, { vm.editStoryPlan(p.copy(title = it)) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Title") })
        OutlinedTextField(p.women, { vm.editStoryPlan(p.copy(women = it)) }, Modifier.fillMaxWidth(), minLines = 2, label = { Text("Women") })
        OutlinedTextField(p.men, { vm.editStoryPlan(p.copy(men = it)) }, Modifier.fillMaxWidth(), minLines = 2, label = { Text("Men") })
        OutlinedTextField(p.plot, { vm.editStoryPlan(p.copy(plot = it)) }, Modifier.fillMaxWidth(), minLines = 5, label = { Text("Plot, part by part") })
        OutlinedTextField(p.notes, { vm.editStoryPlan(p.copy(notes = it)) }, Modifier.fillMaxWidth(), minLines = 2, label = { Text("Style and tone") })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Length", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            listOf("short", "medium", "long").forEach { l ->
                androidx.compose.material3.FilterChip(p.length == l, { vm.editStoryPlan(p.copy(length = l)) },
                    { Text(l.replaceFirstChar { it.uppercase() }) }, Modifier.padding(start = 4.dp))
            }
        }
        Button({ vm.useStoryPlan(true) }, Modifier.fillMaxWidth().height(56.dp), enabled = ready && !vm.actionBusy) {
            IconLabel(Icons.Outlined.Edit, "Write the story", style = MaterialTheme.typography.titleMedium)
        }
        OutlinedButton({ vm.useStoryPlan(false) }, Modifier.fillMaxWidth()) {
            IconLabel(Icons.AutoMirrored.Outlined.MenuBook, "Open it in the Story tab")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SimplePrompt(vm: AppViewModel) {
    val clipboard = LocalClipboardManager.current
    val video = vm.aiTarget == "video"
    val dest = if (video) "Video" else "Create"
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!video, { vm.updateAi(target = "image") }, SegmentedButtonDefaults.itemShape(0, 2),
                icon = { Icon(Icons.Outlined.Image, null) }) { Text("Image") }
            SegmentedButton(video, { vm.updateAi(target = "video") }, SegmentedButtonDefaults.itemShape(1, 2),
                icon = { Icon(Icons.Outlined.Movie, null) }) { Text("Video") }
        }

        OutlinedTextField(
            vm.aiIdea, { vm.updateAi(idea = it) }, Modifier.fillMaxWidth(), minLines = 4,
            label = { Text("Your idea") },
            placeholder = {
                Text(if (video) "a woman in a red dress dancing slowly in a dim club, camera circling her"
                else "a tanned brunette on a yacht at sunset, topless, wet hair, candid photo")
            },
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Send to the $dest tab by itself", style = MaterialTheme.typography.bodyLarge)
                Text("Fills in the prompt, model and LoRAs when the AI is done.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(vm.aiAutoSend, { vm.updateAi(auto = it) })
        }

        Button(
            { vm.writePrompt() }, Modifier.fillMaxWidth().height(56.dp),
            enabled = vm.state?.isReady == true && vm.aiIdea.isNotBlank() && !vm.aiBusy,
        ) { IconLabel(Icons.Outlined.Lightbulb, if (vm.aiBusy) "Writing…" else "Write the prompt", style = MaterialTheme.typography.titleMedium) }
        if (vm.aiBusy) {
            Text(vm.aiStatus.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        vm.aiResult?.let { r ->
            val rDest = if (r.isVideo) "Video" else "Create"
            SectionCard("The AI's prompt (${if (r.isVideo) "video" else "image"})") {
                if (r.notes.isNotBlank()) Text(r.notes, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer { Text(r.prompt, style = MaterialTheme.typography.bodyLarge) }
                r.negativePrompt?.takeIf { it.isNotBlank() }?.let {
                    Text("Avoid: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Model: ${r.model}" + (r.seconds?.let { " · ${it.toInt()} s" } ?: "") + " · ${r.shape}",
                    style = MaterialTheme.typography.labelLarge)
                if (r.loras.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        r.loras.forEach { (n, w) -> AssistChip({}, { Text("$n  ${"%.2f".format(w)}") }) }
                    }
                } else {
                    Text("No LoRA needed.", style = MaterialTheme.typography.bodySmall)
                }
                Button({ vm.applyPrompt(r, open = true) }, Modifier.fillMaxWidth()) { IconLabel(Icons.Outlined.Check, "Use it in $rDest") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ clipboard.setText(AnnotatedString(r.prompt)) }, Modifier.weight(1f)) {
                        IconLabel(Icons.Outlined.ContentCopy, "Copy")
                    }
                    OutlinedButton({ vm.writePrompt() }, Modifier.weight(1f), enabled = !vm.aiBusy && vm.state?.isReady == true) {
                        IconLabel(Icons.Outlined.Refresh, "Try again")
                    }
                }
            }
        }

        TextButton({ vm.updateAi(idea = "") }) { IconLabel(Icons.Outlined.Clear, "Clear the idea") }
    }
}

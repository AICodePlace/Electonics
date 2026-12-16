package com.aicodeplace.imagegen.ui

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
    val clipboard = LocalClipboardManager.current
    val video = vm.aiTarget == "video"
    val dest = if (video) "Video" else "Create"
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GpuNeeded(vm, "Prompt AI")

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

        LlmModelCard(
            vm, "Prompt model", vm.llmsFor("prompt"), vm.currentPromptModel,
            "Small enough to run beside images and videos. It loads by itself the first time you write a prompt " +
                "(a few minutes); Stop frees its GPU memory.",
        ) { vm.updateAi(model = it) }
        TextButton({ vm.updateAi(idea = "") }) { IconLabel(Icons.Outlined.Clear, "Clear the idea") }
    }
}

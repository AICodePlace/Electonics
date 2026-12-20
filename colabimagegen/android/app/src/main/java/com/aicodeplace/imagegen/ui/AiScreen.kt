package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.Tab

/** AI: Prompt AI and the Agent, one switch apart (one icon in the bottom bar). */
@Composable
fun AiScreen(vm: AppViewModel) {
    val views = listOf(Tab.PROMPT_AI to "Prompt AI", Tab.AGENT to "Agent")
    Column(Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            views.forEachIndexed { i, (t, label) ->
                SegmentedButton(vm.tab == t, { vm.openAi(t) }, SegmentedButtonDefaults.itemShape(i, views.size)) { Text(label) }
            }
        }
        Box(Modifier.weight(1f)) {
            if (vm.tab == Tab.AGENT) AgentScreen(vm) else PromptAiScreen(vm)
        }
    }
}

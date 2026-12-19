package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import com.aicodeplace.imagegen.AppViewModel

@Composable
fun SetupScreen(vm: AppViewModel, snack: SnackbarHostState) {
    var url by rememberSaveable { mutableStateOf(vm.savedUrl) }
    var key by rememberSaveable { mutableStateOf(vm.savedKey) }
    var show by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(24.dp))
            if (vm.client != null) {
                Text("Settings", style = MaterialTheme.typography.headlineSmall)
                Text("AI models", style = MaterialTheme.typography.titleMedium)
                Text("Models start and stop by themselves. A big chat model needs the whole GPU, so pictures and videos " +
                    "wait until a story or chat reply is finished, and a chat or story waits until the pictures being made " +
                    "are done; then the right model is loaded and the other one unloaded. The first start in a GPU " +
                    "session also downloads the model (a few minutes).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LlmModelCard(vm, "Chat and story model", vm.llmsFor("chat"), vm.currentChatModel,
                    "Writes the chat replies and the stories. Uses the whole GPU while it is loaded.") { vm.selectChatModel(it) }
                LlmModelCard(vm, "Prompt AI model", vm.llmsFor("prompt"), vm.currentPromptModel,
                    "Writes the prompts (Prompt AI, Multi, Illustrate, Cover). Small enough to run beside images and " +
                        "videos; the bigger one writes better prompts.") { vm.updateAi(model = it) }
                Text("Connection", style = MaterialTheme.typography.titleMedium)
            } else Text("ImageGen", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Connect to the ImageGen server you installed on your Ubuntu machine. " +
                    "install.sh printed the address and key at the end (they are also in /etc/colabimggen.env).",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Server address") },
                placeholder = { Text("img.example.com") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            OutlinedTextField(
                key, { key = it }, Modifier.fillMaxWidth(), label = { Text("Key") },
                placeholder = { Text("xxxxx-xxxxx-xxxxx-xxxxx-xxxxx") }, singleLine = true,
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton({ show = !show }) {
                        Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, "Show key")
                    }
                },
            )
            Button(
                onClick = { vm.connect(url, key) {} },
                enabled = !vm.actionBusy && url.isNotBlank() && key.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (vm.actionBusy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text("Connect")
            }
            if (vm.client != null) {
                TextButton(onClick = { vm.showSettings = false }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
            vm.appLock?.let { lock ->
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("App lock", style = MaterialTheme.typography.titleSmall)
                        Text(if (lock.available) "Fingerprint or your phone's PIN when the app opens and after a minute away. " +
                            "While it is on, the app is hidden in recent apps and screenshots are blocked."
                            else "Set up a fingerprint or a screen lock on the phone to use it.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(lock.enabled, { lock.setOn(it) }, enabled = lock.available)
                }
            }
        }
        SnackbarHost(snack, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
    }
}

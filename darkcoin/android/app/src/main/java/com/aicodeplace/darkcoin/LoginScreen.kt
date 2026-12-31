package com.aicodeplace.darkcoin

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** The server address must be https, except a server on this phone or the emulator's host (for testing). */
fun cleanServer(text: String): String? {
    var t = text.trim().trimEnd('/')
    if (t.isEmpty()) return null
    if (!t.contains("://")) t = "https://$t"
    val local = Regex("""^http://(localhost|127\.0\.0\.1|10\.0\.2\.2)(:\d+)?(/.*)?$""").matches(t)
    return if (t.startsWith("https://") || local) t else null
}

@Composable
fun LoginScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var signup by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf(state.store.serverUrl) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf(state.store.email) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Pair<String, String>?>(null) }   // message, field
    val device = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    fun submit() {
        val base = cleanServer(server)
        if (base == null) { error = "Enter the server address. It must start with https://" to "server"; return }
        busy = true; error = null
        scope.launch {
            try {
                val cfg = state.api.config(base)
                state.store.serverUrl = base
                state.config = cfg
                if (signup) state.api.signup(name.trim(), email.trim(), password, device) else state.api.login(email.trim(), password, device)
                state.store.email = email.trim()
                state.signedIn = true
            } catch (e: ApiException) {
                error = e.message to (if (e.code in listOf("bad_url", "not_darkcoin", "redirect") || (e.code == "network")) "server" else e.field)
            } finally { busy = false }
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
            Gap(24)
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(LocalSignals.current.hero), contentAlignment = Alignment.Center) {
                Text("D", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 26.sp)
            }
            Gap(20)
            Text(if (signup) "Open your account" else "Welcome back", style = MaterialTheme.typography.headlineMedium)
            Text(if (signup) "Free, and ready in a minute. 1 DC is always 1 €." else "Sign in to your DarkCoin wallet.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Gap(20)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(!signup, { signup = false; error = null }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Sign in") }
                SegmentedButton(signup, { signup = true; error = null }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Open account") }
            }
            Gap(12)
            OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), label = { Text("Server address") },
                placeholder = { Text("https://darkcoin.example.com") }, singleLine = true, isError = error?.second == "server",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), supportingText = { Text("Where your DarkCoin account lives") })
            if (signup) OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Full name") }, singleLine = true,
                isError = error?.second == "name")
            OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth().padding(top = 4.dp), label = { Text("Email") }, singleLine = true,
                isError = error?.second == "email", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth().padding(top = 4.dp), label = { Text("Password") },
                singleLine = true, isError = error?.second == "password", visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                supportingText = { if (signup) Text("At least 10 characters") })
            error?.let { Gap(8); Banner(Tone.BAD, it.first) }
            Gap(16)
            Button(::submit, Modifier.fillMaxWidth().height(52.dp), enabled = !busy && email.isNotBlank() && password.isNotBlank(),
                shape = RoundedCornerShape(12.dp)) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else Text(if (signup) "Open account" else "Sign in")
            }
            Gap(20)
            Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                Text("Your sign-in is stored encrypted on this phone only.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

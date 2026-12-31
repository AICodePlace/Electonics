package com.aicodeplace.darkcoin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun PasswordScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Pair<String, String>?>(null) }
    val visual = if (show) VisualTransformation.None else PasswordVisualTransformation()
    val mismatch = repeat.isNotEmpty() && repeat != new

    fun save() {
        busy = true; error = null
        scope.launch {
            try {
                val n = state.api.changePassword(current, new)
                state.pop()
                state.snackbar.showSnackbar("Password changed. " + when (n) {
                    0 -> "No other device was signed in."
                    1 -> "1 other device was signed out."
                    else -> "$n other devices were signed out."
                })
            } catch (e: ApiException) { error = e.message to e.field } finally { busy = false }
        }
    }

    Column(Modifier.fillMaxSize()) {
        BackBar("Change password", state::pop)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp)) {
            Banner(Tone.INFO, "This signs out your other devices",
                "Every other phone and browser signed in to your account is signed out. This phone stays signed in.")
            Gap(12)
            Panel {
                val eye = @Composable {
                    IconButton({ show = !show }) { Icon(if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (show) "Hide passwords" else "Show passwords") }
                }
                OutlinedTextField(current, { current = it }, Modifier.fillMaxWidth(), label = { Text("Current password") }, singleLine = true,
                    visualTransformation = visual, isError = error?.second == "current", trailingIcon = eye,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                OutlinedTextField(new, { new = it }, Modifier.fillMaxWidth().padding(top = 4.dp), label = { Text("New password") }, singleLine = true,
                    visualTransformation = visual, isError = error?.second == "new" || (new.isNotEmpty() && new.length < 10),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = { Text("At least 10 characters. Don't use one you use anywhere else.") })
                OutlinedTextField(repeat, { repeat = it }, Modifier.fillMaxWidth(), label = { Text("New password again") }, singleLine = true,
                    visualTransformation = visual, isError = mismatch || error?.second == "repeat",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = { if (mismatch) Text("The two new passwords are not the same.") })
            }
            error?.let { Gap(12); Banner(Tone.BAD, it.first) }
            Gap(16)
            Button(::save, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(12.dp),
                enabled = !busy && current.isNotEmpty() && new.length >= 10 && new == repeat) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else { Icon(Icons.Filled.Key, null, Modifier.size(18.dp)); Text("  Change password") }
            }
            Gap(24)
        }
    }
}

@Composable
fun DevicesScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<Devices?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Device?>(null) }
    var confirmAll by remember { mutableStateOf(false) }

    suspend fun load() {
        try { data = state.api.devices(); error = null } catch (e: ApiException) { error = e.message }
    }
    LaunchedEffect(Unit) { load() }

    Column(Modifier.fillMaxSize()) {
        BackBar("Signed-in devices", state::pop)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Text("Every phone and browser signed in to your account. Sign out anything you don't recognise, then change your password.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Gap(12)
            error?.let { Banner(Tone.BAD, it); Gap(12) }
            val d = data
            if (d == null && error == null) {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            if (d != null) {
                Panel(padding = false) {
                    d.devices.forEachIndexed { i, dev ->
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center) {
                                Icon(if (dev.kind == "app") Icons.Filled.PhoneAndroid else Icons.Filled.Computer, null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                            }
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(dev.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                                    if (dev.current) Text(" This phone", color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                }
                                Text("${if (dev.kind == "app") "App" else "Website"} · last active ${Money.dateTime(dev.lastUsedAt)}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton({ confirm = dev }) { Text("Sign out") }
                        }
                        if (i < d.devices.lastIndex) HorizontalDivider(Modifier.padding(start = 68.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                Gap(16)
                if (d.devices.size > 1) OutlinedButton({ confirmAll = true }, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(12.dp)) {
                    Text("Sign out everywhere else")
                }
                Gap(8)
                Button({ state.push(Screen.Password) }, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Filled.Key, null, Modifier.size(18.dp)); Text("  Change password")
                }
                Text(if (d.passwordChangedAt > 0) "Password last changed ${Money.dateTime(d.passwordChangedAt)}" else "Password not changed since you opened the account",
                    Modifier.fillMaxWidth().padding(top = 10.dp), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Gap(24)
        }
    }

    confirm?.let { dev ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text("Sign out ${dev.name}?") },
            text = { Text(if (dev.current) "This is this phone: you will need your password to sign in again." else "It will need the password to sign in again.") },
            confirmButton = {
                TextButton({
                    confirm = null
                    scope.launch {
                        try {
                            state.api.signOutDevice(dev.id)
                            if (dev.current) state.signOut() else { load(); state.snackbar.showSnackbar("${dev.name} is signed out.") }
                        } catch (e: ApiException) { state.snackbar.showSnackbar(e.message) }
                    }
                }) { Text("Sign out") }
            },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }
    if (confirmAll) AlertDialog(onDismissRequest = { confirmAll = false },
        title = { Text("Sign out everywhere else?") },
        text = { Text("Every other phone and browser is signed out. This phone stays signed in.") },
        confirmButton = {
            TextButton({
                confirmAll = false
                scope.launch {
                    try {
                        val n = state.api.signOutOthers(); load()
                        state.snackbar.showSnackbar(if (n == 1) "1 device signed out." else "$n devices signed out.")
                    } catch (e: ApiException) { state.snackbar.showSnackbar(e.message) }
                }
            }) { Text("Sign out") }
        },
        dismissButton = { TextButton({ confirmAll = false }) { Text("Cancel") } })
}

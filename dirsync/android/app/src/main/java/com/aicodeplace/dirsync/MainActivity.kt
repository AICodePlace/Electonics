package com.aicodeplace.dirsync

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.dirsync.core.DEFAULT_PORT

class MainActivity : ComponentActivity() {
    private val storageOk = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = Prefs(this)
        if (prefs.keepRunning && !ServerState.running.value) SyncService.start(this)
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = Color(0xFF93C5FD)) else lightColorScheme(primary = Color(0xFF1E40AF))) {
                Surface(Modifier.fillMaxSize()) { Screen(prefs, storageOk.value) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        storageOk.value = hasStorageAccess(this)
    }

    private fun askStorage() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
            runCatching { startActivity(i) }.onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        } else {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE), 1)
        }
    }

    @Composable
    private fun Screen(prefs: Prefs, storageOk: Boolean) {
        val running by ServerState.running.collectAsState()
        val clients by ServerState.clients.collectAsState()
        val log by ServerState.log.collectAsState()
        var keep by remember { mutableStateOf(prefs.keepRunning) }
        var wifi by remember { mutableStateOf(prefs.allowWifi) }
        var token by remember { mutableStateOf(prefs.token) }

        val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) {
            if (Build.VERSION.SDK_INT >= 33) notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("DirSync", fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("Keeps folders on this phone in sync with your Ubuntu computer, over USB or Wi-Fi.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            Section("1. File access") {
                if (storageOk) Text("✓ DirSync can read and write your folders.")
                else {
                    Text("DirSync needs “All files access” to sync folders such as DCIM or Documents.")
                    Button(onClick = ::askStorage) { Text("Allow all-files access") }
                }
            }

            Section("2. Server") {
                val status = when {
                    clients > 0 -> "● Syncing with your computer"
                    running -> "● Ready — waiting for your computer"
                    else -> "○ Stopped. Over USB, the Ubuntu app starts it by itself."
                }
                Text(status, fontWeight = FontWeight.Medium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Keep the server running", Modifier.weight(1f))
                    Switch(keep, onCheckedChange = {
                        keep = it; prefs.keepRunning = it
                        if (it) SyncService.start(this@MainActivity) else SyncService.stop(this@MainActivity)
                    })
                }
                Text("Off: it runs only while your computer is syncing, then stops after 10 idle minutes.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Section("3. Wi-Fi (optional)") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Allow Wi-Fi connections", Modifier.weight(1f))
                    Switch(wifi, onCheckedChange = {
                        wifi = it; prefs.allowWifi = it
                        if (running) SyncService.start(this@MainActivity, SyncService.ACTION_RESTART)
                    })
                }
                if (wifi) {
                    val addrs = localAddresses()
                    Text(if (addrs.isEmpty()) "Not on a network." else "On your computer: dirsync config --wifi ${addrs.first()}",
                        fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    Text("Keep the server running (above) to sync over Wi-Fi. USB is faster.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Section("Pairing code") {
                Text("Over USB the Ubuntu app sets this by itself. For Wi-Fi only, enter it with dirsync config --token.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer { Text(token, fontFamily = FontFamily.Monospace) }
                Row {
                    OutlinedButton(onClick = {
                        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("DirSync code", token))
                    }) { Text("Copy") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { token = Prefs.newToken(); prefs.token = token }) { Text("New code") }
                }
            }

            Section("Set up your computer") {
                Text(
                    "1. Turn on Developer options → USB debugging, and plug in the phone (allow the computer).\n" +
                        "2. On Ubuntu, install the DirSync app (dirsync/ubuntu in the repository).\n" +
                        "3. Add a folder pair, e.g.\n   dirsync add photos DCIM/Camera ~/Pictures/Phone\n" +
                        "4. Run dirsync sync, or open the DirSync window.",
                    fontSize = 14.sp,
                )
                Text("Port $DEFAULT_PORT", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (log.isNotEmpty()) Section("Activity") {
                log.forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            }
        }
    }

    @Composable
    private fun Section(title: String, content: @Composable () -> Unit) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                content()
            }
        }
    }
}

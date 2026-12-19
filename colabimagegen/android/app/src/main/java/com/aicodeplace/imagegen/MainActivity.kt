package com.aicodeplace.imagegen

import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.aicodeplace.imagegen.ui.App
import com.aicodeplace.imagegen.ui.ImageGenTheme
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private val vm: AppViewModel by viewModels()
    val lock by lazy { AppLock(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.appLock = lock
        lock.onCreate()
        setContent {
            ImageGenTheme(vm.mode) {
                if (lock.locked) Locked { lock.unlock() } else App(vm)
            }
        }
        // "Done" notifications (Android 13+ asks once).
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        // Poll the server only while the app is on screen.
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { vm.pollLoop() } }
    }

    override fun onStart() { super.onStart(); lock.onStart() }
    override fun onStop() { super.onStop(); lock.onStop(); vm.flushWorkflow() }
}

@androidx.compose.runtime.Composable
private fun Locked(onUnlock: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("ImageGen is locked", style = MaterialTheme.typography.titleLarge)
            Button(onUnlock) { Text("Unlock") }
        }
    }
}

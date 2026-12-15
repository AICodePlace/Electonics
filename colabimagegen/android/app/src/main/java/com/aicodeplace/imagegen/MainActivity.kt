package com.aicodeplace.imagegen

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.aicodeplace.imagegen.ui.App
import com.aicodeplace.imagegen.ui.ImageGenTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ImageGenTheme(vm.mode) { App(vm) } }
        // Poll the server only while the app is on screen.
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { vm.pollLoop() } }
    }
}

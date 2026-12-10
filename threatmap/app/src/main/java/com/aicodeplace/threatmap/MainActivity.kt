package com.aicodeplace.threatmap

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.aicodeplace.threatmap.ui.ThreatMapApp
import com.aicodeplace.threatmap.ui.ThreatMapTheme

class MainActivity : ComponentActivity() {
    private val vm: ThreatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ThreatMapTheme { ThreatMapApp(vm) } }
    }

    // Stream only while the app is on screen, to save battery and data.
    override fun onStart() {
        super.onStart()
        vm.start()
    }

    override fun onStop() {
        vm.stop()
        super.onStop()
    }
}

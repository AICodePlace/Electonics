package com.aicodeplace.nettools

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aicodeplace.nettools.ui.DevicesTab
import com.aicodeplace.nettools.ui.NetToolsTheme
import com.aicodeplace.nettools.ui.ToolsTab
import com.aicodeplace.nettools.ui.WifiTab

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { NetToolsTheme { NetToolsApp() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NetToolsApp(vm: NetViewModel = viewModel()) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var tool by rememberSaveable { mutableStateOf("Ping") }
    var host by rememberSaveable { mutableStateOf("") }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(listOf("Devices", "Tools", "Wi-Fi")[tab], style = MaterialTheme.typography.headlineSmall) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                val c = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer)
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Devices") }, colors = c)
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Filled.Build, null) }, label = { Text("Tools") }, colors = c)
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Filled.Info, null) }, label = { Text("Wi-Fi") }, colors = c)
            }
        },
    ) { pad ->
        when (tab) {
            0 -> DevicesTab(vm, pad) { t, ip -> tool = t; host = ip; tab = 1 }
            1 -> ToolsTab(vm, pad, tool, host) { tool = it }
            else -> WifiTab(vm, pad)
        }
    }
}

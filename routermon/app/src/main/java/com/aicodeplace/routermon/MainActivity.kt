package com.aicodeplace.routermon

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.aicodeplace.routermon.ui.ConnectionsTab
import com.aicodeplace.routermon.ui.DashboardTab
import com.aicodeplace.routermon.ui.DevicesTab
import com.aicodeplace.routermon.ui.InterfacesTab
import com.aicodeplace.routermon.ui.RouterTab
import com.aicodeplace.routermon.ui.RouterTheme
import com.aicodeplace.routermon.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private val vm: RouterViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { RouterTheme { RouterApp(vm) } }
    }

    // Poll only while the app is on screen, so it costs no battery in the background.
    override fun onStart() { super.onStart(); vm.start() }
    override fun onStop() { super.onStop(); vm.stop() }
}

private val TITLES = listOf("Dashboard", "Interfaces", "Devices", "Connections", "Router")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouterApp(vm: RouterViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var settings by rememberSaveable { mutableStateOf(vm.firstRun) }
    var window by rememberSaveable { mutableLongStateOf(5 * 60_000L) }
    BackHandler(enabled = settings && !vm.firstRun) { settings = false }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(if (settings) "Settings" else TITLES[tab], style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    if (settings) IconButton(onClick = { settings = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    if (!settings) IconButton(onClick = { settings = true }) { Icon(Icons.Filled.Settings, "Settings") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            if (!settings) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                val c = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer)
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Filled.Home, null) }, label = { Text("Dashboard") }, colors = c)
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Interfaces") }, colors = c)
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Filled.Person, null) }, label = { Text("Devices") }, colors = c)
                NavigationBarItem(tab == 3, { tab = 3 }, { Icon(Icons.Filled.Share, null) }, label = { Text("Traffic") }, colors = c)
                NavigationBarItem(tab == 4, { tab = 4 }, { Icon(Icons.Filled.Info, null) }, label = { Text("Router") }, colors = c)
            }
        },
    ) { pad ->
        if (settings) SettingsScreen(vm, pad) { settings = false }
        else when (tab) {
            0 -> DashboardTab(vm, pad, window, { window = it }) { settings = true }
            1 -> InterfacesTab(vm, pad, window) { window = it }
            2 -> DevicesTab(vm, pad)
            3 -> ConnectionsTab(vm, pad)
            else -> RouterTab(vm, pad)
        }
    }
}

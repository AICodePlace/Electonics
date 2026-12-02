package com.aicodeplace.smartlist

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aicodeplace.smartlist.data.DueWorker
import com.aicodeplace.smartlist.ui.HistoryTab
import com.aicodeplace.smartlist.ui.ListSwitcher
import com.aicodeplace.smartlist.ui.ListTab
import com.aicodeplace.smartlist.ui.SettingsScreen
import com.aicodeplace.smartlist.ui.SetupScreen
import com.aicodeplace.smartlist.ui.SmartListTheme
import com.aicodeplace.smartlist.ui.SuggestionsTab

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DueWorker.schedule(this) // daily check, kept across restarts
        setContent { SmartListTheme { SmartListApp() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmartListApp(vm: ListViewModel = viewModel()) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var settings by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val state by vm.state.collectAsStateWithLifecycle()

    // Ask once for notifications (Android 13+).
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    // Each time the app opens: put anything that's now due on the list.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.autoAddNow() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // First start (or reopened from Settings / History): "What do you buy regularly?"
    var setup by remember { mutableStateOf(!vm.repo.setupDone && state.trips.isEmpty()) }
    if (setup) { SetupScreen(vm) { setup = false; tab = 0 }; return }
    if (settings) { SettingsScreen(vm, onBack = { settings = false }, onSetup = { settings = false; setup = true }); return }
    BackHandler(enabled = tab != 0) { tab = 0 }

    val todo = state.active.items.count { !it.done }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { if (tab == 0) ListSwitcher(vm) else Text(listOf("", "Suggestions", "History")[tab], style = MaterialTheme.typography.headlineSmall) },
                actions = { IconButton(onClick = { settings = true }) { Icon(Icons.Filled.Settings, "Settings") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                val c = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer)
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("List" + if (todo > 0) " ($todo)" else "") }, colors = c)
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Filled.Star, null) }, label = { Text("Suggestions") }, colors = c)
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Filled.DateRange, null) }, label = { Text("History") }, colors = c)
            }
        },
    ) { pad ->
        when (tab) {
            0 -> ListTab(vm, pad, snackbar) { tab = 1 }
            1 -> SuggestionsTab(vm, pad, snackbar)
            else -> HistoryTab(vm, pad, snackbar) { setup = true }
        }
    }
}

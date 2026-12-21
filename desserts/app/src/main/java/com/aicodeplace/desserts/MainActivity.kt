package com.aicodeplace.desserts

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Favorite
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aicodeplace.desserts.ui.CupboardTab
import com.aicodeplace.desserts.ui.DessertScreen
import com.aicodeplace.desserts.ui.DessertTheme
import com.aicodeplace.desserts.ui.DessertsTab
import com.aicodeplace.desserts.ui.FavouritesTab
import com.aicodeplace.desserts.ui.SettingsScreen
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DessertTheme { DessertApp() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DessertApp(vm: DessertViewModel = viewModel()) {
    var tab by rememberSaveable { mutableIntStateOf(1) }
    var recipe by remember { mutableStateOf<JSONObject?>(null) }
    var settings by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    // AIChef's key, diet or "At home" list may have changed while we were in the background.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.refreshAichef() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    recipe?.let { DessertScreen(vm, it) { recipe = null }; return }
    if (settings) { SettingsScreen(vm) { settings = false }; return }
    BackHandler(enabled = tab != 1) { tab = 1 }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(listOf("Sweet cupboard", "Desserts", "Favourites")[tab], style = MaterialTheme.typography.headlineSmall) },
                actions = { IconButton(onClick = { settings = true }) { Icon(Icons.Filled.Settings, "Settings") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                val c = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer)
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Cupboard") }, colors = c)
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Filled.Star, null) }, label = { Text("Desserts") }, colors = c)
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Filled.Favorite, null) }, label = { Text("Favourites") }, colors = c)
            }
        },
    ) { pad ->
        when (tab) {
            0 -> CupboardTab(vm, pad, snackbar) { settings = true }
            1 -> DessertsTab(vm, pad, snackbar, onSettings = { settings = true }) { recipe = it }
            else -> FavouritesTab(vm, pad) { recipe = it }
        }
    }
}

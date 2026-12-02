package com.aicodeplace.pantry

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aicodeplace.pantry.ui.AtHomeTab
import com.aicodeplace.pantry.ui.PantryTab
import com.aicodeplace.pantry.ui.PantryTheme
import com.aicodeplace.pantry.ui.RecipeScreen
import com.aicodeplace.pantry.ui.RecipesTab
import com.aicodeplace.pantry.ui.SettingsScreen
import com.aicodeplace.pantry.ui.ShoppingTab
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PantryTheme { PantryApp() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PantryApp(vm: PantryViewModel = viewModel()) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var recipe by remember { mutableStateOf<JSONObject?>(null) }
    var settings by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val shopping by vm.shopping.collectAsStateWithLifecycle()
    // SmartList may have added bought items to the pantry while we were in the background.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) vm.reload() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    recipe?.let { RecipeScreen(vm, it) { recipe = null }; return }
    if (settings) { SettingsScreen(vm) { settings = false }; return }
    BackHandler(enabled = tab != 0) { tab = 0 }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(listOf("At home", "Pantry", "Recipes", "Shopping")[tab], style = MaterialTheme.typography.headlineSmall) },
                actions = { IconButton(onClick = { settings = true }) { Icon(Icons.Filled.Settings, "Settings") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                val c = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer)
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Filled.Home, null) }, label = { Text("At home") }, colors = c)
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Pantry") }, colors = c)
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Filled.Star, null) }, label = { Text("Recipes") }, colors = c)
                NavigationBarItem(tab == 3, { tab = 3 }, { Icon(Icons.Filled.ShoppingCart, null) },
                    label = { Text("Shopping" + shopping.count { !it.done }.let { if (it > 0) " ($it)" else "" }) }, colors = c)
            }
        },
    ) { pad ->
        when (tab) {
            0 -> AtHomeTab(vm, pad, snackbar)
            1 -> PantryTab(vm, pad, snackbar)
            2 -> RecipesTab(vm, pad, snackbar) { recipe = it }
            else -> ShoppingTab(vm, pad, snackbar)
        }
    }
}


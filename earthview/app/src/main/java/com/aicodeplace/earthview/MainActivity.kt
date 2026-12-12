package com.aicodeplace.earthview

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.aicodeplace.earthview.core.Http
import com.aicodeplace.earthview.ui.EarthScreen
import com.aicodeplace.earthview.ui.EarthViewTheme
import com.aicodeplace.earthview.ui.ImageViewer
import com.aicodeplace.earthview.ui.MapScreen
import com.aicodeplace.earthview.ui.PlaceScreen
import com.aicodeplace.earthview.ui.SettingsScreen
import com.aicodeplace.earthview.ui.Viewable
import org.osmdroid.config.Configuration

class MainActivity : ComponentActivity() {
    private val vm: EarthViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Http.userAgent = "EarthView-Android/${BuildConfigVersion.name(this)}"
        // OpenStreetMap's tile policy asks for an app-specific User-Agent.
        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = cacheDir.resolve("osmdroid")
            osmdroidTileCache = cacheDir.resolve("osmdroid/tiles")
            tileFileSystemCacheMaxBytes = 300L * 1024 * 1024
            tileFileSystemCacheTrimBytes = 250L * 1024 * 1024
        }
        enableEdgeToEdge()
        setContent {
            EarthViewTheme {
                var viewing by remember { mutableStateOf<Viewable?>(null) }
                val open: (Viewable) -> Unit = { viewing = it }
                BackHandler(enabled = vm.tab != Tab.EARTH) { vm.tab = Tab.EARTH }
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            tabItem(Tab.EARTH, "Earth", Icons.Default.Home)
                            tabItem(Tab.MAP, "Map", Icons.Default.Place)
                            tabItem(Tab.PLACE, "Place", Icons.Default.LocationOn)
                            tabItem(Tab.SETTINGS, "Settings", Icons.Default.Settings)
                        }
                    },
                ) { pad ->
                    Box(Modifier.fillMaxSize().padding(pad)) {
                        when (vm.tab) {
                            Tab.EARTH -> EarthScreen(vm, open)
                            Tab.MAP -> MapScreen(vm)
                            Tab.PLACE -> PlaceScreen(vm, open)
                            Tab.SETTINGS -> SettingsScreen(vm)
                        }
                    }
                }
                viewing?.let { ImageViewer(it) { viewing = null } }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun androidx.compose.foundation.layout.RowScope.tabItem(t: Tab, label: String, icon: ImageVector) {
        NavigationBarItem(
            selected = vm.tab == t,
            onClick = { vm.tab = t },
            icon = { Icon(icon, null) },
            label = { Text(label) },
        )
    }
}

private object BuildConfigVersion {
    fun name(a: ComponentActivity): String =
        runCatching { a.packageManager.getPackageInfo(a.packageName, 0).versionName }.getOrNull() ?: "1"
}

package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.Tab
import com.aicodeplace.imagegen.core.ServerState
import com.aicodeplace.imagegen.core.MODES
import com.aicodeplace.imagegen.core.modeLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: AppViewModel) {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snack.showSnackbar(it) } }

    if (vm.showSettings || vm.client == null) {
        BackHandler(enabled = vm.client != null) { vm.showSettings = false }
        SetupScreen(vm, snack)
        return
    }
    if (vm.showSearch) {
        BackHandler { vm.showSearch = false }
        SearchScreen(vm, snack)
        return
    }
    if (vm.showRules) {
        BackHandler { vm.showRules = false }
        RulesScreen(vm, snack)
        return
    }
    if (vm.showCatalog) {
        BackHandler { vm.showCatalog = false }
        CatalogScreen(vm, snack)
        return
    }
    LaunchedEffect(vm.tab) { vm.rememberCreateKind(vm.tab) }
    LaunchedEffect(vm.tab) { if (vm.tab == Tab.GALLERY) { if (vm.gallery.isEmpty()) vm.refreshGallery() else vm.loadAlbums() } }
    BackHandler(enabled = vm.tab != Tab.SESSION) { vm.tab = Tab.SESSION }

    Scaffold(
        topBar = {
          Column {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("ImageGen")
                        Spacer(Modifier.width(12.dp))
                        StatusPill(vm.state, vm.connError != null)
                    }
                },
                actions = {
                    IconButton(onClick = { vm.showSearch = true }) { Icon(Icons.Outlined.Search, "Find models & LoRAs") }
                    IconButton(onClick = { vm.tab = Tab.EVENTS; vm.eventsSeen() }) {
                        val n = vm.unseenProblems
                        if (n > 0) BadgedBox(badge = { Badge { Text(if (n > 99) "99+" else "$n") } }) {
                            Icon(Icons.Outlined.Notifications, "Events")
                        } else Icon(Icons.Outlined.Notifications, "Events")
                    }
                    IconButton(onClick = { vm.showSettings = true }) {
                        Icon(Icons.Outlined.Settings, "Server settings")
                    }
                },
            )
            ModeSwitch(vm.mode, vm::selectMode)
          }
        },
        bottomBar = {
            NavigationBar {
                listOf(
                    Triple(Tab.SESSION, "GPU", Icons.Outlined.Bolt),
                    Triple(Tab.CREATE, "Create", Icons.Outlined.AutoAwesome),
                    Triple(Tab.PROMPT_AI, "Prompt", Icons.Outlined.Lightbulb),
                    Triple(Tab.MULTI, "Multi", Icons.Outlined.DynamicFeed),
                    Triple(Tab.STORY, "Story", Icons.AutoMirrored.Outlined.MenuBook),
                    Triple(Tab.CHAT, "Chat", Icons.Outlined.Forum),
                    Triple(Tab.GALLERY, "Files", Icons.Outlined.FolderOpen),
                ).filter { (it.first != Tab.MULTI || vm.mode == "god") && (it.first != Tab.STORY || vm.mode != "horror") }
                    .let { items -> items.map { it to (items.size < 8) } }.forEach { (item, labels) ->
                    val (t, label, icon) = item
                    NavigationBarItem(
                        selected = vm.tab == t || (t == Tab.GALLERY && (vm.tab == Tab.LIBRARY || vm.tab == Tab.CAST)) ||
                            (t == Tab.CREATE && vm.tab == Tab.VIDEO),
                        onClick = {
                            when {
                                t == Tab.GALLERY -> vm.openFiles()
                                t == Tab.CREATE -> if (vm.tab != Tab.CREATE && vm.tab != Tab.VIDEO) vm.tab = vm.createKind
                                else -> vm.tab = t
                            }
                        }, alwaysShowLabel = labels,
                        icon = { Icon(icon, null) },
                        label = { Text(label, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        // imePadding: the screen moves up above the keyboard (the bottom bar's height is already taken off).
        Box(Modifier.padding(pad).consumeWindowInsets(pad).imePadding()) {
            when (vm.tab) {
                Tab.SESSION -> SessionScreen(vm)
                Tab.CREATE -> CreateScreen(vm)
                Tab.VIDEO -> VideoScreen(vm)
                Tab.PROMPT_AI -> PromptAiScreen(vm)
                Tab.MULTI -> MultiScreen(vm)
                Tab.STORY -> StoryScreen(vm)
                Tab.CHAT -> ChatScreen(vm)
                Tab.GALLERY, Tab.LIBRARY, Tab.CAST -> FilesScreen(vm)
                Tab.EVENTS -> EventsScreen(vm)
            }
        }
    }
    vm.viewer?.let { (names, index) -> Viewer(vm, names, index) }
}

/** Sex · BDSM · Horror: picks the LoRAs every tab shows, what Prompt AI writes, and the colours. */
@Composable
fun ModeSwitch(mode: String, onSelect: (String) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(50)).background(c.surfaceVariant).padding(3.dp),
    ) {
        MODES.forEach { m ->
            val on = m == mode
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(50))
                    .background(if (on) c.primary else Color.Transparent)
                    .clickable { onSelect(m) }.padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(modeLabel(m), style = MaterialTheme.typography.labelLarge,
                    color = if (on) c.onPrimary else c.onSurfaceVariant)
            }
        }
    }
}

fun stateColor(s: ServerState?): Color = when (s?.state) {
    "ready" -> Ready
    "starting", "stopping" -> Busy
    "error" -> Color(0xFFEF4444)
    else -> Off
}

fun stateLabel(s: ServerState?): String = when (s?.state) {
    "ready" -> "Ready"
    "starting" -> "Starting"
    "stopping" -> "Stopping"
    "error" -> "Error"
    "off" -> "Off"
    else -> "…"
}

@Composable
fun StatusPill(s: ServerState?, offline: Boolean) {
    val stuck = !offline && s?.stuck == true
    val color = if (offline) Color(0xFFEF4444) else if (stuck) Busy else stateColor(s)
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(
            if (offline) "No server" else if (stuck) "Stuck" else
                stateLabel(s) + (s?.gpu?.takeIf { s.state != "off" }?.let { " · $it" } ?: ""),
            style = MaterialTheme.typography.labelMedium, color = color,
        )
    }
}

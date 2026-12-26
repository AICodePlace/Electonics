package com.aicodeplace.imagegen.ui

import com.aicodeplace.imagegen.core.noStories
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.border
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.SmartToy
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

    if (vm.showModels && vm.client != null) {  // opened from Settings: drawn over it, Back returns there
        BackHandler { vm.showModels = false }
        ModelsScreen(vm, snack)
        return
    }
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
                    Row(verticalAlignment = Alignment.CenterVertically) {  // no app name: room for the action icons
                        ModePicker(vm.mode, vm::selectMode)
                        Spacer(Modifier.width(6.dp))
                        StatusPill(vm.state, vm.connError != null)
                    }
                },
                actions = {
                    HelpButton(vm.tab.name)
                    IconButton(onClick = { vm.manageView = "find"; vm.tab = Tab.MANAGE }) { Icon(Icons.Outlined.Search, "Find models & LoRAs") }
                    IconButton(onClick = { vm.eventsFilter = "gpu"; vm.tab = Tab.EVENTS }) {
                        Icon(Icons.Outlined.Memory, "GPU activity: starts, stops, model loads")
                    }
                    IconButton(onClick = { vm.eventsFilter = "all"; vm.tab = Tab.EVENTS; vm.eventsSeen() }) {
                        val n = vm.unseenProblems
                        if (n > 0) BadgedBox(badge = { Badge { Text(if (n > 99) "99+" else "$n") } }) {
                            Icon(Icons.Outlined.Notifications, "Events")
                        } else Icon(Icons.Outlined.Notifications, "Events")
                    }
                    IconButton(onClick = { vm.showSettings = true }) {
                        Icon(Icons.Outlined.Settings, "Settings")
                    }
                },
            )
          }
        },
        bottomBar = {
            NavigationBar {
                listOf(
                    Triple(Tab.SESSION, "GPU", Icons.Outlined.Bolt),
                    Triple(Tab.CREATE, "Create", Icons.Outlined.AutoAwesome),
                    Triple(Tab.PROMPT_AI, "AI", Icons.Outlined.SmartToy),
                    Triple(Tab.CHAT, "Chat", Icons.Outlined.Forum),
                    Triple(Tab.WORKFLOW, "Workflow", Icons.Outlined.AccountTree),
                    Triple(Tab.GALLERY, "Files", Icons.Outlined.FolderOpen),
                    Triple(Tab.MANAGE, "Manage", Icons.Outlined.Tune),
                )
                    .let { items -> items.map { it to (items.size < 8) } }.forEach { (item, labels) ->
                    val (t, label, icon) = item
                    NavigationBarItem(
                        selected = vm.tab == t || (t == Tab.GALLERY && (vm.tab == Tab.LIBRARY || vm.tab == Tab.CAST || vm.tab == Tab.LORAS)) ||
                            (t == Tab.CREATE && (vm.tab == Tab.VIDEO || vm.tab == Tab.MULTI)) ||
                            (t == Tab.PROMPT_AI && vm.tab == Tab.AGENT) || (t == Tab.CHAT && vm.tab == Tab.STORY),
                        onClick = {
                            when {
                                t == Tab.GALLERY -> vm.openFiles()
                                t == Tab.CHAT -> if (vm.tab != Tab.CHAT && vm.tab != Tab.STORY) vm.tab = vm.chatView
                                t == Tab.PROMPT_AI -> if (vm.tab != Tab.PROMPT_AI && vm.tab != Tab.AGENT) vm.tab = vm.aiView
                                t == Tab.CREATE -> if (vm.tab != Tab.CREATE && vm.tab != Tab.VIDEO && vm.tab != Tab.MULTI) vm.tab = vm.createTab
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
                Tab.PROMPT_AI, Tab.AGENT -> AiScreen(vm)
                Tab.MULTI -> MultiScreen(vm)
                Tab.STORY, Tab.CHAT -> ChatHub(vm)
                Tab.WORKFLOW -> WorkflowScreen(vm)
                Tab.GALLERY, Tab.LIBRARY, Tab.CAST, Tab.LORAS -> FilesScreen(vm)
                Tab.EVENTS -> EventsScreen(vm)
                Tab.MANAGE -> ManageScreen(vm, snack)
            }
        }
    }
    vm.viewer?.let { (names, index) -> Viewer(vm, names, index) }
}

private val MODE_HINT = mapOf("sex" to "Adult content", "bdsm" to "Kink and bondage", "hentai" to "Adult anime art", "presex" to "Your own sex plan", "ansex" to "Your own sex plan", "hesex" to "Your own sex plan", "god" to "Everything, plus Multi")

/** The content mode, as a small menu in the header: it tints the app and picks the LoRAs and checks. */
@Composable
fun ModePicker(mode: String, onSelect: (String) -> Unit) {
    val c = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(c.surfaceContainerHigh)
                .border(1.dp, c.outlineVariant, RoundedCornerShape(50))
                .clickable { open = true }.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(c.primary))
            Spacer(Modifier.width(6.dp))
            Text(modeLabel(mode), style = MaterialTheme.typography.labelMedium, color = c.onSurface)
            Icon(Icons.Outlined.ExpandMore, "Change mode", Modifier.size(16.dp), tint = c.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }) {
            MODES.forEach { m ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(modeLabel(m), style = MaterialTheme.typography.bodyMedium)
                            MODE_HINT[m]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
                        }
                    },
                    trailingIcon = { if (m == mode) Icon(Icons.Outlined.Check, null, tint = c.primary) },
                    onClick = { open = false; onSelect(m) },
                )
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
    // Only the dot (the words are on the GPU tab); a screen reader still reads them.
    val words = if (offline) "No server" else if (stuck) "Stuck" else
        stateLabel(s) + (s?.gpu?.takeIf { s.state != "off" && s.state != "ready" }?.let { " · $it" } ?: "")
    Box(
        Modifier.size(12.dp).clip(CircleShape).background(color).semantics { contentDescription = words },
    )
}

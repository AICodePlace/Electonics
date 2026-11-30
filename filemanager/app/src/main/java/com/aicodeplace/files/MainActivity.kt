package com.aicodeplace.files

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aicodeplace.files.core.VfsEntry
import com.aicodeplace.files.data.Place
import com.aicodeplace.files.data.Protocol
import com.aicodeplace.files.data.ServerConfig
import com.aicodeplace.files.data.Storage
import com.aicodeplace.files.ui.BrowserScreen
import com.aicodeplace.files.ui.FilesTheme
import com.aicodeplace.files.ui.HomeScreen
import com.aicodeplace.files.ui.OperationsCard
import com.aicodeplace.files.ops.Operations
import androidx.compose.runtime.LaunchedEffect
import com.aicodeplace.files.ui.ScanScreen
import com.aicodeplace.files.ui.ServerDialog
import com.aicodeplace.files.ui.ViewerScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FilesTheme { FilesApp() } }
    }
}

/** Screens on the back stack. */
private sealed interface Screen {
    data object Home : Screen
    data object Scan : Screen
    data class Browse(val placeId: String, val path: String) : Screen
    data class View(val placeId: String, val items: List<VfsEntry>, val index: Int) : Screen
}

private fun hasStorageAccess(ctx: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilesApp(vm: FilesViewModel = viewModel()) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    fun message(t: String) { scope.launch { snackbar.showSnackbar(t) } }

    val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }

    var access by remember { mutableStateOf(hasStorageAccess(ctx)) }
    val legacyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { access = hasStorageAccess(ctx) }
    fun requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName))
            try { ctx.startActivity(i) } catch (_: Exception) { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        } else {
            legacyLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }
    }
    // Re-check when returning from the system settings page.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) access = hasStorageAccess(ctx) }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    val servers by vm.servers.collectAsStateWithLifecycle()
    val ops by Operations.ops.collectAsStateWithLifecycle()
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()

    // Android 13+: ask once for notifications, so background progress can be shown.
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val scan by vm.scan.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<ServerConfig?>(null) }

    BackHandler(enabled = stack.size > 1) { pop() }

    Box(Modifier.fillMaxSize()) {
        when (val top = stack.last()) {
            Screen.Home, Screen.Scan -> Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbar) },
                topBar = {
                    TopAppBar(
                        title = { Text(if (top == Screen.Home) "Files" else "Network scan", style = MaterialTheme.typography.headlineSmall) },
                        navigationIcon = { if (top == Screen.Scan) IconButton(onClick = { pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    )
                },
            ) { pad ->
                if (top == Screen.Home) {
                    val storages = remember(access) { Storage.volumes(ctx) }
                    HomeScreen(
                        storages, servers, access, pad,
                        onGrantAccess = ::requestAccess,
                        onOpen = { place, path -> push(Screen.Browse(place.id, path)) },
                        onAddServer = { editing = ServerConfig(protocol = Protocol.SMB, name = "", host = "") },
                        onEditServer = { editing = it },
                        onDeleteServer = { vm.deleteServer(it); message("Removed ${it.title}") },
                        onScan = { push(Screen.Scan); if (vm.scan.value == null) vm.startScan() },
                        bookmarks = bookmarks,
                        onOpenBookmark = { b ->
                            if (vm.place(b.placeId) != null) push(Screen.Browse(b.placeId, b.path)) else message("That location is not available")
                        },
                        onRemoveBookmark = vm::removeBookmark,
                    )
                } else {
                    ScanScreen(scan, pad, onRescan = vm::startScan, onStop = vm::stopScan) { host, proto ->
                        // Reuse a saved server for this address, or start a new one pre-filled.
                        val existing = servers.firstOrNull { it.host == host.ip && it.protocol == proto }
                        if (existing != null) push(Screen.Browse(Place.Server(existing).id, "/"))
                        else editing = ServerConfig(protocol = proto, name = host.name ?: "", host = host.ip)
                    }
                }
            }
            is Screen.Browse -> {
                val place = remember(top.placeId, servers) { vm.place(top.placeId) }
                if (place == null) { pop(); return@Box }
                Box(Modifier.fillMaxSize()) {
                    BrowserScreen(
                        vm, place, top.path,
                        onNavigate = { p -> push(Screen.Browse(place.id, p)) },
                        onOpenMedia = { list, i -> push(Screen.View(place.id, list, i)) },
                        onBack = { pop() },
                        onMessage = ::message,
                        onEditServer = (place as? Place.Server)?.let { s -> { editing = s.config } },
                    )
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp))
                }
            }
            is Screen.View -> {
                val place = remember(top.placeId, servers) { vm.place(top.placeId) }
                if (place == null) { pop(); return@Box }
                ViewerScreen(vm.vfs(place), top.items, top.index, place.title, onClose = { pop() })
            }
        }

        if (ops.isNotEmpty() && stack.last() !is Screen.View) {
            Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 84.dp)) {
                OperationsCard(ops, onCancel = { Operations.cancel(it.id) }, onDismiss = Operations::clearFinished)
            }
        }
    }

    editing?.let { s ->
        ServerDialog(
            s, onDismiss = { editing = null },
            onSave = { saved ->
                editing = null
                vm.saveServer(saved)
                // After adding from the scanner, open it right away.
                if (stack.last() == Screen.Scan || s.host.isEmpty()) push(Screen.Browse(Place.Server(saved).id, "/"))
            },
            onTest = vm::testServer,
        )
    }
}

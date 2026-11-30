package com.aicodeplace.nettools.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicodeplace.nettools.NetViewModel
import com.aicodeplace.nettools.WifiNet
import com.aicodeplace.nettools.WolTarget
import com.aicodeplace.nettools.channelOf
import com.aicodeplace.nettools.core.Device
import com.aicodeplace.nettools.core.Dns
import com.aicodeplace.nettools.core.Hop
import com.aicodeplace.nettools.core.Ping
import com.aicodeplace.nettools.core.PingReply
import com.aicodeplace.nettools.core.PortScanner
import com.aicodeplace.nettools.core.Ports
import com.aicodeplace.nettools.core.SpeedTest
import com.aicodeplace.nettools.core.Traceroute
import com.aicodeplace.nettools.core.WakeOnLan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections

// ---------------------------------------------------------------- helpers

@Composable
fun Panel(title: String? = null, container: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = container), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            content()
        }
    }
}

@Composable
private fun Kv(k: String, v: String?) {
    if (v.isNullOrBlank()) return
    Row { Text(k, Modifier.width(118.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(v, Modifier.weight(1f), fontFamily = FontFamily.Monospace) }
}

@Composable
private fun PortChip(port: Int) {
    val name = Ports.name(port)
    Text(
        if (name.isEmpty()) "$port" else "$port $name", style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
        color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1,
    )
}

private fun copyText(ctx: android.content.Context, s: String) =
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ip", s))

/** A cancellable background run tied to a button (Start ⇄ Stop). */
class Runner {
    var job by mutableStateOf<Job?>(null)
    val running get() = job?.isActive == true
}

// ---------------------------------------------------------------- devices

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesTab(vm: NetViewModel, pad: PaddingValues, onTool: (String, String) -> Unit) {
    val scan by vm.scan.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<Device?>(null) }
    LaunchedEffect(Unit) { if (vm.scan.value == null) vm.startScan() }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            val s = scan
            Panel(container = MaterialTheme.colorScheme.primaryContainer) {
                Text(
                    when { s == null -> "Devices on your network"; s.running -> "Scanning ${s.network}…"; s.total == 0 -> s.network; else -> "${s.devices.size} devices on ${s.network}" },
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                if (s != null && s.total > 0) {
                    Text("Checked %,d of %,d addresses".format(s.done, s.total), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    if (s.running) LinearProgressIndicator({ s.done.toFloat() / s.total }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                }
                Row { if (s?.running == true) TextButton(onClick = vm::stopScan) { Text("Stop") } else FilledTonalButton(onClick = vm::startScan) { Text(if (s == null) "Scan" else "Scan again") } }
            }
        }
        items(scan?.devices.orEmpty(), key = { it.ip }) { d ->
            Card(Modifier.fillMaxWidth().clickable { open = d }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.name ?: d.ip, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(d.ip + when { d.isSelf -> " · this phone"; d.isGateway -> " · router"; else -> "" }, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)
                        }
                        if (d.latencyMs > 0) Text("${d.latencyMs} ms", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    if (d.openPorts.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { d.openPorts.forEach { PortChip(it) } }
                }
            }
        }
        val s = scan
        if (s != null && !s.running && s.devices.isEmpty() && s.total > 0) item {
            Text("Nothing answered. Some networks (guest Wi-Fi, hotel, \"AP isolation\") hide devices from each other.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { Text("Android doesn't let apps read MAC addresses, so device makers can't be shown.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    open?.let { d -> DeviceSheet(vm, d, onDismiss = { open = null }, onTool = { t -> open = null; onTool(t, d.ip) }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceSheet(vm: NetViewModel, d: Device, onDismiss: () -> Unit, onTool: (String) -> Unit) {
    val ctx = LocalContext.current
    var wol by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(d.name ?: d.ip, style = MaterialTheme.typography.titleLarge)
            Kv("Address", d.ip); Kv("Name", d.name); Kv("Response", if (d.latencyMs > 0) "${d.latencyMs} ms" else null)
            if (d.openPorts.isNotEmpty()) {
                Text("Open ports", style = MaterialTheme.typography.labelLarge)
                d.openPorts.forEach { p -> Kv("$p", Ports.name(p).ifEmpty { "unknown service" }) }
            }
            val web = listOf(443 to "https", 8443 to "https", 80 to "http", 8080 to "http", 8123 to "http", 5000 to "http", 9000 to "http", 32400 to "http").firstOrNull { it.first in d.openPorts }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                web?.let { (p, scheme) ->
                    Button(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://${d.ip}" + if (p == 80 || p == 443) "" else ":$p"))) }) { Text("Open web page") }
                }
                FilledTonalButton(onClick = { onTool("Ping") }) { Text("Ping") }
                FilledTonalButton(onClick = { onTool("Ports") }) { Text("All ports") }
                FilledTonalButton(onClick = { onTool("Trace") }) { Text("Traceroute") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { copyText(ctx, d.ip) }) { Text("Copy IP") }
                OutlinedButton(onClick = { wol = true }) { Text("Save for Wake-on-LAN") }
            }
        }
    }
    if (wol) WolDialog(WolTarget(d.name ?: d.ip, "", d.ip), onDismiss = { wol = false }) { vm.saveWol(it); wol = false }
}

// ---------------------------------------------------------------- tools

val TOOLS = listOf("Ping", "Trace", "Ports", "DNS", "Wake", "Speed")

@Composable
fun ToolsTab(vm: NetViewModel, pad: PaddingValues, tool: String, host: String, onTool: (String) -> Unit) {
    Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TOOLS.forEach { t -> FilterChip(tool == t, { onTool(t) }, { Text(when (t) { "Trace" -> "Traceroute"; "Ports" -> "Port scan"; "Wake" -> "Wake-on-LAN"; "Speed" -> "Speed test"; else -> t }) }) }
        }
        Box(Modifier.weight(1f).padding(bottom = pad.calculateBottomPadding())) {
            when (tool) {
                "Ping" -> PingTool(host)
                "Trace" -> TraceTool(host)
                "Ports" -> PortTool(host)
                "DNS" -> DnsTool()
                "Wake" -> WakeTool(vm)
                else -> SpeedTool()
            }
        }
    }
}

@Composable
private fun HostField(host: String, onHost: (String) -> Unit, label: String = "Host (IP or name)") {
    OutlinedTextField(host, onHost, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
}

@Composable
private fun PingTool(initial: String) {
    var host by rememberSaveable(initial) { mutableStateOf(initial.ifEmpty { "8.8.8.8" }) }
    val replies = remember { mutableStateListOf<PingReply>() }
    val notes = remember { mutableStateListOf<String>() }
    var sent by remember { mutableIntStateOf(0) }
    var mode by remember { mutableStateOf("") }
    val runner = remember { Runner() }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Panel {
                HostField(host, { host = it })
                Button(onClick = {
                    if (runner.running) { runner.job?.cancel(); return@Button }
                    replies.clear(); notes.clear(); sent = 10
                    runner.job = scope.launch(Dispatchers.IO) {
                        val ctx = coroutineContext
                        val ok = Ping.system(host.trim(), 10, { r -> replies += r }, { notes += it }, { !ctx.isActive })
                        mode = if (ok) "ICMP ping" else "TCP ping (system ping not available)"
                        if (!ok) Ping.tcp(host.trim(), 10, { replies += it }, { !ctx.isActive })
                    }
                }) { Text(if (runner.running) "Stop" else "Ping ×10") }
            }
        }
        if (replies.isNotEmpty() || notes.isNotEmpty()) item {
            val s = Ping.summary(replies.toList(), maxOf(sent, replies.size))
            Panel("Result" + if (mode.isNotEmpty()) " · $mode" else "") {
                Kv("Received", "${s.received} of ${replies.size}")
                s.avg?.let { Kv("Min / avg / max", "%.1f / %.1f / %.1f ms".format(s.min, s.avg, s.max)) }
                notes.take(3).forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                LatencyBars(replies.mapNotNull { it.ms })
            }
        }
        items(replies.toList().asReversed()) { r -> Text("#${r.seq}  " + (r.ms?.let { "%.1f ms".format(it) } ?: "timeout") + (r.ttl?.let { "  ttl $it" } ?: ""), fontFamily = FontFamily.Monospace) }
    }
}

/** Small bar chart of response times. */
@Composable
private fun LatencyBars(ms: List<Double>) {
    if (ms.isEmpty()) return
    val max = ms.max().coerceAtLeast(1.0)
    Row(Modifier.fillMaxWidth().height(56.dp).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        ms.takeLast(30).forEach { v ->
            Box(Modifier.weight(1f).fillMaxHeight((v / max).toFloat().coerceIn(0.05f, 1f)).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
        }
    }
}

@Composable
private fun TraceTool(initial: String) {
    var host by rememberSaveable(initial) { mutableStateOf(initial.ifEmpty { "8.8.8.8" }) }
    val hops = remember { mutableStateListOf<Hop>() }
    val runner = remember { Runner() }
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Panel {
                HostField(host, { host = it })
                Button(onClick = {
                    if (runner.running) { runner.job?.cancel(); return@Button }
                    hops.clear(); error = null
                    runner.job = scope.launch(Dispatchers.IO) {
                        val ctx = coroutineContext
                        try { Traceroute.run(host.trim(), 30, { hops += it }, { !ctx.isActive }) } catch (e: Exception) { error = "Traceroute needs the system ping tool: ${e.message}" }
                    }
                }) { Text(if (runner.running) "Stop" else "Trace route") }
                Text("Shows each router between this phone and the host. \"*\" means a router didn't answer (common).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
        items(hops.toList()) { h ->
            Row(Modifier.fillMaxWidth()) {
                Text("%2d".format(h.ttl), Modifier.width(32.dp), fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(h.ip ?: "*", fontFamily = FontFamily.Monospace)
                    h.name?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                Text(h.ms?.let { "%.0f ms".format(it) } ?: "", fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Composable
private fun PortTool(initial: String) {
    var host by rememberSaveable(initial) { mutableStateOf(initial) }
    var range by rememberSaveable { mutableStateOf("common") }
    var custom by rememberSaveable { mutableStateOf("1-1024") }
    val open = remember { mutableStateListOf<Int>() }
    var done by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val runner = remember { Runner() }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Panel {
                HostField(host, { host = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(range == "common", { range = "common" }, { Text("Common (${Ports.COMMON.size})") })
                    FilterChip(range == "1024", { range = "1024" }, { Text("1–1024") })
                    FilterChip(range == "custom", { range = "custom" }, { Text("Custom") })
                }
                if (range == "custom") OutlinedTextField(custom, { custom = it }, Modifier.fillMaxWidth(), label = { Text("Ports, e.g. 22,80,8000-8100") }, singleLine = true)
                Button(enabled = host.isNotBlank(), onClick = {
                    if (runner.running) { runner.job?.cancel(); return@Button }
                    val ports = try {
                        when (range) { "common" -> Ports.COMMON; "1024" -> (1..1024).toList(); else -> PortScanner.parse(custom) }
                    } catch (_: Exception) { error = "Couldn't read the port list"; return@Button }
                    open.clear(); done = 0; total = ports.size; error = null
                    runner.job = scope.launch(Dispatchers.IO) {
                        val ctx = coroutineContext
                        val found = Collections.synchronizedList(ArrayList<Int>())
                        try {
                            PortScanner.scan(host.trim(), ports, 700, onOpen = { found += it }, onProgress = { d, _ -> done = d }, isCancelled = { !ctx.isActive })
                        } catch (e: Exception) { error = "Can't resolve or reach ${host.trim()}: ${e.message}" }
                        withContext(Dispatchers.Main) { open.clear(); open.addAll(found.sorted()) }
                    }
                }) { Text(if (runner.running) "Stop" else "Scan ports") }
                if (total > 0) {
                    Text("Checked %,d of %,d".format(done, total) + if (!runner.running && error == null) " · ${open.size} open" else "", style = MaterialTheme.typography.bodySmall)
                    if (runner.running) LinearProgressIndicator({ done.toFloat() / total }, Modifier.fillMaxWidth())
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
        items(open.toList()) { p -> Kv("$p", Ports.name(p).ifEmpty { "unknown service" }) }
    }
}

@Composable
private fun DnsTool() {
    var name by rememberSaveable { mutableStateOf("google.com") }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Panel {
            HostField(name, { name = it }, "Name or IP")
            Button(onClick = {
                result = "Looking up…"
                scope.launch(Dispatchers.IO) {
                    result = try {
                        val r = Dns.lookup(name)
                        "Addresses:\n" + r.addresses.joinToString("\n") { "  $it" } + "\n\nReverse name: " + (r.reverse ?: "none") + "\nTook ${r.ms} ms"
                    } catch (e: Exception) { "Not found: ${e.message}" }
                }
            }) { Text("Look up") }
        }
        result?.let { Panel { Text(it, fontFamily = FontFamily.Monospace) } }
    }
}

@Composable
private fun WakeTool(vm: NetViewModel) {
    val list by vm.wol.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf<WolTarget?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Panel {
                Text("Turn on a PC or NAS over the network. The machine needs Wake-on-LAN enabled in its BIOS / network settings, and must be on the same network.",
                    style = MaterialTheme.typography.bodySmall)
                FilledTonalButton(onClick = { edit = WolTarget("", "") }) { Text("Add machine") }
                status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            }
        }
        items(list, key = { it.mac }) { t ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { edit = t }) {
                        Text(t.name.ifBlank { t.mac }, style = MaterialTheme.typography.titleMedium)
                        Text(t.mac + if (t.ip.isNotBlank()) " · ${t.ip}" else "", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = { vm.wake(t) { err -> status = err?.let { "Failed: $it" } ?: "Magic packet sent to ${t.name.ifBlank { t.mac }}" } }) { Text("Wake") }
                }
            }
        }
    }
    edit?.let { t ->
        WolDialog(t, onDismiss = { edit = null }, onDelete = if (t.mac.isNotBlank()) ({ vm.deleteWol(t); edit = null }) else null) { vm.saveWol(it, t); edit = null }
    }
}

@Composable
private fun WolDialog(t: WolTarget, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null, onSave: (WolTarget) -> Unit) {
    var name by remember { mutableStateOf(t.name) }
    var mac by remember { mutableStateOf(t.mac) }
    val valid = runCatching { WakeOnLan.parseMac(mac) }.isSuccess
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (t.mac.isBlank()) "Wake-on-LAN machine" else "Edit machine") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(mac, { mac = it }, label = { Text("MAC address") }, singleLine = true, isError = mac.isNotBlank() && !valid,
                    supportingText = { Text("Like AA:BB:CC:DD:EE:FF — on Windows: ipconfig /all, on Linux: ip link") })
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onSave(WolTarget(name.trim(), mac.trim().uppercase(), t.ip)) }) { Text("Save") } },
        dismissButton = {
            Row {
                onDelete?.let { TextButton(onClick = it) { Text("Delete", color = MaterialTheme.colorScheme.error) } }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun SpeedTool() {
    var phase by remember { mutableStateOf("") }
    var latency by remember { mutableStateOf<Double?>(null) }
    var down by remember { mutableStateOf<Double?>(null) }
    var up by remember { mutableStateOf<Double?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val runner = remember { Runner() }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Panel(container = MaterialTheme.colorScheme.primaryContainer) {
            Text("Internet speed", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                Gauge("Ping", latency?.let { "%.0f".format(it) }, "ms")
                Gauge("Download", down?.let { "%.1f".format(it) }, "Mbps")
                Gauge("Upload", up?.let { "%.1f".format(it) }, "Mbps")
            }
            if (runner.running) { Text(phase, color = MaterialTheme.colorScheme.onPrimaryContainer); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            Button(onClick = {
                if (runner.running) { runner.job?.cancel(); return@Button }
                latency = null; down = null; up = null; error = null
                runner.job = scope.launch(Dispatchers.IO) {
                    val ctx = coroutineContext
                    val st = SpeedTest()
                    try {
                        phase = "Measuring latency…"; latency = st.latency()
                        phase = "Testing download…"; down = st.download(8.0, { down = it }, { !ctx.isActive })
                        phase = "Testing upload…"; up = st.upload(8.0, { up = it }, { !ctx.isActive })
                    } catch (e: Exception) { error = "Speed test failed: ${e.message}" }
                }
            }) { Text(if (runner.running) "Stop" else "Start test") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text("Uses Cloudflare's public speed test (speed.cloudflare.com). Uses about 100–300 MB of data on a fast line.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

@Composable
private fun Gauge(label: String, value: String?, unit: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Text(value ?: "–", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

// ---------------------------------------------------------------- Wi-Fi

@Composable
fun WifiTab(vm: NetViewModel, pad: PaddingValues) {
    val ctx = LocalContext.current
    fun hasLocation() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(hasLocation()) }
    var info by remember { mutableStateOf(vm.netInfo()) }
    var nets by remember { mutableStateOf<List<WifiNet>>(emptyList()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = hasLocation(); info = vm.netInfo() }
    LaunchedEffect(granted) {
        if (!granted) return@LaunchedEffect
        nets = withContext(Dispatchers.IO) { vm.wifiScan(refresh = true) }
        while (isActive) { delay(5000); info = vm.netInfo(); nets = withContext(Dispatchers.IO) { vm.wifiScan(refresh = false) } }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            val i = info
            Panel("This connection") {
                if (i == null) Text("Not connected") else {
                    Kv("Type", i.transport); Kv("Wi-Fi", i.ssid ?: if (i.transport == "Wi-Fi" && !granted) "(allow location to see the name)" else null)
                    Kv("Signal", i.rssi?.let { "$it dBm · " + signalWord(it) }); Kv("Band", i.freqMhz?.let { "${if (it > 4900) "5/6" else "2.4"} GHz · channel ${channelOf(it)}" })
                    Kv("Link speed", i.linkMbps?.let { "$it Mbps" }); Kv("IP address", i.ip?.let { "$it/${i.prefix}" }); Kv("Router", i.gateway)
                    Kv("DNS", i.dns.joinToString(", ")); Kv("Interface", i.iface); Kv("Access point", i.bssid)
                }
            }
        }
        if (!granted) item {
            Panel(container = MaterialTheme.colorScheme.primaryContainer) {
                Text("Android only shows the Wi-Fi name and nearby networks to apps with location permission. Nothing is stored or sent anywhere.",
                    color = MaterialTheme.colorScheme.onPrimaryContainer)
                Button(onClick = { ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }) { Text("Allow") }
            }
        } else {
            if (nets.isNotEmpty()) item { ChannelChart(nets) }
            item { Text("Nearby networks (${nets.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp)) }
            if (nets.isEmpty()) item { Text("No results yet. Make sure Location is turned on in quick settings.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(nets, key = { it.bssid }) { n ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    SignalBars(n.rssi)
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(n.ssid, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (n.bssid == info?.bssid) FontWeight.Bold else FontWeight.Normal)
                        Text("${n.band} · ch ${n.channel} · ${n.security}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${n.rssi} dBm", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

private fun signalWord(rssi: Int) = when { rssi >= -55 -> "excellent"; rssi >= -67 -> "good"; rssi >= -75 -> "fair"; else -> "weak" }

@Composable
private fun SignalBars(rssi: Int) {
    val level = when { rssi >= -55 -> 4; rssi >= -67 -> 3; rssi >= -75 -> 2; else -> 1 }
    Row(Modifier.height(20.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        (1..4).forEach { i ->
            Box(Modifier.width(4.dp).fillMaxHeight(i / 4f).background(if (i <= level) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(1.dp)))
        }
    }
}

/** How crowded each 2.4 GHz channel is (networks per channel, weighted by signal): pick the emptiest of 1 / 6 / 11. */
@Composable
private fun ChannelChart(nets: List<WifiNet>) {
    val ch24 = nets.filter { it.freqMhz < 2500 }
    if (ch24.isEmpty()) return
    val load = (1..13).associateWith { c -> ch24.filter { kotlin.math.abs(it.channel - c) <= 2 }.sumOf { (100 + it.rssi).coerceAtLeast(1) } }
    val max = load.values.max().coerceAtLeast(1)
    val best = listOf(1, 6, 11).minByOrNull { load[it] ?: 0 }
    Panel("2.4 GHz channel crowding") {
        Row(Modifier.fillMaxWidth().height(80.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
            (1..13).forEach { c ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height((60 * (load[c] ?: 0) / max).dp.coerceAtLeast(2.dp))
                        .background(if (c == best) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)))
                    Text("$c", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        best?.let { Text("Least crowded of 1 / 6 / 11: channel $it", style = MaterialTheme.typography.bodySmall) }
    }
}


package com.aicodeplace.routermon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.aicodeplace.routermon.Device
import com.aicodeplace.routermon.IfaceView
import com.aicodeplace.routermon.RouterSettings
import com.aicodeplace.routermon.RouterViewModel
import com.aicodeplace.routermon.core.Format
import kotlinx.coroutines.launch

private fun listPadding(pad: PaddingValues) =
    PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 16.dp)

// ───────────────────────── Interfaces ─────────────────────────

@Composable
fun InterfacesTab(vm: RouterViewModel, pad: PaddingValues, window: Long, onWindow: (Long) -> Unit) {
    val st by vm.state.collectAsState()
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var showIdle by rememberSaveable { mutableStateOf(false) }
    val now = if (st.updatedAt > 0) st.updatedAt else System.currentTimeMillis()
    val list = st.ifaces.sortedWith(compareByDescending<IfaceView> { it.iface.name == st.wan }.thenByDescending { it.iface.running })
    val shown = if (showIdle) list else list.filter { it.iface.running || it.iface.name == st.wan }

    LazyColumn(contentPadding = listPadding(pad), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WindowChips(window, onWindow)
            }
        }
        item {
            FilterChip(selected = showIdle, onClick = { showIdle = !showIdle },
                label = { Text("Show ports that are down (${list.count { !it.iface.running }})") })
        }
        items(shown, key = { it.iface.name }) { v ->
            InterfaceCard(vm, v, isWan = v.iface.name == st.wan, open = expanded == v.iface.name, window = window, now = now) {
                expanded = if (expanded == v.iface.name) null else v.iface.name
            }
        }
        if (st.ifaces.isEmpty()) item { ConnectionBanner(st) {} }
    }
}

@Composable
private fun InterfaceCard(vm: RouterViewModel, v: IfaceView, isWan: Boolean, open: Boolean, window: Long, now: Long, onClick: () -> Unit) {
    val blue = ChartColors.first(); val orange = ChartColors.second()
    val cs = MaterialTheme.colorScheme
    val i = v.iface
    val inLabel = if (isWan) "Download" else "Rx"; val outLabel = if (isWan) "Upload" else "Tx"
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainer).clickable(onClick = onClick).padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(i.name, style = MaterialTheme.typography.titleMedium)
                    if (isWan) { Spacer(Modifier.width(8.dp)); Tag("Internet") }
                }
                Text(
                    listOfNotNull(i.type, if (i.running) "up" else "down", v.link?.rateBps?.let { Format.bitsPerSecond(it.toDouble()).replace(".00", "") },
                        v.link?.fullDuplex?.let { if (it) "full duplex" else "half duplex" }, i.comment.ifBlank { null }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                )
            }
            if (!open && i.running) {
                Sparkline(
                    listOf(ChartLine(inLabel, vm.history.rxOf(i.name).snapshot(now - window), blue), ChartLine(outLabel, vm.history.txOf(i.name).snapshot(now - window), orange)),
                    window, now, Modifier.width(72.dp).height(28.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth()) {
            RateText("↓ $inLabel", v.rate?.rxBps, blue, Modifier.weight(1f))
            RateText("↑ $outLabel", v.rate?.txBps, orange, Modifier.weight(1f))
        }
        if (open) {
            Spacer(Modifier.height(12.dp))
            LineChart(
                listOf(ChartLine(inLabel, vm.history.rxOf(i.name).snapshot(now - window), blue), ChartLine(outLabel, vm.history.txOf(i.name).snapshot(now - window), orange)),
                window, now, axisLabel = { Format.bitsShort(it) }, valueLabel = { Format.bitsPerSecond(it) }, minMax = 1e5,
            )
            Spacer(Modifier.height(10.dp))
            KeyValue("Total $inLabel", Format.bytes(i.rxBytes) + "  (${"%,d".format(i.rxPackets)} packets)")
            KeyValue("Total $outLabel", Format.bytes(i.txBytes) + "  (${"%,d".format(i.txPackets)} packets)")
            if (v.addresses.isNotEmpty()) KeyValue("Addresses", v.addresses.joinToString("\n"))
            if (i.mac.isNotBlank()) KeyValue("MAC", i.mac)
            KeyValue("Errors", "rx ${i.rxErrors} · tx ${i.txErrors}")
            KeyValue("Link downs", i.linkDowns.toString())
        }
    }
}

@Composable
private fun RateText(label: String, bps: Double?, color: Color, modifier: Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(color))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(bps?.let { Format.bitsPerSecond(it) } ?: "—", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Tag(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 6.dp, vertical = 2.dp))
}

// ───────────────────────── Devices ─────────────────────────

@Composable
fun DevicesTab(vm: RouterViewModel, pad: PaddingValues) {
    val st by vm.state.collectAsState()
    var showAll by rememberSaveable { mutableStateOf(false) }
    val shown = if (showAll) st.devices else st.devices.filter { it.active }
    LazyColumn(contentPadding = listPadding(pad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column {
                Text("${st.devices.count { it.active }} online · ${st.devices.count { it.wifi != null }} on Wi-Fi",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                FilterChip(selected = showAll, onClick = { showAll = !showAll },
                    label = { Text("Show offline leases (${st.devices.count { !it.active }})") })
            }
        }
        if (st.devices.isEmpty()) item {
            Text("No devices yet. They come from the router's DHCP server leases and Wi-Fi registration table (updated every 15 s).",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(shown, key = { it.mac + it.ip }) { d -> DeviceRow(d) }
    }
}

@Composable
private fun DeviceRow(d: Device) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainer).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(d.name, style = MaterialTheme.typography.titleMedium, color = if (d.active) cs.onSurface else cs.onSurfaceVariant)
            Text(listOf(d.ip, d.mac).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant, fontFamily = FontFamily.Monospace)
            val w = d.wifi
            if (w != null) {
                Text(listOfNotNull("Wi-Fi ${w.iface}", w.txRate.ifBlank { null }?.let { "↓ $it" }, w.uptimeSec?.let { "connected ${Format.duration(it)}" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            } else if (!d.active && d.lastSeenSec != null) {
                Text("last seen ${Format.duration(d.lastSeenSec)} ago", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
        d.wifi?.signalDbm?.let { SignalBars(it) }
    }
}

/** Signal strength as four bars plus the dBm value and a word (never bars alone). */
@Composable
private fun SignalBars(dbm: Int) {
    val bars = when { dbm >= -55 -> 4; dbm >= -65 -> 3; dbm >= -75 -> 2; else -> 1 }
    val word = when (bars) { 4 -> "excellent"; 3 -> "good"; 2 -> "fair"; else -> "weak" }
    val cs = MaterialTheme.colorScheme
    val color = when (bars) { 4, 3 -> StatusColors.good(); 2 -> StatusColors.warn(); else -> StatusColors.bad() }
    Column(horizontalAlignment = Alignment.End) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (k in 1..4) Box(Modifier.width(4.dp).height((4 + k * 4).dp).clip(RoundedCornerShape(1.dp)).background(if (k <= bars) color else cs.outlineVariant))
        }
        Text("$dbm dBm", style = MaterialTheme.typography.labelSmall, color = cs.onSurface)
        Text(word, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
}

// ───────────────────────── Router ─────────────────────────

@Composable
fun RouterTab(vm: RouterViewModel, pad: PaddingValues) {
    val st by vm.state.collectAsState()
    val logs by vm.logs.collectAsState()
    val blue = ChartColors.first()
    LazyColumn(contentPadding = listPadding(pad), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        st.info?.let { i ->
            item {
                SectionCard("System") {
                    KeyValue("Name", i.identity)
                    KeyValue("Model", i.model)
                    if (i.boardName.isNotBlank() && i.boardName != i.model) KeyValue("Board", i.boardName)
                    KeyValue("RouterOS", i.version)
                    if (i.firmware.isNotBlank()) KeyValue("Firmware", i.firmware)
                    KeyValue("CPU", listOfNotNull(i.cpu.ifBlank { null }, "${i.cpuCount} core" + if (i.cpuCount > 1) "s" else "", i.cpuFrequencyMhz?.let { "$it MHz" }, i.architecture.ifBlank { null }).joinToString(" · "))
                    if (i.serial.isNotBlank()) KeyValue("Serial", i.serial)
                    st.resource?.let { KeyValue("Uptime", Format.duration(it.uptimeSec)) }
                }
            }
        }
        st.resource?.let { r ->
            item {
                SectionCard("Resources") {
                    Meter("CPU load", "${r.cpuLoad} %", r.cpuLoad / 100f, blue)
                    Spacer(Modifier.height(14.dp))
                    Meter("Memory", "${Format.bytes(r.totalMemory - r.freeMemory)} of ${Format.bytes(r.totalMemory)}", (r.memoryUsedPercent / 100).toFloat(), blue)
                    if (r.totalHdd > 0) {
                        Spacer(Modifier.height(14.dp))
                        Meter("Storage", "${Format.bytes(r.totalHdd - r.freeHdd)} of ${Format.bytes(r.totalHdd)}", (r.hddUsedPercent / 100).toFloat(), blue)
                    }
                }
            }
        }
        if (st.health.isNotEmpty()) item {
            SectionCard("Health") {
                st.health.forEach { h -> KeyValue(h.name.replace('-', ' ').replaceFirstChar { it.uppercase() }, (if (h.value % 1.0 == 0.0) "%.0f" else "%.1f").format(h.value) + " " + h.unit) }
            }
        }
        item {
            SectionCard("Log", trailing = { TextButton(onClick = { vm.loadLogs() }) { Text(if (logs == null) "Load" else "Refresh") } }) {
                when {
                    logs == null -> Text("Tap Load to read the router's log.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    logs!!.isEmpty() -> Text("The log is empty (or this user can't read it).", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> logs!!.take(100).forEach { e ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text("${e.time} · ${e.topics}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(e.message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────── Settings ─────────────────────────

@Composable
fun SettingsScreen(vm: RouterViewModel, pad: PaddingValues, onDone: () -> Unit) {
    val current by vm.settings.collectAsState()
    val st by vm.state.collectAsState()
    var host by remember { mutableStateOf(current.host) }
    var port by remember { mutableStateOf(current.port.toString()) }
    var user by remember { mutableStateOf(current.user) }
    var password by remember { mutableStateOf(current.password) }
    var showPass by remember { mutableStateOf(false) }
    var interval by remember { mutableStateOf(current.intervalSec) }
    var wan by remember { mutableStateOf(current.wanOverride) }
    var ping by remember { mutableStateOf(current.pingTarget) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun build() = RouterSettings(host.trim(), port.toIntOrNull() ?: 8728, user.trim(), password, interval, wan.trim(), ping.trim().ifBlank { "1.1.1.1" })

    Column(
        Modifier.verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard("Router") {
            OutlinedTextField(host, { host = it }, label = { Text("IP address") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(port, { port = it.filter { c -> c.isDigit() }.take(5) }, label = { Text("API port") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(user, { user = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = { TextButton(onClick = { showPass = !showPass }) { Text(if (showPass) "Hide" else "Show") } })
            Spacer(Modifier.height(4.dp))
            Text("The password is stored encrypted on this phone (Android Keystore).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !testing, onClick = {
                    testing = true; testResult = null
                    scope.launch { testResult = vm.testConnection(build()); testing = false }
                }) { Text(if (testing) "Testing…" else "Test connection") }
                Button(onClick = { vm.saveSettings(build()); onDone() }, enabled = host.isNotBlank() && user.isNotBlank()) { Text("Save") }
            }
            testResult?.let { Spacer(Modifier.height(8.dp)); Text(it, style = MaterialTheme.typography.bodyMedium) }
        }

        SectionCard("Monitoring") {
            Text("Update every", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 5, 10).forEach { s -> FilterChip(selected = interval == s, onClick = { interval = s }, label = { Text("$s s") }) }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(ping, { ping = it }, label = { Text("Ping target") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(wan, { wan = it }, label = { Text("Internet (WAN) interface") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Automatic${st.wan?.let { " (found: $it)" } ?: ""}") })
            if (st.ifaces.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("Interfaces: " + st.ifaces.joinToString(", ") { it.iface.name }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        SectionCard("Router setup (one time)") {
            Text(
                "The app uses the RouterOS API on port 8728. In WinBox or WebFig:\n\n" +
                    "1. IP → Services: make sure \"api\" is enabled (port 8728). You can limit \"Available From\" to your LAN, e.g. 192.168.88.0/24.\n\n" +
                    "2. Recommended: make a read-only user just for this app. System → Users → Add, group \"read\". It can see everything but change nothing.\n\n" +
                    "Terminal:\n/ip service enable api\n/user add name=monitor group=read password=…",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

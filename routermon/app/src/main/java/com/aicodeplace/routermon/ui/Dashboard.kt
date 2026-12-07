package com.aicodeplace.routermon.ui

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.routermon.Conn
import com.aicodeplace.routermon.RouterViewModel
import com.aicodeplace.routermon.UiState
import com.aicodeplace.routermon.core.Format

val WINDOWS = listOf(60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L)

@Composable
fun SectionCard(title: String? = null, trailing: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            if (title != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = SectionHeaderStyle, modifier = Modifier.weight(1f))
                    trailing?.invoke()
                }
                Spacer(Modifier.height(12.dp))
            }
            content()
        }
    }
}

@Composable
fun StatusPill(label: String, color: Color) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun KeyValue(key: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(key, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.42f))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.58f))
    }
}

@Composable
fun WindowChips(window: Long, onWindow: (Long) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WINDOWS.forEach { w -> FilterChip(selected = w == window, onClick = { onWindow(w) }, label = { Text(windowLabel(w)) }) }
    }
}

@Composable
fun ConnectionBanner(st: UiState, onSettings: () -> Unit) {
    when (st.conn) {
        Conn.Connected -> {}
        Conn.NotConfigured -> SectionCard("Set up your router") {
            Text("Enter the router's IP address, username and password.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp)); Button(onClick = onSettings) { Text("Open settings") }
        }
        Conn.Connecting -> SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp)); Text("Connecting to the router…")
            }
        }
        Conn.Error -> SectionCard("Can't reach the router") {
            Text(st.error ?: "Unknown error", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
            Text("Retrying automatically.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp)); OutlinedButton(onClick = onSettings) { Text("Check settings") }
        }
    }
}

@Composable
fun DashboardTab(vm: RouterViewModel, pad: PaddingValues, window: Long, onWindow: (Long) -> Unit, onSettings: () -> Unit) {
    val st by vm.state.collectAsState()
    val speed by vm.speed.collectAsState()
    val blue = ChartColors.first(); val orange = ChartColors.second()
    val now = if (st.updatedAt > 0) st.updatedAt else System.currentTimeMillis()
    val since = now - window
    val wan = st.wanView

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ConnectionBanner(st, onSettings) }

        st.info?.let { info ->
            item {
                Column(Modifier.padding(horizontal = 4.dp)) {
                    Text(info.identity.ifBlank { info.model }, style = MaterialTheme.typography.titleLarge)
                    Text(
                        listOfNotNull(info.model, "RouterOS ${info.version}", st.resource?.let { "up ${Format.duration(it.uptimeSec)}" }).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (st.conn == Conn.Connected || st.info != null) {
            // Internet status
            item {
                val up = st.internetUp
                SectionCard("Internet", trailing = {
                    when (up) {
                        true -> StatusPill("Online", StatusColors.good())
                        false -> StatusPill("Offline", StatusColors.bad())
                        null -> StatusPill("Checking", StatusColors.warn())
                    }
                }) {
                    Row(Modifier.fillMaxWidth()) {
                        BigStat("Download", wan?.rate?.rxBps?.let { Format.bitsPerSecond(it) } ?: "—", blue, Modifier.weight(1f))
                        BigStat("Upload", wan?.rate?.txBps?.let { Format.bitsPerSecond(it) } ?: "—", orange, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                    KeyValue("Ping (${vm.settings.value.pingTarget})", st.pingMs?.let { "%.1f ms".format(it) } ?: if (st.internetUp == false) "no reply" else "—")
                    st.lossPercent?.let { KeyValue("Packet loss (2 min)", "$it %") }
                    KeyValue("WAN port", st.wan?.let { w -> w + (wan?.link?.rateBps?.let { " · ${Format.bitsPerSecond(it.toDouble()).replace(".00", "")} link" } ?: "") } ?: "not found — set it in Settings")
                    st.wanIp?.let { KeyValue("WAN IP", it + if (com.aicodeplace.routermon.core.RouterOs.isPrivateIpv4(it)) " (private)" else "") }
                    st.publicIp?.takeIf { it != st.wanIp }?.let { KeyValue("Public IP", it) }
                    st.gateway?.let { KeyValue("Gateway", it) }
                    wan?.let { KeyValue("Since boot", "↓ ${Format.bytes(it.iface.rxBytes)}   ↑ ${Format.bytes(it.iface.txBytes)}") }
                }
            }

            item { WindowChips(window, onWindow) }

            // Traffic chart
            st.wan?.let { w ->
                item {
                    val rx = vm.history.rxOf(w).snapshot(since); val tx = vm.history.txOf(w).snapshot(since)
                    SectionCard("Internet traffic") {
                        LineChart(
                            listOf(ChartLine("Download", rx, blue), ChartLine("Upload", tx, orange)),
                            window, now, axisLabel = { Format.bitsShort(it) }, valueLabel = { Format.bitsPerSecond(it) }, minMax = 1e6,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth()) {
                            SmallStat("Peak ↓", Format.bitsPerSecond(rx.max().toDouble()), Modifier.weight(1f))
                            SmallStat("Avg ↓", Format.bitsPerSecond(rx.avg().toDouble()), Modifier.weight(1f))
                            SmallStat("Peak ↑", Format.bitsPerSecond(tx.max().toDouble()), Modifier.weight(1f))
                        }
                    }
                }
            }

            item {
                val p = vm.history.ping.snapshot(since)
                SectionCard("Ping to ${vm.settings.value.pingTarget}") {
                    if (p.size == 0) Text("Waiting for replies…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else {
                        LineChart(listOf(ChartLine("Ping", p, blue)), window, now, axisLabel = { "%.0f".format(it) }, valueLabel = { "%.1f ms".format(it) }, minMax = 20.0, height = 130)
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth()) {
                            SmallStat("Min", "%.1f ms".format(p.values.minOrNull() ?: 0f), Modifier.weight(1f))
                            SmallStat("Avg", "%.1f ms".format(p.avg()), Modifier.weight(1f))
                            SmallStat("Max", "%.1f ms".format(p.max()), Modifier.weight(1f))
                        }
                    }
                }
            }

            st.resource?.let { res ->
                item {
                    SectionCard("CPU and memory") {
                        LineChart(
                            listOf(ChartLine("CPU", vm.history.cpu.snapshot(since), blue), ChartLine("Memory", vm.history.memory.snapshot(since), orange)),
                            window, now, axisLabel = { "${it.toInt()}%" }, valueLabel = { "%.0f %%".format(it) }, fixedMax = 100.0, height = 130,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth()) {
                            SmallStat("CPU", "${res.cpuLoad} %", Modifier.weight(1f))
                            SmallStat("Memory", "%.0f %%".format(res.memoryUsedPercent), Modifier.weight(1f))
                            SmallStat("Free RAM", Format.bytes(res.freeMemory), Modifier.weight(1f))
                        }
                    }
                }
            }

            st.temperature?.let { t ->
                item {
                    SectionCard("Temperature", trailing = { Text("%.0f °C".format(t.value), style = MaterialTheme.typography.titleMedium) }) {
                        LineChart(listOf(ChartLine("Temperature", vm.history.temperature.snapshot(since), blue)), window, now,
                            axisLabel = { "${it.toInt()}°" }, valueLabel = { "%.0f °C".format(it) }, minMax = 60.0, height = 110)
                    }
                }
            }

            item {
                SectionCard("At a glance") {
                    Row(Modifier.fillMaxWidth()) {
                        SmallStat("Devices online", st.devices.count { it.active }.toString(), Modifier.weight(1f))
                        SmallStat("Wi-Fi clients", st.devices.count { it.wifi != null }.toString(), Modifier.weight(1f))
                        SmallStat("Connections", st.connections?.toString() ?: "—", Modifier.weight(1f))
                    }
                }
            }

            item {
                SectionCard("Speed test") {
                    Text(
                        "Tests from this phone to Cloudflare. Watch the internet traffic chart while it runs: the router sees the real line speed even if this phone's Wi-Fi is the slower part.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    if (speed.running) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("${speed.phase}… " + if (speed.phase != "Latency") "%.1f Mbps".format(speed.liveMbps) else "")
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    if (speed.downMbps != null || speed.latencyMs != null) {
                        Row(Modifier.fillMaxWidth()) {
                            SmallStat("Latency", speed.latencyMs?.let { "%.0f ms".format(it) } ?: "—", Modifier.weight(1f))
                            SmallStat("Download", speed.downMbps?.let { "%.1f Mbps".format(it) } ?: "—", Modifier.weight(1f))
                            SmallStat("Upload", speed.upMbps?.let { "%.1f Mbps".format(it) } ?: "—", Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    speed.error?.let { Text(it, color = MaterialTheme.colorScheme.error); Spacer(Modifier.height(8.dp)) }
                    Button(onClick = { vm.runSpeedTest() }, enabled = !speed.running) { Text(if (speed.downMbps == null) "Run speed test" else "Run again") }
                }
            }
        }
    }
}

@Composable
fun BigStat(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(value, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun SmallStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

package com.aicodeplace.routermon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.routermon.Conn
import com.aicodeplace.routermon.RouterViewModel
import com.aicodeplace.routermon.core.Conns
import com.aicodeplace.routermon.core.DestSummary
import com.aicodeplace.routermon.core.DeviceTraffic
import com.aicodeplace.routermon.core.Format
import com.aicodeplace.routermon.core.IncomingSummary

@Composable
fun ConnectionsTab(vm: RouterViewModel, pad: PaddingValues) {
    DisposableEffect(Unit) {
        vm.setConnectionsVisible(true)
        onDispose { vm.setConnectionsVisible(false) }
    }
    val st by vm.state.collectAsState()
    val cs by vm.conns.collectAsState()
    vm.namesVersion.collectAsState().value   // redraw when new host names arrive
    var view by rememberSaveable { mutableStateOf(0) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (st.conn != Conn.Connected) item { ConnectionBanner(st) {} }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(view == 0, { view = 0 }, label = { Text("Outgoing (${cs.outgoing.size})") })
                FilterChip(view == 1, { view = 1 }, label = { Text("Incoming (${cs.incoming.sumOf { it.connections }})") })
                FilterChip(view == 2, { view = 2 }, label = { Text("Router") })
            }
        }
        item {
            Text(
                if (!cs.loaded) "Reading the connection table…"
                else "${cs.total} connections · ${cs.tcp} TCP · ${cs.udp} UDP · ${cs.local} inside the home network",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!cs.loaded && st.conn == Conn.Connected) item { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }

        when (view) {
            0 -> {
                if (cs.loaded && cs.outgoing.isEmpty()) item { Hint("No device is talking to the internet right now.") }
                items(cs.outgoing, key = { "o" + it.ip }) { d ->
                    DeviceTrafficCard(vm, d, vm.deviceName(d.ip), open == d.ip) { open = if (open == d.ip) null else d.ip }
                }
            }
            1 -> {
                item {
                    Hint("Connections opened from the internet towards your network: port forwards, VPN, or services on the router. Your devices' own traffic coming back in is part of Outgoing, not here.")
                }
                if (cs.loaded && cs.incoming.isEmpty()) item { Hint("Nothing is coming in from the internet right now.") }
                items(cs.incoming, key = { "i" + it.from + it.to + it.protocol }) { i -> IncomingRow(vm, i) }
            }
            else -> {
                item { Hint("Connections the router itself makes: DNS, time sync, updates, MikroTik cloud, VPN.") }
                cs.router.forEach { d -> items(d.destinations, key = { "r" + it.ip + it.port + it.protocol }) { DestRow(vm, it) } }
            }
        }
        item {
            Spacer(Modifier.height(4.dp))
            Hint("Names come from the router's DNS cache (what your devices looked up) or a reverse lookup. Speeds are what each connection uses right now.")
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DeviceTrafficCard(vm: RouterViewModel, d: DeviceTraffic, name: String, expanded: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val blue = ChartColors.first(); val orange = ChartColors.second()
    var showAll by rememberSaveable(d.ip) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainer).clickable(onClick = onClick).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    (if (name != d.ip) d.ip + " · " else "") + "${d.connections} connection" + (if (d.connections == 1) "" else "s") +
                        " · ${d.destinations.size} destination" + (if (d.destinations.size == 1) "" else "s"),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("↓ " + Format.bitsPerSecond(d.downBps), style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                Text("↑ " + Format.bitsPerSecond(d.upBps), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
        }
        // Top destinations at a glance.
        if (!expanded) {
            Spacer(Modifier.height(8.dp))
            Text(
                d.destinations.take(3).joinToString(" · ") { label(vm, it.ip).first },
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        } else {
            Spacer(Modifier.height(10.dp))
            Row {
                LegendDot(blue, "Download ${Format.bytes(d.downBytes)}"); Spacer(Modifier.width(16.dp)); LegendDot(orange, "Upload ${Format.bytes(d.upBytes)}")
            }
            Spacer(Modifier.height(6.dp))
            val list = if (showAll) d.destinations else d.destinations.take(25)
            list.forEach { HorizontalDivider(color = cs.outlineVariant); DestRow(vm, it, inCard = true) }
            if (d.destinations.size > list.size) TextButton(onClick = { showAll = true }) { Text("Show all ${d.destinations.size}") }
        }
    }
}

@Composable
private fun LegendDot(color: androidx.compose.ui.graphics.Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(color))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Host name (or IP) and a second line with the company and address. */
private fun label(vm: RouterViewModel, ip: String): Pair<String, String?> {
    val host = vm.hostNames[ip]?.ifBlank { null }
    val org = Conns.organization(host)
    return if (host == null) ip to null else host to listOfNotNull(org, ip).joinToString(" · ")
}

@Composable
private fun DestRow(vm: RouterViewModel, d: DestSummary, inCard: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val (title, sub) = label(vm, d.ip)
    val mod = if (inCard) Modifier.fillMaxWidth().padding(vertical = 8.dp)
    else Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainer).padding(12.dp)
    Row(mod, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(Conns.service(d.protocol, d.port), sub, if (d.connections > 1) "×${d.connections}" else null).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text("↓ " + if (d.downBps >= 1000) Format.bitsPerSecond(d.downBps) else Format.bytes(d.downBytes),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
            Text("↑ " + if (d.upBps >= 1000) Format.bitsPerSecond(d.upBps) else Format.bytes(d.upBytes),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun IncomingRow(vm: RouterViewModel, i: IncomingSummary) {
    val cs = MaterialTheme.colorScheme
    val (title, sub) = label(vm, i.from)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainer).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("From $title", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            }
            Text("↓ " + Format.bytes(i.inBytes) + "\n↑ " + Format.bytes(i.outBytes), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        val target = i.forwardedTo?.let { f -> "forwarded to ${vm.deviceName(f.ip)} (${f})" } ?: "to the router"
        Text(
            "${Conns.service(i.protocol, i.to.port)} on port ${i.to.port ?: "-"} · $target" + if (i.connections > 1) " · ×${i.connections}" else "",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurface,
        )
    }
}

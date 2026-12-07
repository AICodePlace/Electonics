package com.aicodeplace.routermon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicodeplace.routermon.Conn
import com.aicodeplace.routermon.ConnState
import com.aicodeplace.routermon.RouterViewModel
import com.aicodeplace.routermon.core.Connection
import com.aicodeplace.routermon.core.Conns
import com.aicodeplace.routermon.core.DestSummary
import com.aicodeplace.routermon.core.DeviceTraffic
import com.aicodeplace.routermon.core.Format
import com.aicodeplace.routermon.core.IncomingSummary
import com.aicodeplace.routermon.core.SiteTraffic
import com.aicodeplace.routermon.core.Sticky

private val VIEWS = listOf("Now", "By device", "Sites", "Incoming", "Router")

/** Below this (bits/s each way) a connection counts as idle. */
private const val ACTIVE_BPS = 1000.0

private fun Connection.active() = (replBps ?: 0.0) >= ACTIVE_BPS || (origBps ?: 0.0) >= ACTIVE_BPS
private fun DestSummary.active() = downBps >= ACTIVE_BPS || upBps >= ACTIVE_BPS

/** Everything one screen of the Traffic tab shows, already in its steady row order. */
private sealed interface Row {
    val key: String
    data class Live(override val key: String, val c: Connection, val incoming: Boolean, val ended: Boolean) : Row
    data class DeviceHeader(override val key: String, val d: DeviceTraffic, val collapsed: Boolean, val shown: Int, val ended: Boolean) : Row
    data class Dest(override val key: String, val d: DestSummary, val ended: Boolean) : Row
    data class Site(override val key: String, val s: SiteTraffic, val ended: Boolean) : Row
    data class In(override val key: String, val i: IncomingSummary, val ended: Boolean) : Row
}

@Composable
fun ConnectionsTab(vm: RouterViewModel, pad: PaddingValues) {
    DisposableEffect(Unit) {
        vm.setConnectionsVisible(true)
        onDispose { vm.setConnectionsVisible(false) }
    }
    val st by vm.state.collectAsState()
    val cs by vm.conns.collectAsState()
    val paused by vm.connsPaused.collectAsState()
    val names by vm.namesVersion.collectAsState()
    var view by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var activeNow by rememberSaveable { mutableStateOf(true) }      // "Now" starts with active connections only
    var activeOther by rememberSaveable { mutableStateOf(false) }
    val activeOnly = if (view == 0) activeNow else activeOther
    var collapsed by rememberSaveable { mutableStateOf(setOf<String>()) }
    var resortTick by remember { mutableIntStateOf(0) }

    // Rows are rebuilt only when new data arrives (or a filter changes), never just because you tap something.
    val rows: List<Row> = remember(cs.updatedAt, view, query, activeOnly, collapsed, resortTick, names) {
        buildRows(vm, cs, view, activeOnly, collapsed, query.trim().lowercase())
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (st.conn != Conn.Connected) item(key = "banner") { ConnectionBanner(st) {} }
        item(key = "views") {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VIEWS.forEachIndexed { i, name -> FilterChip(view == i, { view = i }, label = { Text(name) }) }
            }
        }
        item(key = "search") {
            OutlinedTextField(
                query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search device, site, IP or service") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("Clear") } },
            )
        }
        item(key = "controls") {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(paused, { vm.setConnectionsPaused(!paused) },
                    label = { Text(if (paused) "Paused" else "Pause") },
                    leadingIcon = { if (paused) Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp)) })
                FilterChip(false, { vm.sticky.resortAll(); resortTick++; vm.setConnectionsPaused(false) },
                    label = { Text("Re-sort by speed") }, leadingIcon = { Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp)) })
                if (view <= 2) FilterChip(activeOnly, { if (view == 0) activeNow = !activeNow else activeOther = !activeOther },
                    label = { Text("Only active now") })
            }
        }
        item(key = "summary") {
            Text(
                when {
                    !cs.loaded -> "Reading the connection table…"
                    else -> "${cs.total} connections · ${cs.tcp} TCP · ${cs.udp} UDP · ${cs.local} inside the home network" +
                        if (paused) " · paused, tap Paused to continue" else ""
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!cs.loaded && st.conn == Conn.Connected) item(key = "loading") { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
        if (cs.loaded && rows.isEmpty()) item(key = "empty") {
            Hint(when {
                query.isNotBlank() -> "Nothing matches \"$query\"."
                view == 3 -> "Nothing is coming in from the internet right now."
                activeOnly -> "No connection is moving data right now. Turn off \"Only active now\" to see idle ones."
                else -> "No connections right now."
            })
        }

        items(rows, key = { it.key }) { r ->
            when (r) {
                is Row.Live -> LiveRow(vm, r)
                is Row.DeviceHeader -> DeviceHeaderRow(vm, r) {
                    collapsed = if (r.d.ip in collapsed) collapsed - r.d.ip else collapsed + r.d.ip
                }
                is Row.Dest -> DestRow(vm, r.d, r.ended, indent = view == 1)
                is Row.Site -> SiteRow(vm, r)
                is Row.In -> IncomingRow(vm, r.i, r.ended)
            }
        }
        item(key = "help") {
            Spacer(Modifier.height(4.dp))
            Hint(
                when (view) {
                    3 -> "Connections opened from the internet towards your network: port forwards, VPN, or services on the router. Your devices' own traffic coming back in is part of the other views."
                    4 -> "Connections the router itself makes: DNS, time sync, updates, MikroTik cloud, VPN."
                    else -> "Rows keep their place while the numbers update; new ones are added at the bottom and closed ones fade out. " +
                        "Tap \"Re-sort by speed\" to put the busiest on top. Names come from the router's DNS cache or a reverse lookup."
                }
            )
        }
    }
}

private fun buildRows(
    vm: RouterViewModel,
    cs: ConnState,
    view: Int,
    activeOnly: Boolean,
    collapsed: Set<String>,
    q: String,
): List<Row> {
    fun matches(text: Array<out String?>): Boolean = q.isEmpty() || text.any { it?.lowercase()?.contains(q) == true }
    fun hostOf(ip: String) = vm.hostNames[ip]?.ifBlank { null }
    fun destText(ip: String, port: Int?, proto: String): Array<String?> =
        arrayOf(ip, hostOf(ip), Conns.organization(hostOf(ip)), Conns.service(proto, port))
    val now = cs.updatedAt
    val st = vm.sticky
    val id = "$view|$q|$activeOnly"
    fun dev(ip: String) = vm.deviceName(ip)
    return when (view) {
        0 -> {
            val list = (cs.outConns.map { it to false } + cs.inConns.map { it to true })
                .filter { (c, _) -> !activeOnly || c.active() }
                .filter { (c, _) -> matches(arrayOf(dev(c.src.ip), c.src.ip, *destText(c.dst.ip, c.dst.port, c.protocol))) }
            st.update(id, now, list) { it.first.key }.map { Row.Live("l:" + it.key, it.item.first, it.item.second, it.ended) }
        }
        1 -> {
            val devices = cs.outgoing.mapNotNull { d ->
                val nameHit = matches(arrayOf(dev(d.ip), d.ip))
                val dests = d.destinations.filter { (!activeOnly || it.active()) && (nameHit || matches(destText(it.ip, it.port, it.protocol))) }
                if (dests.isEmpty()) null else d.copy(destinations = dests)
            }
            val out = ArrayList<Row>()
            for (s in st.update(id, now, devices) { it.ip }) {
                val d = s.item
                val dests = st.update("$id|${d.ip}", now, if (s.ended) emptyList() else d.destinations) { "${it.protocol} ${it.ip} ${it.port}" }
                val isCollapsed = d.ip in collapsed
                out += Row.DeviceHeader("h:" + d.ip, d, isCollapsed, dests.size, s.ended)
                if (!isCollapsed) dests.forEach { out += Row.Dest("d:${d.ip}:${it.key}", it.item, it.ended || s.ended) }
            }
            out
        }
        2 -> {
            val sites = cs.sites.filter { s ->
                (!activeOnly || s.downBps >= ACTIVE_BPS || s.upBps >= ACTIVE_BPS) &&
                    matches(arrayOf(s.ip, vm.hostNames[s.ip], Conns.organization(vm.hostNames[s.ip]), *s.devices.map { dev(it) }.toTypedArray()))
            }
            st.update(id, now, sites) { it.ip }.map { Row.Site("s:" + it.key, it.item, it.ended) }
        }
        3 -> {
            val inc = cs.incoming.filter { matches(arrayOf(it.from, vm.hostNames[it.from], it.forwardedTo?.ip?.let { ip -> dev(ip) }, Conns.service(it.protocol, it.to.port))) }
            st.update(id, now, inc) { "${it.protocol} ${it.from} ${it.to.port}" }.map { Row.In("i:" + it.key, it.item, it.ended) }
        }
        else -> {
            val dests = cs.router.flatMap { it.destinations }.filter { matches(destText(it.ip, it.port, it.protocol)) }
            st.update(id, now, dests) { "${it.protocol} ${it.ip} ${it.port}" }.map { Row.Dest("r:" + it.key, it.item, it.ended) }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Host name (or IP) and a second line with the company and address. */
private fun label(vm: RouterViewModel, ip: String): Pair<String, String?> {
    val host = vm.hostNames[ip]?.ifBlank { null }
    val org = Conns.organization(host)
    return if (host == null) ip to null else host to listOfNotNull(org, ip).joinToString(" · ")
}

@Composable
private fun Rates(down: Double, up: Double, downBytes: Long? = null, upBytes: Long? = null) {
    val cs = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.End) {
        Text("↓ " + if (downBytes == null || down >= ACTIVE_BPS) Format.bitsPerSecond(down) else Format.bytes(downBytes),
            style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
        Text("↑ " + if (upBytes == null || up >= ACTIVE_BPS) Format.bitsPerSecond(up) else Format.bytes(upBytes),
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}

private fun Modifier.card(ended: Boolean) = this.alpha(if (ended) 0.45f else 1f)

@Composable
private fun LiveRow(vm: RouterViewModel, r: Row.Live) {
    val cs = MaterialTheme.colorScheme
    val c = r.c
    val remoteIp = if (r.incoming) c.src.ip else c.dst.ip
    val (host, sub) = label(vm, remoteIp)
    Row(
        Modifier.fillMaxWidth().card(r.ended).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainer).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (r.incoming) "$host → ${c.replySrc?.let { vm.deviceName(it.ip) } ?: "router"}" else "${vm.deviceName(c.src.ip)} → $host",
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                    if (r.incoming) "incoming" else null,
                    Conns.service(c.protocol, c.dst.port),
                    sub,
                    c.tcpState.ifBlank { null }?.replace('-', ' '),
                    if (r.ended) "closed" else null,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        // For an outgoing connection "repl" is what comes down to the device.
        if (r.incoming) Rates(c.origBps ?: 0.0, c.replBps ?: 0.0, c.origBytes, c.replBytes)
        else Rates(c.replBps ?: 0.0, c.origBps ?: 0.0, c.replBytes, c.origBytes)
    }
}

@Composable
private fun DeviceHeaderRow(vm: RouterViewModel, r: Row.DeviceHeader, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val d = r.d
    val name = vm.deviceName(d.ip)
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).card(r.ended).clip(RoundedCornerShape(14.dp))
            .background(cs.surfaceContainerHigh).clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (r.collapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown, if (r.collapsed) "Expand" else "Collapse")
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                (if (name != d.ip) d.ip + " · " else "") + "${d.connections} connection" + (if (d.connections == 1) "" else "s") +
                    " · ${r.shown} destination" + (if (r.shown == 1) "" else "s") + if (r.ended) " · gone" else "",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            )
        }
        Rates(d.downBps, d.upBps)
    }
}

@Composable
private fun DestRow(vm: RouterViewModel, d: DestSummary, ended: Boolean, indent: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val (title, sub) = label(vm, d.ip)
    Row(
        Modifier.fillMaxWidth().padding(start = if (indent) 20.dp else 0.dp).card(ended).clip(RoundedCornerShape(12.dp))
            .background(cs.surfaceContainer).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(Conns.service(d.protocol, d.port), sub, if (d.connections > 1) "×${d.connections}" else null, if (ended) "closed" else null).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Rates(d.downBps, d.upBps, d.downBytes, d.upBytes)
    }
}

@Composable
private fun SiteRow(vm: RouterViewModel, r: Row.Site) {
    val cs = MaterialTheme.colorScheme
    val s = r.s
    val (title, sub) = label(vm, s.ip)
    Row(
        Modifier.fillMaxWidth().card(r.ended).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainer).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(s.ports.joinToString(", ") { (p, port) -> Conns.service(p, port) }, sub).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Used by " + s.devices.joinToString(", ") { vm.deviceName(it) } + if (r.ended) " · closed" else "",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Rates(s.downBps, s.upBps, s.downBytes, s.upBytes)
    }
}

@Composable
private fun IncomingRow(vm: RouterViewModel, i: IncomingSummary, ended: Boolean) {
    val cs = MaterialTheme.colorScheme
    val (title, sub) = label(vm, i.from)
    Column(Modifier.fillMaxWidth().card(ended).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainer).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("From $title", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            }
            Rates(i.inBps, 0.0, i.inBytes, i.outBytes)
        }
        Spacer(Modifier.height(4.dp))
        val target = i.forwardedTo?.let { f -> "forwarded to ${vm.deviceName(f.ip)} ($f)" } ?: "to the router"
        Text(
            "${Conns.service(i.protocol, i.to.port)} on port ${i.to.port ?: "-"} · $target" +
                (if (i.connections > 1) " · ×${i.connections}" else "") + if (ended) " · closed" else "",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurface,
        )
    }
}

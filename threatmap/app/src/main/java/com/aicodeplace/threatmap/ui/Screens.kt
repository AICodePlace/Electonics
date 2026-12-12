package com.aicodeplace.threatmap.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicodeplace.threatmap.ConnState
import com.aicodeplace.threatmap.ThreatViewModel
import com.aicodeplace.threatmap.core.AttackEvent
import com.aicodeplace.threatmap.core.FeedInfo
import com.aicodeplace.threatmap.core.flagEmoji
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

enum class Tab(val label: String) { Map("Map"), Live("Live"), Stats("Stats"), Feeds("Feeds"), Settings("Settings") }

@Composable
fun ThreatMapApp(vm: ThreatViewModel, startTab: Tab? = null) {
    var tab by rememberSaveable { mutableStateOf(startTab ?: if (vm.conn == ConnState.NotConfigured) Tab.Settings else Tab.Map) }
    var selected by remember { mutableStateOf<AttackEvent?>(null) }
    Scaffold(
        containerColor = Palette.Background,
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0B111D)) {
                for (t in Tab.entries) {
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t }, label = { Text(t.label) },
                        icon = {
                            Icon(
                                when (t) {
                                    Tab.Map -> Icons.Filled.Place
                                    Tab.Live -> Icons.AutoMirrored.Filled.List
                                    Tab.Stats -> Icons.Filled.Info
                                    Tab.Feeds -> Icons.Filled.Menu
                                    Tab.Settings -> Icons.Filled.Settings
                                },
                                contentDescription = t.label,
                            )
                        },
                    )
                }
            }
        },
    ) { inner ->
        Box(Modifier.padding(inner).fillMaxSize()) {
            when (tab) {
                Tab.Map -> MapScreen(vm) { selected = it }
                Tab.Live -> LiveScreen(vm) { selected = it }
                Tab.Stats -> StatsScreen(vm)
                Tab.Feeds -> FeedsScreen(vm)
                Tab.Settings -> SettingsScreen(vm) { tab = Tab.Map }
            }
        }
    }
    selected?.let { EventDialog(vm, it) { selected = null } }
}

// ---------------------------------------------------------------------- Live

@Composable
private fun LiveScreen(vm: ThreatViewModel, onEvent: (AttackEvent) -> Unit) {
    @Suppress("UNUSED_VARIABLE") val t = vm.tick
    val filter = vm.settings.filter
    val list = vm.events.filter { filter.accepts(it) }
    Column(Modifier.fillMaxSize()) {
        Header("Live events", "${list.size} shown · newest first") { StatusDot(vm.conn) }
        if (list.isEmpty()) {
            Text(
                if (vm.conn == ConnState.Connected) "Waiting for events…" else "Not connected.",
                color = Palette.Dim, modifier = Modifier.padding(16.dp),
            )
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 12.dp)) {
            items(list, key = { it.id }) { e -> EventRow(vm, e) { onEvent(e) } }
        }
    }
}

@Composable
private fun EventRow(vm: ThreatViewModel, e: AttackEvent, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).background(Palette.category(e.category), CircleShape))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${e.ip}${e.port?.let { ":$it" } ?: ""}", fontFamily = FontFamily.Monospace, fontSize = 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (e.fresh) FreshBadge()
                Text("  ${categoryLabel(vm, e.category)}", fontSize = 12.sp, color = Palette.category(e.category), maxLines = 1)
            }
            Text(
                "${flagEmoji(e.src.cc)} ${e.src.label} → ${e.dst.city}  ·  ${e.feedName}",
                fontSize = 12.sp, color = Palette.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(time(e.ts), fontSize = 11.sp, color = Palette.Dim)
    }
}

// ---------------------------------------------------------------------- Stats

@Composable
private fun StatsScreen(vm: ThreatViewModel) {
    @Suppress("UNUSED_VARIABLE") val t = vm.tick
    val s = vm.stats
    val now = System.currentTimeMillis()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("Statistics", "On this phone: last minute · Server: everything the feeds list") {}
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BigNumber("events / min", "${vm.counter.perWindow(now)}", Modifier.weight(1f))
                BigNumber("received", compact(vm.counter.total), Modifier.weight(1f))
                BigNumber("new in feeds", compact(vm.counter.fresh), Modifier.weight(1f))
            }
            if (s != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigNumber("feed entries", compact(s.indicators), Modifier.weight(1f))
                    BigNumber("unique IPs", compact(s.uniqueIps), Modifier.weight(1f))
                    BigNumber("feeds online", "${s.feedsOk}/${s.feedsEnabled}", Modifier.weight(1f))
                }
            }
            Card("Attack types, last minute (this phone)") {
                Bars(vm.counter.byCategory(now).map { categoryLabel(vm, it.key) to it.count }, colors = vm.counter.byCategory(now).map { Palette.category(it.key) })
            }
            Card("Top attacking countries, last minute") {
                Bars(vm.counter.topCountries(now, 8).map { "${flagEmoji(it.key)} ${countryName(it.key)}" to it.count })
            }
            if (s != null) {
                Card("Top source countries, all feeds") {
                    Bars(s.datasetTopCountries.take(10).map { "${flagEmoji(it.key)} ${countryName(it.key)}" to it.count })
                }
                Card("Feed entries by attack type") {
                    Bars(s.datasetByCategory.map { categoryLabel(vm, it.key) to it.count }, colors = s.datasetByCategory.map { Palette.category(it.key) })
                }
                if (s.topPorts.isNotEmpty()) {
                    Card("Most attacked ports today (SANS ISC DShield sensors)") {
                        Bars(s.topPorts.map { "${it.port}${if (it.name.isNotEmpty()) " ${it.name}" else ""}" to it.records })
                    }
                }
                Text(
                    "GeoIP: ${s.geoip ?: "loading"}. ${vm.geoAttribution}",
                    fontSize = 11.sp, color = Palette.Dim,
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun BigNumber(label: String, value: String, modifier: Modifier) {
    Panel(modifier) {
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, fontSize = 11.sp, color = Palette.Dim, maxLines = 1)
    }
}

@Composable
private fun Card(title: String, content: @Composable () -> Unit) {
    Panel(Modifier.fillMaxWidth()) {
        Text(title.uppercase(Locale.ROOT), fontSize = 11.sp, color = Palette.Dim, letterSpacing = 0.8.sp)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun Bars(rows: List<Pair<String, Long>>, colors: List<Color> = emptyList()) {
    if (rows.isEmpty()) {
        Text("No data yet.", fontSize = 12.sp, color = Palette.Dim)
        return
    }
    val max = rows.maxOf { it.second }.coerceAtLeast(1)
    rows.forEachIndexed { i, (label, n) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.42f))
            Box(Modifier.weight(0.4f).height(8.dp).background(Palette.Line, RoundedCornerShape(4.dp))) {
                Box(
                    Modifier.fillMaxHeight().fillMaxWidth(n.toFloat() / max)
                        .background(colors.getOrNull(i) ?: Color(0xFF4DABFF), RoundedCornerShape(4.dp)),
                )
            }
            Text("%,d".format(n), fontSize = 11.sp, color = Palette.Dim, modifier = Modifier.weight(0.18f).padding(start = 8.dp), maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------------- Feeds

@Composable
private fun FeedsScreen(vm: ThreatViewModel) {
    LaunchedEffect(Unit) { vm.refreshFeeds() }
    val uri = LocalUriHandler.current
    val feeds = vm.feeds.sortedWith(compareBy<FeedInfo> { !it.enabled }.thenByDescending { it.count })
    Column(Modifier.fillMaxSize()) {
        Header("Feeds", "${feeds.count { it.status == "ok" }} online · ${feeds.count { it.enabled }} turned on · ${feeds.size} known") {
            IconButton(onClick = { vm.refreshFeeds() }) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        if (feeds.isEmpty()) Text("Connect to a server to see its feeds.", color = Palette.Dim, modifier = Modifier.padding(16.dp))
        LazyColumn(contentPadding = PaddingValues(bottom = 12.dp)) {
            items(feeds, key = { it.id }) { f ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = f.homepage.isNotEmpty()) { uri.openUri(f.homepage) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Box(Modifier.padding(top = 5.dp).size(9.dp).background(feedColor(f.status), CircleShape))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(f.name, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (f.enabled) Text("%,d".format(f.count), fontSize = 13.sp, color = Palette.Dim)
                        }
                        Text(f.description, fontSize = 12.sp, color = Palette.Dim)
                        val line = when {
                            !f.enabled -> f.disabledReason.ifEmpty { "Turned off" }.replaceFirstChar { it.uppercase() }
                            f.lastError.isNotEmpty() -> "Error: ${f.lastError}"
                            f.lastOk != null -> "${categoryLabel(vm, f.category)} · updated ${time(f.lastOk ?: 0)} · ${f.lastNew} new · every ${interval(f.intervalMin)}"
                            else -> "Loading…"
                        }
                        Text(line, fontSize = 11.sp, color = if (f.lastError.isNotEmpty()) Palette.Bad else Palette.category(f.category))
                    }
                }
                HorizontalDivider(color = Palette.Line)
            }
        }
    }
}

private fun feedColor(status: String) = when (status) {
    "ok" -> Palette.Ok
    "loading", "stale" -> Palette.Warn
    "error" -> Palette.Bad
    else -> Palette.Dim
}

private fun interval(min: Double) = if (min >= 60) "${(min / 60).roundToInt()} h" else "${min.roundToInt()} min"

// ---------------------------------------------------------------------- Settings

@Composable
private fun SettingsScreen(vm: ThreatViewModel, onSaved: () -> Unit) {
    val s = vm.settings
    var url by rememberSaveable { mutableStateOf(s.serverUrl) }
    var token by rememberSaveable { mutableStateOf(s.token) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("Settings", "Connection: ${vm.conn.name}") { StatusDot(vm.conn) }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = url, onValueChange = { url = it; result = null }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text("Server address") }, placeholder = { Text("192.168.1.20:8080") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            OutlinedTextField(
                value = token, onValueChange = { token = it; result = null }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text("Token (if the server has TM_TOKEN set)") }, visualTransformation = PasswordVisualTransformation(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !testing, onClick = {
                    testing = true
                    scope.launch { result = vm.testConnection(url, token); testing = false }
                }) { Text(if (testing) "Testing…" else "Test") }
                Button(onClick = {
                    vm.update(vm.settings.copy(serverUrl = url.trim(), token = token.trim()))
                    onSaved()
                }) { Text("Save and connect") }
            }
            result?.let { (ok, msg) -> Text(msg, color = if (ok) Palette.Ok else Palette.Bad, fontSize = 13.sp) }
            if (vm.conn != ConnState.Connected && vm.connError.isNotEmpty()) Text(vm.connError, color = Palette.Dim, fontSize = 12.sp)

            HorizontalDivider(color = Palette.Line)
            Text("Map", fontWeight = FontWeight.Bold)
            Text("Arcs on screen at most: ${s.maxArcs}", fontSize = 13.sp)
            Slider(value = s.maxArcs.toFloat(), valueRange = 20f..300f, steps = 13, onValueChange = {
                vm.update(s.copy(maxArcs = it.roundToInt()))
            })
            Text("Flight time: %.1f s".format(s.flightSeconds), fontSize = 13.sp)
            Slider(value = s.flightSeconds, valueRange = 0.6f..4f, onValueChange = {
                vm.update(s.copy(flightSeconds = (it * 10).roundToInt() / 10f))
            })
            SwitchRow("Only show IPs new in their feed", "Hides entries the feeds already listed when the server last checked.", s.onlyFresh) {
                vm.update(s.copy(onlyFresh = it))
            }
            SwitchRow("Keep the screen on", "While the map is open.", s.keepScreenOn) { vm.update(s.copy(keepScreenOn = it)) }

            HorizontalDivider(color = Palette.Line)
            Text("About the data", fontWeight = FontWeight.Bold)
            Text(
                "Every dot is a real IP address from a public threat feed (SANS ISC DShield, abuse.ch, Blocklist.de, " +
                    "AbuseIPDB, Spamhaus and others): machines caught scanning, brute-forcing logins, attacking web " +
                    "sites, running botnets, phishing or spamming. Feeds are published every few minutes to hours, so " +
                    "the server replays them as a stream. Entries that just appeared in a feed are marked NEW.\n\n" +
                    "Public feeds name attackers but not their victims, so each arc ends at an estimated target: a major " +
                    "hosting hub. Phase 2 adds your own honeypots, which see both ends.\n\n" +
                    "Map: Natural Earth. ${vm.geoAttribution.ifEmpty { "IP geolocation: DB-IP.com (CC BY 4.0)." }}",
                fontSize = 12.sp, color = Palette.Dim,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp)
            Text(subtitle, fontSize = 12.sp, color = Palette.Dim)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

// ---------------------------------------------------------------------- shared

@Composable
private fun Header(title: String, subtitle: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, fontSize = 12.sp, color = Palette.Dim)
        }
        action()
    }
}

@Composable
private fun EventDialog(vm: ThreatViewModel, e: AttackEvent, onDismiss: () -> Unit) {
    val uri = LocalUriHandler.current
    val feed = vm.feeds.firstOrNull { it.id == e.feed }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(Palette.category(e.category), CircleShape))
                Spacer(Modifier.width(10.dp))
                Text(categoryLabel(vm, e.category))
                if (e.fresh) FreshBadge()
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val port = e.port?.let { p -> ":$p" + if (e.service.isNotEmpty()) " (${e.service})" else "" } ?: ""
                Field("IP address", e.ip + port)
                Field("From", "${flagEmoji(e.src.cc)} ${e.src.label}")
                Field("To", "${flagEmoji(e.dst.cc)} ${e.dst.label}" + if (e.dst.estimated) " (estimated)" else "")
                Field("What", e.detail.ifEmpty { "—" })
                Field("Feed", e.feedName)
                Field("Seen", time(e.ts) + if (e.fresh) " · new in the feed" else " · listed by the feed")
                vm.categories.firstOrNull { it.id == e.category }?.let {
                    Text(it.description, fontSize = 12.sp, color = Palette.Dim)
                }
            }
        },
        confirmButton = { TextButton(onClick = { uri.openUri("https://www.abuseipdb.com/check/${e.ip}") }) { Text("Look up IP") } },
        dismissButton = {
            Row {
                if (feed != null && feed.homepage.isNotEmpty()) TextButton(onClick = { uri.openUri(feed.homepage) }) { Text("Feed site") }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}

@Composable
private fun Field(label: String, value: String) {
    Column {
        Text(label, fontSize = 11.sp, color = Palette.Dim)
        Text(value, fontSize = 14.sp)
    }
}

private fun time(ms: Long): String = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(ms))

private fun countryName(cc: String): String =
    if (cc.length == 2) Locale("", cc).displayCountry.ifEmpty { cc } else cc

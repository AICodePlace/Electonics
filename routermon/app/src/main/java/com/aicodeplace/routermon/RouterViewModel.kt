package com.aicodeplace.routermon

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aicodeplace.routermon.core.Address
import com.aicodeplace.routermon.core.ApiException
import com.aicodeplace.routermon.core.DhcpClient
import com.aicodeplace.routermon.core.EthLink
import com.aicodeplace.routermon.core.HealthItem
import com.aicodeplace.routermon.core.Iface
import com.aicodeplace.routermon.core.Lease
import com.aicodeplace.routermon.core.LogEntry
import com.aicodeplace.routermon.core.PppoeClient
import com.aicodeplace.routermon.core.Rate
import com.aicodeplace.routermon.core.RateTracker
import com.aicodeplace.routermon.core.Resource
import com.aicodeplace.routermon.core.RouterClient
import com.aicodeplace.routermon.core.RouterOs
import com.aicodeplace.routermon.core.Series
import com.aicodeplace.routermon.core.SpeedTest
import com.aicodeplace.routermon.core.SystemInfo
import com.aicodeplace.routermon.core.WifiClient
import com.aicodeplace.routermon.core.ConnRateTracker
import com.aicodeplace.routermon.core.ConnSummary
import com.aicodeplace.routermon.core.sites
import com.aicodeplace.routermon.core.StickyList
import com.aicodeplace.routermon.core.Conns
import com.aicodeplace.routermon.core.DeviceTraffic
import com.aicodeplace.routermon.core.Direction
import com.aicodeplace.routermon.core.IncomingSummary
import com.aicodeplace.routermon.core.Subnets
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

enum class Conn { NotConfigured, Connecting, Connected, Error }

data class IfaceView(val iface: Iface, val rate: Rate?, val link: EthLink?, val addresses: List<String>)

data class Device(
    val name: String,
    val ip: String,
    val mac: String,
    val active: Boolean,
    val wifi: WifiClient?,
    val lastSeenSec: Long?,
)

data class UiState(
    val conn: Conn = Conn.NotConfigured,
    val error: String? = null,
    val info: SystemInfo? = null,
    val resource: Resource? = null,
    val ifaces: List<IfaceView> = emptyList(),
    val wan: String? = null,
    val wanIp: String? = null,
    val publicIp: String? = null,
    val gateway: String? = null,
    val pingMs: Double? = null,
    val lossPercent: Int? = null,
    val internetUp: Boolean? = null,
    val health: List<HealthItem> = emptyList(),
    val devices: List<Device> = emptyList(),
    val connections: Long? = null,
    /** Bumped on every poll so charts redraw. */
    val tick: Long = 0,
    val updatedAt: Long = 0,
) {
    val wanView: IfaceView? get() = ifaces.firstOrNull { it.iface.name == wan }
    val temperature: HealthItem? get() =
        health.firstOrNull { it.isTemperature && it.name.contains("cpu") } ?: health.firstOrNull { it.isTemperature }
}

data class SpeedTestState(
    val running: Boolean = false,
    val phase: String = "",
    val liveMbps: Double = 0.0,
    val latencyMs: Double? = null,
    val downMbps: Double? = null,
    val upMbps: Double? = null,
    val error: String? = null,
)

data class ConnState(
    val loaded: Boolean = false,
    val outgoing: List<DeviceTraffic> = emptyList(),
    val incoming: List<IncomingSummary> = emptyList(),
    val router: List<DeviceTraffic> = emptyList(),
    val sites: List<com.aicodeplace.routermon.core.SiteTraffic> = emptyList(),
    /** Every outgoing / incoming connection, busiest first. */
    val outConns: List<com.aicodeplace.routermon.core.Connection> = emptyList(),
    val inConns: List<com.aicodeplace.routermon.core.Connection> = emptyList(),
    val total: Int = 0,
    val local: Int = 0,
    val tcp: Int = 0,
    val udp: Int = 0,
    val updatedAt: Long = 0,
)

/** Named [StickyList]s, so each list and each device's sub-list keeps its own row order. */
class StickyStore {
    private val lists = HashMap<String, StickyList<Any>>()
    private var resortTick = 0

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> update(id: String, nowMs: Long, items: List<T>, key: (T) -> String): List<com.aicodeplace.routermon.core.Sticky<T>> {
        val l = lists.getOrPut(id) { StickyList<Any>(15_000) { key(it as T) } }
        return l.update(nowMs, items) as List<com.aicodeplace.routermon.core.Sticky<T>>
    }

    /** Next update of every list takes the current busiest-first order. */
    fun resortAll() { lists.values.forEach { it.resort() }; resortTick++ }
}

/** All graph data, kept while the app is open (about 2 hours at the default 2 s poll). */
class History(capacity: Int = 3600) {
    private val cap = capacity
    val rx = HashMap<String, Series>()
    val tx = HashMap<String, Series>()
    val cpu = Series(cap)
    val memory = Series(cap)
    val ping = Series(cap)
    val temperature = Series(cap)

    fun rxOf(name: String) = synchronized(this) { rx.getOrPut(name) { Series(cap) } }
    fun txOf(name: String) = synchronized(this) { tx.getOrPut(name) { Series(cap) } }

    fun clear() = synchronized(this) {
        rx.clear(); tx.clear(); cpu.clear(); memory.clear(); ping.clear(); temperature.clear()
    }
}

class RouterViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)

    private val _settings = MutableStateFlow(prefs.load())
    val settings: StateFlow<RouterSettings> = _settings
    val firstRun: Boolean = !prefs.hasSaved()

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    private val _speed = MutableStateFlow(SpeedTestState())
    val speed: StateFlow<SpeedTestState> = _speed

    private val _logs = MutableStateFlow<List<LogEntry>?>(null)
    val logs: StateFlow<List<LogEntry>?> = _logs

    private val _conns = MutableStateFlow(ConnState())
    val conns: StateFlow<ConnState> = _conns

    /** IP → host name: from the router's DNS cache first, else a reverse lookup ("" = none found). */
    val hostNames = ConcurrentHashMap<String, String>()
    private val _namesVersion = MutableStateFlow(0)
    val namesVersion: StateFlow<Int> = _namesVersion
    @Volatile private var connsVisible = false
    private val _connsPaused = MutableStateFlow(false)
    val connsPaused: StateFlow<Boolean> = _connsPaused
    fun setConnectionsPaused(p: Boolean) { _connsPaused.value = p; if (!p) lastConns = 0 }
    private var lastConns = 0L; private var lastDns = 0L
    private val connRates = ConnRateTracker()
    private var v6Addresses: List<Address> = emptyList()
    private val lookups = Semaphore(4)
    private val pendingLookups = ConcurrentHashMap.newKeySet<String>()

    /** Row order for the Traffic tab, kept here so it survives switching tabs. */
    val sticky = StickyStore()

    val history = History()
    private val rates = RateTracker()
    private val pingWindow = ArrayDeque<Boolean>()

    @Volatile private var client: RouterClient? = null
    private var job: Job? = null

    // Slower data, refreshed on its own schedule.
    private var lastPing = 0L; private var lastSlow = 0L; private var lastDevices = 0L; private var lastLinks = 0L; private var lastCloud = 0L
    private var addresses: List<Address> = emptyList()
    private var routes: List<Map<String, String>> = emptyList()
    private var dhcp: List<DhcpClient> = emptyList()
    private var pppoe: List<PppoeClient> = emptyList()
    private val links = HashMap<String, EthLink>()

    fun start() {
        if (job?.isActive == true) return
        job = viewModelScope.launch(Dispatchers.IO) { pollLoop() }
    }

    fun stop() {
        job?.cancel(); job = null
        client?.close(); client = null
    }

    fun saveSettings(s: RouterSettings) {
        val changedRouter = s.host != _settings.value.host || s.port != _settings.value.port || s.user != _settings.value.user || s.password != _settings.value.password
        prefs.save(s)
        _settings.value = s
        if (changedRouter) {
            history.clear(); rates.reset(); pingWindow.clear(); links.clear()
            hostNames.clear(); _conns.value = ConnState()
            _state.value = UiState()
        }
        lastPing = 0; lastSlow = 0; lastDevices = 0; lastLinks = 0; lastCloud = 0
        stop(); start()
    }

    /** Connects with [s] once, without saving, and says what was found. */
    suspend fun testConnection(s: RouterSettings): String = withContext(Dispatchers.IO) {
        try {
            RouterClient(s.host.trim(), s.port, s.user.trim(), s.password, 5000).use { c ->
                c.open()
                val i = c.systemInfo()
                "Connected to ${i.identity.ifBlank { "router" }} — ${i.model}, RouterOS ${i.version}"
            }
        } catch (e: Exception) { "Failed: ${describe(e, s)}" }
    }

    /** The Connections tab tells us when it is on screen; the (possibly big) connection table is read only then. */
    fun setConnectionsVisible(v: Boolean) {
        connsVisible = v
        if (v) lastConns = 0
    }

    /** Name for a LAN address: the DHCP lease name, else the IP. */
    fun deviceName(ip: String): String =
        _state.value.devices.firstOrNull { it.ip == ip }?.name ?: if (ip in routerIps()) "Router" else ip

    private fun routerIps(): Set<String> = (addresses + v6Addresses).map { it.ip }.toSet()

    private fun pollConnections(c: RouterClient, wan: String?, now: Long) {
        if (now - lastDns >= 30_000) {
            lastDns = now
            v6Addresses = c.ipv6Addresses()
            c.dnsNames().forEach { (ip, name) -> hostNames[ip] = name }
            _namesVersion.value++
        }
        val lan = Subnets((addresses + v6Addresses).filter { !it.disabled && it.iface != wan && !it.address.startsWith("fe80") }.map { it.address })
        val mine = routerIps()
        val all = connRates.update(now, c.connections())
        val byDir = all.groupBy { Conns.classify(it, lan, mine) }
        val out = ConnSummary.outgoing(byDir[Direction.Outgoing].orEmpty())
        val inc = ConnSummary.incoming(byDir[Direction.Incoming].orEmpty())
        _conns.value = ConnState(
            loaded = true, outgoing = out, incoming = inc,
            sites = ConnSummary.sites(byDir[Direction.Outgoing].orEmpty()),
            outConns = byDir[Direction.Outgoing].orEmpty().sortedByDescending { (it.replBps ?: 0.0) + (it.origBps ?: 0.0) },
            inConns = byDir[Direction.Incoming].orEmpty().sortedByDescending { (it.replBps ?: 0.0) + (it.origBps ?: 0.0) },
            router = ConnSummary.outgoing(byDir[Direction.Router].orEmpty()),
            total = all.size, local = byDir[Direction.Local].orEmpty().size,
            tcp = all.count { it.protocol == "tcp" }, udp = all.count { it.protocol == "udp" },
            updatedAt = now,
        )
        // Reverse-lookup the busiest destinations and sources that the DNS cache didn't name.
        val wanted = (out.flatMap { d -> d.destinations.take(25).map { it.ip } } + inc.take(30).map { it.from })
            .filter { !hostNames.containsKey(it) && pendingLookups.add(it) }.take(80)
        wanted.forEach { ip ->
            viewModelScope.launch(Dispatchers.IO) {
                lookups.withPermit {
                    val name = try { InetAddress.getByName(ip).canonicalHostName.takeIf { it != ip }.orEmpty() } catch (_: Exception) { "" }
                    hostNames.putIfAbsent(ip, name)
                    pendingLookups.remove(ip)
                    _namesVersion.value++
                }
            }
        }
    }

    fun loadLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            _logs.value = try { client?.logs() ?: emptyList() } catch (_: Exception) { emptyList() }
        }
    }

    private suspend fun pollLoop() {
        var failures = 0
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val s = _settings.value
            if (!s.isConfigured) { _state.update { it.copy(conn = Conn.NotConfigured) }; return }
            val started = System.currentTimeMillis()
            try {
                val c = client ?: connect(s)
                poll(c, s)
                failures = 0
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                client?.close(); client = null
                rates.reset()
                failures++
                _state.update { it.copy(conn = Conn.Error, error = describe(e, s), internetUp = null) }
                delay(minOf(30_000L, 3000L * failures))
                continue
            }
            val wait = s.intervalSec * 1000L - (System.currentTimeMillis() - started)
            if (wait > 0) delay(wait)
        }
    }

    private fun connect(s: RouterSettings): RouterClient {
        _state.update { it.copy(conn = if (it.conn == Conn.Connected) Conn.Connected else Conn.Connecting) }
        val c = RouterClient(s.host.trim(), s.port, s.user.trim(), s.password)
        c.open()
        val info = c.systemInfo()
        client = c
        _state.update { it.copy(info = info, error = null) }
        return c
    }

    private fun poll(c: RouterClient, s: RouterSettings) {
        val now = System.currentTimeMillis()
        val ifaces = c.interfaces()
        val readAt = System.currentTimeMillis()
        val res = c.resource()
        val rate = rates.update(readAt, ifaces.associate { it.name to (it.rxBytes to it.txBytes) })
        rate.forEach { (name, r) ->
            history.rxOf(name).add(readAt, r.rxBps.toFloat())
            history.txOf(name).add(readAt, r.txBps.toFloat())
        }
        history.cpu.add(readAt, res.cpuLoad.toFloat())
        history.memory.add(readAt, res.memoryUsedPercent.toFloat())

        var st = _state.value

        if (now - lastSlow >= 10_000) {
            lastSlow = now
            addresses = c.addresses()
            routes = c.routes()
            dhcp = c.dhcpClients()
            pppoe = c.pppoeClients()
            val health = c.health()
            st = st.copy(health = health, connections = c.connectionCount())
            st.copy(health = health).temperature?.let { history.temperature.add(now, it.value.toFloat()) }
        }
        val names = ifaces.map { it.name }.toSet()
        val wan = s.wanOverride.takeIf { it.isNotBlank() && it in names } ?: RouterOs.detectWan(routes, names, dhcp, pppoe)

        if (now - lastCloud >= 120_000) {
            lastCloud = now
            st = st.copy(publicIp = c.cloudPublicIp())
        }

        if (now - lastPing >= 5_000) {
            lastPing = now
            val p = c.ping(s.pingTarget.ifBlank { "1.1.1.1" })
            pingWindow.addLast(p.ok)
            while (pingWindow.size > 24) pingWindow.removeFirst()
            if (p.rttMs != null) history.ping.add(now, p.rttMs!!.toFloat())
            val loss = 100 * pingWindow.count { !it } / pingWindow.size
            st = st.copy(pingMs = p.rttMs, lossPercent = loss, internetUp = pingWindow.takeLast(3).any { it })
        }

        if (now - lastLinks >= 30_000) {
            lastLinks = now
            ifaces.filter { it.type == "ether" && it.running && !it.disabled }.take(16).forEach { i ->
                c.ethernetLink(i.name)?.let { links[i.name] = it }
            }
        }

        if (connsVisible && !_connsPaused.value && now - lastConns >= maxOf(3_000L, s.intervalSec * 1000L)) {
            lastConns = now
            pollConnections(c, wan, now)
        }

        if (now - lastDevices >= 15_000) {
            lastDevices = now
            st = st.copy(devices = devices(c.leases(), c.wifiClients()))
        }

        val byIface = addresses.filter { !it.disabled }.groupBy { it.iface }
        val wanIp = wan?.let { byIface[it]?.firstOrNull()?.ip }
            ?: dhcp.firstOrNull { it.iface == wan }?.address?.substringBefore('/')
        val gateway = dhcp.firstOrNull { it.iface == wan }?.gateway?.ifBlank { null }

        _state.value = st.copy(
            conn = Conn.Connected,
            error = null,
            resource = res,
            ifaces = ifaces.filter { !it.disabled }.map { IfaceView(it, rate[it.name], links[it.name], byIface[it.name].orEmpty().map { a -> a.address }) },
            wan = wan,
            wanIp = wanIp,
            gateway = gateway,
            tick = st.tick + 1,
            updatedAt = now,
        )
    }

    private fun devices(leases: List<Lease>, wifi: List<WifiClient>): List<Device> {
        val wifiByMac = wifi.associateBy { it.mac.uppercase() }
        val out = leases.map { l ->
            Device(l.displayName, l.address, l.mac, l.status == "bound", wifiByMac[l.mac.uppercase()], l.lastSeenSec)
        }.toMutableList()
        // Wi-Fi clients without a DHCP lease here (static IP, or the DHCP server is elsewhere).
        val known = out.map { it.mac.uppercase() }.toSet()
        wifi.filter { it.mac.uppercase() !in known }.forEach { w ->
            out += Device(w.mac, w.lastIp, w.mac, true, w, null)
        }
        return out.sortedWith(compareByDescending<Device> { it.active }.thenBy { ipKey(it.ip) })
    }

    private fun ipKey(ip: String): Long = ip.split('.').mapNotNull { it.toLongOrNull() }.let {
        if (it.size == 4) (it[0] shl 24) + (it[1] shl 16) + (it[2] shl 8) + it[3] else Long.MAX_VALUE
    }

    fun runSpeedTest() {
        if (_speed.value.running) return
        viewModelScope.launch(Dispatchers.IO) {
            val t = SpeedTest()
            var cancelled = false
            _speed.value = SpeedTestState(running = true, phase = "Latency")
            try {
                val lat = t.latency()
                _speed.update { it.copy(latencyMs = lat, phase = "Download") }
                val down = t.download(8.0, { m -> _speed.update { it.copy(liveMbps = m) } }) { cancelled }
                _speed.update { it.copy(downMbps = down, phase = "Upload", liveMbps = 0.0) }
                val up = t.upload(8.0, { m -> _speed.update { it.copy(liveMbps = m) } }) { cancelled }
                _speed.update { it.copy(upMbps = up, running = false, phase = "Done") }
            } catch (e: Exception) {
                cancelled = true
                _speed.update { it.copy(running = false, phase = "", error = e.message ?: "Speed test failed") }
            }
        }
    }

    private fun describe(e: Exception, s: RouterSettings): String = when (e) {
        is ApiException -> e.message ?: "Router error"
        is UnknownHostException -> "Unknown address \"${s.host}\""
        is ConnectException -> "No answer on ${s.host}:${s.port}. Is the API service enabled (IP → Services → api)?"
        is NoRouteToHostException -> "Can't reach ${s.host}. Are you on the home network?"
        is SocketTimeoutException -> "Timed out talking to ${s.host}:${s.port}"
        else -> e.message ?: e.javaClass.simpleName
    }

    override fun onCleared() { stop() }
}

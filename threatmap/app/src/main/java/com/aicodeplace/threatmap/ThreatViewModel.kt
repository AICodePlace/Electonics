package com.aicodeplace.threatmap

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aicodeplace.threatmap.core.AttackEvent
import com.aicodeplace.threatmap.core.CategoryInfo
import com.aicodeplace.threatmap.core.Country
import com.aicodeplace.threatmap.core.EventFilter
import com.aicodeplace.threatmap.core.FeedInfo
import com.aicodeplace.threatmap.core.LiveCounter
import com.aicodeplace.threatmap.core.Protocol
import com.aicodeplace.threatmap.core.ServerMessage
import com.aicodeplace.threatmap.core.ServerStats
import com.aicodeplace.threatmap.core.ServerUrl
import com.aicodeplace.threatmap.core.World
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import kotlin.random.Random

enum class ConnState { NotConfigured, Connecting, Connected, Disconnected, AuthFailed }

data class AppSettings(
    val serverUrl: String = "",
    val token: String = "",
    val maxArcs: Int = 120,
    val flightSeconds: Float = 1.6f,
    val onlyFresh: Boolean = false,
    val hiddenCategories: Set<String> = emptySet(),
    val keepScreenOn: Boolean = true,
) {
    val filter: EventFilter get() = EventFilter(hiddenCategories, onlyFresh)
}

/** One attack being animated on the map. Source points are spread a little so cities don't stack. */
class LiveArc(val event: AttackEvent, val startNanos: Long, val srcLat: Double, val srcLon: Double)

class ThreatViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("threatmap", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS) // the stream is long-lived; pings detect dead connections
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    var settings by mutableStateOf(loadSettings())
        private set
    var conn by mutableStateOf(if (settings.serverUrl.isBlank()) ConnState.NotConfigured else ConnState.Connecting)
        private set
    var connError by mutableStateOf("")
        private set
    var categories by mutableStateOf(DEFAULT_CATEGORIES)
        private set
    var feeds by mutableStateOf<List<FeedInfo>>(emptyList())
        private set
    var stats by mutableStateOf<ServerStats?>(null)
        private set
    var geoAttribution by mutableStateOf("")
        private set
    var world by mutableStateOf<List<Country>>(emptyList())
        private set

    /** Newest first. Holds everything received; the screens apply the user's filter. */
    val events = mutableStateListOf<AttackEvent>()
    val counter = LiveCounter(60_000)

    /** Bumped whenever events arrive, so screens that read [counter] recompose. */
    var tick by mutableIntStateOf(0)
        private set

    /** Animated arcs. Touched only on the main thread. */
    val arcs = ArrayList<LiveArc>()

    private var socket: WebSocket? = null
    private var generation = 0
    private var reconnectJob: Job? = null
    private var attempt = 0
    private var running = false

    init {
        viewModelScope.launch {
            world = withContext(Dispatchers.IO) {
                app.assets.open("world.json").bufferedReader().use { World.parse(it.readText()) }
            }
        }
    }

    // ------------------------------------------------------------------ connection

    fun start() {
        running = true
        connect()
    }

    fun stop() {
        running = false
        reconnectJob?.cancel()
        closeSocket()
        if (conn != ConnState.NotConfigured && conn != ConnState.AuthFailed) conn = ConnState.Disconnected
        arcs.clear()
    }

    fun reconnectNow() {
        attempt = 0
        connect()
    }

    private fun closeSocket() {
        generation++
        socket?.close(1000, null)
        socket = null
    }

    private fun connect() {
        reconnectJob?.cancel()
        closeSocket()
        val base = ServerUrl.normalize(settings.serverUrl)
        if (base == null) {
            conn = ConnState.NotConfigured
            return
        }
        conn = ConnState.Connecting
        val gen = generation
        val req = Request.Builder().url(ServerUrl.webSocket(base, settings.token)).apply {
            if (settings.token.isNotBlank()) header("Authorization", "Bearer ${settings.token.trim()}")
        }.build()
        socket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = onMain(gen) {
                conn = ConnState.Connected
                connError = ""
                attempt = 0
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = try {
                    Protocol.parse(text)
                } catch (e: Exception) {
                    return
                }
                onMain(gen) { handle(msg) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = onMain(gen) {
                lost(if (code == 4401) 401 else null, reason.ifBlank { "Server closed the connection" })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = onMain(gen) {
                lost(response?.code, t.message ?: t.javaClass.simpleName)
            }
        })
    }

    private fun onMain(gen: Int, block: () -> Unit) {
        viewModelScope.launch(Dispatchers.Main) { if (gen == generation) block() }
    }

    private fun lost(httpCode: Int?, message: String) {
        socket = null
        if (httpCode == 401 || httpCode == 403) {
            conn = ConnState.AuthFailed
            connError = "The server refused the token. Check it in Settings."
            schedule(60_000)
            return
        }
        conn = ConnState.Disconnected
        connError = if (httpCode != null) "HTTP $httpCode: $message" else message
        schedule(minOf(30_000L, 1000L shl minOf(attempt, 5)))
        attempt++
    }

    private fun schedule(ms: Long) {
        if (!running) return
        reconnectJob?.cancel()
        reconnectJob = viewModelScope.launch {
            delay(ms)
            if (running) connect()
        }
    }

    private fun handle(msg: ServerMessage) {
        when (msg) {
            is ServerMessage.Hello -> {
                if (msg.categories.isNotEmpty()) categories = msg.categories
                feeds = msg.feeds
                geoAttribution = msg.geoAttribution
            }
            is ServerMessage.Stats -> stats = msg.stats
            is ServerMessage.Events -> addEvents(msg.events, msg.backlog)
            else -> Unit
        }
    }

    private fun addEvents(list: List<AttackEvent>, backlog: Boolean) {
        if (list.isEmpty()) return
        // Same monotonic clock as Choreographer frame times (System.nanoTime on devices).
        val now = SystemClock.uptimeMillis() * 1_000_000L
        val filter = settings.filter
        val spread = 250_000_000L / list.size // the server sends 4 batches a second; spread each one out
        list.forEachIndexed { i, e ->
            events.add(0, e)
            if (!backlog && filter.accepts(e)) {
                counter.add(e, System.currentTimeMillis())
                arcs.add(LiveArc(e, now + i * spread, e.src.lat + Random.nextDouble(-0.4, 0.4), e.src.lon + Random.nextDouble(-0.4, 0.4)))
            }
        }
        while (events.size > MAX_EVENTS) events.removeAt(events.lastIndex)
        val over = arcs.size - settings.maxArcs
        if (over > 0) arcs.subList(0, over).clear()
        tick++
    }

    /** Drops arcs that finished animating. Called from the map's frame loop. */
    fun pruneArcs(nowNanos: Long, totalMs: Float) {
        val limit = (totalMs * 1_000_000).toLong()
        arcs.removeAll { nowNanos - it.startNanos > limit }
    }

    // ------------------------------------------------------------------ REST

    /** Calls /api/health and describes the result in one line. */
    suspend fun testConnection(url: String, token: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val base = ServerUrl.normalize(url) ?: return@withContext false to "Enter the server address, e.g. 192.168.1.20:8080"
        try {
            get(base, "/api/health", token).use { r ->
                val body = r.body?.string().orEmpty()
                when {
                    r.code == 401 -> false to "Connected, but the token is wrong or missing."
                    !r.isSuccessful -> false to "HTTP ${r.code}"
                    !body.contains("\"ThreatMap\"") -> false to "That address answered, but it is not a ThreatMap server."
                    else -> {
                        val ok = Regex("\"ok\":(\\d+)").find(body)?.groupValues?.get(1) ?: "?"
                        val en = Regex("\"enabled\":(\\d+)").find(body)?.groupValues?.get(1) ?: "?"
                        true to "Connected. $ok of $en feeds online."
                    }
                }
            }
        } catch (e: Exception) {
            false to "Cannot reach the server: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun refreshFeeds() {
        val base = ServerUrl.normalize(settings.serverUrl) ?: return
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                try {
                    get(base, "/api/feeds", settings.token).use { r -> if (r.isSuccessful) Protocol.parseFeeds(r.body!!.string()) else null }
                } catch (e: Exception) {
                    null
                }
            }
            if (list != null) feeds = list
        }
    }

    private fun get(base: String, path: String, token: String): Response {
        val req = Request.Builder().url(ServerUrl.api(base, path)).apply {
            if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}")
        }.build()
        return http.newCall(req).execute()
    }

    // ------------------------------------------------------------------ settings

    fun update(new: AppSettings) {
        val reconnect = new.serverUrl != settings.serverUrl || new.token != settings.token
        if (new.filter != settings.filter) {
            counter.clear()
            arcs.clear()
        }
        settings = new
        prefs.edit()
            .putString("serverUrl", new.serverUrl)
            .putString("token", new.token)
            .putInt("maxArcs", new.maxArcs)
            .putFloat("flightSeconds", new.flightSeconds)
            .putBoolean("onlyFresh", new.onlyFresh)
            .putStringSet("hiddenCategories", new.hiddenCategories)
            .putBoolean("keepScreenOn", new.keepScreenOn)
            .apply()
        if (reconnect && running) reconnectNow()
    }

    fun toggleCategory(id: String) {
        val hidden = settings.hiddenCategories
        update(settings.copy(hiddenCategories = if (id in hidden) hidden - id else hidden + id))
    }

    private fun loadSettings() = AppSettings(
        serverUrl = prefs.getString("serverUrl", "") ?: "",
        token = prefs.getString("token", "") ?: "",
        maxArcs = prefs.getInt("maxArcs", 120),
        flightSeconds = prefs.getFloat("flightSeconds", 1.6f),
        onlyFresh = prefs.getBoolean("onlyFresh", false),
        hiddenCategories = prefs.getStringSet("hiddenCategories", emptySet())?.toSet() ?: emptySet(),
        keepScreenOn = prefs.getBoolean("keepScreenOn", true),
    )

    override fun onCleared() {
        stop()
        http.dispatcher.executorService.shutdown()
    }

    companion object {
        const val MAX_EVENTS = 300

        /** Used until the server's hello arrives; the server's list wins. */
        val DEFAULT_CATEGORIES = listOf(
            CategoryInfo("bruteforce", "Brute force", "Password guessing against SSH, FTP, mail or web logins"),
            CategoryInfo("scan", "Scanning", "Port scans and probes seen by sensor networks"),
            CategoryInfo("web", "Web attack", "Attacks against web servers and web apps"),
            CategoryInfo("botnet", "Botnet C2", "Command-and-control servers that steer infected machines"),
            CategoryInfo("malware", "Malware", "Servers that host or spread malware"),
            CategoryInfo("phishing", "Phishing", "Sites that steal passwords or payment details"),
            CategoryInfo("spam", "Spam", "Mail and forum spam senders"),
            CategoryInfo("voip", "VoIP attack", "SIP scanning and toll fraud"),
            CategoryInfo("compromised", "Compromised host", "Machines known to be infected or hijacked"),
            CategoryInfo("reputation", "Bad reputation", "IPs reported by many users or listed by many blocklists"),
        )
    }
}

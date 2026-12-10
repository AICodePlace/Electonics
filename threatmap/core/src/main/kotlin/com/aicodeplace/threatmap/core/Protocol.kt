package com.aicodeplace.threatmap.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** A place on the map: where an attack comes from or lands. */
data class Place(
    val lat: Double,
    val lon: Double,
    val cc: String = "",
    val country: String = "",
    val city: String = "",
    /** True when the server guessed the place (feeds list attackers, not their victims). */
    val estimated: Boolean = false,
) {
    val label: String get() = listOf(city, country).filter { it.isNotBlank() }.joinToString(", ").ifEmpty { cc }
}

data class AttackEvent(
    val id: Long,
    val ts: Long,
    val feed: String,
    val feedName: String,
    val category: String,
    /** True when the IP just appeared in its feed (since the server's previous download). */
    val fresh: Boolean,
    val ip: String,
    val port: Int?,
    val service: String,
    val detail: String,
    val src: Place,
    val dst: Place,
)

data class CategoryInfo(val id: String, val label: String, val description: String)

data class FeedInfo(
    val id: String,
    val name: String,
    val category: String,
    val homepage: String,
    val description: String,
    val intervalMin: Double,
    val needsKey: String?,
    val enabled: Boolean,
    val disabledReason: String,
    val status: String,
    val count: Int,
    val lastNew: Int,
    val emitted: Long,
    val lastError: String,
    val lastOk: Long?,
)

data class Count(val key: String, val count: Long)

data class PortCount(val port: Int, val name: String, val records: Long, val sources: Long)

data class ServerStats(
    val serverTime: Long,
    val geoip: String?,
    val feedsTotal: Int,
    val feedsEnabled: Int,
    val feedsOk: Int,
    val feedsFailing: Int,
    val livePerMinute: Int,
    val liveEmitted: Long,
    val liveByCategory: List<Count>,
    val liveTopCountries: List<Count>,
    val indicators: Long,
    val uniqueIps: Long,
    val newLastPoll: Long,
    val datasetByCategory: List<Count>,
    val datasetTopCountries: List<Count>,
    val topPorts: List<PortCount>,
)

sealed interface ServerMessage {
    data class Hello(val categories: List<CategoryInfo>, val feeds: List<FeedInfo>, val geoAttribution: String, val eventsPerSecond: Double) : ServerMessage
    data class Events(val events: List<AttackEvent>, val backlog: Boolean) : ServerMessage
    data class Stats(val stats: ServerStats) : ServerMessage
    data object Ping : ServerMessage
    data class Unknown(val type: String) : ServerMessage
}

/** Reads the server's JSON messages. Lenient: missing fields get defaults, unknown fields are ignored. */
object Protocol {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String): ServerMessage {
        val o = json.parseToJsonElement(text).jsonObject
        return when (val type = o.str("type")) {
            "hello" -> ServerMessage.Hello(
                categories = o.arr("categories").map { c ->
                    val co = c.jsonObject
                    CategoryInfo(co.str("id"), co.str("label"), co.str("description"))
                },
                feeds = o.arr("feeds").map { parseFeed(it.jsonObject) },
                geoAttribution = o.str("geoAttribution"),
                eventsPerSecond = o.dbl("eventsPerSecond") ?: 0.0,
            )
            "events" -> ServerMessage.Events(o.arr("events").mapNotNull { parseEvent(it) }, o.bool("backlog"))
            "stats" -> ServerMessage.Stats(parseStats(o["stats"]?.jsonObject ?: JsonObject(emptyMap())))
            "ping" -> ServerMessage.Ping
            else -> ServerMessage.Unknown(type)
        }
    }

    fun parseFeeds(text: String): List<FeedInfo> =
        json.parseToJsonElement(text).jsonObject.arr("feeds").map { parseFeed(it.jsonObject) }

    fun parseEvent(e: JsonElement): AttackEvent? {
        val o = e as? JsonObject ?: return null
        val src = parsePlace(o["src"]) ?: return null
        val dst = parsePlace(o["dst"]) ?: return null
        return AttackEvent(
            id = o.lng("id") ?: 0,
            ts = o.lng("ts") ?: 0,
            feed = o.str("feed"),
            feedName = o.str("feedName"),
            category = o.str("category"),
            fresh = o.bool("fresh"),
            ip = o.str("ip"),
            port = o.lng("port")?.toInt(),
            service = o.str("service"),
            detail = o.str("detail"),
            src = src,
            dst = dst,
        )
    }

    private fun parsePlace(e: JsonElement?): Place? {
        val o = e as? JsonObject ?: return null
        val lat = o.dbl("lat") ?: return null
        val lon = o.dbl("lon") ?: return null
        return Place(lat, lon, o.str("cc"), o.str("country"), o.str("city"), o.bool("estimated"))
    }

    private fun parseFeed(o: JsonObject) = FeedInfo(
        id = o.str("id"), name = o.str("name"), category = o.str("category"), homepage = o.str("homepage"),
        description = o.str("description"), intervalMin = o.dbl("intervalMin") ?: 0.0,
        needsKey = o.str("needsKey").ifEmpty { null }, enabled = o.bool("enabled"),
        disabledReason = o.str("disabledReason"), status = o.str("status"), count = (o.lng("count") ?: 0).toInt(),
        lastNew = (o.lng("lastNew") ?: 0).toInt(), emitted = o.lng("emitted") ?: 0, lastError = o.str("lastError"),
        lastOk = o.lng("lastOk"),
    )

    private fun parseStats(o: JsonObject): ServerStats {
        val feeds = o.obj("feeds")
        val live = o.obj("live")
        val ds = o.obj("dataset")
        return ServerStats(
            serverTime = o.lng("serverTime") ?: 0,
            geoip = o.str("geoip").ifEmpty { null },
            feedsTotal = (feeds.lng("total") ?: 0).toInt(),
            feedsEnabled = (feeds.lng("enabled") ?: 0).toInt(),
            feedsOk = (feeds.lng("ok") ?: 0).toInt(),
            feedsFailing = (feeds.lng("failing") ?: 0).toInt(),
            livePerMinute = (live.lng("perMinute") ?: 0).toInt(),
            liveEmitted = live.lng("emitted") ?: 0,
            liveByCategory = counts(live["byCategory"]),
            liveTopCountries = ccCounts(live["topCountries"]),
            indicators = ds.lng("indicators") ?: 0,
            uniqueIps = ds.lng("uniqueIps") ?: 0,
            newLastPoll = ds.lng("newLastPoll") ?: 0,
            datasetByCategory = counts(ds["byCategory"]),
            datasetTopCountries = ccCounts(ds["topCountries"]),
            topPorts = (o["topPorts"] as? JsonArray ?: JsonArray(emptyList())).mapNotNull {
                val p = it as? JsonObject ?: return@mapNotNull null
                PortCount((p.lng("port") ?: 0).toInt(), p.str("name"), p.lng("records") ?: 0, p.lng("sources") ?: 0)
            },
        )
    }

    private fun counts(e: JsonElement?): List<Count> =
        (e as? JsonObject)?.entries?.map { (k, v) -> Count(k, (v as? JsonPrimitive)?.longOrNull ?: 0) }
            ?.sortedByDescending { it.count } ?: emptyList()

    private fun ccCounts(e: JsonElement?): List<Count> =
        (e as? JsonArray)?.mapNotNull {
            val o = it as? JsonObject ?: return@mapNotNull null
            Count(o.str("cc"), o.lng("count") ?: 0)
        } ?: emptyList()

    private fun JsonObject.str(k: String): String = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: ""
    private fun JsonObject.lng(k: String): Long? = (this[k] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
    private fun JsonObject.dbl(k: String): Double? = (this[k] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.arr(k: String): JsonArray = this[k] as? JsonArray ?: JsonArray(emptyList())
    private fun JsonObject.obj(k: String): JsonObject = this[k] as? JsonObject ?: JsonObject(emptyMap())
}

/** Turns what the user typed ("192.168.1.5:8080", "https://map.example.com") into server URLs. */
object ServerUrl {
    fun normalize(input: String): String? {
        var s = input.trim()
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
        val scheme = s.substringBefore("://").lowercase()
        val rest = s.substringAfter("://").trimEnd('/')
        if (rest.isEmpty() || rest.startsWith("/") || rest.contains(' ') || rest.contains("://")) return null
        return "$scheme://$rest"
    }

    fun webSocket(base: String, token: String): String {
        val ws = when {
            base.startsWith("https://", true) -> "wss://" + base.substring(8)
            else -> "ws://" + base.substringAfter("://")
        }
        return "$ws/ws" + if (token.isNotBlank()) "?token=" + java.net.URLEncoder.encode(token.trim(), "UTF-8") else ""
    }

    fun api(base: String, path: String): String = base + path
}

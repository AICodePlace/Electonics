package com.aicodeplace.earthview.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Copernicus Data Space Ecosystem (ESA / EU): real, recent Sentinel-2 photos at 10 m.
 * Needs a free account and an OAuth client (client ID + secret), made in the Sentinel Hub dashboard.
 * The token lasts about 10 minutes, so it is cached and renewed when needed.
 */
data class Scene(val date: LocalDate, val time: Instant, val cloudPct: Double)

class Copernicus(
    private val clientId: String,
    private val clientSecret: String,
    private val tokenUrl: String = TOKEN_URL,
    private val apiBase: String = API_BASE,
    private val clock: () -> Instant = Instant::now,
) {
    private var token: String? = null
    private var tokenExpires: Instant = Instant.EPOCH

    val configured: Boolean get() = clientId.isNotBlank() && clientSecret.isNotBlank()

    @Synchronized
    fun token(): String {
        val t = token
        if (t != null && clock().isBefore(tokenExpires)) return t
        val form = "grant_type=client_credentials&client_id=${enc(clientId)}&client_secret=${enc(clientSecret)}"
        val o = JSONObject(String(Http.post(tokenUrl, form, "application/x-www-form-urlencoded"), Charsets.UTF_8))
        val access = o.getString("access_token")
        token = access
        // Renew a minute early.
        tokenExpires = clock().plusSeconds((o.optLong("expires_in", 600) - 60).coerceAtLeast(30))
        return access
    }

    /** Sentinel-2 passes over the box in the last [days] days, one per day, newest first. */
    fun scenes(box: BBox, days: Int = 45, maxCloud: Double = 100.0): List<Scene> {
        val body = catalogBody(box, clock(), days)
        val res = Http.post("$apiBase/api/v1/catalog/1.0.0/search", body, "application/json", auth())
        return parseScenes(String(res, Charsets.UTF_8)).filter { it.cloudPct <= maxCloud }
    }

    /** A true-colour JPEG of the box on [date] (UTC day). */
    fun photo(box: BBox, date: LocalDate, width: Int, height: Int): ByteArray =
        Http.post("$apiBase/api/v1/process", processBody(box, date, width, height), "application/json",
            auth() + ("Accept" to "image/jpeg"))

    private fun auth() = mapOf("Authorization" to "Bearer ${token()}")

    companion object {
        const val TOKEN_URL = "https://identity.dataspace.copernicus.eu/auth/realms/CDSE/protocol/openid-connect/token"
        const val API_BASE = "https://sh.dataspace.copernicus.eu"

        /** Brightened true colour (red, green, blue bands), like the Copernicus Browser default. */
        const val TRUE_COLOR = "//VERSION=3\n" +
            "function setup(){return{input:[\"B02\",\"B03\",\"B04\",\"dataMask\"],output:{bands:4}}}\n" +
            "function evaluatePixel(s){return[2.5*s.B04,2.5*s.B03,2.5*s.B02,s.dataMask]}"

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        private fun bboxJson(box: BBox) = JSONArray(listOf(box.minLon, box.minLat, box.maxLon, box.maxLat))

        fun catalogBody(box: BBox, now: Instant, days: Int): String {
            val from = now.minusSeconds(days * 86400L)
            return JSONObject()
                .put("collections", JSONArray(listOf("sentinel-2-l2a")))
                .put("bbox", bboxJson(box))
                .put("datetime", "${Times.iso(from)}/${Times.iso(now)}")
                .put("limit", 100)
                .put("fields", JSONObject().put("include", JSONArray(listOf("properties.datetime", "properties.eo:cloud_cover"))))
                .toString()
        }

        fun processBody(box: BBox, date: LocalDate, width: Int, height: Int): String {
            val from = date.atStartOfDay(ZoneOffset.UTC).toInstant()
            val to = from.plusSeconds(86399)
            val input = JSONObject()
                .put("bounds", JSONObject()
                    .put("bbox", bboxJson(box))
                    .put("properties", JSONObject().put("crs", "http://www.opengis.net/def/crs/EPSG/0/4326")))
                .put("data", JSONArray().put(JSONObject()
                    .put("type", "sentinel-2-l2a")
                    .put("dataFilter", JSONObject()
                        .put("timeRange", JSONObject().put("from", Times.iso(from)).put("to", Times.iso(to)))
                        .put("mosaickingOrder", "leastCC"))))
            val output = JSONObject()
                .put("width", width)
                .put("height", height)
                .put("responses", JSONArray().put(JSONObject()
                    .put("identifier", "default")
                    .put("format", JSONObject().put("type", "image/jpeg"))))
            return JSONObject().put("input", input).put("output", output).put("evalscript", TRUE_COLOR).toString()
        }

        /** One scene per day (the clearest one), newest first. */
        fun parseScenes(json: String): List<Scene> {
            val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
            return (0 until features.length()).mapNotNull { i ->
                val p = features.getJSONObject(i).optJSONObject("properties") ?: return@mapNotNull null
                val t = runCatching { ZonedDateTime.parse(p.getString("datetime")).toInstant() }.getOrNull() ?: return@mapNotNull null
                Scene(t.atZone(ZoneOffset.UTC).toLocalDate(), t, p.optDouble("eo:cloud_cover", 100.0))
            }.groupBy { it.date }.map { (_, s) -> s.minBy { it.cloudPct } }.sortedByDescending { it.date }
        }
    }
}

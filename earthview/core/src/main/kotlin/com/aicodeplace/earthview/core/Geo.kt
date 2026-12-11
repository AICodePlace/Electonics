package com.aicodeplace.earthview.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp

/** A place the user picked: from GPS, a search, a map tap or the EPIC image centre. */
data class Place(val name: String, val lat: Double, val lon: Double) {
    val coords: String get() = fmtCoords(lat, lon)
}

fun fmtCoords(lat: Double, lon: Double): String {
    val ns = if (lat >= 0) "N" else "S"
    val ew = if (lon >= 0) "E" else "W"
    return "%.3f°%s %.3f°%s".format(java.util.Locale.US, abs(lat), ns, abs(lon), ew)
}

/** A lon/lat box (EPSG:4326). */
data class BBox(val minLon: Double, val minLat: Double, val maxLon: Double, val maxLat: Double) {
    /** WMS 1.1.1 order and Sentinel Hub order: minLon,minLat,maxLon,maxLat. */
    fun lonLat(): String = listOf(minLon, minLat, maxLon, maxLat).joinToString(",") { num(it) }
    /** WMS 1.3.0 with EPSG:4326 uses lat/lon axis order: minLat,minLon,maxLat,maxLon. */
    fun latLon(): String = listOf(minLat, minLon, maxLat, maxLon).joinToString(",") { num(it) }
}

internal fun num(d: Double): String {
    val s = "%.6f".format(java.util.Locale.US, d).trimEnd('0')
    return if (s.endsWith('.')) s.dropLast(1) else s
}

object Geo {
    const val EARTH_HALF = 20037508.342789244

    /**
     * A box [widthKm] wide around a point, with [aspect] = width / height.
     * Longitude degrees are scaled by cos(lat) so the box is roughly square on the ground.
     */
    fun box(lat: Double, lon: Double, widthKm: Double, aspect: Double = 1.0): BBox {
        val halfLat = (widthKm / aspect) / 2 / 111.32
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.05)
        val halfLon = widthKm / 2 / (111.32 * cosLat)
        return BBox(
            (lon - halfLon).coerceIn(-180.0, 180.0),
            (lat - halfLat).coerceIn(-90.0, 90.0),
            (lon + halfLon).coerceIn(-180.0, 180.0),
            (lat + halfLat).coerceIn(-90.0, 90.0),
        )
    }

    /** Web-Mercator (EPSG:3857) bounds of a slippy-map tile, as minX,minY,maxX,maxY metres. */
    fun tileBounds3857(z: Int, x: Int, y: Int): DoubleArray {
        val size = 2 * EARTH_HALF / (1 shl z)
        val minX = -EARTH_HALF + x * size
        val maxY = EARTH_HALF - y * size
        return doubleArrayOf(minX, maxY - size, minX + size, maxY)
    }

    fun tileLat(z: Int, y: Int): Double {
        val n = PI - 2 * PI * y / (1 shl z)
        return Math.toDegrees(atan(0.5 * (exp(n) - exp(-n))))
    }
}

object Times {
    private val iso = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)
    fun iso(t: Instant): String = iso.format(t)

    /** Rounds down to a multiple of [minutes]. */
    fun floor(t: Instant, minutes: Int): Instant {
        val m = t.truncatedTo(ChronoUnit.MINUTES)
        val minuteOfDay = m.atZone(ZoneOffset.UTC).let { it.hour * 60 + it.minute }
        return m.minus((minuteOfDay % minutes).toLong(), ChronoUnit.MINUTES)
    }

    /**
     * Frame times for an animation: [count] frames, [stepMin] apart, oldest first.
     * The newest is [latencyMin] before now, because geostationary images reach the servers
     * some minutes after they are taken.
     */
    fun frames(now: Instant, count: Int, stepMin: Int, latencyMin: Int): List<Instant> {
        val newest = floor(now.minus(latencyMin.toLong(), ChronoUnit.MINUTES), stepMin)
        return (count - 1 downTo 0).map { newest.minus((it * stepMin).toLong(), ChronoUnit.MINUTES) }
    }

    /** Daily polar-orbit mosaics are complete the next day, so yesterday (UTC) is the safe default. */
    fun yesterdayUtc(now: Instant = Instant.now()): LocalDate = now.atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
}

package com.aicodeplace.threatmap.core

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Equirectangular projection of the world (80°N to 60°S, where nearly all people and servers are)
 * fitted into a width × height box and centred.
 */
class MapProjection(val width: Float, val height: Float) {
    val scale: Float = min(width / 360f, height / (TOP - BOTTOM))
    val offsetX: Float = (width - 360f * scale) / 2f
    val offsetY: Float = (height - (TOP - BOTTOM) * scale) / 2f

    fun x(lon: Double): Float = offsetX + ((lon + 180.0) * scale).toFloat()
    fun y(lat: Double): Float = offsetY + ((TOP - lat.coerceIn(BOTTOM.toDouble(), TOP.toDouble())) * scale).toFloat()

    companion object {
        const val TOP = 80f
        const val BOTTOM = -60f
    }
}

/** Points along a curved arc from (x0,y0) to (x1,y1), bent upwards like a flight path. */
object Arc {
    const val BEND = 0.35f

    fun controlPoint(x0: Float, y0: Float, x1: Float, y1: Float): Pair<Float, Float> {
        val d = hypot(x1 - x0, y1 - y0)
        return (x0 + x1) / 2f to (y0 + y1) / 2f - d * BEND
    }

    /** Fills [out] with the point at t (0..1) on the quadratic Bézier curve. */
    fun point(x0: Float, y0: Float, cx: Float, cy: Float, x1: Float, y1: Float, t: Float, out: FloatArray) {
        val u = 1f - t
        out[0] = u * u * x0 + 2f * u * t * cx + t * t * x1
        out[1] = u * u * y0 + 2f * u * t * cy + t * t * y1
    }
}

/**
 * Timing of one animated attack: the arc grows from source to target over [flightMs], a short
 * tail follows the head, then the impact ring fades out over [impactMs].
 */
data class ArcTiming(val flightMs: Float = 1600f, val impactMs: Float = 1200f, val tail: Float = 0.35f) {
    val totalMs: Float get() = flightMs + impactMs

    /** Head position 0..1, tail position 0..1 and overall opacity 0..1 at [ageMs], or null when finished. */
    fun at(ageMs: Float): Triple<Float, Float, Float>? {
        if (ageMs < 0f || ageMs > totalMs) return null
        val head = min(ageMs / flightMs, 1f)
        val tailT = max(0f, head - tail)
        val alpha = if (ageMs <= flightMs) 1f else 1f - (ageMs - flightMs) / impactMs
        return Triple(head, tailT, alpha)
    }
}

/** Country outlines read from world.json (Natural Earth, public domain). Rings are flat lon,lat pairs. */
data class Country(val cc: String, val name: String, val rings: List<FloatArray>)

object World {
    fun parse(text: String): List<Country> {
        val root = kotlinx.serialization.json.Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
        val countries = root["countries"] as kotlinx.serialization.json.JsonArray
        return countries.map { c ->
            val o = c as kotlinx.serialization.json.JsonObject
            val rings = (o["p"] as kotlinx.serialization.json.JsonArray).map { r ->
                val arr = r as kotlinx.serialization.json.JsonArray
                FloatArray(arr.size) { i -> (arr[i] as kotlinx.serialization.json.JsonPrimitive).content.toFloat() }
            }
            Country(
                (o["cc"] as kotlinx.serialization.json.JsonPrimitive).content,
                (o["n"] as kotlinx.serialization.json.JsonPrimitive).content,
                rings,
            )
        }
    }
}

/** Flag emoji for a two-letter country code ("DE" → 🇩🇪). */
fun flagEmoji(cc: String): String {
    if (cc.length != 2 || !cc.all { it in 'A'..'Z' || it in 'a'..'z' }) return "🏳"
    val up = cc.uppercase()
    return String(Character.toChars(0x1F1E6 + (up[0] - 'A'))) + String(Character.toChars(0x1F1E6 + (up[1] - 'A')))
}

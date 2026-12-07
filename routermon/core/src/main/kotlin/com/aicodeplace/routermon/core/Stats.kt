package com.aicodeplace.routermon.core

import kotlin.math.abs

data class Rate(val rxBps: Double, val txBps: Double)

/** Turns interface byte counters into bits per second between two polls. */
class RateTracker {
    private var lastTime = 0L
    private val last = HashMap<String, Pair<Long, Long>>()

    /** [timeMs] is when the counters were read; returns a rate for each interface seen last time too. */
    fun update(timeMs: Long, counters: Map<String, Pair<Long, Long>>): Map<String, Rate> {
        val dt = (timeMs - lastTime) / 1000.0
        val out = HashMap<String, Rate>()
        if (lastTime > 0 && dt > 0) {
            for ((name, now) in counters) {
                val prev = last[name] ?: continue
                val rx = now.first - prev.first
                val tx = now.second - prev.second
                // A counter that went down was reset (router reboot, interface re-created): skip it once.
                if (rx < 0 || tx < 0) continue
                out[name] = Rate(rx * 8 / dt, tx * 8 / dt)
            }
        }
        last.clear(); last.putAll(counters)
        lastTime = timeMs
        return out
    }

    fun reset() { last.clear(); lastTime = 0 }
}

/** A fixed-size ring buffer of (time, value) samples. */
class Series(val capacity: Int) {
    private val times = LongArray(capacity)
    private val values = FloatArray(capacity)
    private var start = 0
    var size = 0
        private set

    @Synchronized
    fun add(timeMs: Long, value: Float) {
        val i = (start + size) % capacity
        times[i] = timeMs; values[i] = value
        if (size < capacity) size++ else start = (start + 1) % capacity
    }

    @Synchronized
    fun clear() { start = 0; size = 0 }

    @Synchronized
    fun last(): Float? = if (size == 0) null else values[(start + size - 1) % capacity]

    /** A copy of the samples with time >= [sinceMs], oldest first. */
    @Synchronized
    fun snapshot(sinceMs: Long = Long.MIN_VALUE): Points {
        var first = 0
        while (first < size && times[(start + first) % capacity] < sinceMs) first++
        val n = size - first
        val t = LongArray(n); val v = FloatArray(n)
        for (k in 0 until n) { val i = (start + first + k) % capacity; t[k] = times[i]; v[k] = values[i] }
        return Points(t, v)
    }
}

class Points(val times: LongArray, val values: FloatArray) {
    val size: Int get() = times.size
    fun max(): Float = values.maxOrNull() ?: 0f
    fun avg(): Float = if (values.isEmpty()) 0f else values.average().toFloat()
}

object Format {
    /** `0 bps`, `850 kbps`, `12.4 Mbps`, `1.02 Gbps`. */
    fun bitsPerSecond(bps: Double): String = when {
        bps >= 1e9 -> "%.2f Gbps".format(bps / 1e9)
        bps >= 1e8 -> "%.0f Mbps".format(bps / 1e6)
        bps >= 1e6 -> "%.1f Mbps".format(bps / 1e6)
        bps >= 1e3 -> "%.0f kbps".format(bps / 1e3)
        else -> "%.0f bps".format(bps)
    }

    /** Short axis label: `0`, `500k`, `20M`, `1.5G`. */
    fun bitsShort(bps: Double): String = when {
        bps >= 1e9 -> trim(bps / 1e9) + "G"
        bps >= 1e6 -> trim(bps / 1e6) + "M"
        bps >= 1e3 -> trim(bps / 1e3) + "k"
        else -> trim(bps)
    }

    private fun trim(v: Double): String =
        if (abs(v - Math.round(v)) < 0.05 || v >= 10) Math.round(v).toString() else "%.1f".format(v)

    fun bytes(b: Long): String {
        val v = b.toDouble()
        return when {
            v >= 1e12 -> "%.2f TB".format(v / 1e12)
            v >= 1e9 -> "%.2f GB".format(v / 1e9)
            v >= 1e6 -> "%.1f MB".format(v / 1e6)
            v >= 1e3 -> "%.0f kB".format(v / 1e3)
            else -> "$b B"
        }
    }

    /** `45s`, `12m`, `3h 05m`, `12d 4h`. */
    fun duration(sec: Long): String = when {
        sec < 60 -> "${sec}s"
        sec < 3600 -> "${sec / 60}m"
        sec < 86400 -> "%dh %02dm".format(sec / 3600, sec % 3600 / 60)
        else -> "${sec / 86400}d ${sec % 86400 / 3600}h"
    }

    /** A "nice" axis maximum (1, 2, 2.5 or 5 × 10ⁿ) at or above [v]. */
    fun niceMax(v: Double): Double {
        if (v <= 0) return 1.0
        val p = Math.pow(10.0, Math.floor(Math.log10(v)))
        for (m in doubleArrayOf(1.0, 2.0, 2.5, 5.0, 10.0)) if (m * p >= v) return m * p
        return 10 * p
    }
}

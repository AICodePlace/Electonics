package com.aicodeplace.postgrab.core

/**
 * Finds pictures that look the same although their bytes differ (Reddit re-compresses every upload, so
 * the same photo posted twice is two different files). A fingerprint ("difference hash") records, for
 * a 9×8 grey shrink of the picture, whether each pixel is brighter than the one to its right: 64 bits
 * that barely change when a picture is re-compressed or resized, but differ in many bits between
 * different pictures.
 */
object LookAlike {
    /** [gray]: 9 columns × 8 rows of brightness (0–255), row by row. */
    fun fingerprint(gray: IntArray): Long {
        require(gray.size == 72)
        var bits = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            bits = bits shl 1
            if (gray[y * 9 + x] > gray[y * 9 + x + 1]) bits = bits or 1
        }
        return bits
    }

    fun distance(a: Long, b: Long) = java.lang.Long.bitCount(a xor b)

    /** A file to compare. [width]/[height] keep a crop from matching; [duration] (ms) for videos, 0 for photos. */
    data class Candidate(val fingerprint: Long, val width: Int, val height: Int, val duration: Long = 0)

    /** At most this many of the 64 bits may differ: re-compressed copies differ in 0–4. */
    const val MAX_DISTANCE = 5

    fun same(a: Candidate, b: Candidate, maxDistance: Int = MAX_DISTANCE): Boolean {
        if (distance(a.fingerprint, b.fingerprint) > maxDistance) return false
        if (a.width > 0 && a.height > 0 && b.width > 0 && b.height > 0) {
            val ra = a.width.toDouble() / a.height
            val rb = b.width.toDouble() / b.height
            if (kotlin.math.abs(ra - rb) / maxOf(ra, rb) > 0.03) return false // a different shape: not the same picture
        }
        if (a.duration > 0 || b.duration > 0) {
            if (kotlin.math.abs(a.duration - b.duration) > 1500) return false
        }
        // An almost flat picture (all one colour) has a meaningless fingerprint.
        if (a.fingerprint == 0L || a.fingerprint == -1L) return false
        return true
    }

    /** Groups of indexes into [items] that look the same; only groups of two or more. */
    fun groups(items: List<Candidate>, maxDistance: Int = MAX_DISTANCE): List<List<Int>> {
        val group = IntArray(items.size) { -1 }
        val out = mutableListOf<MutableList<Int>>()
        for (i in items.indices) {
            if (group[i] >= 0) continue
            val g = mutableListOf(i)
            group[i] = out.size
            for (j in i + 1 until items.size) {
                if (group[j] < 0 && same(items[i], items[j], maxDistance)) { group[j] = out.size; g += j }
            }
            out += g
        }
        return out.filter { it.size > 1 }
    }
}

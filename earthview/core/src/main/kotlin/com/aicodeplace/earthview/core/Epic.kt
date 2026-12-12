package com.aicodeplace.earthview.core

import org.json.JSONArray
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * NASA EPIC: the camera on the DSCOVR spacecraft, 1.5 million km away, photographs the whole
 * sunlit Earth 10–20 times a day. No key is needed at epic.gsfc.nasa.gov; with a NASA API key
 * the same data comes through api.nasa.gov instead.
 */
data class EpicImage(
    val image: String,
    val time: LocalDateTime,
    val lat: Double,
    val lon: Double,
    val caption: String,
)

enum class EpicKind(val path: String, val title: String) {
    NATURAL("natural", "Natural colour"),
    ENHANCED("enhanced", "Enhanced colour"),
}

class Epic(private val apiKey: String = "") {
    private val useNasa get() = apiKey.isNotBlank()
    private val apiBase get() = if (useNasa) "https://api.nasa.gov/EPIC/api" else "https://epic.gsfc.nasa.gov/api"
    private val archiveBase get() = if (useNasa) "https://api.nasa.gov/EPIC/archive" else "https://epic.gsfc.nasa.gov/archive"
    private val keyParam get() = if (useNasa) "?api_key=$apiKey" else ""

    fun listUrl(kind: EpicKind, date: LocalDate?): String =
        "$apiBase/${kind.path}" + (if (date != null) "/date/$date" else "") + keyParam

    fun datesUrl(kind: EpicKind): String =
        if (useNasa) "$apiBase/${kind.path}/all$keyParam" else "$apiBase/${kind.path}/available"

    /** [size] is "thumbs" (120 px), "jpg" (1024 px) or "png" (2048 px). */
    fun imageUrl(kind: EpicKind, img: EpicImage, size: String = "jpg"): String {
        val d = img.time.toLocalDate()
        val ext = if (size == "png") "png" else "jpg"
        return "$archiveBase/${kind.path}/%04d/%02d/%02d/$size/${img.image}.$ext$keyParam"
            .format(d.year, d.monthValue, d.dayOfMonth)
    }

    /** The images of [date], or of the newest day when [date] is null. */
    fun images(kind: EpicKind, date: LocalDate? = null): List<EpicImage> = parseImages(Http.getText(listUrl(kind, date)))

    /** Days that have images, newest first. */
    fun dates(kind: EpicKind): List<LocalDate> = parseDates(Http.getText(datesUrl(kind)))

    companion object {
        private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        fun parseImages(json: String): List<EpicImage> {
            val a = JSONArray(json)
            return (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val c = o.optJSONObject("centroid_coordinates")
                EpicImage(
                    image = o.getString("image"),
                    time = LocalDateTime.parse(o.getString("date"), fmt),
                    lat = c?.optDouble("lat") ?: 0.0,
                    lon = c?.optDouble("lon") ?: 0.0,
                    caption = o.optString("caption"),
                )
            }.sortedBy { it.time }
        }

        /** epic.gsfc.nasa.gov returns ["2015-06-13", ...]; api.nasa.gov returns [{"date":"2015-06-13"}, ...]. */
        fun parseDates(json: String): List<LocalDate> {
            val a = JSONArray(json)
            return (0 until a.length()).mapNotNull { i ->
                val s = when (val v = a.get(i)) {
                    is String -> v
                    is org.json.JSONObject -> v.optString("date")
                    else -> null
                }
                s?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            }.distinct().sortedDescending()
        }
    }
}

package com.aicodeplace.earthview.core

import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate

/*
 * Every free imagery source the app uses, and the URLs for them. None of these need an account:
 *  - NASA GIBS (Worldview's tile server): daily VIIRS true colour, GOES / Himawari live, IMERG rain.
 *  - EUMETSAT View Service: Meteosat Third Generation (MTG) live images of Europe, Africa, the Atlantic.
 *  - EOX "Sentinel-2 cloudless": a 10 m cloud-free mosaic of Copernicus Sentinel-2 (CC BY 4.0).
 *  - OpenStreetMap: the street base map.
 */

const val GIBS_WMTS = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best"
const val GIBS_WMS = "https://gibs.earthdata.nasa.gov/wms/epsg4326/best/wms.cgi"
const val EUMETSAT_WMS = "https://view.eumetsat.int/geoserver/wms"
const val EOX_WMTS = "https://tiles.maps.eox.at/wmts/1.0.0"
const val EOX_WMS = "https://tiles.maps.eox.at/wms"
const val S2_CLOUDLESS_YEAR = 2024

enum class TimeMode { NONE, DAILY, LIVE }

/**
 * A map layer as a slippy-map tile source. [url] gets z, x, y and the time parameter
 * (a date for DAILY layers; ignored otherwise).
 */
data class MapLayer(
    val id: String,
    val title: String,
    val about: String,
    val maxZoom: Int,
    val ext: String,
    val time: TimeMode,
    val credit: String,
    val url: (z: Int, x: Int, y: Int, date: LocalDate?) -> String,
)

object Layers {
    private fun gibs(id: String, layer: String, title: String, about: String, matrixLevel: Int, ext: String, time: TimeMode) =
        MapLayer(id, title, about, matrixLevel, ext, time, "NASA GIBS") { z, x, y, date ->
            val t = if (time == TimeMode.DAILY && date != null) date.toString() else "default"
            "$GIBS_WMTS/$layer/default/$t/GoogleMapsCompatible_Level$matrixLevel/$z/$y/$x.$ext"
        }

    /** EUMETSAT serves WMS only, so each map tile becomes a 256 px GetMap in Web Mercator. */
    private fun eumetsat(id: String, layer: String, title: String, about: String) =
        MapLayer(id, title, about, 9, "png", TimeMode.LIVE, "EUMETSAT") { z, x, y, _ ->
            val b = Geo.tileBounds3857(z, x, y)
            "$EUMETSAT_WMS?service=WMS&version=1.1.1&request=GetMap&layers=$layer&styles=" +
                "&srs=EPSG:3857&bbox=${b.joinToString(",") { num(it) }}&width=256&height=256" +
                "&format=image/png&transparent=true"
        }

    val streets = MapLayer("osm", "Streets", "OpenStreetMap", 19, "png", TimeMode.NONE, "© OpenStreetMap contributors") { z, x, y, _ ->
        "https://tile.openstreetmap.org/$z/$x/$y.png"
    }
    val s2cloudless = MapLayer(
        "s2", "Sentinel-2 (10 m)",
        "Cloud-free Sentinel-2 mosaic of $S2_CLOUDLESS_YEAR, 10 m per pixel", 15, "jpg", TimeMode.NONE,
        "Sentinel-2 cloudless by EOX (Copernicus Sentinel data $S2_CLOUDLESS_YEAR)",
    ) { z, x, y, _ -> "$EOX_WMTS/s2cloudless-${S2_CLOUDLESS_YEAR}_3857/default/GoogleMapsCompatible/$z/$y/$x.jpg" }
    val viirs = gibs("viirs", "VIIRS_NOAA20_CorrectedReflectance_TrueColor", "Daily photo (VIIRS)",
        "The whole Earth every day from NOAA-20, 375 m per pixel", 9, "jpg", TimeMode.DAILY)
    val viirs21 = gibs("viirs21", "VIIRS_NOAA21_CorrectedReflectance_TrueColor", "Daily photo (NOAA-21)",
        "A second daily pass from NOAA-21, 375 m per pixel", 9, "jpg", TimeMode.DAILY)
    val blueMarble = gibs("bluemarble", "BlueMarble_NextGeneration", "Blue Marble",
        "NASA's cloud-free Earth, 500 m per pixel", 8, "jpg", TimeMode.NONE)

    val bases = listOf(streets, s2cloudless, viirs, viirs21, blueMarble)

    val mtg = eumetsat("mtg", "mtg_fd:rgb_geocolour", "Meteosat live",
        "Europe, Africa, Atlantic: every 10 min (night shows infrared)")
    val mtgIr = eumetsat("mtgir", "mtg_fd:ir105_hrfi", "Meteosat infrared",
        "Cloud-top temperature, day and night, every 10 min")
    val goesEast = gibs("goese", "GOES-East_ABI_GeoColor", "GOES-East live",
        "The Americas and Atlantic, every 10 min", 7, "png", TimeMode.LIVE)
    val goesWest = gibs("goesw", "GOES-West_ABI_GeoColor", "GOES-West live",
        "Pacific and western America, every 10 min", 7, "png", TimeMode.LIVE)
    val himawari = gibs("himawari", "Himawari_AHI_Band13_Clean_Infrared", "Himawari infrared",
        "Asia and Australia, every 10 min", 6, "png", TimeMode.LIVE)
    val rain = gibs("rain", "IMERG_Precipitation_Rate_30min", "Rain (IMERG)",
        "Satellite rain rate, every 30 min (a few hours behind)", 6, "png", TimeMode.LIVE)
    val labels = gibs("labels", "Reference_Labels_15m", "Place names", "Country and city labels", 13, "png", TimeMode.NONE)
    val coastlines = gibs("coast", "Coastlines_15m", "Coastlines", "Coast outlines", 13, "png", TimeMode.NONE)

    val overlays = listOf(mtg, mtgIr, goesEast, goesWest, himawari, rain, labels, coastlines)

    fun byId(id: String): MapLayer? = (bases + overlays).firstOrNull { it.id == id }
}

/** The geostationary satellite that sees a longitude best, and how to get a picture from it. */
enum class GeoSat(val title: String, val credit: String, val stepMin: Int, val latencyMin: Int) {
    MTG("Meteosat (MTG)", "EUMETSAT", 10, 25),
    GOES_EAST("GOES-East", "NOAA via NASA GIBS", 10, 40),
    GOES_WEST("GOES-West", "NOAA via NASA GIBS", 10, 40),
    HIMAWARI("Himawari-9 (infrared)", "JMA via NASA GIBS", 10, 40);

    companion object {
        fun forLon(lon: Double): GeoSat = when {
            lon >= -50 && lon < 75 -> MTG
            lon >= 75 || lon < -165 -> HIMAWARI
            lon >= -110 -> GOES_EAST
            else -> GOES_WEST
        }
    }
}

/** Single pictures of a place (not tiles): used on the Place screen. */
object Snapshots {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Live weather-satellite picture around a point. [time] null means the latest. */
    fun weatherSat(sat: GeoSat, box: BBox, width: Int, height: Int, time: Instant?): String = when (sat) {
        GeoSat.MTG ->
            "$EUMETSAT_WMS?service=WMS&version=1.3.0&request=GetMap&layers=mtg_fd:rgb_geocolour&styles=" +
                "&crs=EPSG:4326&bbox=${box.latLon()}&width=$width&height=$height&format=image/jpeg" +
                (time?.let { "&time=${enc(Times.iso(it))}" } ?: "")
        else -> gibsWms(
            when (sat) {
                GeoSat.GOES_EAST -> "GOES-East_ABI_GeoColor"
                GeoSat.GOES_WEST -> "GOES-West_ABI_GeoColor"
                else -> "Himawari_AHI_Band13_Clean_Infrared"
            },
            box, width, height, time?.let { Times.iso(it) }, "image/png",
        )
    }

    /** NASA's daily true-colour photo of a place (VIIRS on NOAA-20). */
    fun dailyPhoto(box: BBox, width: Int, height: Int, date: LocalDate, noaa21: Boolean = false): String =
        gibsWms(
            if (noaa21) "VIIRS_NOAA21_CorrectedReflectance_TrueColor" else "VIIRS_NOAA20_CorrectedReflectance_TrueColor",
            box, width, height, date.toString(), "image/jpeg",
        )

    /** The cloud-free Sentinel-2 mosaic at 10 m: good for seeing streets, fields and buildings. */
    fun sentinelCloudless(box: BBox, width: Int, height: Int): String =
        "$EOX_WMS?service=WMS&version=1.1.1&request=GetMap&layers=s2cloudless-$S2_CLOUDLESS_YEAR&styles=" +
            "&srs=EPSG:4326&bbox=${box.lonLat()}&width=$width&height=$height&format=image/jpeg"

    fun gibsWms(layer: String, box: BBox, width: Int, height: Int, time: String?, format: String): String =
        "$GIBS_WMS?SERVICE=WMS&REQUEST=GetMap&VERSION=1.3.0&LAYERS=$layer&STYLES=&CRS=EPSG:4326" +
            "&BBOX=${box.latLon()}&WIDTH=$width&HEIGHT=$height&FORMAT=${enc(format)}" +
            (time?.let { "&TIME=${enc(it)}" } ?: "")
}

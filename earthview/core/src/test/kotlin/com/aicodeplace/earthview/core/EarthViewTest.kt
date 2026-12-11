package com.aicodeplace.earthview.core

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

class EarthViewTest {
    private var server: HttpServer? = null

    @After fun stop() { server?.stop(0) }

    @Test fun boxIsSquareOnTheGround() {
        val b = Geo.box(60.0, 10.0, 111.32 * 2)
        assertEquals(59.0, b.minLat, 1e-9)
        assertEquals(61.0, b.maxLat, 1e-9)
        // At 60° a longitude degree is half as long, so the box is twice as wide in degrees.
        assertEquals(8.0, b.minLon, 1e-6)
        assertEquals(12.0, b.maxLon, 1e-6)
        assertEquals("8,59,12,61", b.lonLat())
        assertEquals("59,8,61,12", b.latLon())
    }

    @Test fun tileBoundsCoverTheWorld() {
        val w = Geo.tileBounds3857(0, 0, 0)
        assertEquals(-Geo.EARTH_HALF, w[0], 1e-6); assertEquals(-Geo.EARTH_HALF, w[1], 1e-6)
        assertEquals(Geo.EARTH_HALF, w[2], 1e-6); assertEquals(Geo.EARTH_HALF, w[3], 1e-6)
        val t = Geo.tileBounds3857(2, 1, 3)
        assertEquals(-Geo.EARTH_HALF / 2, t[0], 1e-6); assertEquals(0.0, t[2], 1e-6)
        assertEquals(-Geo.EARTH_HALF, t[1], 1e-6); assertEquals(-Geo.EARTH_HALF / 2, t[3], 1e-6)
        assertEquals(0.0, Geo.tileLat(1, 1), 1e-9)
    }

    @Test fun layerUrls() {
        val d = LocalDate.of(2026, 12, 10)
        assertEquals(
            "$GIBS_WMTS/VIIRS_NOAA20_CorrectedReflectance_TrueColor/default/2026-12-10/GoogleMapsCompatible_Level9/4/6/9.jpg",
            Layers.viirs.url(4, 9, 6, d),
        )
        assertEquals("$GIBS_WMTS/GOES-East_ABI_GeoColor/default/default/GoogleMapsCompatible_Level7/3/3/2.png", Layers.goesEast.url(3, 2, 3, d))
        assertEquals("https://tile.openstreetmap.org/5/17/11.png", Layers.streets.url(5, 17, 11, null))
        assertEquals("$EOX_WMTS/s2cloudless-2024_3857/default/GoogleMapsCompatible/10/391/583.jpg", Layers.s2cloudless.url(10, 583, 391, null))
        val mtg = Layers.mtg.url(1, 1, 0, null)
        assertTrue(mtg, mtg.startsWith("$EUMETSAT_WMS?service=WMS&version=1.1.1&request=GetMap&layers=mtg_fd:rgb_geocolour"))
        assertTrue(mtg, mtg.contains("&srs=EPSG:3857&bbox=0,0,20037508.342789,20037508.342789&width=256&height=256"))
        assertEquals(Layers.byId("rain"), Layers.rain)
    }

    @Test fun satelliteForLongitude() {
        assertEquals(GeoSat.MTG, GeoSat.forLon(23.7))      // Athens
        assertEquals(GeoSat.MTG, GeoSat.forLon(-9.1))      // Lisbon
        assertEquals(GeoSat.GOES_EAST, GeoSat.forLon(-74.0)) // New York
        assertEquals(GeoSat.GOES_WEST, GeoSat.forLon(-122.4)) // San Francisco
        assertEquals(GeoSat.HIMAWARI, GeoSat.forLon(139.7)) // Tokyo
        assertEquals(GeoSat.HIMAWARI, GeoSat.forLon(-170.0))
    }

    @Test fun snapshotUrls() {
        val b = BBox(23.0, 37.0, 24.5, 38.5)
        val t = Instant.parse("2026-12-11T22:30:00Z")
        assertEquals(
            "$EUMETSAT_WMS?service=WMS&version=1.3.0&request=GetMap&layers=mtg_fd:rgb_geocolour&styles=" +
                "&crs=EPSG:4326&bbox=37,23,38.5,24.5&width=400&height=300&format=image/jpeg&time=2026-12-11T22%3A30%3A00Z",
            Snapshots.weatherSat(GeoSat.MTG, b, 400, 300, t),
        )
        assertEquals(
            "$GIBS_WMS?SERVICE=WMS&REQUEST=GetMap&VERSION=1.3.0&LAYERS=GOES-East_ABI_GeoColor&STYLES=&CRS=EPSG:4326" +
                "&BBOX=37,23,38.5,24.5&WIDTH=400&HEIGHT=300&FORMAT=image%2Fpng",
            Snapshots.weatherSat(GeoSat.GOES_EAST, b, 400, 300, null),
        )
        assertTrue(Snapshots.dailyPhoto(b, 10, 10, LocalDate.of(2026, 12, 10)).endsWith("&TIME=2026-12-10"))
        assertEquals(
            "$EOX_WMS?service=WMS&version=1.1.1&request=GetMap&layers=s2cloudless-2024&styles=" +
                "&srs=EPSG:4326&bbox=23,37,24.5,38.5&width=8&height=6&format=image/jpeg",
            Snapshots.sentinelCloudless(b, 8, 6),
        )
    }

    @Test fun animationFrames() {
        val f = Times.frames(Instant.parse("2026-12-11T23:17:45Z"), 3, 10, 25)
        assertEquals(listOf("2026-12-11T22:30:00Z", "2026-12-11T22:40:00Z", "2026-12-11T22:50:00Z"), f.map { it.toString() })
        assertEquals(LocalDate.of(2026, 12, 10), Times.yesterdayUtc(Instant.parse("2026-12-11T00:30:00Z")))
    }

    @Test fun epic() {
        val json = """[{"identifier":"20261209001751","caption":"This image was taken by NASA's EPIC camera",
            "image":"epic_1b_20261209001751","centroid_coordinates":{"lat":-25.9,"lon":171.5},"date":"2026-12-09 00:13:03"},
            {"identifier":"x","caption":"","image":"epic_1b_20261208230000","centroid_coordinates":{"lat":1,"lon":2},"date":"2026-12-08 23:00:00"}]"""
        val imgs = Epic.parseImages(json)
        assertEquals(2, imgs.size)
        assertEquals(LocalDateTime.of(2026, 12, 8, 23, 0), imgs[0].time) // sorted by time
        assertEquals(171.5, imgs[1].lon, 1e-9)
        assertEquals("https://epic.gsfc.nasa.gov/archive/natural/2026/12/09/jpg/epic_1b_20261209001751.jpg",
            Epic().imageUrl(EpicKind.NATURAL, imgs[1]))
        assertEquals("https://api.nasa.gov/EPIC/archive/enhanced/2026/12/09/png/epic_1b_20261209001751.png?api_key=K",
            Epic("K").imageUrl(EpicKind.ENHANCED, imgs[1], "png"))
        assertEquals("https://epic.gsfc.nasa.gov/api/natural/date/2026-12-09", Epic().listUrl(EpicKind.NATURAL, LocalDate.of(2026, 12, 9)))
        assertEquals("https://api.nasa.gov/EPIC/api/natural?api_key=K", Epic("K").listUrl(EpicKind.NATURAL, null))
        assertEquals(listOf(LocalDate.of(2026, 12, 9), LocalDate.of(2015, 6, 13)), Epic.parseDates("""["2015-06-13","2026-12-09"]"""))
        assertEquals(listOf(LocalDate.of(2026, 12, 9)), Epic.parseDates("""[{"date":"2026-12-09"}]"""))
    }

    @Test fun forecast() {
        val json = """{"timezone":"Europe/Athens",
          "current":{"time":"2026-12-11T14:15","temperature_2m":14.2,"apparent_temperature":12.9,"relative_humidity_2m":71,
            "precipitation":0.0,"cloud_cover":40,"wind_speed_10m":12.5,"wind_direction_10m":350,"wind_gusts_10m":30.1,
            "pressure_msl":1015.2,"weather_code":2,"is_day":1},
          "hourly":{"time":["2026-12-11T13:00","2026-12-11T14:00","2026-12-11T15:00"],"temperature_2m":[13,14,15],
            "precipitation_probability":[0,5,10],"weather_code":[1,2,3],"cloud_cover":[10,40,90]},
          "daily":{"time":["2026-12-11","2026-12-12"],"weather_code":[2,61],"temperature_2m_max":[16,13],"temperature_2m_min":[8,7],
            "precipitation_sum":[0,4.2],"precipitation_probability_max":[10,80],"wind_speed_10m_max":[20,35],
            "sunrise":["2026-12-11T07:28","2026-12-12T07:29"],"sunset":["2026-12-11T17:06","2026-12-12T17:06"]}}"""
        val f = OpenMeteo.parseForecast(json)
        assertEquals(14.2, f.current.tempC, 1e-9)
        assertEquals(2, f.hours.size) // the past hour is dropped
        assertEquals(14.0, f.hours[0].tempC, 1e-9)
        assertEquals(4.2, f.days[1].precipMm, 1e-9)
        assertEquals("07:28", f.days[0].sunrise)
        assertEquals("Partly cloudy", WeatherCode.text(2))
        assertEquals("N", WeatherCode.compass(350))
        assertEquals("SW", WeatherCode.compass(225))
        assertTrue(OpenMeteo.forecastUrl(37.98, 23.72).startsWith("https://api.open-meteo.com/v1/forecast?latitude=37.98&longitude=23.72&current="))
        assertEquals("https://geocoding-api.open-meteo.com/v1/search?name=New+York&count=10&language=en&format=json", OpenMeteo.searchUrl("New York"))
    }

    @Test fun search() {
        val r = OpenMeteo.parseSearch("""{"results":[{"name":"Thessaloniki","latitude":40.64,"longitude":22.93,"country":"Greece","admin1":"Central Macedonia"}]}""")
        assertEquals("Thessaloniki, Central Macedonia, Greece", r[0].label)
        assertEquals(emptyList<GeoResult>(), OpenMeteo.parseSearch("""{"generationtime_ms":0.1}"""))
    }

    @Test fun copernicusAgainstFakeServer() {
        val requests = mutableListOf<Triple<String, Map<String, String>, String>>()
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server = s
        fun reply(ex: com.sun.net.httpserver.HttpExchange, code: Int, type: String, body: ByteArray) {
            requests += Triple(ex.requestURI.path,
                mapOf("auth" to (ex.requestHeaders.getFirst("Authorization") ?: ""), "type" to (ex.requestHeaders.getFirst("Content-Type") ?: "")),
                ex.requestBody.readBytes().toString(Charsets.UTF_8))
            ex.responseHeaders.add("Content-Type", type)
            ex.sendResponseHeaders(code, body.size.toLong()); ex.responseBody.use { it.write(body) }
        }
        s.createContext("/token") { reply(it, 200, "application/json", """{"access_token":"T1","expires_in":600}""".toByteArray()) }
        s.createContext("/api/v1/catalog/1.0.0/search") {
            reply(it, 200, "application/json", """{"type":"FeatureCollection","features":[
                {"properties":{"datetime":"2026-12-08T09:20:31Z","eo:cloud_cover":3.5}},
                {"properties":{"datetime":"2026-12-08T09:20:45Z","eo:cloud_cover":12}},
                {"properties":{"datetime":"2026-12-03T09:20:31.024Z","eo:cloud_cover":80}}]}""".toByteArray())
        }
        s.createContext("/api/v1/process") { reply(it, 200, "image/jpeg", byteArrayOf(-1, -40, -1)) }
        s.start()
        val base = "http://127.0.0.1:${s.address.port}"
        val now = Instant.parse("2026-12-11T12:00:00Z")
        val c = Copernicus("my id", "s&cret", "$base/token", base) { now }
        val box = BBox(23.0, 37.0, 24.0, 38.0)

        val scenes = c.scenes(box, days = 30)
        assertEquals(listOf(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 3)), scenes.map { it.date })
        assertEquals(3.5, scenes[0].cloudPct, 1e-9)
        assertEquals(1, c.scenes(box, maxCloud = 50.0).size)
        val jpeg = c.photo(box, LocalDate.of(2026, 12, 8), 512, 512)
        assertEquals(3, jpeg.size)

        // One token request, reused for the next three calls.
        assertEquals(listOf("/token", "/api/v1/catalog/1.0.0/search", "/api/v1/catalog/1.0.0/search", "/api/v1/process"), requests.map { it.first })
        assertEquals("grant_type=client_credentials&client_id=my+id&client_secret=s%26cret", requests[0].third)
        assertEquals("application/x-www-form-urlencoded", requests[0].second["type"])
        assertTrue(requests.drop(1).all { it.second["auth"] == "Bearer T1" })

        val cat = JSONObject(requests[1].third)
        assertEquals("2026-11-11T12:00:00Z/2026-12-11T12:00:00Z", cat.getString("datetime"))
        assertEquals("[23,37,24,38]", cat.getJSONArray("bbox").toString())
        val proc = JSONObject(requests[3].third)
        val filter = proc.getJSONObject("input").getJSONArray("data").getJSONObject(0).getJSONObject("dataFilter")
        assertEquals("2026-12-08T00:00:00Z", filter.getJSONObject("timeRange").getString("from"))
        assertEquals("2026-12-08T23:59:59Z", filter.getJSONObject("timeRange").getString("to"))
        assertEquals("image/jpeg", proc.getJSONObject("output").getJSONArray("responses").getJSONObject(0).getJSONObject("format").getString("type"))
        assertTrue(proc.getString("evalscript").startsWith("//VERSION=3"))
    }

    @Test fun httpErrorsAreExplained() {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server = s
        s.createContext("/") { ex -> val b = "{\"error\":\"invalid_client\"}".toByteArray(); ex.sendResponseHeaders(401, b.size.toLong()); ex.responseBody.use { it.write(b) } }
        s.start()
        try {
            Http.get("http://127.0.0.1:${s.address.port}/x")
            throw AssertionError("expected an error")
        } catch (e: HttpException) {
            assertEquals(401, e.code)
            assertTrue(e.message!!, e.message!!.contains("refused") && e.message!!.contains("invalid_client"))
        }
    }
}

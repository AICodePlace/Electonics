package com.aicodeplace.threatmap.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test fun parsesRealHello() {
        val m = Protocol.parse(res("hello.json")) as ServerMessage.Hello
        assertTrue(m.categories.any { it.id == "bruteforce" && it.label == "Brute force" })
        assertTrue(m.feeds.size >= 30)
        val keyed = m.feeds.first { it.id == "otx" }
        assertEquals("OTX_KEY", keyed.needsKey)
        assertTrue(m.feeds.any { it.enabled && it.count > 0 })
    }

    @Test fun parsesRealEvents() {
        val m = Protocol.parse(res("events.json")) as ServerMessage.Events
        assertTrue(m.events.isNotEmpty())
        val e = m.events.first()
        assertTrue(e.ip.isNotEmpty() && e.feedName.isNotEmpty())
        assertTrue(e.dst.estimated)
        assertTrue(e.src.lat in -90.0..90.0 && e.src.lon in -180.0..180.0)
    }

    @Test fun parsesRealStats() {
        val s = (Protocol.parse(res("stats.json")) as ServerMessage.Stats).stats
        assertTrue(s.indicators > 0)
        assertTrue(s.feedsOk > 0)
        assertTrue(s.datasetTopCountries.isNotEmpty())
        assertTrue(s.topPorts.any { it.port == 22 })
    }

    @Test fun toleratesMissingFieldsAndUnknownTypes() {
        val m = Protocol.parse("""{"type":"events","events":[{"id":1,"ip":"1.2.3.4","port":null,"src":{"lat":1,"lon":2},"dst":{"lat":3,"lon":4}},{"bad":true}]}""")
        val e = (m as ServerMessage.Events).events.single()
        assertNull(e.port)
        assertEquals("", e.category)
        assertEquals(ServerMessage.Unknown("future"), Protocol.parse("""{"type":"future","x":1}"""))
        assertEquals(ServerMessage.Ping, Protocol.parse("""{"type":"ping"}"""))
    }

    @Test fun serverUrls() {
        assertEquals("http://192.168.1.5:8080", ServerUrl.normalize(" 192.168.1.5:8080/ "))
        assertEquals("https://map.example.com", ServerUrl.normalize("https://map.example.com"))
        assertNull(ServerUrl.normalize(""))
        assertNull(ServerUrl.normalize("http://"))
        assertEquals("ws://10.0.0.2:8080/ws", ServerUrl.webSocket("http://10.0.0.2:8080", ""))
        assertEquals("wss://map.example.com/ws?token=a+b%26c", ServerUrl.webSocket("https://map.example.com", "a b&c"))
    }

    @Test fun projectionFitsAndCentres() {
        val p = MapProjection(1080f, 1920f) // portrait phone: width limits the map
        assertEquals(0f, p.x(-180.0), 0.01f)
        assertEquals(1080f, p.x(180.0), 0.01f)
        assertEquals(1920f / 2, (p.y(80.0) + p.y(-60.0)) / 2, 0.01f)
        assertEquals(p.y(-60.0), p.y(-89.0), 0.01f) // clamped
    }

    @Test fun arcTimingAndShape() {
        val t = ArcTiming(flightMs = 1000f, impactMs = 500f, tail = 0.3f)
        val (h0, tail0, a0) = t.at(0f)!!
        assertEquals(0f, h0); assertEquals(0f, tail0); assertEquals(1f, a0)
        val (h1, tail1, _) = t.at(500f)!!
        assertEquals(0.5f, h1, 1e-4f); assertEquals(0.2f, tail1, 1e-4f)
        assertEquals(0.5f, t.at(1250f)!!.third, 1e-4f)
        assertNull(t.at(1600f))
        val (cx, cy) = Arc.controlPoint(0f, 100f, 200f, 100f)
        assertEquals(100f, cx); assertTrue(cy < 100f) // bends upwards
        val out = FloatArray(2)
        Arc.point(0f, 100f, cx, cy, 200f, 100f, 1f, out)
        assertEquals(200f, out[0], 1e-4f)
    }

    @Test fun worldOutlines() {
        val w = World.parse(res("world.json"))
        assertTrue(w.size > 150)
        val de = w.first { it.cc == "DE" }
        assertTrue(de.rings.first().size >= 6 && de.rings.first().size % 2 == 0)
        assertTrue(w.any { it.cc == "FR" }) // Natural Earth's ISO_A2 is -99 for France; we use ISO_A2_EH
    }

    @Test fun liveCounterWindowAndFilter() {
        val c = LiveCounter(windowMs = 1000)
        fun ev(cat: String, cc: String, fresh: Boolean = false) = AttackEvent(1, 0, "f", "F", cat, fresh, "1.2.3.4", null, "", "",
            Place(0.0, 0.0, cc), Place(1.0, 1.0, "US", estimated = true))
        c.add(ev("scan", "CN"), 0); c.add(ev("scan", "CN", fresh = true), 500); c.add(ev("spam", "RU"), 900)
        assertEquals(3, c.perWindow(900))
        assertEquals(Count("scan", 2), c.byCategory(900).first())
        assertEquals(2, c.perWindow(1200)) // the first one left the window
        assertEquals(1L, c.fresh)
        val f = EventFilter(hiddenCategories = setOf("spam"), onlyFresh = true)
        assertFalse(f.accepts(ev("spam", "RU", fresh = true)))
        assertFalse(f.accepts(ev("scan", "CN")))
        assertTrue(f.accepts(ev("scan", "CN", fresh = true)))
    }

    @Test fun flags() {
        assertEquals("🇩🇪", flagEmoji("DE"))
        assertEquals("🏳", flagEmoji(""))
        assertNotNull(flagEmoji("us"))
    }
}

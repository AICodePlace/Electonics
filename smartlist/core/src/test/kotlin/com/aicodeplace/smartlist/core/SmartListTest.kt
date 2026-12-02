package com.aicodeplace.smartlist.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

class SmartListTest {
    private val today = LocalDate.of(2026, 12, 2)
    private fun trip(daysAgo: Long, vararg names: String) = Trip(date = today.minusDays(daysAgo), items = names.map { ListItem(name = it, aisle = Aisles.guess(it)) })

    // Olive oil every ~21 days, last 19 days ago → due in 2 days. Milk every 7 days, last 8 days ago → overdue.
    // Coffee every 14 days, last 3 days ago → not due. Birthday cake bought once → no rhythm.
    private val trips = listOf(
        trip(82, "Olive oil", "Coffee"), trip(61, "olive oil ", "Coffee", "Birthday cake"),
        trip(40, "Olive Oil", "Coffee"), trip(36, "Milk"), trip(29, "Milk"), trip(22, "Milk"), trip(19, "Olive oil"),
        trip(17, "Coffee"), trip(15, "Milk"), trip(8, "Milk"), trip(3, "Coffee"),
    )

    @Test fun rhythmsUseMedianGapAndMergeSpellings() {
        val r = Predictor.rhythms(trips).associateBy { it.key }
        assertEquals(4, r["olive oil"]!!.timesBought) // three spellings, one item
        assertEquals(21, r["olive oil"]!!.everyDays)
        assertEquals(7, r["milk"]!!.everyDays)
        assertNull(r["birthday cake"]!!.everyDays)
        assertEquals("usually every 3 weeks · last bought 19 days ago", r["olive oil"]!!.explain(today))
    }

    @Test fun dueBeforeRunningOut() {
        val due = Predictor.due(trips, today, leadDays = 2)
        assertEquals(listOf("milk", "olive oil"), due.map { it.rhythm.key }) // overdue first
        assertTrue(due.first().overdue)
        assertEquals(2L, due.first { it.rhythm.key == "olive oil" }.daysUntil)
        // Already on the list, or snoozed after being removed → not suggested.
        assertEquals(listOf("olive oil"), Predictor.due(trips, today, 2, exclude = setOf("milk")).map { it.rhythm.key })
        assertEquals(listOf("milk"), Predictor.due(trips, today, 2, snoozed = mapOf("olive oil" to today.plusDays(5))).map { it.rhythm.key })
    }

    @Test fun stoppedBuyingIsNotNagged() {
        val old = listOf(trip(200, "Baby formula"), trip(193, "Baby formula"), trip(186, "Baby formula"))
        assertTrue(Predictor.due(old, today).isEmpty())
    }

    @Test fun completionAndFavourites() {
        assertEquals("Olive oil", Predictor.complete(trips, "ol", emptySet()).first().name)
        // Milk and coffee are both bought 5 times; the tie goes to the one bought most recently.
        assertEquals(listOf("coffee", "milk"), Predictor.favourites(trips, emptySet()).take(2).map { it.key })
    }

    @Test fun aisleGuessing() {
        assertEquals("Cupboard", Aisles.guess("Extra virgin olive oil"))
        assertEquals("Frozen", Aisles.guess("Vanilla ice cream"))
        assertEquals("Dairy & eggs", Aisles.guess("Greek yogurt"))
        assertEquals("Household", Aisles.guess("Dishwasher tablets"))
        assertEquals("Fruit & veg", Aisles.guess("Cherry tomatoes"))
        assertEquals("Other", Aisles.guess("Birthday card"))
        assertEquals("Bakery", Aisles.guess("Birthday cake", mapOf("birthday cake" to "Bakery"))) // user's choice wins
        assertEquals("week", humanDays(7)); assertEquals("10 days", humanDays(10)); assertEquals("2 months", humanDays(61))
    }

    @Test fun backupRoundTripAndMerge() {
        val s = State(listOf(ListItem(name = "Bread", aisle = "Bakery")), trips, mapOf("milk" to today), mapOf("birthday cake" to "Bakery"))
        val back = State.parseBackup(s.toJson().toString(2))
        assertEquals(s.list, back.list); assertEquals(trips.sortedByDescending { it.date }, back.trips)
        assertEquals(today, back.snoozed["milk"]); assertEquals("Bakery", back.aisles["birthday cake"])
        val merged = back.mergedWith(s)
        assertEquals(back.trips.size, merged.trips.size) // no duplicate trips
        assertEquals(1, merged.list.size)
        try { State.parseBackup("{\"kind\":\"aichef-backup\"}"); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("SmartList")) }
        try { State.parseBackup("not json"); fail() } catch (e: IllegalArgumentException) {}
        assertEquals(0, State.fromJson(JSONObject()).trips.size)
    }
}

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

    @Test fun quantityLearningAndSteps() {
        val t = listOf(
            Trip(date = today.minusDays(30), items = listOf(ListItem(name = "Milk", quantity = "1"))),
            Trip(date = today.minusDays(20), items = listOf(ListItem(name = "Milk", quantity = "2"))),
            Trip(date = today.minusDays(10), items = listOf(ListItem(name = "Milk", quantity = "2"))),
            Trip(date = today.minusDays(3), items = listOf(ListItem(name = "Milk", quantity = ""))),
        )
        assertEquals("2", Predictor.rhythms(t).single().usualQuantity)
        assertEquals("2", Qty.step("", 1)); assertEquals("3 kg", Qty.step("2 kg", 1)); assertEquals("", Qty.step("2", -1))
        assertEquals("a bunch", Qty.step("a bunch", 1)); assertEquals("", Qty.step("1", -1))
    }

    @Test fun boughtTogether() {
        val t = listOf(
            trip(40, "Spaghetti", "Tomato sauce", "Parmesan", "Milk"), trip(30, "Spaghetti", "Tomato sauce", "Bread"),
            trip(20, "Spaghetti", "Tomato sauce", "Parmesan"), trip(10, "Milk", "Bread"), trip(5, "Spaghetti", "Basil"),
        )
        assertEquals(listOf("tomato sauce", "parmesan"), Predictor.boughtWith(t, "spaghetti", emptySet()).map { it.key })
        assertEquals(listOf("parmesan"), Predictor.boughtWith(t, "spaghetti", setOf("tomato sauce")).map { it.key }) // already on list
        assertTrue(Predictor.boughtWith(t, "basil", emptySet()).isEmpty()) // bought once: no pattern yet
    }

    @Test fun severalListsAndWhereDueItemsGo() {
        val market = ShopList(name = "Market"); val pharmacy = ShopList(name = "Pharmacy")
        val trips = listOf(
            Trip(date = today.minusDays(60), items = listOf(ListItem(name = "Vitamins")), listId = pharmacy.id),
            Trip(date = today.minusDays(30), items = listOf(ListItem(name = "Vitamins")), listId = pharmacy.id),
        )
        val st = State(lists = listOf(market, pharmacy), activeId = market.id, trips = trips)
        val r = Predictor.due(st.trips, today).single().rhythm
        assertEquals("Pharmacy", st.listFor(r).name) // goes on the list it's bought from, not the open one
        assertEquals(setOf("bread"), st.mapList(market.id) { it.copy(items = listOf(ListItem(name = "Bread"))) }.onAnyList())
        // Aisle order: saved order first, new aisles appended.
        assertEquals(listOf("Bakery", "Drinks"), ShopList(name = "x", aisleOrder = listOf("Bakery", "Drinks")).order().take(2))
        assertEquals(AISLES.size, ShopList(name = "x", aisleOrder = listOf("Bakery")).order().size)
    }

    @Test fun incomingFromOtherAppIsCleaned() {
        assertEquals(listOf("Milk", "Eggs"), Incoming.clean(listOf(" Milk ", "milk", "", "Eggs\n")))
        assertEquals(50, Incoming.clean((1..80).map { "item $it" }).size)
        assertEquals(80, Incoming.clean(listOf("x".repeat(500))).single().length)
    }

    @Test fun firstStartSetupBuildsARhythm() {
        val seeded = Seed.trips(listOf(SeedEntry("Olive oil", 14, 21), SeedEntry("Milk", 7, 7), SeedEntry("", 3, 7)), today, "L1", "Supermarket")
        val r = Predictor.rhythms(seeded).associateBy { it.key }
        assertEquals(setOf("olive oil", "milk"), r.keys) // blank names ignored
        assertEquals(21, r["olive oil"]!!.everyDays); assertEquals(today.minusDays(14), r["olive oil"]!!.lastBought)
        assertEquals(7L, r["olive oil"]!!.daysUntilDue(today)) // every 3 weeks, bought 2 weeks ago → due in a week
        assertEquals(listOf("milk"), Predictor.due(seeded, today).map { it.rhythm.key }) // milk: weekly, bought a week ago → due now
        assertTrue(seeded.all { it.listId == "L1" && it.listName.contains("estimated") })
        assertEquals(7, Seed.defaultLast(14)); assertEquals(14, Seed.defaultLast(30))
        // Real purchases then pull the rhythm towards reality (gaps 21, 21, 11, 10 → median 16).
        val real = seeded + Trip(date = today.minusDays(3), items = listOf(ListItem(name = "Olive oil"))) + Trip(date = today.plusDays(7), items = listOf(ListItem(name = "Olive oil")))
        assertEquals(16, Predictor.rhythms(real).first { it.key == "olive oil" }.everyDays)
    }

    @Test fun backupRoundTripMigrationAndMerge() {
        val a = ShopList(name = "Supermarket", items = listOf(ListItem(name = "Bread", aisle = "Bakery")), aisleOrder = listOf("Bakery", "Fruit & veg"))
        val b = ShopList(name = "Pharmacy")
        val s = State(listOf(a, b), b.id, trips, mapOf("milk" to today), mapOf("birthday cake" to "Bakery"), mapOf("5201234567890" to "Feta 400 g"))
        val back = State.parseBackup(s.toJson().toString(2))
        assertEquals(s.lists, back.lists); assertEquals(b.id, back.activeId); assertEquals(trips.sortedByDescending { it.date }, back.trips)
        assertEquals(today, back.snoozed["milk"]); assertEquals("Bakery", back.aisles["birthday cake"]); assertEquals("Feta 400 g", back.barcodes["5201234567890"])

        // Version 1 files (single "list") still import.
        val v1 = JSONObject().put("kind", "smartlist-backup").put("version", 1)
            .put("list", org.json.JSONArray().put(ListItem(name = "Eggs").toJson()))
            .put("trips", org.json.JSONArray().put(trips[0].copy(listId = "").toJson()))
        val old = State.parseBackup(v1.toString())
        assertEquals("Supermarket", old.lists.single().name); assertEquals("Eggs", old.active.items.single().name)
        assertEquals(old.lists.single().id, old.trips.single().listId)

        // Merge: same-named list gets the new items once, trips aren't duplicated.
        val merged = back.mergedWith(old)
        assertEquals(2, merged.lists.size)
        assertEquals(listOf("Bread", "Eggs"), merged.lists.first { it.name == "Supermarket" }.items.map { it.name })
        assertEquals(back.trips.size, merged.trips.size)
        assertEquals(merged, merged.mergedWith(old)) // importing twice changes nothing

        try { State.parseBackup("{\"kind\":\"aichef-backup\"}"); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("SmartList")) }
        try { State.parseBackup("not json"); fail() } catch (e: IllegalArgumentException) {}
        try { State.parseBackup("{\"kind\":\"smartlist-backup\",\"version\":9}"); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("newer")) }
    }
}

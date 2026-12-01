package com.aicodeplace.pantry.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

class BackupTest {
    private val d = LocalDate.of(2026, 12, 1)
    private val items = listOf(
        Item("a", "Feta", "Cheeses", "Fridge", "200 g", d.plusDays(10)),
        Item("b", "Spaghetti", "Pasta & noodles", "Cupboard", "500 g"),
    )
    private val shopping = JSONArray().put(JSONObject().put("name", "Milk").put("note", "").put("done", false))
    private val favs = JSONArray().put(JSONObject().put("id", "1").put("recipe", JSONObject().put("title", "Greek salad")))

    @Test fun roundTrip() {
        val text = BackupFormat.write(Backup(items, shopping, favs, JSONObject().put("diet", "vegetarian").put("servings", 3), "2026-12-01T10:00"))
        assertTrue(!text.contains("Key", ignoreCase = false)) // nothing key-like is written
        val b = BackupFormat.read(text)
        assertEquals(items, b.items)
        assertEquals("Milk", b.shopping.getJSONObject(0).getString("name"))
        assertEquals("Greek salad", b.favourites.getJSONObject(0).getJSONObject("recipe").getString("title"))
        assertEquals(3, b.prefs.getInt("servings"))
    }

    @Test fun rejectsOtherFiles() {
        for (bad in listOf("hello", "{\"kind\":\"something-else\"}", "[1,2]")) {
            try { BackupFormat.read(bad); fail("accepted $bad") } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("backup")) }
        }
        try { BackupFormat.read("{\"kind\":\"aichef-backup\",\"version\":99}"); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("newer")) }
    }

    @Test fun mergeAvoidsDuplicates() {
        val other = listOf(
            Item("x", "feta", "Cheeses", "Fridge", "400 g", d.plusDays(20)),   // same name+place, later date → replaces, keeps local id
            Item("y", "Basil", "Fresh herbs", "Fridge"),                       // new
            Item("b", "Spaghetti", "Pasta & noodles", "Cupboard", "1 kg"),     // same id → updated
        )
        val (merged, changed) = BackupFormat.mergeItems(items, other)
        assertEquals(3, merged.size)
        assertEquals(3, changed)
        assertEquals("400 g", merged.first { it.id == "a" }.quantity)
        assertEquals("1 kg", merged.first { it.id == "b" }.quantity)
        val (again, changed2) = BackupFormat.mergeItems(merged, other)
        assertEquals(3, again.size); assertEquals(0, changed2) // importing twice changes nothing

        val (shop, added) = BackupFormat.mergeArray(shopping, JSONArray().put(JSONObject().put("name", "milk")).put(JSONObject().put("name", "Eggs"))) { it.optString("name") }
        assertEquals(2, shop.length()); assertEquals(1, added)
    }
}

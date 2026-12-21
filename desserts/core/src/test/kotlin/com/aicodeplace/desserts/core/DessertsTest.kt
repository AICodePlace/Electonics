package com.aicodeplace.desserts.core

import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.time.LocalDate

class DessertsTest {
    private val today = LocalDate.of(2026, 12, 21)
    private val cupboard = listOf(
        Item("1", "Plain flour"), Item("2", "Caster sugar"), Item("3", "Eggs", quantity = "6"),
        Item("4", "Butter", expires = today.plusDays(2)), Item("5", "Dark chocolate 70%"),
        Item("6", "Double cream", expires = today.minusDays(1)), Item("7", "Vanilla extract"), Item("8", "Walnuts"),
    )

    @Test fun categories() {
        assertEquals("Chocolate & cocoa", guessCategory("Dark chocolate 70%"))
        assertEquals("Biscuits & ready-made", guessCategory("Chocolate biscuits"))
        assertEquals("Flour & grains", guessCategory("Almond flour"))
        assertEquals("Raising & setting", guessCategory("Baking powder"))
        assertEquals("Dairy & eggs", guessCategory("Free-range eggs"))
        assertEquals("Butter & oils", guessCategory("Unsalted butter"))
        assertEquals("Sugar & sweeteners", guessCategory("Thyme honey"))
        assertEquals("Spices & flavourings", guessCategory("Vanilla extract"))
        assertEquals("Fruit", guessCategory("Strawberries"))
        assertEquals("Nuts & seeds", guessCategory("Walnuts"))
        assertEquals("Other", guessCategory("Chicken breast"))
    }

    @Test fun matching() {
        assertEquals("1", Match.find("all-purpose flour, sifted", cupboard)?.id)
        assertEquals("2", Match.find("granulated sugar", cupboard)?.id)
        assertEquals("3", Match.find("2 large eggs, beaten", cupboard)?.id)
        assertEquals("4", Match.find("unsalted butter, softened", cupboard)?.id)
        assertEquals("5", Match.find("dark chocolate", cupboard)?.id)
        assertEquals("6", Match.find("heavy cream", cupboard)?.id)
        assertEquals("8", Match.find("chopped walnuts", cupboard)?.id)
        assertNull(Match.find("strawberries", cupboard))
        assertNull(Match.find("icing sugar", listOf(Item("x", "Lemons"))))
    }

    @Test fun promptRespectsRequest() {
        val p = Prompts.recipes(cupboard, DessertRequest(kind = "Chocolate", maxMinutes = 30, noOven = true, maxToBuy = 0, diet = "no nuts", servings = 4), today)
        assertTrue(p.contains("Butter — USE SOON, expires in 2 days"))
        assertTrue(p.contains("Double cream — EXPIRED 1 days ago"))
        assertTrue(p.contains("of this kind: chocolate"))
        assertTrue(p.contains("No oven"))
        assertTrue(p.contains("Use ONLY what I have"))
        assertTrue(p.contains("no nuts"))
        assertTrue(p.contains("for 4 people"))
        assertFalse(p.contains("lighter"))
    }

    @Test fun parsesAndChecksAgainstCupboard() {
        val j = JSONObject().put("title", "Chocolate mousse").put("summary", "Airy").put("kind", "Chocolate").put("minutes", 20).put("wait_minutes", 180)
            .put("servings", 4).put("difficulty", "Easy").put("equipment", "No-bake").put("tips", "").put("calories_per_serving", "350")
            .put("ingredients", JSONArray().put(JSONObject().put("name", "dark chocolate").put("amount", "150 g"))
                .put(JSONObject().put("name", "eggs").put("amount", "3")).put(JSONObject().put("name", "pinch of salt").put("amount", ""))
                .put(JSONObject().put("name", "raspberries").put("amount", "100 g")))
            .put("steps", JSONArray().put("Melt").put("Fold"))
        val d = Dessert.fromJson(j, cupboard)
        assertEquals(listOf("raspberries"), d.missing.map { it.name })
        assertEquals("20 min + 3 h to set", d.timeText())
        assertTrue(d.asText().contains("No-bake"))
        assertEquals("1 h 30 min", Dessert.dur(90))
    }

    @Test fun aichefImportSkipsMeatAndDuplicates() {
        val rows = listOf(
            mapOf("name" to "Chicken thighs", "category" to "Meat"),
            mapOf("name" to "Olive oil", "category" to "Sauces, oils & vinegars"),
            mapOf("name" to "Spaghetti", "category" to "Pasta & noodles"),
            mapOf("name" to "Greek yogurt", "category" to "Milk, butter & yogurt", "quantity" to "500 g", "expires" to "2026-12-24"),
            mapOf("name" to "Free-range eggs", "category" to "Eggs"),
            mapOf("name" to "Lemons", "category" to "Fruit"),
            mapOf("name" to "\u0007", "category" to "Other"),
        )
        val got = fromAichef(rows, cupboard)
        assertEquals(listOf("Olive oil", "Greek yogurt", "Lemons"), got.map { it.name })
        assertTrue(got.all { it.fromAichef })
        assertEquals(LocalDate.of(2026, 12, 24), got[1].expires)
    }

    @Test fun scanAndPaste() {
        val j = JSONObject().put("items", JSONArray().put(JSONObject().put("name", "Cocoa powder").put("category", "Nonsense").put("quantity", "").put("keeps_days", 0))
            .put(JSONObject().put("name", "Double cream").put("category", "Dairy & eggs").put("quantity", "300 ml").put("keeps_days", 5)))
        val items = Prompts.parseScan(j, today)
        assertEquals("Chocolate & cocoa", items[0].category); assertNull(items[0].expires)
        assertEquals(today.plusDays(5), items[1].expires)
        assertFalse(Prompts.manualRecipes(cupboard, DessertRequest()).isBlank())
        assertEquals(0, Prompts.extractJson("Here you go:\n```json\n{\"recipes\": []}\n```")!!.getJSONArray("recipes").length())
    }

    @Test fun backupRoundTripAndMerge() {
        val favs = JSONArray().put(JSONObject().put("id", "1").put("recipe", JSONObject().put("title", "Tiramisu")))
        val text = BackupFormat.write(Backup(cupboard, favs, JSONObject().put("servings", 8), "2026-12-21T10:00"))
        val b = BackupFormat.read(text)
        assertEquals(cupboard, b.items)
        assertEquals(8, b.prefs.getInt("servings"))
        val incoming = b.copy(items = listOf(Item("z", "Butter"), Item("y", "Honey")), favourites = JSONArray().put(JSONObject().put("id", "2").put("recipe", JSONObject().put("title", "Baklava"))).put(favs.get(0)))
        val (items, f, added) = BackupFormat.merge(cupboard, favs, incoming)
        assertEquals(cupboard.size + 1, items.size)
        assertEquals(2, f.length())
        assertEquals(2, added)
        assertTrue(runCatching { BackupFormat.read("{\"kind\":\"aichef-backup\"}") }.isFailure)
    }

    @Test fun claudeRequestShape() {
        val bodies = ArrayList<JSONObject>()
        val answer = JSONObject().put("recipes", JSONArray()).toString()
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/messages") { ex ->
                bodies += JSONObject(ex.requestBody.readBytes().decodeToString())
                val r = JSONObject().put("id", "m").put("type", "message").put("role", "assistant").put("model", "claude-opus-5-5")
                    .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", answer)))
                    .put("stop_reason", "end_turn").put("stop_sequence", JSONObject.NULL).put("usage", JSONObject().put("input_tokens", 1).put("output_tokens", 1))
                    .toString().toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, r.size.toLong()); ex.responseBody.use { it.write(r) }
            }
            start()
        }
        try {
            ClaudeVision("sk-ant-api03-x", baseUrl = "http://127.0.0.1:${s.address.port}").json(null, Prompts.SYSTEM, Prompts.recipes(cupboard, DessertRequest(), today), Prompts.SCHEMA)
            val body = bodies.single()
            assertEquals("claude-opus-5-5", body.getString("model"))
            val props = body.getJSONObject("output_config").getJSONObject("format").getJSONObject("schema").getJSONObject("properties")
                .getJSONObject("recipes").getJSONObject("items").getJSONObject("properties")
            assertEquals("integer", props.getJSONObject("wait_minutes").getString("type"))
            assertTrue(body.getString("system").contains("pastry"))
        } finally { s.stop(0) }
    }
}

package com.aicodeplace.pantry.core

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

class PantryTest {
    private val today = LocalDate.of(2026, 12, 1)
    private val pantry = listOf(
        Item("1", "Basil", "Fresh herbs", "Fridge", expires = today.plusDays(2)),
        Item("2", "Cherry tomatoes", "Vegetables", "Fridge", "250 g", expires = today.plusDays(5)),
        Item("3", "Spaghetti", "Pasta & noodles", "Cupboard", "500 g"),
        Item("4", "Olive oil", "Sauces, oils & vinegars"),
        Item("5", "Garlic", "Vegetables"),
        Item("6", "Feta cheese", "Cheeses", "Fridge", expires = today.minusDays(3)),
        Item("7", "Dried oregano", "Dried herbs & spices", "Spice rack"),
    )

    @Test fun matching() {
        assertEquals("1", Match.find("fresh basil leaves", pantry)?.id)
        assertEquals("2", Match.find("Tomatoes, halved", pantry)?.id)
        assertEquals("4", Match.find("2 tbsp extra virgin olive oil", pantry)?.id)
        assertEquals("5", Match.find("3 cloves garlic, minced", pantry)?.id)
        assertEquals("7", Match.find("oregano", pantry)?.id)
        assertEquals("3", Match.find("spaghetti", pantry)?.id)
        assertNull(Match.find("Parmesan", pantry))
        assertNull(Match.find("chicken breast", pantry))
    }

    @Test fun promptFlagsExpiringAndExpired() {
        val p = Prompts.recipes(pantry, RecipeRequest(meal = "Dinner", maxMinutes = 30, maxToBuy = 0, diet = "vegetarian"), today)
        assertTrue(p.contains("Basil — USE SOON, expires in 2 days"))
        assertTrue(p.contains("Feta cheese — EXPIRED 3 days ago"))
        assertTrue(p.contains("Use ONLY ingredients from my pantry"))
        assertTrue(p.contains("vegetarian"))
        assertTrue(p.indexOf("Feta") < p.indexOf("Spaghetti")) // soonest expiry listed first
    }

    @Test fun recipeIngredientsCheckedAgainstPantry() {
        val j = JSONObject().put("recipes", JSONArray().put(JSONObject()
            .put("title", "Spaghetti al pomodoro").put("summary", "Quick").put("cuisine", "Italian").put("minutes", 20).put("servings", 2)
            .put("difficulty", "easy").put("tips", "").put("calories_per_serving", "550")
            .put("ingredients", JSONArray()
                .put(JSONObject().put("name", "spaghetti").put("amount", "200 g"))
                .put(JSONObject().put("name", "cherry tomatoes").put("amount", "250 g"))
                .put(JSONObject().put("name", "fresh basil").put("amount", "a handful"))
                .put(JSONObject().put("name", "Parmesan").put("amount", "30 g"))
                .put(JSONObject().put("name", "Salt").put("amount", "to taste")))
            .put("steps", JSONArray().put("Boil pasta").put("Make sauce"))))
        val r = Prompts.parseRecipes(j, pantry).single()
        assertEquals(listOf("Parmesan"), r.missing.map { it.name })
        assertTrue(r.ingredients.first { it.name == "Salt" }.have) // staple
        assertTrue(r.asText().contains("1. Boil pasta"))
    }

    @Test fun scanParsing() {
        val j = JSONObject().put("items", JSONArray()
            .put(JSONObject().put("name", "Greek yogurt").put("category", "Milk, butter & yogurt").put("location", "Fridge").put("quantity", "2 pots").put("keeps_days", 10))
            .put(JSONObject().put("name", "Cumin").put("category", "Spices").put("location", "Spice rack").put("quantity", "").put("keeps_days", 0)))
        val items = Prompts.parseScan(j, today)
        assertEquals(today.plusDays(10), items[0].expires)
        assertEquals("Dried herbs & spices", items[1].category) // loose AI category mapped
        assertNull(items[1].expires)
    }

    @Test fun categoriesFromOlderVersionsAndAi() {
        assertEquals("Fresh herbs", normalizeCategory("Herbs & spices", "Basil"))
        assertEquals("Dried herbs & spices", normalizeCategory("Herbs & spices", "Cumin"))
        assertEquals("Fish & seafood", normalizeCategory("Meat & fish", "Salmon fillet"))
        assertEquals("Meat", normalizeCategory("Meat & fish", "Minced beef"))
        assertEquals("Cheeses", normalizeCategory("Dairy & eggs", "Feta"))
        assertEquals("Eggs", normalizeCategory("Dairy & eggs", "Free-range eggs"))
        assertEquals("Pasta & noodles", normalizeCategory("Grains, pasta & bread", "Penne"))
        assertEquals("Bread & bakery", normalizeCategory("Grains, pasta & bread", "Pitta bread"))
        assertEquals("Rice & grains", normalizeCategory("Grains, pasta & bread", "Basmati rice"))
        assertEquals("Cheeses", normalizeCategory("cheese"))
        assertEquals("Canned & jars", normalizeCategory("Canned goods"))
        assertEquals("Other", normalizeCategory("Household"))
        // Old saved data is migrated on load.
        val old = JSONArray().put(JSONObject().put("name", "Parmesan").put("category", "Dairy & eggs"))
        assertEquals("Cheeses", Item.listFromJson(old).single().category)
    }

    @Test fun itemJsonRoundTrip() {
        val back = Item.listFromJson(JSONArray(Item.listToJson(pantry).toString()))
        assertEquals(pantry, back)
    }

    @Test fun claudeTextOnlyRequestHasNoImage() {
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
            ClaudeVision("sk-ant-api03-x", baseUrl = "http://127.0.0.1:${s.address.port}")
                .json(null, Prompts.RECIPE_SYSTEM, Prompts.recipes(pantry, RecipeRequest(), today), Prompts.RECIPE_SCHEMA)
            val content = bodies.single().getJSONArray("messages").getJSONObject(0).getJSONArray("content")
            assertEquals(1, content.length()); assertEquals("text", content.getJSONObject(0).getString("type"))
            val schema = bodies.single().getJSONObject("output_config").getJSONObject("format").getJSONObject("schema")
            assertEquals("integer", schema.getJSONObject("properties").getJSONObject("recipes").getJSONObject("items").getJSONObject("properties").getJSONObject("minutes").getString("type"))
        } finally { s.stop(0) }
    }

    @Test fun pastedJson() {
        assertFalse(Prompts.manualRecipes(pantry, RecipeRequest()).isBlank())
        assertEquals(0, Prompts.extractJson("Sure!\n```json\n{\"recipes\": []}\n```")!!.getJSONArray("recipes").length())
    }
}

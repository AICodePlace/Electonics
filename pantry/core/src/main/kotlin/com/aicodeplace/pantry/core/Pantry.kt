package com.aicodeplace.pantry.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Categories used for the "At home" index, with an icon each. */
val CATEGORY_ICONS: LinkedHashMap<String, String> = linkedMapOf(
    "Meat" to "🥩", "Fish & seafood" to "🐟", "Cheeses" to "🧀", "Milk, butter & yogurt" to "🥛", "Eggs" to "🥚",
    "Pasta & noodles" to "🍝", "Rice & grains" to "🍚", "Bread & bakery" to "🍞", "Fresh herbs" to "🌿", "Dried herbs & spices" to "🧂",
    "Vegetables" to "🥕", "Fruit" to "🍎", "Beans & legumes" to "🫘", "Baking" to "🧁", "Canned & jars" to "🥫",
    "Sauces, oils & vinegars" to "🫒", "Nuts & seeds" to "🥜", "Frozen" to "🧊", "Snacks & sweets" to "🍫", "Drinks" to "🧃", "Other" to "📦",
)
val CATEGORIES: List<String> = CATEGORY_ICONS.keys.toList()

fun categoryIcon(c: String) = CATEGORY_ICONS[c] ?: "📦"

/** Where things in a category are usually kept. */
fun defaultLocationFor(category: String) = when (category) {
    "Meat", "Fish & seafood", "Cheeses", "Milk, butter & yogurt", "Eggs", "Fresh herbs", "Vegetables" -> "Fridge"
    "Frozen" -> "Freezer"
    "Dried herbs & spices" -> "Spice rack"
    "Fruit" -> "Fruit bowl"
    else -> "Cupboard"
}

/**
 * Maps any category text (older app versions, or what the AI writes) onto [CATEGORIES]:
 * exact name first, then the older broad names, then keywords ("Spices" → Dried herbs & spices).
 */
fun normalizeCategory(raw: String, itemName: String = ""): String {
    val c = raw.trim()
    CATEGORIES.firstOrNull { it.equals(c, ignoreCase = true) }?.let { return it }
    val n = itemName.lowercase()
    when (c.lowercase()) {
        "herbs & spices" -> return if (n.startsWith("fresh") || n in setOf("basil", "parsley", "coriander", "cilantro", "mint", "dill", "chives")) "Fresh herbs" else "Dried herbs & spices"
        "meat & fish" -> return if (listOf("fish", "salmon", "tuna", "cod", "shrimp", "prawn", "squid", "octopus", "mussel", "sardine", "anchov").any { n.contains(it) }) "Fish & seafood" else "Meat"
        "dairy & eggs" -> return if (n.contains("egg")) "Eggs" else if (listOf("cheese", "feta", "parmesan", "mozzarella", "cheddar", "halloumi", "ricotta", "gouda", "brie").any { n.contains(it) }) "Cheeses" else "Milk, butter & yogurt"
        "grains, pasta & bread" -> return if (listOf("pasta", "spaghetti", "penne", "noodle", "macaroni", "lasagn", "orzo", "tagliatelle", "fusilli").any { n.contains(it) }) "Pasta & noodles"
            else if (listOf("bread", "pitta", "pita", "tortilla", "bun", "roll", "toast", "cracker").any { n.contains(it) }) "Bread & bakery" else "Rice & grains"
    }
    val k = (c + " " + n).lowercase()
    val keywords = listOf(
        "seafood" to "Fish & seafood", "fish" to "Fish & seafood", "cheese" to "Cheeses", "meat" to "Meat", "poultry" to "Meat", "chicken" to "Meat",
        "egg" to "Eggs", "dairy" to "Milk, butter & yogurt", "milk" to "Milk, butter & yogurt", "yog" to "Milk, butter & yogurt",
        "pasta" to "Pasta & noodles", "noodle" to "Pasta & noodles", "rice" to "Rice & grains", "grain" to "Rice & grains", "cereal" to "Rice & grains",
        "bread" to "Bread & bakery", "bakery" to "Bread & bakery", "spice" to "Dried herbs & spices", "herb" to "Fresh herbs",
        "veg" to "Vegetables", "fruit" to "Fruit", "legume" to "Beans & legumes", "bean" to "Beans & legumes", "lentil" to "Beans & legumes",
        "bak" to "Baking", "flour" to "Baking", "can" to "Canned & jars", "jar" to "Canned & jars", "tin" to "Canned & jars",
        "sauce" to "Sauces, oils & vinegars", "oil" to "Sauces, oils & vinegars", "vinegar" to "Sauces, oils & vinegars", "condiment" to "Sauces, oils & vinegars",
        "nut" to "Nuts & seeds", "seed" to "Nuts & seeds", "frozen" to "Frozen", "snack" to "Snacks & sweets", "sweet" to "Snacks & sweets",
        "drink" to "Drinks", "beverage" to "Drinks",
    )
    return keywords.firstOrNull { k.contains(it.first) }?.second ?: "Other"
}
val LOCATIONS = listOf("Fridge", "Freezer", "Cupboard", "Spice rack", "Fruit bowl", "Other")

/** One thing in the pantry. [expires] is an ISO date or null. */
data class Item(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val category: String = "Other",
    val location: String = "Cupboard",
    val quantity: String = "",
    val expires: LocalDate? = null,
    val notes: String = "",
    val added: LocalDate = LocalDate.now(),
) {
    fun daysLeft(today: LocalDate = LocalDate.now()): Long? = expires?.let { ChronoUnit.DAYS.between(today, it) }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("category", category).put("location", location)
        .put("quantity", quantity).put("expires", expires?.toString() ?: "").put("notes", notes).put("added", added.toString())

    companion object {
        fun fromJson(o: JSONObject) = Item(
            o.optString("id").ifBlank { UUID.randomUUID().toString() }, o.getString("name"), normalizeCategory(o.optString("category", "Other"), o.getString("name")),
            o.optString("location", "Cupboard"), o.optString("quantity"),
            o.optString("expires").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            o.optString("notes"), o.optString("added").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now(),
        )

        fun listToJson(items: List<Item>) = JSONArray(items.map { it.toJson() })
        fun listFromJson(a: JSONArray) = (0 until a.length()).mapNotNull { runCatching { fromJson(a.getJSONObject(it)) }.getOrNull() }
    }
}

/**
 * Loose ingredient matching ("Fresh basil leaves" ↔ "Basil", "tomatoes" ↔ "Cherry tomato"), used to
 * mark recipe ingredients as "have" or "buy" from the real pantry instead of trusting the AI.
 */
object Match {
    private val filler = setOf(
        "fresh", "dried", "ground", "chopped", "sliced", "diced", "minced", "large", "small", "medium", "whole", "of", "a", "an",
        "the", "and", "or", "to", "taste", "leaves", "leaf", "sprig", "sprigs", "clove", "cloves", "pinch", "handful", "optional",
        "extra", "virgin", "finely", "roughly", "for", "serving", "garnish", "can", "tin", "jar", "pack", "packet", "bunch", "piece", "pieces",
        "g", "kg", "ml", "l", "tbsp", "tsp", "cup", "cups", "oz", "lb", "x",
    )

    fun words(s: String): Set<String> = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(' ')
        .map { it.trim() }.filter { it.isNotEmpty() && it !in filler && it.none(Char::isDigit) }
        .map(::singular).toSet()

    private fun singular(w: String) = when {
        w.length > 4 && w.endsWith("oes") -> w.dropLast(2)       // tomatoes → tomato
        w.length > 4 && w.endsWith("ies") -> w.dropLast(3) + "y"  // berries → berry
        w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
        else -> w
    }

    /** The pantry item that best covers [ingredient], or null. */
    fun find(ingredient: String, pantry: List<Item>): Item? {
        val iw = words(ingredient)
        if (iw.isEmpty()) return null
        return pantry.map { it to words(it.name) }
            .filter { (_, pw) -> pw.isNotEmpty() && (iw.containsAll(pw) || pw.containsAll(iw) || iw.intersect(pw).any { it.length >= 4 }) }
            .maxByOrNull { (_, pw) -> iw.intersect(pw).size * 10 - (pw.size - iw.intersect(pw).size) }
            ?.first
    }
}

data class Ingredient(val name: String, val amount: String, val pantryItemId: String?) {
    val have get() = pantryItemId != null
}

data class Recipe(
    val title: String,
    val summary: String,
    val cuisine: String,
    val minutes: Int,
    val servings: Int,
    val difficulty: String,
    val ingredients: List<Ingredient>,
    val steps: List<String>,
    val tips: String,
    val calories: String,
) {
    val missing get() = ingredients.filter { !it.have }

    fun toJson(): JSONObject = JSONObject().put("title", title).put("summary", summary).put("cuisine", cuisine).put("minutes", minutes)
        .put("servings", servings).put("difficulty", difficulty).put("tips", tips).put("calories_per_serving", calories)
        .put("ingredients", JSONArray(ingredients.map { JSONObject().put("name", it.name).put("amount", it.amount) }))
        .put("steps", JSONArray(steps))

    fun asText() = buildString {
        append(title).append("\n").append(summary).append("\n\n")
        append("$minutes min · serves $servings").append(if (calories.isNotBlank()) " · $calories kcal/serving" else "").append("\n\nIngredients:\n")
        ingredients.forEach { append("• ${it.amount} ${it.name}".replace("  ", " ").trim()).append('\n') }
        append("\nSteps:\n"); steps.forEachIndexed { i, s -> append("${i + 1}. $s\n") }
        if (tips.isNotBlank()) append("\nTips: $tips\n")
    }

    companion object {
        /** Parses one recipe and re-checks every ingredient against the real pantry. */
        fun fromJson(o: JSONObject, pantry: List<Item>): Recipe {
            fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotEmpty() } } ?: emptyList()
            val ings = o.optJSONArray("ingredients")?.let { a ->
                (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { i ->
                    val n = i.optString("name").trim()
                    Ingredient(n, i.optString("amount").trim(), if (isStaple(n)) STAPLE else Match.find(n, pantry)?.id)
                }
            } ?: emptyList()
            return Recipe(
                o.optString("title"), o.optString("summary"), o.optString("cuisine"), o.optInt("minutes"), o.optInt("servings", 2),
                o.optString("difficulty"), ings, list("steps"), o.optString("tips"), o.optString("calories_per_serving"),
            )
        }

        /** Water, salt and pepper are assumed to be in every kitchen. */
        const val STAPLE = "staple"
        private val staples = setOf("water", "salt", "pepper", "black pepper", "salt and pepper", "ice")
        fun isStaple(n: String) = n.lowercase().trim().removeSuffix(" (to taste)") in staples || Match.words(n).let { it.isNotEmpty() && it.all { w -> w in setOf("water", "salt", "pepper", "black", "ice") } }
    }
}

/** What the user wants from the recipe generator. */
data class RecipeRequest(
    val meal: String = "Any",
    val maxMinutes: Int = 0,
    val cuisine: String = "",
    val servings: Int = 2,
    /** 0 = only what I have; otherwise how many extra things they're happy to buy. */
    val maxToBuy: Int = 2,
    val diet: String = "",
    val wishes: String = "",
    val language: String = "English",
)

object Prompts {
    val RECIPE_SYSTEM = """
        You are a practical home cook. You suggest real, tasty recipes that use what the person already
        has, especially items close to their expiry date, so nothing goes to waste. Recipes must be
        realistic for a home kitchen, with clear amounts and short, numbered steps. Respect diets and
        allergies strictly. Assume only water, salt and pepper are always available.
    """.trimIndent()

    fun recipes(pantry: List<Item>, req: RecipeRequest, today: LocalDate = LocalDate.now()): String = buildString {
        append("My pantry:\n")
        pantry.sortedWith(compareBy({ it.expires ?: LocalDate.MAX }, { it.name })).forEach { i ->
            append("- ").append(i.name)
            if (i.quantity.isNotBlank()) append(" (").append(i.quantity).append(')')
            i.daysLeft(today)?.let { d -> append(if (d < 0) " — EXPIRED ${-d} days ago" else if (d <= 3) " — USE SOON, expires in $d days" else "") }
            append('\n')
        }
        append("\nSuggest 3 different recipes")
        if (req.meal != "Any") append(" for ").append(req.meal.lowercase())
        append(" for ${req.servings} ${if (req.servings == 1) "person" else "people"}.")
        if (req.maxMinutes > 0) append(" Ready in at most ${req.maxMinutes} minutes.")
        if (req.cuisine.isNotBlank()) append(" Cuisine: ${req.cuisine}.")
        append(if (req.maxToBuy == 0) " Use ONLY ingredients from my pantry (plus water, salt, pepper)." else " Each recipe may need at most ${req.maxToBuy} ingredients that are not in my pantry.")
        append(" Prefer items marked USE SOON. Do not use expired items.")
        if (req.diet.isNotBlank()) append(" Diet / allergies (strict): ${req.diet}.")
        if (req.wishes.isNotBlank()) append(" Wishes: ${req.wishes}.")
        append(" Write everything in ${req.language}. Name ingredients the way they appear in my pantry when you use them.")
    }

    private val str = mapOf("type" to "string")
    private val int = mapOf("type" to "integer")
    private fun obj(p: Map<String, Any>) = mapOf("type" to "object", "properties" to p, "required" to p.keys.toList(), "additionalProperties" to false)

    val RECIPE_SCHEMA: Map<String, Any> = obj(mapOf(
        "recipes" to mapOf("type" to "array", "items" to obj(linkedMapOf(
            "title" to str, "summary" to str, "cuisine" to str, "minutes" to int, "servings" to int, "difficulty" to str,
            "ingredients" to mapOf("type" to "array", "items" to obj(linkedMapOf("name" to str, "amount" to str))),
            "steps" to mapOf("type" to "array", "items" to str), "tips" to str, "calories_per_serving" to str,
        ))),
    ))

    fun parseRecipes(j: JSONObject, pantry: List<Item>): List<Recipe> =
        j.optJSONArray("recipes")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Recipe.fromJson(it, pantry) } } ?: emptyList()

    val SCAN_SYSTEM = """
        You list food items visible in a photo (groceries on a table, an open fridge, a cupboard, spice
        jars, a receipt) so they can be added to a home pantry list. Use short common names ("Basil",
        "Cherry tomatoes", "Greek yogurt"). Only list what you can actually see or read.
    """.trimIndent()

    fun scan(language: String) = "List every food item in this photo. category: one of ${CATEGORIES.joinToString(", ")}. " +
        "location: where it is usually kept, one of ${LOCATIONS.joinToString(", ")}. quantity: visible amount if clear, else empty. " +
        "keeps_days: typical days it keeps once bought, in that location (0 if long-lasting like dried spices or cans). Write names in $language."

    val SCAN_SCHEMA: Map<String, Any> = obj(mapOf(
        "items" to mapOf("type" to "array", "items" to obj(linkedMapOf("name" to str, "category" to str, "location" to str, "quantity" to str, "keeps_days" to int))),
    ))

    fun parseScan(j: JSONObject, today: LocalDate = LocalDate.now()): List<Item> =
        j.optJSONArray("items")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("name").isNotBlank() }.map { o ->
                val days = o.optInt("keeps_days", 0)
                Item(
                    name = o.optString("name").trim(),
                    category = normalizeCategory(o.optString("category"), o.optString("name")),
                    location = o.optString("location").takeIf { it in LOCATIONS } ?: "Cupboard",
                    quantity = o.optString("quantity").trim(),
                    expires = if (days in 1..3650) today.plusDays(days.toLong()) else null,
                    added = today,
                )
            }
        } ?: emptyList()

    /** No-key mode: what to paste into the Claude / Gemini app. */
    fun manualRecipes(pantry: List<Item>, req: RecipeRequest) = RECIPE_SYSTEM + "\n\n" + recipes(pantry, req) +
        "\n\nReply with ONLY a JSON object: {\"recipes\": [{title, summary, cuisine, minutes, servings, difficulty, ingredients: [{name, amount}], steps: [..], tips, calories_per_serving}]}"

    fun manualScan(language: String) = SCAN_SYSTEM + "\n\n" + scan(language) +
        "\n\nReply with ONLY a JSON object: {\"items\": [{name, category, location, quantity, keeps_days}]}"

    fun extractJson(text: String): JSONObject? {
        val t = text.replace(Regex("```[a-zA-Z]*"), "")
        val s = t.indexOf('{'); val e = t.lastIndexOf('}')
        return if (s >= 0 && e > s) runCatching { JSONObject(t.substring(s, e + 1)) }.getOrNull() else null
    }
}

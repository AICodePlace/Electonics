package com.aicodeplace.desserts.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Sections of the sweet cupboard, with an icon each. */
val CATEGORY_ICONS: LinkedHashMap<String, String> = linkedMapOf(
    "Flour & grains" to "🌾", "Sugar & sweeteners" to "🍯", "Dairy & eggs" to "🥚", "Butter & oils" to "🧈",
    "Chocolate & cocoa" to "🍫", "Fruit" to "🍓", "Nuts & seeds" to "🥜", "Spices & flavourings" to "🫙",
    "Raising & setting" to "🧪", "Biscuits & ready-made" to "🍪", "Other" to "📦",
)
val CATEGORIES: List<String> = CATEGORY_ICONS.keys.toList()
fun categoryIcon(c: String) = CATEGORY_ICONS[c] ?: "📦"

/**
 * Guesses the cupboard section from a name ("Dark chocolate 70%" → Chocolate & cocoa). Used for
 * quick-add, photo results and items read from AIChef. Checked in order, so "chocolate biscuits"
 * lands in Biscuits and "almond flour" in Flour.
 */
fun guessCategory(name: String): String {
    val n = " " + name.lowercase() + " "
    fun has(vararg w: String) = w.any { n.contains(it) }
    return when {
        has("biscuit", "cookie", "sponge finger", "ladyfinger", "savoiardi", "puff pastry", "filo", "phyllo", "shortcrust", "pastry", "wafer", "meringue", "graham", "digestive", "sprinkles", "marshmallow") -> "Biscuits & ready-made"
        has("flour", "semolina", "oat", "cornflour", "cornstarch", "corn starch", "rice", "breadcrumb", "polenta", "couscous", "bulgur") -> "Flour & grains"
        has("chocolate", "cocoa", "cacao", "nutella", "praline") -> "Chocolate & cocoa"
        has("baking powder", "baking soda", "bicarbonate", "yeast", "gelatin", "gelatine", "agar", "pectin", "cream of tartar") -> "Raising & setting"
        has("sugar", "honey", "syrup", "molasses", "treacle", "stevia", "sweetener", "caramel", "jam", "marmalade", "petimezi", "condensed") -> "Sugar & sweeteners"
        has("butter", " oil", "margarine", "lard", "shortening", "ghee") -> "Butter & oils"
        has("milk", "cream", "yogurt", "yoghurt", "egg", "mascarpone", "ricotta", "cheese", "kefir", "custard", "ice cream", "buttermilk", "anthotyros", "mizithra") -> "Dairy & eggs"
        has("almond", "walnut", "hazelnut", "pistachio", "pecan", "peanut", "cashew", "coconut", "sesame", "chia", "poppy", "seed", " nut", "tahini") -> "Nuts & seeds"
        has("vanilla", "cinnamon", "nutmeg", "clove", "ginger", "cardamom", "mastic", "mahleb", "mahlepi", "anise", "zest", "extract", "essence", "rose water", "orange blossom", "salt", "coffee", "espresso", "liqueur", "brandy", "rum", "cognac", "mint") -> "Spices & flavourings"
        has("apple", "pear", "banana", "berry", "berries", "strawberr", "raspberr", "blueberr", "cherry", "cherries", "lemon", "lime", "orange", "peach", "apricot", "plum", "grape", "fig", "date", "raisin", "sultana", "mango", "pineapple", "kiwi", "melon", "pomegranate", "quince", "rhubarb", "fruit", "pumpkin", "carrot") -> "Fruit"
        else -> "Other"
    }
}

/** Common things for sweets, shown as one-tap chips in the cupboard. */
val STAPLES: List<String> = listOf(
    "Flour", "Sugar", "Brown sugar", "Icing sugar", "Eggs", "Butter", "Milk", "Double cream", "Greek yogurt", "Baking powder",
    "Baking soda", "Vanilla", "Cocoa powder", "Dark chocolate", "Milk chocolate", "Honey", "Cinnamon", "Lemons", "Oranges", "Apples",
    "Bananas", "Oats", "Almonds", "Walnuts", "Gelatine", "Cornflour", "Condensed milk", "Mascarpone", "Biscuits", "Filo pastry",
)

/** One thing in the sweet cupboard. [expires] is optional (fresh cream, fruit). */
data class Item(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val category: String = guessCategory(name),
    val quantity: String = "",
    val expires: LocalDate? = null,
    /** True for items read live from AIChef's "At home" list (never stored in this app). */
    val fromAichef: Boolean = false,
) {
    fun daysLeft(today: LocalDate = LocalDate.now()): Long? = expires?.let { ChronoUnit.DAYS.between(today, it) }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("category", category).put("quantity", quantity).put("expires", expires?.toString() ?: "")

    companion object {
        fun fromJson(o: JSONObject): Item {
            val name = o.getString("name").trim()
            return Item(
                o.optString("id").ifBlank { UUID.randomUUID().toString() }, name,
                o.optString("category").takeIf { it in CATEGORIES } ?: guessCategory(name), o.optString("quantity"),
                o.optString("expires").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            )
        }
        fun listToJson(items: List<Item>) = JSONArray(items.map { it.toJson() })
        fun listFromJson(a: JSONArray) = (0 until a.length()).mapNotNull { runCatching { fromJson(a.getJSONObject(it)) }.getOrNull() }
    }
}

/** Categories in AIChef's "At home" list that never go into a dessert. */
private val AICHEF_SKIP = setOf("Meat", "Fish & seafood", "Pasta & noodles", "Beans & legumes", "Sauces, oils & vinegars")

/**
 * Turns AIChef's "At home" rows (name, AIChef category, quantity, expiry) into cupboard items, leaving
 * out what can't be in a dessert (meat, fish, pasta…) unless the name says otherwise (olive oil is
 * kept: it goes into Greek cakes). Names already in this app's cupboard are not repeated.
 */
fun fromAichef(rows: List<Map<String, String>>, own: List<Item>): List<Item> =
    rows.mapNotNull { r ->
        val name = r["name"]?.replace(Regex("\\p{Cntrl}"), " ")?.trim()?.take(80).orEmpty()
        if (name.isEmpty()) return@mapNotNull null
        val cat = guessCategory(name)
        if (r["category"] in AICHEF_SKIP && cat == "Other") return@mapNotNull null
        if (Match.find(name, own) != null) return@mapNotNull null
        Item(id = "aichef:" + name.lowercase(), name = name, category = cat, quantity = r["quantity"].orEmpty().take(30),
            expires = r["expires"]?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, fromAichef = true)
    }.distinctBy { it.name.lowercase() }

/**
 * Loose ingredient matching ("unsalted butter, softened" ↔ "Butter", "eggs" ↔ "Free-range eggs"),
 * used to mark recipe ingredients "have" or "buy" from the real cupboard instead of trusting the AI.
 */
object Match {
    private val filler = setOf(
        "fresh", "dried", "ground", "chopped", "sliced", "diced", "melted", "softened", "room", "temperature", "large", "small", "medium",
        "whole", "of", "a", "an", "the", "and", "or", "to", "taste", "pinch", "handful", "optional", "extra", "finely", "roughly", "for",
        "serving", "decorate", "decoration", "dusting", "garnish", "can", "tin", "jar", "pack", "packet", "piece", "pieces", "unsalted",
        "salted", "plain", "free", "range", "organic", "good", "quality", "cold", "warm", "beaten", "sifted", "grated", "zest", "juice",
        "g", "kg", "ml", "l", "tbsp", "tsp", "cup", "cups", "oz", "lb", "x", "stick", "sticks",
    )
    private val sameAs = mapOf(
        "caster" to "sugar", "granulated" to "sugar", "superfine" to "sugar", "confectioners" to "icing", "powdered" to "icing",
        "heavy" to "cream", "whipping" to "cream", "double" to "cream", "cornstarch" to "cornflour", "bicarbonate" to "soda",
        "gelatin" to "gelatine", "yoghurt" to "yogurt", "allpurpose" to "flour",
    )

    fun words(s: String): Set<String> = s.lowercase().replace("all-purpose", "allpurpose").replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(' ')
        .map { it.trim() }.filter { it.isNotEmpty() && it !in filler && it.none(Char::isDigit) }
        .map(::singular).map { sameAs[it] ?: it }.toSet()

    private fun singular(w: String) = when {
        w.length > 4 && w.endsWith("oes") -> w.dropLast(2)
        w.length > 4 && w.endsWith("ies") -> w.dropLast(3) + "y"
        w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
        else -> w
    }

    /** The cupboard item that best covers [ingredient], or null. */
    fun find(ingredient: String, cupboard: List<Item>): Item? {
        val iw = words(ingredient)
        if (iw.isEmpty()) return null
        return cupboard.map { it to words(it.name) }
            .filter { (_, pw) -> pw.isNotEmpty() && (iw.containsAll(pw) || pw.containsAll(iw) || iw.intersect(pw).any { it.length >= 5 }) }
            .maxByOrNull { (_, pw) -> iw.intersect(pw).size * 10 - (pw.size - iw.intersect(pw).size) }
            ?.first
    }
}

data class Ingredient(val name: String, val amount: String, val itemId: String?) {
    val have get() = itemId != null
}

data class Dessert(
    val title: String,
    val summary: String,
    val kind: String,
    /** Hands-on and cooking time. */
    val minutes: Int,
    /** Extra waiting time for chilling, setting or freezing (0 = none). */
    val waitMinutes: Int,
    val servings: Int,
    val difficulty: String,
    /** "Oven", "Hob", "No-bake", "Freezer"… */
    val equipment: String,
    val ingredients: List<Ingredient>,
    val steps: List<String>,
    val tips: String,
    val calories: String,
) {
    val missing get() = ingredients.filter { !it.have }

    fun timeText() = buildString {
        if (minutes > 0) append(dur(minutes))
        if (waitMinutes > 0) append(if (isEmpty()) "" else " + ").append(dur(waitMinutes)).append(" to set")
    }

    fun asText() = buildString {
        append(title).append("\n").append(summary).append("\n\n")
        append(listOf(timeText(), "serves $servings", equipment, if (calories.isNotBlank()) "$calories kcal/serving" else "").filter { it.isNotBlank() }.joinToString(" · "))
        append("\n\nIngredients:\n")
        ingredients.forEach { append("• ${it.amount} ${it.name}".replace("  ", " ").trim()).append('\n') }
        append("\nSteps:\n"); steps.forEachIndexed { i, s -> append("${i + 1}. $s\n") }
        if (tips.isNotBlank()) append("\nTips: $tips\n")
    }

    companion object {
        fun dur(m: Int) = if (m < 60) "$m min" else if (m % 60 == 0) "${m / 60} h" else "${m / 60} h ${m % 60} min"

        /** Water, ice and a pinch of salt are assumed to be in every kitchen. */
        const val STAPLE = "staple"
        fun isStaple(n: String) = Match.words(n).let { w -> w.isNotEmpty() && w.all { it in setOf("water", "ice", "salt", "boiling", "hot", "cube") } }

        /** Parses one dessert and re-checks every ingredient against the real cupboard. */
        fun fromJson(o: JSONObject, cupboard: List<Item>): Dessert {
            fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotEmpty() } } ?: emptyList()
            val ings = o.optJSONArray("ingredients")?.let { a ->
                (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { i ->
                    val n = i.optString("name").trim()
                    Ingredient(n, i.optString("amount").trim(), if (isStaple(n)) STAPLE else Match.find(n, cupboard)?.id)
                }
            } ?: emptyList()
            return Dessert(
                o.optString("title"), o.optString("summary"), o.optString("kind"), o.optInt("minutes"), o.optInt("wait_minutes"),
                o.optInt("servings", 6), o.optString("difficulty"), o.optString("equipment"), ings, list("steps"), o.optString("tips"),
                o.optString("calories_per_serving"),
            )
        }
    }
}

/** Kinds of dessert offered as chips. */
val KINDS = listOf("Any", "Cakes", "Cookies & bars", "Pies & tarts", "Creamy & puddings", "Frozen", "Fruit desserts", "Chocolate", "Syrup cakes & pastries", "Pancakes & crêpes")

/** What the person wants. */
data class DessertRequest(
    val kind: String = "Any",
    /** 0 = any; otherwise hands-on + cooking minutes (chilling time not counted). */
    val maxMinutes: Int = 0,
    val noOven: Boolean = false,
    val lighter: Boolean = false,
    val style: String = "",
    val servings: Int = 6,
    /** 0 = only what I have; otherwise how many extra things they're happy to buy. */
    val maxToBuy: Int = 2,
    val diet: String = "",
    val wishes: String = "",
    val language: String = "English",
    val count: Int = 4,
)

object Prompts {
    val SYSTEM = """
        You are an experienced home pastry cook. You suggest real, reliable dessert recipes that work in an
        ordinary home kitchen, built around what the person already has, especially things that need using
        soon. Give exact amounts (grams and spoons), oven temperatures in °C (and fan), tin or dish sizes,
        and short numbered steps with the signs to look for ("until golden", "a skewer comes out clean").
        Respect diets and allergies strictly. Assume only water, ice and salt are always available.
    """.trimIndent()

    fun recipes(cupboard: List<Item>, req: DessertRequest, today: LocalDate = LocalDate.now()): String = buildString {
        append("What I have:\n")
        cupboard.sortedWith(compareBy({ it.expires ?: LocalDate.MAX }, { it.name })).forEach { i ->
            append("- ").append(i.name)
            if (i.quantity.isNotBlank()) append(" (").append(i.quantity).append(')')
            i.daysLeft(today)?.let { d -> append(if (d < 0) " — EXPIRED ${-d} days ago" else if (d <= 3) " — USE SOON, expires in $d days" else "") }
            append('\n')
        }
        append("\nSuggest ${req.count} different desserts")
        if (req.kind != "Any") append(" of this kind: ").append(req.kind.lowercase())
        append(", each for ${req.servings} ${if (req.servings == 1) "person" else "people"}.")
        if (req.maxMinutes > 0) append(" Hands-on and baking time at most ${req.maxMinutes} minutes (chilling or setting time may be extra).")
        if (req.noOven) append(" No oven: only no-bake, hob, fridge or freezer desserts.")
        if (req.lighter) append(" Make them lighter: less sugar and fat, more fruit, but still a real treat.")
        if (req.style.isNotBlank()) append(" Style or cuisine: ${req.style}.")
        append(if (req.maxToBuy == 0) " Use ONLY what I have (plus water, ice and salt)." else " Each dessert may need at most ${req.maxToBuy} ingredients that I don't have.")
        append(" Use items marked USE SOON first. Never use expired items. Ignore things on my list that don't belong in a dessert.")
        if (req.diet.isNotBlank()) append(" Diet / allergies (strict): ${req.diet}.")
        if (req.wishes.isNotBlank()) append(" Wishes: ${req.wishes}.")
        append(" equipment: what it needs, e.g. Oven, Hob, No-bake, Freezer. wait_minutes: chilling, setting or freezing time (0 if none).")
        append(" Write everything in ${req.language}. Name ingredients the way they appear in my list when you use them.")
    }

    private val str = mapOf("type" to "string")
    private val int = mapOf("type" to "integer")
    private fun obj(p: Map<String, Any>) = mapOf("type" to "object", "properties" to p, "required" to p.keys.toList(), "additionalProperties" to false)

    val SCHEMA: Map<String, Any> = obj(mapOf(
        "recipes" to mapOf("type" to "array", "items" to obj(linkedMapOf(
            "title" to str, "summary" to str, "kind" to str, "minutes" to int, "wait_minutes" to int, "servings" to int,
            "difficulty" to str, "equipment" to str,
            "ingredients" to mapOf("type" to "array", "items" to obj(linkedMapOf("name" to str, "amount" to str))),
            "steps" to mapOf("type" to "array", "items" to str), "tips" to str, "calories_per_serving" to str,
        ))),
    ))

    fun recipeList(j: JSONObject): List<JSONObject> = j.optJSONArray("recipes")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()

    val SCAN_SYSTEM = """
        You list baking and dessert ingredients visible in a photo (a cupboard shelf, groceries on a table,
        an open fridge, a receipt) so they can be added to a sweet-cupboard list. Use short common names
        ("Plain flour", "Dark chocolate", "Double cream"). Only list what you can actually see or read.
    """.trimIndent()

    fun scan(language: String) = "List every ingredient in this photo that could go into a dessert. category: one of ${CATEGORIES.joinToString(", ")}. " +
        "quantity: visible amount if clear, else empty. keeps_days: typical days it keeps once opened or bought (0 if long-lasting, like flour or sugar). Write names in $language."

    val SCAN_SCHEMA: Map<String, Any> = obj(mapOf(
        "items" to mapOf("type" to "array", "items" to obj(linkedMapOf("name" to str, "category" to str, "quantity" to str, "keeps_days" to int))),
    ))

    fun parseScan(j: JSONObject, today: LocalDate = LocalDate.now()): List<Item> =
        j.optJSONArray("items")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("name").isNotBlank() }.map { o ->
                val name = o.optString("name").trim()
                val days = o.optInt("keeps_days", 0)
                Item(name = name, category = o.optString("category").takeIf { it in CATEGORIES } ?: guessCategory(name), quantity = o.optString("quantity").trim(),
                    expires = if (days in 1..3650) today.plusDays(days.toLong()) else null)
            }
        } ?: emptyList()

    /** No-key mode: what to paste into the Claude / Gemini app. */
    fun manualRecipes(cupboard: List<Item>, req: DessertRequest) = SYSTEM + "\n\n" + recipes(cupboard, req) +
        "\n\nReply with ONLY a JSON object: {\"recipes\": [{title, summary, kind, minutes, wait_minutes, servings, difficulty, equipment, ingredients: [{name, amount}], steps: [..], tips, calories_per_serving}]}"

    fun manualScan(language: String) = SCAN_SYSTEM + "\n\n" + scan(language) + "\n\nReply with ONLY a JSON object: {\"items\": [{name, category, quantity, keeps_days}]}"

    fun extractJson(text: String): JSONObject? {
        val t = text.replace(Regex("```[a-zA-Z]*"), "")
        val s = t.indexOf('{'); val e = t.lastIndexOf('}')
        return if (s >= 0 && e > s) runCatching { JSONObject(t.substring(s, e + 1)) }.getOrNull() else null
    }
}

/** Everything the app stores, in one file (API keys are never included). */
data class Backup(val items: List<Item>, val favourites: JSONArray, val prefs: JSONObject, val exportedAt: String)

object BackupFormat {
    const val KIND = "aidessert-backup"
    const val VERSION = 1

    fun write(b: Backup): String = JSONObject().put("kind", KIND).put("version", VERSION).put("exportedAt", b.exportedAt)
        .put("items", Item.listToJson(b.items)).put("favourites", b.favourites).put("prefs", b.prefs).toString(2)

    fun read(text: String): Backup {
        val j = try { JSONObject(text.removePrefix("\uFEFF")) } catch (_: Exception) { throw IllegalArgumentException("That file isn't an AIDessert backup (not JSON)") }
        require(j.optString("kind") == KIND) { "That file isn't an AIDessert backup" }
        require(j.optInt("version", 0) in 1..VERSION) { "This backup was made by a newer AIDessert — update the app first" }
        return Backup(Item.listFromJson(j.optJSONArray("items") ?: JSONArray()), j.optJSONArray("favourites") ?: JSONArray(), j.optJSONObject("prefs") ?: JSONObject(), j.optString("exportedAt"))
    }

    /** Adds items and favourites that aren't there yet (by name / title); returns the merged lists and how many were added. */
    fun merge(items: List<Item>, favs: JSONArray, b: Backup): Triple<List<Item>, JSONArray, Int> {
        val names = items.map { it.name.lowercase() }.toMutableSet()
        val newItems = b.items.filter { names.add(it.name.lowercase()) }
        val titles = (0 until favs.length()).mapNotNull { favs.optJSONObject(it)?.optJSONObject("recipe")?.optString("title")?.lowercase() }.toMutableSet()
        val out = JSONArray(favs.toString())
        var added = newItems.size
        for (k in 0 until b.favourites.length()) {
            val f = b.favourites.optJSONObject(k) ?: continue
            if (titles.add(f.optJSONObject("recipe")?.optString("title").orEmpty().lowercase())) { out.put(f); added++ }
        }
        return Triple(items + newItems, out, added)
    }
}

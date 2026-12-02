package com.aicodeplace.smartlist.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Aisles, in a typical walk through a supermarket. */
val AISLES: LinkedHashMap<String, String> = linkedMapOf(
    "Fruit & veg" to "🥕", "Bakery" to "🍞", "Meat & fish" to "🥩", "Dairy & eggs" to "🧀", "Cupboard" to "🥫",
    "Herbs & spices" to "🧂", "Frozen" to "🧊", "Drinks" to "🧃", "Snacks & sweets" to "🍫", "Household" to "🧽",
    "Personal care" to "🧴", "Baby" to "🍼", "Pets" to "🐾", "Other" to "🛒",
)

fun aisleIcon(a: String) = AISLES[a] ?: "🛒"

/** Same item, however it was typed: "Olive Oil " and "olive oil" are one item. */
fun keyOf(name: String) = name.trim().lowercase().replace(Regex("\\s+"), " ")

/** A line on the current shopping list. [auto] = added because it's due by your usual rhythm. */
data class ListItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val quantity: String = "",
    val aisle: String = "Other",
    val done: Boolean = false,
    val auto: Boolean = false,
    val note: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("quantity", quantity).put("aisle", aisle)
        .put("done", done).put("auto", auto).put("note", note)

    companion object {
        fun fromJson(o: JSONObject) = ListItem(
            o.optString("id").ifBlank { UUID.randomUUID().toString() }, o.getString("name"), o.optString("quantity"),
            o.optString("aisle", "Other"), o.optBoolean("done"), o.optBoolean("auto"), o.optString("note"),
        )
    }
}

/** One finished shopping trip: what was bought, on which day. */
data class Trip(val id: String = UUID.randomUUID().toString(), val date: LocalDate, val items: List<ListItem>) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("date", date.toString()).put("items", JSONArray(items.map { it.toJson() }))

    companion object {
        fun fromJson(o: JSONObject) = Trip(
            o.optString("id").ifBlank { UUID.randomUUID().toString() }, LocalDate.parse(o.getString("date")),
            o.optJSONArray("items")?.let { a -> (0 until a.length()).map { ListItem.fromJson(a.getJSONObject(it)) } } ?: emptyList(),
        )
    }
}

/** How often an item is bought, and when it's next due. */
data class Rhythm(
    val key: String,
    val name: String,
    val aisle: String,
    val timesBought: Int,
    /** Typical days between purchases (median), or null if bought only once. */
    val everyDays: Int?,
    val lastBought: LocalDate,
    /** 0–1: how regular the purchases are (1 = like clockwork). */
    val regularity: Double,
    val usualQuantity: String,
) {
    fun nextDue(): LocalDate? = everyDays?.let { lastBought.plusDays(it.toLong()) }
    fun daysUntilDue(today: LocalDate): Long? = nextDue()?.let { ChronoUnit.DAYS.between(today, it) }
    fun daysSince(today: LocalDate) = ChronoUnit.DAYS.between(lastBought, today)

    /** "usually every 3 weeks · last bought 19 days ago" */
    fun explain(today: LocalDate): String = buildString {
        everyDays?.let { append("usually every ").append(humanDays(it)).append(" · ") }
        val s = daysSince(today)
        append("last bought ").append(if (s == 0L) "today" else if (s == 1L) "yesterday" else "$s days ago")
    }
}

fun humanDays(d: Int): String = when {
    d <= 1 -> "day"
    d < 7 -> "$d days"
    d % 7 == 0 && d < 60 -> if (d == 7) "week" else "${d / 7} weeks"
    d < 14 -> "$d days"
    d < 60 -> "${(d / 7.0).roundToInt()} weeks"
    else -> "${(d / 30.0).roundToInt()} months"
}

data class Suggestion(val rhythm: Rhythm, val daysUntil: Long) {
    val overdue get() = daysUntil < 0
}

/**
 * Learns how often you buy each item from finished trips and tells you what's due.
 *  - Several purchases on the same day count once.
 *  - The interval is the median gap between purchases (robust to the odd early / late trip).
 *  - An item is "due" when its next date is within [leadDays] (or within 15% of its interval, if
 *    that's longer) — so you buy it just before it runs out.
 */
object Predictor {
    fun rhythms(trips: List<Trip>): List<Rhythm> {
        val byKey = HashMap<String, MutableList<Pair<LocalDate, ListItem>>>()
        for (t in trips) for (i in t.items) byKey.getOrPut(keyOf(i.name)) { ArrayList() }.add(t.date to i)
        return byKey.map { (key, list) ->
            val dates = list.map { it.first }.distinct().sorted()
            val gaps = dates.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }.filter { it > 0 }
            val latest = list.maxBy { it.first }.second
            val every = if (gaps.isEmpty()) null else median(gaps).coerceAtLeast(1)
            val regularity = if (gaps.size < 2) (if (gaps.size == 1) 0.5 else 0.0) else {
                val mean = gaps.average()
                val sd = sqrt(gaps.sumOf { (it - mean) * (it - mean) } / gaps.size)
                (1.0 - (sd / mean)).coerceIn(0.0, 1.0)
            }
            Rhythm(key, latest.name, latest.aisle, dates.size, every, dates.last(), regularity,
                list.map { it.second.quantity }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: "")
        }
    }

    fun due(trips: List<Trip>, today: LocalDate, leadDays: Int = 2, exclude: Set<String> = emptySet(), snoozed: Map<String, LocalDate> = emptyMap()): List<Suggestion> =
        rhythms(trips).mapNotNull { r ->
            val every = r.everyDays ?: return@mapNotNull null
            if (r.key in exclude) return@mapNotNull null
            if (snoozed[r.key]?.let { !today.isAfter(it) } == true) return@mapNotNull null
            val until = r.daysUntilDue(today)!!
            val lead = maxOf(leadDays.toLong(), (every * 0.15).roundToInt().toLong())
            // Very overdue (more than 3 intervals) probably means you stopped buying it.
            if (until <= lead && -until <= every * 3L) Suggestion(r, until) else null
        }.sortedBy { it.daysUntil }

    /** Most-bought items (for quick-add chips), not counting what's already on the list. */
    fun favourites(trips: List<Trip>, exclude: Set<String>, limit: Int = 12): List<Rhythm> =
        rhythms(trips).filter { it.key !in exclude }.sortedWith(compareByDescending<Rhythm> { it.timesBought }.thenByDescending { it.lastBought }).take(limit)

    /** Names from history starting with / containing what's typed, best matches first. */
    fun complete(trips: List<Trip>, typed: String, exclude: Set<String>, limit: Int = 6): List<Rhythm> {
        val q = keyOf(typed)
        if (q.isEmpty()) return emptyList()
        return rhythms(trips).filter { it.key !in exclude && it.key.contains(q) }
            .sortedWith(compareBy<Rhythm> { !it.key.startsWith(q) }.thenByDescending { it.timesBought }).take(limit)
    }

    /** When an auto-added item is removed: don't re-add it until halfway through its next cycle. */
    fun snoozeUntil(r: Rhythm, today: LocalDate): LocalDate = today.plusDays(maxOf(3, (r.everyDays ?: 14) / 2).toLong())

    private fun median(xs: List<Int>): Int {
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else ((s[s.size / 2 - 1] + s[s.size / 2]) / 2.0).roundToInt()
    }
}

/** Guesses the aisle from the name (the user's own choice for that item always wins). */
object Aisles {
    private val words: List<Pair<String, List<String>>> = listOf(
        "Fruit & veg" to listOf("apple", "banana", "orange", "lemon", "lime", "grape", "berry", "berries", "melon", "pear", "peach", "kiwi", "mango", "avocado",
            "tomato", "potato", "onion", "garlic", "carrot", "pepper", "cucumber", "lettuce", "salad", "spinach", "courgette", "zucchini", "aubergine",
            "eggplant", "broccoli", "cauliflower", "cabbage", "mushroom", "celery", "leek", "fruit", "veg", "parsley", "dill", "basil", "mint", "coriander"),
        "Bakery" to listOf("bread", "baguette", "roll", "bun", "croissant", "pitta", "pita", "tortilla", "wrap", "cake", "muffin", "bagel", "toast"),
        "Meat & fish" to listOf("chicken", "beef", "pork", "lamb", "mince", "steak", "sausage", "bacon", "ham", "turkey", "salami", "fish", "salmon", "tuna",
            "cod", "shrimp", "prawn", "squid", "octopus", "mussel", "sardine", "meat"),
        "Dairy & eggs" to listOf("milk", "cheese", "feta", "yogurt", "yoghurt", "butter", "cream", "egg", "mozzarella", "parmesan", "cheddar", "halloumi", "kefir"),
        "Herbs & spices" to listOf("oregano", "thyme", "rosemary", "cumin", "paprika", "cinnamon", "spice", "curry", "chilli", "nutmeg", "bay leaves"),
        "Frozen" to listOf("frozen", "ice cream", "ice", "pizza", "peas"),
        "Drinks" to listOf("water", "juice", "coffee", "tea", "beer", "wine", "cola", "soda", "lemonade", "drink"),
        "Snacks & sweets" to listOf("chocolate", "crisps", "chips", "biscuit", "cookie", "candy", "sweets", "nuts", "popcorn", "snack"),
        "Household" to listOf("soap", "detergent", "washing", "bleach", "toilet paper", "kitchen roll", "paper towel", "bin bag", "foil", "cling", "sponge",
            "dishwasher", "softener", "cleaner", "battery", "batteries", "bulb", "napkin", "tissues"),
        "Personal care" to listOf("shampoo", "conditioner", "toothpaste", "toothbrush", "deodorant", "razor", "shower gel", "lotion", "sunscreen", "plaster", "cotton"),
        "Baby" to listOf("nappies", "diapers", "baby", "wipes", "formula"),
        "Pets" to listOf("cat food", "dog food", "litter", "pet"),
        "Cupboard" to listOf("oil", "vinegar", "pasta", "spaghetti", "rice", "flour", "sugar", "salt", "beans", "lentil", "chickpea", "tin", "can", "sauce",
            "ketchup", "mayo", "mustard", "honey", "jam", "cereal", "oats", "stock", "noodle", "olives"),
    )

    fun guess(name: String, learned: Map<String, String> = emptyMap()): String {
        learned[keyOf(name)]?.let { return it }
        val n = " " + keyOf(name) + " "
        // Longest matching keyword wins ("ice cream" before "cream", "olive oil" → oil → Cupboard).
        return words.flatMap { (aisle, ws) -> ws.map { it to aisle } }
            .filter { (w, _) -> n.contains(w) }
            .maxByOrNull { it.first.length }?.second ?: "Other"
    }
}

/** The whole app state, also the backup file format. */
data class State(
    val list: List<ListItem> = emptyList(),
    val trips: List<Trip> = emptyList(),
    /** key → don't auto-add again before this date. */
    val snoozed: Map<String, LocalDate> = emptyMap(),
    /** key → aisle the user chose for that item. */
    val aisles: Map<String, String> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject().put("kind", KIND).put("version", 1)
        .put("list", JSONArray(list.map { it.toJson() })).put("trips", JSONArray(trips.map { it.toJson() }))
        .put("snoozed", JSONObject(snoozed.mapValues { it.value.toString() })).put("aisles", JSONObject(aisles))

    /** Adds [incoming]'s trips (no duplicates), list items not already on the list, and aisle choices. */
    fun mergedWith(incoming: State): State {
        val tripKeys = trips.map { t -> t.date.toString() + "|" + t.items.map { keyOf(it.name) }.sorted().joinToString(",") }.toMutableSet()
        val newTrips = incoming.trips.filter { t -> tripKeys.add(t.date.toString() + "|" + t.items.map { keyOf(it.name) }.sorted().joinToString(",")) }
        val onList = list.map { keyOf(it.name) }.toMutableSet()
        return copy(
            list = list + incoming.list.filter { onList.add(keyOf(it.name)) },
            trips = (trips + newTrips).sortedByDescending { it.date },
            aisles = incoming.aisles + aisles,
        )
    }

    companion object {
        const val KIND = "smartlist-backup"

        fun fromJson(j: JSONObject): State {
            require(j.optString("kind", KIND) == KIND) { "That file isn't a SmartList backup" }
            require(j.optInt("version", 1) <= 1) { "This backup was made by a newer SmartList — update the app first" }
            fun <T> arr(k: String, f: (JSONObject) -> T) = j.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { runCatching { f(a.getJSONObject(it)) }.getOrNull() } } ?: emptyList()
            val sn = j.optJSONObject("snoozed")
            val ai = j.optJSONObject("aisles")
            return State(
                arr("list", ListItem::fromJson), arr("trips", Trip::fromJson).sortedByDescending { it.date },
                sn?.keys()?.asSequence()?.associateWith { LocalDate.parse(sn.getString(it)) } ?: emptyMap(),
                ai?.keys()?.asSequence()?.associateWith { ai.getString(it) } ?: emptyMap(),
            )
        }

        /** Reads a backup file's text, with readable errors. */
        fun parseBackup(text: String): State {
            val j = try { JSONObject(text.removePrefix("﻿")) } catch (_: Exception) { throw IllegalArgumentException("That file isn't a SmartList backup (not JSON)") }
            require(j.optString("kind") == KIND) { "That file isn't a SmartList backup" }
            return fromJson(j)
        }
    }
}

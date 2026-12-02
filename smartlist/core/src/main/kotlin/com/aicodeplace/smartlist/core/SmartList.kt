package com.aicodeplace.smartlist.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Aisles, in a typical walk through a supermarket (each list can reorder them). */
val AISLES: LinkedHashMap<String, String> = linkedMapOf(
    "Fruit & veg" to "🥕", "Bakery" to "🍞", "Meat & fish" to "🥩", "Dairy & eggs" to "🧀", "Cupboard" to "🥫",
    "Herbs & spices" to "🧂", "Frozen" to "🧊", "Drinks" to "🧃", "Snacks & sweets" to "🍫", "Household" to "🧽",
    "Personal care" to "🧴", "Baby" to "🍼", "Pets" to "🐾", "Other" to "🛒",
)

fun aisleIcon(a: String) = AISLES[a] ?: "🛒"

/** Same item, however it was typed: "Olive Oil " and "olive oil" are one item. */
fun keyOf(name: String) = name.trim().lowercase().replace(Regex("\\s+"), " ")

/** A line on a shopping list. [auto] = added because it's due by your usual rhythm. */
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

/** One shopping list (e.g. "Supermarket", "Pharmacy"), with the aisle order of that shop. */
data class ShopList(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val items: List<ListItem> = emptyList(),
    val aisleOrder: List<String> = AISLES.keys.toList(),
) {
    /** Aisle order with any aisles missing from a saved order appended. */
    fun order(): List<String> = aisleOrder.filter { it in AISLES } + AISLES.keys.filter { it !in aisleOrder }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("aisleOrder", JSONArray(aisleOrder))
        .put("items", JSONArray(items.map { it.toJson() }))

    companion object {
        fun fromJson(o: JSONObject) = ShopList(
            o.optString("id").ifBlank { UUID.randomUUID().toString() }, o.optString("name", "Shopping"),
            o.optJSONArray("items")?.let { a -> (0 until a.length()).map { ListItem.fromJson(a.getJSONObject(it)) } } ?: emptyList(),
            o.optJSONArray("aisleOrder")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: AISLES.keys.toList(),
        )
    }
}

/** One finished shopping trip: what was bought, on which day, from which list. */
data class Trip(
    val id: String = UUID.randomUUID().toString(),
    val date: LocalDate,
    val items: List<ListItem>,
    val listId: String = "",
    val listName: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("date", date.toString()).put("listId", listId).put("listName", listName)
        .put("items", JSONArray(items.map { it.toJson() }))

    companion object {
        fun fromJson(o: JSONObject) = Trip(
            o.optString("id").ifBlank { UUID.randomUUID().toString() }, LocalDate.parse(o.getString("date")),
            o.optJSONArray("items")?.let { a -> (0 until a.length()).map { ListItem.fromJson(a.getJSONObject(it)) } } ?: emptyList(),
            o.optString("listId"), o.optString("listName"),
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
    /** The amount you usually buy (most common of your recent purchases), or "". */
    val usualQuantity: String,
    /** The list it was last bought from. */
    val lastListId: String,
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

/** Quantity helpers for the − / + buttons: "2" → "3", "2 kg" → "3 kg", "" → "2". */
object Qty {
    private val lead = Regex("^\\s*(\\d+)(.*)$")
    fun step(q: String, by: Int): String {
        val m = lead.find(q)
        val (n, rest) = if (m != null) m.groupValues[1].toInt() to m.groupValues[2] else (if (q.isBlank()) 1 else return q) to ""
        val next = (n + by).coerceAtLeast(1)
        return if (next == 1 && rest.isBlank()) "" else "$next$rest"
    }
}

/**
 * Learns from finished trips:
 *  - how often each item is bought (median gap between purchase days, robust to the odd early/late trip),
 *  - when it's next due (suggested within [leadDays], or 15% of its interval if longer),
 *  - how much you usually buy, which list you buy it from, and what you buy it together with.
 */
object Predictor {
    fun rhythms(trips: List<Trip>): List<Rhythm> {
        val byKey = HashMap<String, MutableList<Pair<Trip, ListItem>>>()
        for (t in trips) for (i in t.items) byKey.getOrPut(keyOf(i.name)) { ArrayList() }.add(t to i)
        return byKey.map { (key, list) ->
            val sorted = list.sortedBy { it.first.date }
            val dates = sorted.map { it.first.date }.distinct()
            val gaps = dates.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }.filter { it > 0 }
            val (lastTrip, latest) = sorted.last()
            val every = if (gaps.isEmpty()) null else median(gaps).coerceAtLeast(1)
            val regularity = if (gaps.size < 2) (if (gaps.size == 1) 0.5 else 0.0) else {
                val mean = gaps.average()
                val sd = sqrt(gaps.sumOf { (it - mean) * (it - mean) } / gaps.size)
                (1.0 - (sd / mean)).coerceIn(0.0, 1.0)
            }
            // Usual amount: most common among the last 5 purchases (newest wins a tie).
            val recentQty = sorted.takeLast(5).map { it.second.quantity.trim() }.filter { it.isNotEmpty() }
            val usual = recentQty.groupingBy { it }.eachCount().let { counts ->
                recentQty.reversed().maxByOrNull { counts[it] ?: 0 } ?: ""
            }
            Rhythm(key, latest.name, latest.aisle, dates.size, every, dates.last(), regularity, usual, lastTrip.listId)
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

    /** Names from history containing what's typed, those starting with it first. */
    fun complete(trips: List<Trip>, typed: String, exclude: Set<String>, limit: Int = 6): List<Rhythm> {
        val q = keyOf(typed)
        if (q.isEmpty()) return emptyList()
        return rhythms(trips).filter { it.key !in exclude && it.key.contains(q) }
            .sortedWith(compareBy<Rhythm> { !it.key.startsWith(q) }.thenByDescending { it.timesBought }).take(limit)
    }

    /**
     * "Often bought with": items that were in the same trip as [key] at least [minTogether] times and in
     * at least [minShare] of the trips that had [key]. Best first.
     */
    fun boughtWith(trips: List<Trip>, key: String, exclude: Set<String>, minTogether: Int = 2, minShare: Double = 0.4, limit: Int = 4): List<Rhythm> {
        val withKey = trips.filter { t -> t.items.any { keyOf(it.name) == key } }
        if (withKey.size < minTogether) return emptyList()
        val counts = HashMap<String, Int>()
        for (t in withKey) t.items.map { keyOf(it.name) }.toSet().filter { it != key }.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        val byKey = rhythms(trips).associateBy { it.key }
        return counts.filter { (k, c) -> c >= minTogether && c.toDouble() / withKey.size >= minShare && k !in exclude }
            .entries.sortedByDescending { it.value }.mapNotNull { byKey[it.key] }.take(limit)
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
        // Longest matching keyword wins ("ice cream" before "cream").
        return words.flatMap { (aisle, ws) -> ws.map { it to aisle } }
            .filter { (w, _) -> n.contains(w) }
            .maxByOrNull { it.first.length }?.second ?: "Other"
    }
}

/** Items sent to / from AIChef are validated before use (another app is the sender). */
object Incoming {
    fun clean(names: List<String>?, max: Int = 50): List<String> =
        names.orEmpty().map { it.replace(Regex("[\\p{Cntrl}]"), " ").trim().take(80) }.filter { it.isNotEmpty() }.distinctBy(::keyOf).take(max)
}

/** The whole app state; also the backup file format. */
data class State(
    val lists: List<ShopList> = listOf(ShopList(name = DEFAULT_LIST)),
    val activeId: String = lists.first().id,
    val trips: List<Trip> = emptyList(),
    /** key → don't auto-add again before this date. */
    val snoozed: Map<String, LocalDate> = emptyMap(),
    /** key → aisle the user chose for that item. */
    val aisles: Map<String, String> = emptyMap(),
    /** barcode → product name (learned from scans). */
    val barcodes: Map<String, String> = emptyMap(),
) {
    val active: ShopList get() = lists.firstOrNull { it.id == activeId } ?: lists.first()

    /** Keys on any list (so nothing is suggested twice). */
    fun onAnyList(): Set<String> = lists.flatMap { l -> l.items.map { keyOf(it.name) } }.toSet()

    fun mapList(id: String, f: (ShopList) -> ShopList) = copy(lists = lists.map { if (it.id == id) f(it) else it })

    /** Which list an item belongs on: where you last bought it, else the active list. */
    fun listFor(r: Rhythm): ShopList = lists.firstOrNull { it.id == r.lastListId } ?: active

    fun toJson(): JSONObject = JSONObject().put("kind", KIND).put("version", VERSION).put("activeId", activeId)
        .put("lists", JSONArray(lists.map { it.toJson() })).put("trips", JSONArray(trips.map { it.toJson() }))
        .put("snoozed", JSONObject(snoozed.mapValues { it.value.toString() })).put("aisles", JSONObject(aisles)).put("barcodes", JSONObject(barcodes))

    /** Adds [incoming]'s trips (no duplicates), its lists' items (into the same-named list, no duplicates), and learned names/aisles. */
    fun mergedWith(incoming: State): State {
        fun tripKey(t: Trip) = t.date.toString() + "|" + t.items.map { keyOf(it.name) }.sorted().joinToString(",")
        val seen = trips.map(::tripKey).toMutableSet()
        var lists = this.lists
        for (l in incoming.lists) {
            val target = lists.firstOrNull { it.name.equals(l.name, true) }
            lists = if (target == null) lists + l else lists.map { t ->
                if (t.id != target.id) t else {
                    val have = t.items.map { keyOf(it.name) }.toMutableSet()
                    t.copy(items = t.items + l.items.filter { have.add(keyOf(it.name)) })
                }
            }
        }
        return copy(
            lists = lists,
            trips = (trips + incoming.trips.filter { seen.add(tripKey(it)) }).sortedByDescending { it.date },
            aisles = incoming.aisles + aisles,
            barcodes = incoming.barcodes + barcodes,
        )
    }

    companion object {
        const val KIND = "smartlist-backup"
        const val VERSION = 2
        const val DEFAULT_LIST = "Supermarket"

        fun fromJson(j: JSONObject): State {
            require(j.optString("kind", KIND) == KIND) { "That file isn't a SmartList backup" }
            require(j.optInt("version", 1) <= VERSION) { "This backup was made by a newer SmartList — update the app first" }
            fun <T> arr(k: String, f: (JSONObject) -> T) = j.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { runCatching { f(a.getJSONObject(it)) }.getOrNull() } } ?: emptyList()
            fun map(k: String) = j.optJSONObject(k)?.let { o -> o.keys().asSequence().associateWith { o.getString(it) } } ?: emptyMap()
            // Version 1 had a single list in "list".
            val lists = arr("lists", ShopList::fromJson).ifEmpty { listOf(ShopList(name = DEFAULT_LIST, items = arr("list", ListItem::fromJson))) }
            val active = j.optString("activeId").takeIf { id -> lists.any { it.id == id } } ?: lists.first().id
            val trips = arr("trips", Trip::fromJson).map { t -> if (t.listId.isEmpty() && lists.size == 1) t.copy(listId = lists[0].id, listName = lists[0].name) else t }
            return State(lists, active, trips.sortedByDescending { it.date }, map("snoozed").mapValues { LocalDate.parse(it.value) }, map("aisles"), map("barcodes"))
        }

        /** Reads a backup file's text, with readable errors. */
        fun parseBackup(text: String): State {
            val j = try { JSONObject(text.removePrefix("﻿")) } catch (_: Exception) { throw IllegalArgumentException("That file isn't a SmartList backup (not JSON)") }
            require(j.optString("kind") == KIND) { "That file isn't a SmartList backup" }
            return fromJson(j)
        }
    }
}

/** One answer from the first-start setup: "bought [lastAgoDays] ago, usually every [everyDays]". */
data class SeedEntry(val name: String, val lastAgoDays: Int, val everyDays: Int, val aisle: String = Aisles.guess(name))

/**
 * Turns the setup answers into estimated past trips (three purchases per item, [everyDays] apart,
 * the last one [lastAgoDays] ago), so the buying rhythm works from the first day. Real trips added
 * later gradually take over, since the rhythm uses the median gap.
 */
object Seed {
    /** Common things people buy regularly, with a typical "every N days" to pre-fill. */
    val STAPLES: List<Pair<String, Int>> = listOf(
        "Milk" to 7, "Bread" to 4, "Eggs" to 10, "Coffee" to 14, "Olive oil" to 21, "Sugar" to 30, "Pasta" to 14, "Rice" to 21,
        "Toilet paper" to 21, "Dish soap" to 30, "Laundry detergent" to 30, "Toothpaste" to 30, "Shampoo" to 30, "Butter" to 14,
        "Cheese" to 10, "Yogurt" to 7, "Bananas" to 7, "Tomatoes" to 7, "Onions" to 14, "Water" to 7,
    )
    val LAST_OPTIONS = listOf(0 to "today", 3 to "3 days ago", 7 to "1 week ago", 14 to "2 weeks ago", 21 to "3 weeks ago", 30 to "1 month ago", 60 to "2 months ago")
    val EVERY_OPTIONS = listOf(3 to "3 days", 7 to "week", 10 to "10 days", 14 to "2 weeks", 21 to "3 weeks", 30 to "month", 42 to "6 weeks", 60 to "2 months", 90 to "3 months")

    /** A sensible "last bought" to pre-fill: about half a cycle ago, rounded to an option. */
    fun defaultLast(everyDays: Int): Int = LAST_OPTIONS.map { it.first }.minBy { kotlin.math.abs(it - everyDays / 2) }

    fun trips(entries: List<SeedEntry>, today: LocalDate, listId: String, listName: String): List<Trip> {
        val byDate = LinkedHashMap<LocalDate, MutableList<ListItem>>()
        for (e in entries.filter { it.name.isNotBlank() && it.everyDays > 0 }.distinctBy { keyOf(it.name) }) {
            val last = today.minusDays(e.lastAgoDays.toLong())
            for (k in 0..2) byDate.getOrPut(last.minusDays(e.everyDays.toLong() * k)) { ArrayList() }.add(ListItem(name = e.name.trim(), aisle = e.aisle, note = "estimated"))
        }
        return byDate.map { (d, items) -> Trip(date = d, items = items, listId = listId, listName = "$listName (estimated)") }.sortedByDescending { it.date }
    }
}

package com.aicodeplace.smartlist

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.aicodeplace.smartlist.core.Aisles
import com.aicodeplace.smartlist.core.ListItem
import com.aicodeplace.smartlist.core.Predictor
import com.aicodeplace.smartlist.core.Qty
import com.aicodeplace.smartlist.core.Rhythm
import com.aicodeplace.smartlist.core.ShopList
import com.aicodeplace.smartlist.core.State
import com.aicodeplace.smartlist.core.Suggestion
import com.aicodeplace.smartlist.core.Trip
import com.aicodeplace.smartlist.core.keyOf
import com.aicodeplace.smartlist.data.AichefBridge
import com.aicodeplace.smartlist.data.Repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.UUID

class ListViewModel(app: Application) : AndroidViewModel(app) {
    val repo = Repo.get(app)
    val state = repo.state

    fun today(): LocalDate = LocalDate.now()

    private fun listOfItem(s: State, id: String) = s.lists.firstOrNull { l -> l.items.any { it.id == id } }
    private fun mapItem(s: State, id: String, f: (ListItem) -> ListItem): State {
        val l = listOfItem(s, id) ?: return s
        return s.mapList(l.id) { it.copy(items = it.items.map { i -> if (i.id == id) f(i) else i }) }
    }

    // ---------------- lists

    fun setActive(id: String) = repo.update { it.copy(activeId = id) }
    fun createList(name: String) = repo.update { s -> val l = ShopList(name = name.trim()); s.copy(lists = s.lists + l, activeId = l.id) }
    fun renameList(id: String, name: String) = repo.update { s -> s.mapList(id) { it.copy(name = name.trim()) } }
    fun deleteList(id: String) = repo.update { s ->
        if (s.lists.size <= 1) s else s.lists.filter { it.id != id }.let { rest -> s.copy(lists = rest, activeId = if (s.activeId == id) rest.first().id else s.activeId) }
    }
    fun setAisleOrder(id: String, order: List<String>) = repo.update { s -> s.mapList(id) { it.copy(aisleOrder = order) } }

    // ---------------- items

    /** Adds to the open list (or un-ticks it if already there); amount and aisle come from what you usually do. */
    fun add(name: String, quantity: String = "") {
        val n = name.trim()
        if (n.isEmpty()) return
        repo.update { s ->
            val list = s.active
            val existing = list.items.firstOrNull { keyOf(it.name) == keyOf(n) }
            if (existing != null) mapItem(s, existing.id) { it.copy(done = false, quantity = quantity.ifBlank { it.quantity }) }
            else {
                val r = Predictor.rhythms(s.trips).firstOrNull { it.key == keyOf(n) }
                s.mapList(list.id) { it.copy(items = it.items + ListItem(name = r?.name ?: n, quantity = quantity.ifBlank { r?.usualQuantity ?: "" }, aisle = Aisles.guess(n, s.aisles))) }
            }
        }
    }

    fun toggle(item: ListItem) = repo.update { s -> mapItem(s, item.id) { it.copy(done = !it.done) } }
    fun step(item: ListItem, by: Int) = repo.update { s -> mapItem(s, item.id) { it.copy(quantity = Qty.step(it.quantity, by)) } }

    /** Removing an auto-added item snoozes it so it isn't added straight back. */
    fun remove(item: ListItem) = repo.update { s ->
        val l = listOfItem(s, item.id) ?: return@update s
        val snooze = if (item.auto) Predictor.rhythms(s.trips).firstOrNull { it.key == keyOf(item.name) }?.let { keyOf(item.name) to Predictor.snoozeUntil(it, today()) } else null
        s.mapList(l.id) { it.copy(items = it.items.filter { i -> i.id != item.id }) }.let { st -> snooze?.let { st.copy(snoozed = st.snoozed + it) } ?: st }
    }

    fun restore(item: ListItem, listId: String) = repo.update { s -> s.mapList(listId) { it.copy(items = it.items + item) }.copy(snoozed = s.snoozed - keyOf(item.name)) }

    /** Edits an item; a changed aisle is remembered for that item from now on. */
    fun edit(item: ListItem, name: String, quantity: String, aisle: String) = repo.update { s ->
        mapItem(s, item.id) { it.copy(name = name.trim(), quantity = quantity.trim(), aisle = aisle) }
            .let { st -> if (aisle != item.aisle || keyOf(name) != keyOf(item.name)) st.copy(aisles = st.aisles + (keyOf(name) to aisle)) else st }
    }

    /** Saves the open list's ticked items as today's trip; sends them to AIChef if enabled. Returns (count, sentToAichef). */
    fun finish(keepUnticked: Boolean): Pair<Int, Boolean> {
        var bought = emptyList<ListItem>()
        repo.update { s ->
            val list = s.active
            bought = list.items.filter { it.done }.map { it.copy(done = false, auto = false) }
            s.mapList(list.id) { it.copy(items = if (keepUnticked) it.items.filter { i -> !i.done } else emptyList()) }.copy(
                trips = if (bought.isEmpty()) s.trips else listOf(Trip(date = today(), items = bought, listId = list.id, listName = list.name)) + s.trips,
                snoozed = s.snoozed - bought.map { keyOf(it.name) }.toSet(),
            )
        }
        val sent = repo.sendToAichef && AichefBridge.sendBought(getApplication(), bought)
        return bought.size to sent
    }

    // ---------------- suggestions

    fun due(): List<Suggestion> = repo.due(today())
    fun favourites(): List<Rhythm> = Predictor.favourites(state.value.trips, repo.onList())
    fun complete(typed: String): List<Rhythm> = Predictor.complete(state.value.trips, typed, repo.onList())
    fun boughtWith(name: String): List<Rhythm> = Predictor.boughtWith(state.value.trips, keyOf(name), repo.onList())

    /** Adds a suggestion to the list it's usually bought from. */
    fun addSuggestion(r: Rhythm) = repo.update { s ->
        if (r.key in s.onAnyList()) s
        else s.mapList(s.listFor(r).id) { it.copy(items = it.items + ListItem(name = r.name, quantity = r.usualQuantity, aisle = s.aisles[r.key] ?: r.aisle)) }
            .copy(snoozed = s.snoozed - r.key)
    }
    fun autoAddNow() = repo.autoAddDue(today())

    // ---------------- barcodes

    /**
     * Name for a scanned barcode: from earlier scans (instant, offline), else Open Food Facts
     * (free product database; only the barcode number is sent). Null if unknown.
     */
    suspend fun lookupBarcode(code: String): String? {
        state.value.barcodes[code]?.let { return it }
        val name = withContext(Dispatchers.IO) {
            runCatching {
                val c = URL("https://world.openfoodfacts.org/api/v2/product/${code.filter(Char::isDigit)}.json?fields=product_name,brands,quantity").openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 10000
                c.setRequestProperty("User-Agent", "SmartList-Android/1.0")
                try {
                    if (c.responseCode != 200) null else {
                        val p = JSONObject(c.inputStream.use { it.readBytes().decodeToString() }).optJSONObject("product")
                        val n = p?.optString("product_name")?.trim().orEmpty()
                        val brand = p?.optString("brands")?.split(',')?.firstOrNull()?.trim().orEmpty()
                        if (n.isEmpty()) null else if (brand.isNotEmpty() && !n.contains(brand, true)) "$n ($brand)" else n
                    }
                } finally { c.disconnect() }
            }.getOrNull()
        }
        if (name != null) rememberBarcode(code, name)
        return name
    }

    fun rememberBarcode(code: String, name: String) = repo.update { it.copy(barcodes = it.barcodes + (code to name.trim())) }

    // ---------------- first-start setup

    /** Saves the setup answers as estimated past trips on the open list, then adds anything already due. */
    fun seed(entries: List<com.aicodeplace.smartlist.core.SeedEntry>): Int {
        if (entries.isNotEmpty()) repo.update { s ->
            s.copy(trips = (s.trips + com.aicodeplace.smartlist.core.Seed.trips(entries, today(), s.active.id, s.active.name)).sortedByDescending { it.date })
        }
        repo.setupDone = true
        autoAddNow()
        return entries.size
    }

    // ---------------- history

    /** Adds a past trip by hand (one item per line) to the open list's history. */
    fun addPastTrip(date: LocalDate, text: String): Int {
        val items = text.lines().map { it.trim().trimStart('-', '•', '*').trim() }.filter { it.isNotEmpty() }
        if (items.isEmpty()) return 0
        repo.update { s -> s.copy(trips = (s.trips + Trip(date = date, items = items.map { ListItem(name = it, aisle = Aisles.guess(it, s.aisles)) }, listId = s.active.id, listName = s.active.name)).sortedByDescending { it.date }) }
        return items.size
    }

    fun deleteTrip(t: Trip) = repo.update { s -> s.copy(trips = s.trips.filter { it.id != t.id }) }

    /** "Shop again": puts the chosen items of an old list back on the open list (no duplicates). */
    fun shopAgain(items: List<ListItem>): Int {
        var n = 0
        repo.update { s ->
            val have = s.active.items.map { keyOf(it.name) }.toMutableSet()
            val add = items.filter { have.add(keyOf(it.name)) }.map { it.copy(id = UUID.randomUUID().toString(), done = false, auto = false) }
            n = add.size
            s.mapList(s.active.id) { it.copy(items = it.items + add) }
        }
        return n
    }

    // ---------------- backup

    fun exportBackup(): String = state.value.toJson().toString(2)
    fun readBackup(text: String): State = State.parseBackup(text)
    fun importBackup(b: State, replace: Boolean) = repo.update { s -> if (replace) b else s.mergedWith(b) }
    fun clearHistory() = repo.update { s -> s.copy(trips = emptyList(), snoozed = emptyMap()) }
    fun aichefInstalled() = AichefBridge.installed(getApplication())
}

package com.aicodeplace.smartlist

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.aicodeplace.smartlist.core.Aisles
import com.aicodeplace.smartlist.core.ListItem
import com.aicodeplace.smartlist.core.Predictor
import com.aicodeplace.smartlist.core.Rhythm
import com.aicodeplace.smartlist.core.State
import com.aicodeplace.smartlist.core.Suggestion
import com.aicodeplace.smartlist.core.Trip
import com.aicodeplace.smartlist.core.keyOf
import com.aicodeplace.smartlist.data.Repo
import java.time.LocalDate

class ListViewModel(app: Application) : AndroidViewModel(app) {
    val repo = Repo.get(app)
    val state = repo.state

    fun today(): LocalDate = LocalDate.now()

    // ---------------- list

    /** Adds an item (or bumps an existing unticked one); aisle from what you chose before, or guessed. */
    fun add(name: String, quantity: String = "") {
        val n = name.trim()
        if (n.isEmpty()) return
        repo.update { s ->
            val existing = s.list.firstOrNull { keyOf(it.name) == keyOf(n) }
            if (existing != null) s.copy(list = s.list.map { if (it.id == existing.id) it.copy(done = false, quantity = quantity.ifBlank { it.quantity }) else it })
            else {
                val r = Predictor.rhythms(s.trips).firstOrNull { it.key == keyOf(n) }
                s.copy(list = s.list + ListItem(name = r?.name ?: n, quantity = quantity.ifBlank { r?.usualQuantity ?: "" }, aisle = Aisles.guess(n, s.aisles)))
            }
        }
    }

    fun toggle(item: ListItem) = repo.update { s -> s.copy(list = s.list.map { if (it.id == item.id) it.copy(done = !it.done) else it }) }

    /** Removing an auto-added item snoozes it so it isn't added straight back. */
    fun remove(item: ListItem) = repo.update { s ->
        val snooze = if (item.auto) Predictor.rhythms(s.trips).firstOrNull { it.key == keyOf(item.name) }?.let { keyOf(item.name) to Predictor.snoozeUntil(it, today()) } else null
        s.copy(list = s.list.filter { it.id != item.id }, snoozed = snooze?.let { s.snoozed + it } ?: s.snoozed)
    }

    fun restore(item: ListItem) = repo.update { s -> s.copy(list = s.list + item, snoozed = s.snoozed - keyOf(item.name)) }

    /** Edits an item; a changed aisle is remembered for that item from now on. */
    fun edit(item: ListItem, name: String, quantity: String, aisle: String) = repo.update { s ->
        s.copy(
            list = s.list.map { if (it.id == item.id) it.copy(name = name.trim(), quantity = quantity.trim(), aisle = aisle) else it },
            aisles = if (aisle != item.aisle || keyOf(name) != keyOf(item.name)) s.aisles + (keyOf(name) to aisle) else s.aisles,
        )
    }

    /** Saves ticked items as today's trip; unticked ones stay on the list (or are cleared). */
    fun finish(keepUnticked: Boolean): Int {
        var n = 0
        repo.update { s ->
            val bought = s.list.filter { it.done }.map { it.copy(done = false, auto = false) }
            n = bought.size
            s.copy(
                trips = if (bought.isEmpty()) s.trips else (listOf(Trip(date = today(), items = bought)) + s.trips),
                list = if (keepUnticked) s.list.filter { !it.done } else emptyList(),
                snoozed = s.snoozed - bought.map { keyOf(it.name) }.toSet(),
            )
        }
        return n
    }

    fun clearTicked() = repo.update { s -> s.copy(list = s.list.filter { !it.done }) }

    // ---------------- suggestions

    fun due(): List<Suggestion> = repo.due(today())
    fun favourites(): List<Rhythm> = Predictor.favourites(state.value.trips, repo.onList())
    fun complete(typed: String): List<Rhythm> = Predictor.complete(state.value.trips, typed, repo.onList())
    fun addSuggestion(r: Rhythm) = repo.update { s ->
        if (s.list.any { keyOf(it.name) == r.key }) s else s.copy(list = s.list + ListItem(name = r.name, quantity = r.usualQuantity, aisle = r.aisle), snoozed = s.snoozed - r.key)
    }
    fun autoAddNow() = repo.autoAddDue(today())

    // ---------------- history

    /** Adds a past trip by hand (one item per line), so predictions can start straight away. */
    fun addPastTrip(date: LocalDate, text: String): Int {
        val items = text.lines().map { it.trim().trimStart('-', '•', '*').trim() }.filter { it.isNotEmpty() }
        if (items.isEmpty()) return 0
        repo.update { s -> s.copy(trips = (s.trips + Trip(date = date, items = items.map { ListItem(name = it, aisle = Aisles.guess(it, s.aisles)) })).sortedByDescending { it.date }) }
        return items.size
    }

    fun deleteTrip(t: Trip) = repo.update { s -> s.copy(trips = s.trips.filter { it.id != t.id }) }

    /** "Shop again": puts the chosen items of an old list back on the current list (no duplicates). */
    fun shopAgain(items: List<ListItem>): Int {
        var n = 0
        repo.update { s ->
            val have = s.list.map { keyOf(it.name) }.toMutableSet()
            val add = items.filter { have.add(keyOf(it.name)) }.map { it.copy(id = java.util.UUID.randomUUID().toString(), done = false, auto = false) }
            n = add.size
            s.copy(list = s.list + add)
        }
        return n
    }

    // ---------------- backup

    fun exportBackup(): String = state.value.toJson().toString(2)
    fun readBackup(text: String): State = State.parseBackup(text)
    fun importBackup(b: State, replace: Boolean) = repo.update { s -> if (replace) b else s.mergedWith(b) }
    fun clearHistory() = repo.update { s -> s.copy(trips = emptyList(), snoozed = emptyMap()) }
}

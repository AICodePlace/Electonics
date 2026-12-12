package com.aicodeplace.threatmap.core

/**
 * Counts the events this phone has received, over a sliding time window, so the app can show
 * "per minute" and top-lists for exactly what is on screen (after the user's filters).
 */
class LiveCounter(private val windowMs: Long = 60_000) {
    private data class Entry(val at: Long, val category: String, val cc: String)

    private val entries = ArrayDeque<Entry>()
    var total: Long = 0
        private set
    var fresh: Long = 0
        private set

    fun add(event: AttackEvent, now: Long) {
        entries.addLast(Entry(now, event.category, event.src.cc))
        total++
        if (event.fresh) fresh++
        trim(now)
    }

    fun perWindow(now: Long): Int {
        trim(now)
        return entries.size
    }

    fun byCategory(now: Long): List<Count> {
        trim(now)
        return entries.groupingBy { it.category }.eachCount().map { Count(it.key, it.value.toLong()) }.sortedByDescending { it.count }
    }

    fun topCountries(now: Long, n: Int = 10): List<Count> {
        trim(now)
        return entries.filter { it.cc.isNotEmpty() }.groupingBy { it.cc }.eachCount()
            .map { Count(it.key, it.value.toLong()) }.sortedByDescending { it.count }.take(n)
    }

    fun clear() {
        entries.clear(); total = 0; fresh = 0
    }

    private fun trim(now: Long) {
        while (entries.isNotEmpty() && now - entries.first().at > windowMs) entries.removeFirst()
    }
}

/** What the user chose to see. */
data class EventFilter(val hiddenCategories: Set<String> = emptySet(), val onlyFresh: Boolean = false) {
    fun accepts(e: AttackEvent): Boolean = e.category !in hiddenCategories && (!onlyFresh || e.fresh)
}

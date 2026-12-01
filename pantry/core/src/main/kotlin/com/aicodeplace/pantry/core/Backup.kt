package com.aicodeplace.pantry.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything AIChef stores, in one file, for moving to another phone or keeping a copy.
 * Shopping list and favourites are kept as the app stores them (JSON arrays); preferences as a
 * JSON object. API keys are never included.
 */
data class Backup(
    val items: List<Item>,
    val shopping: JSONArray,
    val favourites: JSONArray,
    val prefs: JSONObject,
    val exportedAt: String,
)

data class ImportResult(val items: Int, val shopping: Int, val favourites: Int)

object BackupFormat {
    const val KIND = "aichef-backup"
    const val VERSION = 1

    fun write(b: Backup): String = JSONObject()
        .put("kind", KIND).put("version", VERSION).put("exportedAt", b.exportedAt)
        .put("items", Item.listToJson(b.items)).put("shopping", b.shopping).put("favourites", b.favourites).put("prefs", b.prefs)
        .toString(2)

    /** Reads a backup file; throws [IllegalArgumentException] with a readable message if it isn't one. */
    fun read(text: String): Backup {
        val j = try { JSONObject(text.removePrefix("﻿")) } catch (_: Exception) { throw IllegalArgumentException("That file isn't an AIChef backup (not JSON)") }
        require(j.optString("kind") == KIND) { "That file isn't an AIChef backup" }
        require(j.optInt("version", 0) in 1..VERSION) { "This backup was made by a newer AIChef — update the app first" }
        return Backup(
            Item.listFromJson(j.optJSONArray("items") ?: JSONArray()),
            j.optJSONArray("shopping") ?: JSONArray(),
            j.optJSONArray("favourites") ?: JSONArray(),
            j.optJSONObject("prefs") ?: JSONObject(),
            j.optString("exportedAt"),
        )
    }

    /**
     * Merge for items: the same item (same id) is updated from the backup; an item with the same name
     * in the same place is treated as a duplicate and kept once (the backup's version wins if it has a
     * later best-before date); everything else is added.
     */
    fun mergeItems(existing: List<Item>, incoming: List<Item>): Pair<List<Item>, Int> {
        val out = LinkedHashMap(existing.associateBy { it.id })
        var changed = 0
        for (i in incoming) {
            val sameId = out[i.id]
            val dup = sameId ?: out.values.firstOrNull { it.name.equals(i.name, true) && it.location == i.location }
            when {
                dup == null -> { out[i.id] = i; changed++ }
                sameId != null -> { if (sameId != i) { out[i.id] = i; changed++ } }
                (i.expires ?: java.time.LocalDate.MIN) > (dup.expires ?: java.time.LocalDate.MIN) -> { out[dup.id] = i.copy(id = dup.id); changed++ }
            }
        }
        return out.values.toList() to changed
    }

    /** Merge for JSON-object lists (shopping, favourites) using a key; returns the list and how many were added. */
    fun mergeArray(existing: JSONArray, incoming: JSONArray, key: (JSONObject) -> String): Pair<JSONArray, Int> {
        val seen = (0 until existing.length()).mapNotNull { existing.optJSONObject(it) }.map { key(it).lowercase() }.toMutableSet()
        val out = JSONArray(existing.toString())
        var added = 0
        for (k in 0 until incoming.length()) {
            val o = incoming.optJSONObject(k) ?: continue
            if (seen.add(key(o).lowercase())) { out.put(o); added++ }
        }
        return out to added
    }
}

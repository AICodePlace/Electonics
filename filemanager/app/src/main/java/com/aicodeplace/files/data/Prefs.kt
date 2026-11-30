package com.aicodeplace.files.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** A pinned folder shown on the Home screen. */
data class Bookmark(val placeId: String, val path: String, val label: String)

/** View settings that should survive restarts, and bookmarks. */
class Prefs(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var grid: Boolean
        get() = p.getBoolean("grid", false)
        set(v) = p.edit().putBoolean("grid", v).apply()
    var sortBy: String
        get() = p.getString("sortBy", "Name") ?: "Name"
        set(v) = p.edit().putString("sortBy", v).apply()
    var descending: Boolean
        get() = p.getBoolean("desc", false)
        set(v) = p.edit().putBoolean("desc", v).apply()
    var showHidden: Boolean
        get() = p.getBoolean("hidden", false)
        set(v) = p.edit().putBoolean("hidden", v).apply()

    fun bookmarks(): List<Bookmark> {
        val arr = JSONArray(p.getString("bookmarks", "[]"))
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map { Bookmark(it.getString("place"), it.getString("path"), it.getString("label")) }
    }

    fun saveBookmarks(list: List<Bookmark>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("place", it.placeId).put("path", it.path).put("label", it.label)) }
        p.edit().putString("bookmarks", arr.toString()).apply()
    }
}

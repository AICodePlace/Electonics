package com.aicodeplace.boards.core

/**
 * One board. The fields match the web database's CSV (`docs/data/boards.csv`), so files move freely
 * between the website, this app and AI agents.
 */
data class Board(
    val id: String = "",
    val name: String = "",
    val manufacturer: String = "",
    val category: String = "",
    val mcu: String = "",
    val voltage: String = "",
    val description: String = "",
    val usage: String = "",
    /** One pin per line: "PIN | Function | Notes". */
    val pinout: String = "",
    /** One per line: "Key: Value". */
    val specs: String = "",
    /** "; "-separated. */
    val interfaces: String = "",
    /** "; "-separated. */
    val tags: String = "",
    /** "photos/<id>.jpg", a URL, or empty. */
    val photo: String = "",
    val datasheet: String = "",
    val notes: String = "",
    val updated: String = "",
) {
    fun get(field: String): String = when (field) {
        "id" -> id; "name" -> name; "manufacturer" -> manufacturer; "category" -> category; "mcu" -> mcu
        "voltage" -> voltage; "description" -> description; "usage" -> usage; "pinout" -> pinout; "specs" -> specs
        "interfaces" -> interfaces; "tags" -> tags; "photo" -> photo; "datasheet" -> datasheet; "notes" -> notes
        "updated" -> updated; else -> ""
    }

    fun with(field: String, v: String): Board = when (field) {
        "id" -> copy(id = v); "name" -> copy(name = v); "manufacturer" -> copy(manufacturer = v); "category" -> copy(category = v)
        "mcu" -> copy(mcu = v); "voltage" -> copy(voltage = v); "description" -> copy(description = v); "usage" -> copy(usage = v)
        "pinout" -> copy(pinout = v); "specs" -> copy(specs = v); "interfaces" -> copy(interfaces = v); "tags" -> copy(tags = v)
        "photo" -> copy(photo = v); "datasheet" -> copy(datasheet = v); "notes" -> copy(notes = v); "updated" -> copy(updated = v)
        else -> this
    }

    /** Non-empty fields of [other] win; used when an AI answer updates an existing board. */
    fun mergedWith(other: Board): Board = FIELDS.fold(this) { acc, f -> other.get(f).takeIf { it.isNotBlank() }?.let { acc.with(f, it) } ?: acc }

    fun matches(query: String): Boolean {
        val q = query.trim().lowercase()
        return q.isEmpty() || FIELDS.any { get(it).lowercase().contains(q) }
    }

    /** Rows of the pinout table: [pin, function, notes]. */
    fun pinRows(): List<List<String>> = pinout.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { l ->
        if (l.contains('|')) l.split('|').map { it.trim() } else Regex("^([^:=]+)[:=]\\s*(.*)$").find(l)?.destructured?.let { (a, b) -> listOf(a.trim(), b.trim()) } ?: listOf(l)
    }

    fun specRows(): List<Pair<String, String>> = specs.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { l ->
        val i = l.indexOf(':'); if (i > 0) l.substring(0, i).trim() to l.substring(i + 1).trim() else "" to l
    }

    companion object {
        val FIELDS = listOf(
            "id", "name", "manufacturer", "category", "mcu", "voltage", "description", "usage",
            "pinout", "specs", "interfaces", "tags", "photo", "datasheet", "notes", "updated",
        )

        fun slug(s: String): String = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(60)
    }
}

/** RFC 4180 CSV, the same format the website and AI_INSTRUCTIONS.md use. */
object BoardCsv {
    fun parse(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        val t = text.removePrefix("﻿")
        while (i < t.length) {
            val c = t[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < t.length && t[i + 1] == '"') { field.append('"'); i += 2; continue }
                    quoted = false
                } else field.append(c)
                i++; continue
            }
            when (c) {
                '"' -> quoted = true
                ',' -> { row.add(field.toString()); field.clear() }
                '\r' -> {}
                '\n' -> { row.add(field.toString()); field.clear(); rows.add(row); row = ArrayList() }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); rows.add(row) }
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }

    /** Rows with a header (any column order) or bare rows in [Board.FIELDS] order. */
    fun read(text: String): List<Board> {
        val rows = parse(text)
        if (rows.isEmpty()) return emptyList()
        val first = rows[0].map { it.trim().lowercase() }
        val (header, data) = if ("id" in first && "name" in first) first to rows.drop(1) else Board.FIELDS to rows
        return data.mapNotNull { r ->
            var b = Board()
            header.forEachIndexed { i, h -> if (h in Board.FIELDS) b = b.with(h, r.getOrElse(i) { "" }.trim()) }
            if (b.id.isEmpty() && b.name.isNotEmpty()) b = b.copy(id = Board.slug(b.name))
            b.takeIf { it.id.isNotEmpty() }
        }
    }

    private fun cell(v: String) = if (v.any { it == '"' || it == ',' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v

    fun write(boards: List<Board>): String = buildString {
        append(Board.FIELDS.joinToString(",")).append('\n')
        boards.forEach { b -> append(Board.FIELDS.joinToString(",") { cell(b.get(it)) }).append('\n') }
    }
}

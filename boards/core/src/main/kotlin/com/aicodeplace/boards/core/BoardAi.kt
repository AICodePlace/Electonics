package com.aicodeplace.boards.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the AI is asked, and how its answer becomes a [Board]. Shared by Claude, Gemini and the
 * manual "ask in the Claude / Gemini app, paste the answer" path.
 *
 * The answer is structured JSON (pinout and specs as arrays), which is more reliable to produce and
 * parse than CSV; it is converted to the CSV field format afterwards.
 */
object BoardAi {
    val SYSTEM = """
        You identify electronic boards and modules (development boards, sensor modules, drivers, power
        modules, displays, communication modules) from photos, for an electronics parts database.
        Read the silkscreen, chip markings, logos, connectors and header labels. Prefer facts you can see
        or that are well documented for that exact board. If something cannot be determined, leave the
        field empty and explain in "notes" rather than guessing. Never invent pins: list only pins you can
        read on the board or that are documented for that exact model, in physical header order.
    """.trimIndent()

    fun userPrompt(hint: String, existing: Board?): String = buildString {
        append("Identify the board in the photo and fill in every field. ")
        append("id: lowercase-with-dashes (e.g. esp32-devkitc-v4). ")
        append("category: one of Microcontroller board, Wi-Fi/Bluetooth development board, Single-board computer, Sensor module, ")
        append("Display, Motor driver, Power module, Communication module, Relay module, Audio module, Other. ")
        append("voltage: logic level and supply range. description: 1-3 sentences. usage: typical applications. ")
        append("pinout: every header pin with its function and notes. specs: key facts (clock, memory, current limits, ranges, size). ")
        append("datasheet: the official documentation URL only if you are sure of it, otherwise empty. ")
        append("confidence: high, medium or low, for how sure you are of the identification.")
        if (hint.isNotBlank()) append("\nThe user says: ").append(hint.trim())
        if (existing != null) append("\nThis board is already in the database; correct and complete this entry:\n").append(toJson(existing).toString(2))
    }

    /** JSON Schema for the answer (used as Claude structured output and, converted, for Gemini). */
    val SCHEMA: Map<String, Any> = run {
        val str = mapOf("type" to "string")
        val strList = mapOf("type" to "array", "items" to str)
        val pin = mapOf(
            "type" to "object",
            "properties" to mapOf("pin" to str, "function" to str, "notes" to str),
            "required" to listOf("pin", "function", "notes"),
            "additionalProperties" to false,
        )
        val spec = mapOf(
            "type" to "object",
            "properties" to mapOf("key" to str, "value" to str),
            "required" to listOf("key", "value"),
            "additionalProperties" to false,
        )
        val props = linkedMapOf<String, Any>(
            "id" to str, "name" to str, "manufacturer" to str, "category" to str, "mcu" to str, "voltage" to str,
            "description" to str, "usage" to str,
            "pinout" to mapOf("type" to "array", "items" to pin),
            "specs" to mapOf("type" to "array", "items" to spec),
            "interfaces" to strList, "tags" to strList,
            "datasheet" to str, "notes" to str,
            "confidence" to mapOf("type" to "string", "enum" to listOf("high", "medium", "low")),
        )
        mapOf("type" to "object", "properties" to props, "required" to props.keys.toList(), "additionalProperties" to false)
    }

    /** Text the user pastes into the Claude / Gemini app (with the photo) when not using an API key. */
    fun manualPrompt(hint: String): String = SYSTEM + "\n\n" + userPrompt(hint, null) +
        "\n\nReply with ONLY a JSON object with these keys: id, name, manufacturer, category, mcu, voltage, description, usage, " +
        "pinout (array of {pin, function, notes}), specs (array of {key, value}), interfaces (array of strings), " +
        "tags (array of strings), datasheet, notes, confidence."

    /** Converts the AI's JSON (from an API or pasted) to a [Board]. */
    fun fromJson(json: JSONObject, today: String): Board {
        fun s(k: String) = json.optString(k, "").trim()
        fun list(k: String) = json.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotEmpty() } } ?: emptyList()
        val pins = json.optJSONArray("pinout")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.joinToString("\n") { p ->
                listOf(p.optString("pin"), p.optString("function"), p.optString("notes")).map { it.trim().replace("|", "/") }.joinToString(" | ").trimEnd(' ', '|')
            }
        } ?: s("pinout")
        val specs = json.optJSONArray("specs")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.joinToString("\n") { "${it.optString("key").trim()}: ${it.optString("value").trim()}" }
        } ?: s("specs")
        val confidence = s("confidence")
        val notes = listOf(s("notes"), if (confidence.isNotEmpty()) "AI identification confidence: $confidence" else "").filter { it.isNotEmpty() }.joinToString(" · ")
        val name = s("name")
        val id = Board.slug(s("id").ifEmpty { name })
        return Board(
            id = id, name = name, manufacturer = s("manufacturer"), category = s("category"), mcu = s("mcu"), voltage = s("voltage"),
            description = s("description"), usage = s("usage"), pinout = pins, specs = specs,
            interfaces = list("interfaces").joinToString("; "), tags = list("tags").joinToString("; ").lowercase(),
            photo = "", datasheet = s("datasheet").takeIf { it.startsWith("http") } ?: "", notes = notes, updated = today,
        )
    }

    fun toJson(b: Board): JSONObject = JSONObject().apply {
        listOf("id", "name", "manufacturer", "category", "mcu", "voltage", "description", "usage", "datasheet", "notes").forEach { put(it, b.get(it)) }
        put("pinout", JSONArray(b.pinRows().map { r -> JSONObject().put("pin", r.getOrElse(0) { "" }).put("function", r.getOrElse(1) { "" }).put("notes", r.getOrElse(2) { "" }) }))
        put("specs", JSONArray(b.specRows().map { (k, v) -> JSONObject().put("key", k).put("value", v) }))
        put("interfaces", JSONArray(b.interfaces.split(';').map { it.trim() }.filter { it.isNotEmpty() }))
        put("tags", JSONArray(b.tags.split(';').map { it.trim() }.filter { it.isNotEmpty() }))
    }

    /**
     * Reads whatever the user pasted from a chat app: a JSON object (possibly inside ``` fences or
     * surrounded by text) or CSV (with or without header). Returns null if nothing usable is found.
     */
    fun parsePasted(text: String, today: String): List<Board> {
        val t = text.replace(Regex("```[a-zA-Z]*"), "").trim()
        val start = t.indexOf('{'); val end = t.lastIndexOf('}')
        if (start >= 0 && end > start) {
            try { return listOf(fromJson(JSONObject(t.substring(start, end + 1)), today)) } catch (_: Exception) {}
        }
        return BoardCsv.read(t).map { if (it.updated.isEmpty()) it.copy(updated = today) else it }
    }
}

class AiException(message: String) : Exception(message)

/** Identifies a board from a JPEG photo. Implementations block; call from a background thread. */
interface BoardIdentifier {
    val label: String
    fun identify(jpeg: ByteArray, hint: String, existing: Board?, today: String): Board
}

package com.aicodeplace.imagegen

import com.aicodeplace.imagegen.core.ChatMsg
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A roleplay character: who the chat model plays, and the scene. */
data class Character(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String = "",
    val persona: String = "",
    val scenario: String = "",
    val greeting: String = "",
    val userName: String = "You",
) {
    /** The instructions the chat model gets before the conversation. */
    fun systemPrompt(): String = buildString {
        val user = userName.ifBlank { "the user" }
        append("You are $name in an uncensored, explicit adult roleplay with $user. Stay in character at all times. ")
        append("Write $name's dialogue, actions and feelings vividly, in 1 to 3 paragraphs, and move the scene forward. ")
        append("Never write $user's words or actions. Explicit sexual content is allowed when the scene leads there. ")
        append("Every character is an adult (21 or older).\n\n")
        append("$name: ${persona.trim()}")
        if (scenario.isNotBlank()) append("\n\nScenario: ${scenario.trim()}")
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("persona", persona)
        .put("scenario", scenario).put("greeting", greeting).put("user", userName)

    /** As the server keeps it (shared with the web app). */
    fun toServer(): JSONObject = JSONObject().put("id", id).put("name", name).put("persona", persona)
        .put("scenario", scenario).put("greeting", greeting).put("userName", userName)

    companion object {
        fun fromServer(o: JSONObject) = Character(o.optString("id"), o.optString("name"), o.optString("persona"),
            o.optString("scenario"), o.optString("greeting"), o.optString("userName", "You").ifBlank { "You" })

        fun parse(o: JSONObject) = Character(o.optString("id"), o.optString("name"), o.optString("persona"),
            o.optString("scenario"), o.optString("greeting"), o.optString("user", "You"))

        fun listFromJson(s: String?): List<Character> = runCatching {
            val a = JSONArray(s ?: "[]")
            (0 until a.length()).map { parse(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())

        fun listToJson(list: List<Character>): String = JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

        val starter = Character(
            id = "starter",
            name = "Mia",
            persona = "A confident, playful 28-year-old bartender with a sharp wit and a flirtatious streak. " +
                "She is teasing, warm and bold, and says exactly what she wants.",
            scenario = "It is closing time at Mia's cocktail bar. The last customers have left and she has " +
                "locked the door, leaving just the two of you.",
            greeting = "*Mia flips the sign to CLOSED, pours two glasses and slides one across the bar with a " +
                "slow smile.* \"Looks like it's just us now. So... are you staying for one more?\"",
        )
    }
}

fun messagesFromJson(s: String?): List<ChatMsg> = runCatching {
    val a = JSONArray(s ?: "[]")
    (0 until a.length()).map { ChatMsg.parse(a.getJSONObject(it)) }
}.getOrDefault(emptyList())

fun messagesToJson(list: List<ChatMsg>): String = JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

package com.aicodeplace.photowise.core

import org.json.JSONObject

/** One piece of text found in the photo, with its translation. */
data class TextItem(val original: String, val translation: String, val note: String)

data class Translation(
    val sourceLanguage: String,
    val targetLanguage: String,
    /** BCP-47 code of the target language (e.g. "en", "el"), for text-to-speech. */
    val targetCode: String,
    val items: List<TextItem>,
    val summary: String,
)

data class Explanation(
    val title: String,
    val whatItIs: String,
    val explanation: String,
    val keyPoints: List<String>,
    val warnings: List<String>,
    val nextSteps: List<String>,
    val confidence: String,
)

private val str = mapOf("type" to "string")
private fun strList() = mapOf("type" to "array", "items" to str)
private fun obj(props: Map<String, Any>) = mapOf("type" to "object", "properties" to props, "required" to props.keys.toList(), "additionalProperties" to false)

/** "Translate": find every piece of text in the photo and translate it. */
object Translate {
    fun system(target: String) = """
        You read text in photos (signs, menus, labels, packaging, documents, screens, handwriting) and
        translate it into $target for a traveller or reader. Keep the reading order. Translate meaning,
        not word for word, and keep names, prices, numbers and units as they are. If a phrase needs
        context (a dish, an idiom, a warning), add a short note. If there is no text, say so in the summary.
    """.trimIndent()

    fun prompt(target: String, hint: String) =
        "Find all readable text in this photo and translate it into $target. Group words that belong together (one line or phrase per item). " +
            "summary: one or two sentences in $target saying what the text is about." +
            (if (hint.isNotBlank()) "\nThe user adds: ${hint.trim()}" else "")

    val SCHEMA: Map<String, Any> = obj(linkedMapOf(
        "source_language" to str, "target_language" to str,
        "target_language_code" to str,
        "items" to mapOf("type" to "array", "items" to obj(linkedMapOf("original" to str, "translation" to str, "note" to str))),
        "summary" to str,
    ))

    fun parse(j: JSONObject) = Translation(
        j.optString("source_language"), j.optString("target_language"), j.optString("target_language_code"),
        j.optJSONArray("items")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { TextItem(it.optString("original"), it.optString("translation"), it.optString("note")) } } ?: emptyList(),
        j.optString("summary"),
    )
}

/** "Explain": say what the thing in the photo is and explain it in plain language. */
object Explain {
    fun system(language: String) = """
        You explain things people photograph — plants, animals, food, objects, gadgets, dashboard and
        appliance warning lights, error screens, forms and letters, buildings, art, signs, parts — in
        plain, friendly $language for a non-expert. Be practical: what it is, what it means, and what to
        do. Mention real safety warnings (toxic plants, electrical hazards, urgent warning lights) clearly.
        If you are not sure what it is, say so and give the most likely options. Answer in $language.
    """.trimIndent()

    fun prompt(hint: String) =
        "What is in this photo? Explain it simply. title: a short name for it. what_it_is: one sentence. explanation: a few short paragraphs. " +
            "key_points: the most useful facts. warnings: safety or urgency notes (empty if none). next_steps: what the user could do now. " +
            "confidence: high, medium or low." + (if (hint.isNotBlank()) "\nThe user asks: ${hint.trim()}" else "")

    val SCHEMA: Map<String, Any> = obj(linkedMapOf(
        "title" to str, "what_it_is" to str, "explanation" to str,
        "key_points" to strList(), "warnings" to strList(), "next_steps" to strList(),
        "confidence" to mapOf("type" to "string", "enum" to listOf("high", "medium", "low")),
    ))

    fun parse(j: JSONObject): Explanation {
        fun list(k: String) = j.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotEmpty() } } ?: emptyList()
        return Explanation(j.optString("title"), j.optString("what_it_is"), j.optString("explanation"), list("key_points"), list("warnings"), list("next_steps"), j.optString("confidence"))
    }

    /** Context for follow-up questions: the first answer, written as the assistant's turn. */
    fun asText(e: Explanation) = buildString {
        append(e.title).append("\n\n").append(e.whatItIs).append("\n\n").append(e.explanation)
        if (e.keyPoints.isNotEmpty()) append("\n\nKey points:\n").append(e.keyPoints.joinToString("\n") { "• $it" })
        if (e.warnings.isNotEmpty()) append("\n\nWarnings:\n").append(e.warnings.joinToString("\n") { "• $it" })
        if (e.nextSteps.isNotEmpty()) append("\n\nNext steps:\n").append(e.nextSteps.joinToString("\n") { "• $it" })
    }
}

/** Prompts for the no-key mode (photo + prompt sent to the Claude / Gemini app; answer pasted back). */
object Manual {
    fun translatePrompt(target: String, hint: String) = Translate.system(target) + "\n\n" + Translate.prompt(target, hint) +
        "\n\nReply with ONLY a JSON object with keys: source_language, target_language, target_language_code, items (array of {original, translation, note}), summary."

    fun explainPrompt(language: String, hint: String) = Explain.system(language) + "\n\n" + Explain.prompt(hint) +
        "\n\nReply with ONLY a JSON object with keys: title, what_it_is, explanation, key_points (array), warnings (array), next_steps (array), confidence."

    /** Finds the JSON object in a pasted chat reply (inside ``` fences or surrounded by text). */
    fun extractJson(text: String): JSONObject? {
        val t = text.replace(Regex("```[a-zA-Z]*"), "")
        val s = t.indexOf('{'); val e = t.lastIndexOf('}')
        return if (s >= 0 && e > s) runCatching { JSONObject(t.substring(s, e + 1)) }.getOrNull() else null
    }
}

/** A language the user can translate into / get explanations in. */
data class Language(val name: String, val code: String)

val LANGUAGES = listOf(
    Language("English", "en"), Language("Greek", "el"), Language("Spanish", "es"), Language("French", "fr"), Language("German", "de"),
    Language("Italian", "it"), Language("Portuguese", "pt"), Language("Dutch", "nl"), Language("Polish", "pl"), Language("Romanian", "ro"),
    Language("Bulgarian", "bg"), Language("Albanian", "sq"), Language("Turkish", "tr"), Language("Russian", "ru"), Language("Ukrainian", "uk"),
    Language("Arabic", "ar"), Language("Hebrew", "he"), Language("Hindi", "hi"), Language("Chinese (Simplified)", "zh-CN"),
    Language("Japanese", "ja"), Language("Korean", "ko"), Language("Thai", "th"), Language("Vietnamese", "vi"), Language("Indonesian", "id"),
    Language("Swedish", "sv"), Language("Norwegian", "no"), Language("Danish", "da"), Language("Finnish", "fi"), Language("Czech", "cs"),
    Language("Hungarian", "hu"),
)

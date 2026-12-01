package com.aicodeplace.photowise.core

import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class PhotoWiseTest {
    private val translation = JSONObject().put("source_language", "Greek").put("target_language", "English").put("target_language_code", "en")
        .put("items", JSONArray().put(JSONObject().put("original", "Έξοδος").put("translation", "Exit").put("note", ""))
            .put(JSONObject().put("original", "Μουσακάς 12€").put("translation", "Moussaka €12").put("note", "Baked aubergine and minced meat")))
        .put("summary", "A restaurant sign and menu.")

    private val explanation = JSONObject().put("title", "Check engine light").put("what_it_is", "An engine warning lamp.")
        .put("explanation", "Something in the engine management needs attention.").put("key_points", JSONArray().put("Steady = check soon"))
        .put("warnings", JSONArray().put("Flashing = stop driving")).put("next_steps", JSONArray().put("Read the fault code")).put("confidence", "high")

    /** Fake Claude: returns [answer] as the model's text and records each request body. */
    private fun fakeClaude(answer: String, bodies: MutableList<JSONObject>) = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/v1/messages") { ex ->
            bodies += JSONObject(ex.requestBody.readBytes().decodeToString())
            val r = JSONObject().put("id", "m").put("type", "message").put("role", "assistant").put("model", "claude-opus-5-5")
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", answer)))
                .put("stop_reason", "end_turn").put("stop_sequence", JSONObject.NULL).put("usage", JSONObject().put("input_tokens", 1).put("output_tokens", 1))
                .toString().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, r.size.toLong()); ex.responseBody.use { it.write(r) }
        }
        start()
    }

    @Test fun claudeTranslate() {
        val bodies = ArrayList<JSONObject>()
        val s = fakeClaude(translation.toString(), bodies)
        try {
            val ai = ClaudeVision("sk-ant-api03-x", baseUrl = "http://127.0.0.1:${s.address.port}")
            val t = Translate.parse(ai.json(byteArrayOf(9, 9), Translate.system("English"), Translate.prompt("English", ""), Translate.SCHEMA))
            assertEquals("Greek", t.sourceLanguage); assertEquals("en", t.targetCode); assertEquals(2, t.items.size)
            assertEquals("Moussaka €12", t.items[1].translation)
            val req = bodies.single()
            assertEquals("claude-opus-5-5", req.getString("model"))
            assertEquals("medium", req.getJSONObject("output_config").getString("effort"))
            assertTrue(req.getJSONObject("output_config").getJSONObject("format").getJSONObject("schema").getJSONObject("properties").has("items"))
            assertEquals("image", req.getJSONArray("messages").getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("type"))
            assertTrue(req.getString("system").contains("English"))
        } finally { s.stop(0) }
    }

    @Test fun claudeFollowUpChatKeepsPhotoAndHistory() {
        val bodies = ArrayList<JSONObject>()
        val s = fakeClaude("Yes, it's safe to drive to a garage if the light is steady.", bodies)
        try {
            val ai = ClaudeVision("sk-ant-api03-x", baseUrl = "http://127.0.0.1:${s.address.port}")
            val e = Explain.parse(explanation)
            val answer = ai.chat(byteArrayOf(1), Explain.system("English"), listOf(
                Turn(true, Explain.prompt("")), Turn(false, Explain.asText(e)), Turn(true, "Can I still drive?"),
            ))
            assertTrue(answer.startsWith("Yes"))
            val msgs = bodies.single().getJSONArray("messages")
            assertEquals(3, msgs.length())
            assertEquals(listOf("user", "assistant", "user"), (0 until 3).map { msgs.getJSONObject(it).getString("role") })
            assertEquals("image", msgs.getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("type")) // photo stays in the conversation
            assertTrue(!bodies.single().getJSONObject("output_config").has("format")) // plain text for chat
        } finally { s.stop(0) }
    }

    @Test fun geminiExplainAndChat() {
        val bodies = ArrayList<JSONObject>()
        var reply = explanation.toString()
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1beta/models/") { ex ->
                bodies += JSONObject(ex.requestBody.readBytes().decodeToString())
                val r = JSONObject().put("candidates", JSONArray().put(JSONObject().put("finishReason", "STOP")
                    .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", reply)))))).toString().toByteArray()
                ex.sendResponseHeaders(200, r.size.toLong()); ex.responseBody.use { it.write(r) }
            }
            start()
        }
        try {
            val ai = GeminiVision("k", "gemini-test", "http://127.0.0.1:${s.address.port}")
            val e = Explain.parse(ai.json(byteArrayOf(1), Explain.system("Greek"), Explain.prompt(""), Explain.SCHEMA))
            assertEquals("Check engine light", e.title); assertEquals(listOf("Flashing = stop driving"), e.warnings)
            assertEquals("ARRAY", bodies[0].getJSONObject("generationConfig").getJSONObject("responseSchema").getJSONObject("properties").getJSONObject("key_points").getString("type"))
            reply = "Μπορείτε να οδηγήσετε."
            val a = ai.chat(byteArrayOf(1), Explain.system("Greek"), listOf(Turn(true, "q1"), Turn(false, "a1"), Turn(true, "q2")))
            assertEquals("Μπορείτε να οδηγήσετε.", a)
            val contents = bodies[1].getJSONArray("contents")
            assertEquals(listOf("user", "model", "user"), (0 until 3).map { contents.getJSONObject(it).getString("role") })
            assertTrue(contents.getJSONObject(0).getJSONArray("parts").getJSONObject(0).has("inline_data"))
        } finally { s.stop(0) }
    }

    @Test fun pastedAnswers() {
        val pasted = "Here you go:\n```json\n" + translation.toString(2) + "\n```"
        assertEquals(2, Translate.parse(Manual.extractJson(pasted)!!).items.size)
        assertEquals(null, Manual.extractJson("no json here"))
        assertTrue(Manual.translatePrompt("French", "menu").contains("French"))
    }
}

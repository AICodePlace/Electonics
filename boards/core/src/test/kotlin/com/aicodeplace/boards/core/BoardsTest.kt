package com.aicodeplace.boards.core

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress

class BoardsTest {
    private val sampleAnswer = JSONObject()
        .put("id", "HC-SR04 Ultrasonic").put("name", "HC-SR04 Ultrasonic Sensor").put("manufacturer", "Generic")
        .put("category", "Sensor module").put("mcu", "").put("voltage", "5V").put("description", "Ultrasonic distance sensor.")
        .put("usage", "Distance measurement").put("datasheet", "not sure").put("notes", "Echo is 5V").put("confidence", "high")
        .put("pinout", org.json.JSONArray().put(JSONObject().put("pin", "VCC").put("function", "5V supply").put("notes", ""))
            .put(JSONObject().put("pin", "Echo").put("function", "Echo output").put("notes", "5V | divide for 3.3V")))
        .put("specs", org.json.JSONArray().put(JSONObject().put("key", "Range").put("value", "2-400 cm")))
        .put("interfaces", org.json.JSONArray().put("GPIO")).put("tags", org.json.JSONArray().put("Ultrasonic").put("distance"))

    @Test fun readsTheWebsiteDatabase() {
        val csv = File("../../docs/data/boards.csv").readText()
        val boards = BoardCsv.read(csv)
        assertEquals(listOf("arduino-uno-r3", "esp32-devkitc-v4"), boards.map { it.id })
        assertTrue(boards[0].pinRows().any { it[0] == "D13" && it[2] == "On-board LED" })
        // Writing and reading back gives the same boards.
        assertEquals(boards, BoardCsv.read(BoardCsv.write(boards)))
    }

    @Test fun aiJsonBecomesBoard() {
        val b = BoardAi.fromJson(sampleAnswer, "2026-12-01")
        assertEquals("hc-sr04-ultrasonic", b.id)
        assertEquals("VCC | 5V supply\nEcho | Echo output | 5V / divide for 3.3V", b.pinout)
        assertEquals("Range: 2-400 cm", b.specs)
        assertEquals("ultrasonic; distance", b.tags)
        assertEquals("", b.datasheet) // not a URL: dropped
        assertTrue(b.notes.contains("confidence: high"))
        assertEquals("2026-12-01", b.updated)
    }

    @Test fun pastedAnswersInFencesOrCsv() {
        val fenced = "Sure! Here it is:\n```json\n" + sampleAnswer.toString(2) + "\n```\nHope it helps."
        assertEquals("HC-SR04 Ultrasonic Sensor", BoardAi.parsePasted(fenced, "d").single().name)
        val csv = "id,name,pinout\nmy-board,My Board,\"A | x\nB | y\""
        assertEquals(2, BoardAi.parsePasted(csv, "d").single().pinRows().size)
    }

    @Test fun claudeRequestShapeAndAnswer() {
        var captured: JSONObject? = null
        var headers: Map<String, List<String>> = emptyMap()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/messages") { ex ->
                headers = ex.requestHeaders.mapKeys { it.key.lowercase() }
                captured = JSONObject(ex.requestBody.readBytes().decodeToString())
                val reply = JSONObject()
                    .put("id", "msg_1").put("type", "message").put("role", "assistant").put("model", "claude-opus-5-5")
                    .put("content", org.json.JSONArray().put(JSONObject().put("type", "text").put("text", sampleAnswer.toString())))
                    .put("stop_reason", "end_turn").put("stop_sequence", JSONObject.NULL)
                    .put("usage", JSONObject().put("input_tokens", 10).put("output_tokens", 20))
                    .toString().toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, reply.size.toLong()); ex.responseBody.use { it.write(reply) }
            }
            start()
        }
        try {
            val b = ClaudeIdentifier("sk-ant-api03-test", baseUrl = "http://127.0.0.1:${server.address.port}")
                .identify(byteArrayOf(1, 2, 3), "it's an HC-SR04", null, "2026-12-01")
            assertEquals("HC-SR04 Ultrasonic Sensor", b.name)
            val req = captured!!
            println("Claude request (image data trimmed): " + req.toString().take(600))
            assertEquals("claude-opus-5-5", req.getString("model"))
            assertEquals("high", req.getJSONObject("output_config").getString("effort"))
            val schema = req.getJSONObject("output_config").getJSONObject("format").getJSONObject("schema")
            assertEquals(false, schema.getBoolean("additionalProperties"))
            assertTrue(schema.getJSONArray("required").toList().contains("pinout"))
            val content = req.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
            assertEquals("image", content.getJSONObject(0).getString("type"))
            assertEquals("AQID", content.getJSONObject(0).getJSONObject("source").getString("data"))
            assertEquals("image/jpeg", content.getJSONObject(0).getJSONObject("source").getString("media_type"))
            assertTrue(content.getJSONObject(1).getString("text").contains("HC-SR04"))
            assertEquals("default", req.getString("fallbacks"))
            // The SDK chooses the auth header itself (x-api-key, or Authorization: Bearer); either carries our key.
            val sent = headers["x-api-key"]?.first() ?: headers["authorization"]?.first()?.removePrefix("Bearer ")
            assertEquals("sk-ant-api03-test", sent)
            assertTrue(headers["anthropic-beta"]!!.first().contains("server-side-fallback-2026-07-01"))
        } finally { server.stop(0) }
    }

    @Test fun claudeErrorsAreReadable() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/messages") { ex ->
                val reply = """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}""".toByteArray()
                ex.sendResponseHeaders(401, reply.size.toLong()); ex.responseBody.use { it.write(reply) }
            }
            start()
        }
        try {
            ClaudeIdentifier("bad", baseUrl = "http://127.0.0.1:${server.address.port}").identify(byteArrayOf(1), "", null, "d")
            fail("expected error")
        } catch (e: AiException) {
            assertTrue(e.message!!.contains("API key"))
        } finally { server.stop(0) }
    }

    @Test fun geminiRequestShapeAndAnswer() {
        var captured: JSONObject? = null
        var path = ""
        var key = ""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1beta/models/") { ex ->
                path = ex.requestURI.path; key = ex.requestHeaders.getFirst("x-goog-api-key")
                captured = JSONObject(ex.requestBody.readBytes().decodeToString())
                val reply = JSONObject().put("candidates", org.json.JSONArray().put(JSONObject().put("finishReason", "STOP")
                    .put("content", JSONObject().put("parts", org.json.JSONArray().put(JSONObject().put("text", sampleAnswer.toString()))))))
                    .toString().toByteArray()
                ex.sendResponseHeaders(200, reply.size.toLong()); ex.responseBody.use { it.write(reply) }
            }
            start()
        }
        try {
            val b = GeminiIdentifier("g-key", "gemini-test", "http://127.0.0.1:${server.address.port}").identify(byteArrayOf(1, 2, 3), "", null, "d")
            assertEquals("hc-sr04-ultrasonic", b.id)
            assertEquals("/v1beta/models/gemini-test:generateContent", path)
            assertEquals("g-key", key)
            val req = captured!!
            assertEquals("application/json", req.getJSONObject("generationConfig").getString("responseMimeType"))
            val schema = req.getJSONObject("generationConfig").getJSONObject("responseSchema")
            assertEquals("OBJECT", schema.getString("type"))
            assertEquals("ARRAY", schema.getJSONObject("properties").getJSONObject("pinout").getString("type"))
            assertTrue(!schema.has("additionalProperties"))
            assertEquals("AQID", req.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getJSONObject("inline_data").getString("data"))
        } finally { server.stop(0) }
    }
}

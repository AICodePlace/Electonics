package com.aicodeplace.pantry.core

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.InternalServerException
import com.anthropic.errors.OverloadedException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.ImageBlockParam
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import java.util.Base64

class AiException(message: String) : Exception(message)

/** One turn of the follow-up chat about a photo. */
data class Turn(val fromUser: Boolean, val text: String)

/**
 * Claude or Gemini: answers as JSON matching a schema, with an optional photo (recipes are text-only,
 * "add items from a photo" sends one). Calls block; run them on a background thread.
 */
interface VisionAi {
    val label: String
    fun json(jpeg: ByteArray?, system: String, prompt: String, schema: Map<String, Any>): JSONObject
    fun chat(jpeg: ByteArray, system: String, turns: List<Turn>): String
}

/**
 * Claude through the official Anthropic Java SDK: Claude Opus 5.5 by default, the photo as a base64
 * image block when there is a photo, structured outputs (JSON schema), effort "medium", and
 * server-side refusal fallback turned on.
 */
class ClaudeVision(private val apiKey: String, private val model: String = DEFAULT_MODEL, private val baseUrl: String? = null) : VisionAi {
    override val label = "Claude"

    private fun image(jpeg: ByteArray) = ContentBlockParam.ofImage(
        ImageBlockParam.builder().source(
            Base64ImageSource.builder().data(Base64.getEncoder().encodeToString(jpeg)).mediaType(Base64ImageSource.MediaType.IMAGE_JPEG).build(),
        ).build(),
    )

    private fun base(system: String) = MessageCreateParams.builder()
        .model(model)
        .maxTokens(16000L)
        .system(system)
        .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
        .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))

    override fun json(jpeg: ByteArray?, system: String, prompt: String, schema: Map<String, Any>): JSONObject {
        val p = base(system)
            .outputConfig(
                OutputConfig.builder()
                    .effort(OutputConfig.Effort.MEDIUM)
                    .format(JsonOutputFormat.builder().schema(JsonOutputFormat.Schema.builder().putAllAdditionalProperties(schema.mapValues { JsonValue.from(it.value) }).build()).build())
                    .build(),
            )
            .addUserMessageOfContentBlockParams(listOfNotNull(jpeg?.let(::image), ContentBlockParam.ofText(TextBlockParam.builder().text(prompt).build())))
            .build()
        val text = send(p)
        return try { JSONObject(text) } catch (_: Exception) { throw AiException("Claude returned an answer that isn't valid JSON") }
    }

    override fun chat(jpeg: ByteArray, system: String, turns: List<Turn>): String {
        require(turns.isNotEmpty() && turns.first().fromUser)
        val b = base(system).outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.MEDIUM).build())
        turns.forEachIndexed { i, t ->
            when {
                i == 0 -> b.addUserMessageOfContentBlockParams(listOf(image(jpeg), ContentBlockParam.ofText(TextBlockParam.builder().text(t.text).build())))
                t.fromUser -> b.addUserMessage(t.text)
                else -> b.addAssistantMessage(t.text)
            }
        }
        return send(b.build()).trim()
    }

    private fun send(params: MessageCreateParams): String {
        val client = AnthropicOkHttpClient.builder().apiKey(apiKey).timeout(Duration.ofMinutes(3)).maxRetries(2)
            .apply { baseUrl?.let { baseUrl(it) } }.build()
        try {
            val r = client.messages().create(params)
            when (r.stopReason().orElse(null)) {
                StopReason.REFUSAL -> throw AiException("Claude declined to answer this. " + r.stopDetails().flatMap { it.explanation() }.orElse(""))
                StopReason.MAX_TOKENS -> throw AiException("The answer was cut off (too long). Try again.")
                else -> {}
            }
            return r.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
        } catch (e: UnauthorizedException) {
            throw AiException("Claude rejected the API key. Check it in Settings.")
        } catch (e: PermissionDeniedException) {
            throw AiException("This API key isn't allowed to use $model.")
        } catch (e: RateLimitException) {
            throw AiException("Claude rate limit reached. Wait a minute and try again.")
        } catch (e: OverloadedException) {
            throw AiException("Claude is busy right now. Try again in a moment.")
        } catch (e: InternalServerException) {
            throw AiException("Claude had a server error. Try again.")
        } catch (e: BadRequestException) {
            throw AiException("Claude rejected the request: ${e.message}")
        } catch (e: AnthropicServiceException) {
            throw AiException("Claude error ${e.statusCode()}: ${e.message}")
        } catch (e: AnthropicIoException) {
            throw AiException("Can't reach Claude (network): ${e.message}")
        } finally {
            client.close()
        }
    }

    companion object { const val DEFAULT_MODEL = "claude-opus-5-5" }
}

/** Gemini through its REST API (generateContent) with inline image and a response schema. */
class GeminiVision(
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL,
    private val baseUrl: String = "https://generativelanguage.googleapis.com",
) : VisionAi {
    override val label = "Gemini"

    private fun imagePart(jpeg: ByteArray) = JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", Base64.getEncoder().encodeToString(jpeg)))
    private fun sys(s: String) = JSONObject().put("parts", JSONArray().put(JSONObject().put("text", s)))

    override fun json(jpeg: ByteArray?, system: String, prompt: String, schema: Map<String, Any>): JSONObject {
        val parts = JSONArray().also { a -> jpeg?.let { a.put(imagePart(it)) }; a.put(JSONObject().put("text", prompt)) }
        val body = JSONObject().put("systemInstruction", sys(system))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("responseSchema", geminiSchema(schema)))
        val text = generate(body)
        return try { JSONObject(text) } catch (_: Exception) { throw AiException("Gemini returned an answer that isn't valid JSON") }
    }

    override fun chat(jpeg: ByteArray, system: String, turns: List<Turn>): String {
        val contents = JSONArray()
        turns.forEachIndexed { i, t ->
            val parts = JSONArray()
            if (i == 0) parts.put(imagePart(jpeg))
            parts.put(JSONObject().put("text", t.text))
            contents.put(JSONObject().put("role", if (t.fromUser) "user" else "model").put("parts", parts))
        }
        return generate(JSONObject().put("systemInstruction", sys(system)).put("contents", contents)).trim()
    }

    private fun generate(body: JSONObject): String {
        val res = http("$baseUrl/v1beta/models/${URLEncoder.encode(model.removePrefix("models/"), "UTF-8")}:generateContent", body.toString())
        val cand = res.optJSONArray("candidates")?.optJSONObject(0)
            ?: throw AiException("Gemini gave no answer" + (res.optJSONObject("promptFeedback")?.optString("blockReason")?.let { " (blocked: $it)" } ?: ""))
        when (cand.optString("finishReason")) {
            "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST" -> throw AiException("Gemini declined to answer this")
            "MAX_TOKENS" -> throw AiException("The answer was cut off (too long)")
        }
        val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: throw AiException("Gemini's answer was empty")
        return (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text").orEmpty() }
    }

    fun listModels(): List<String> {
        val arr = http("$baseUrl/v1beta/models?pageSize=200", null).optJSONArray("models") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).any { a.optString(it) == "generateContent" } } == true }
            .map { it.optString("name").removePrefix("models/") }
            .filter { it.startsWith("gemini") && listOf("embedding", "tts", "image-generation", "audio").none { x -> it.contains(x) } }
            .sortedDescending()
    }

    private fun http(url: String, body: String?): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000; c.readTimeout = 180_000
            c.setRequestProperty("x-goog-api-key", apiKey)
            if (body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).optJSONObject("error")?.optString("message") }.getOrNull()
                throw AiException(when (code) {
                    400 -> "Gemini rejected the request: ${msg ?: "bad request"}"
                    401, 403 -> "Gemini rejected the API key (${msg ?: code})"
                    404 -> "Gemini model \"$model\" not found. Pick one from the list in Settings."
                    429 -> "Gemini quota or rate limit reached. Try again later."
                    else -> "Gemini error $code: ${msg ?: text.take(200)}"
                })
            }
            return JSONObject(text)
        } catch (e: IOException) {
            throw AiException("Can't reach Gemini (network): ${e.message}")
        } finally {
            c.disconnect()
        }
    }

    /** JSON Schema → Gemini's OpenAPI-style subset (uppercase types, no additionalProperties). */
    private fun geminiSchema(s: Map<String, Any>): JSONObject {
        val o = JSONObject()
        when (s["type"]) {
            "object" -> {
                @Suppress("UNCHECKED_CAST") val props = s["properties"] as Map<String, Map<String, Any>>
                o.put("type", "OBJECT").put("properties", JSONObject().also { p -> props.forEach { (k, v) -> p.put(k, geminiSchema(v)) } })
                (s["required"] as? List<*>)?.let { o.put("required", JSONArray(it)) }
                o.put("propertyOrdering", JSONArray(props.keys.toList()))
            }
            "array" -> { @Suppress("UNCHECKED_CAST") o.put("type", "ARRAY").put("items", geminiSchema(s["items"] as Map<String, Any>)) }
            else -> { o.put("type", "STRING"); (s["enum"] as? List<*>)?.let { o.put("enum", JSONArray(it)).put("format", "enum") } }
        }
        return o
    }

    companion object { const val DEFAULT_MODEL = "gemini-2.5-flash" }
}

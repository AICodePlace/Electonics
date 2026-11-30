package com.aicodeplace.boards.core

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

/**
 * Claude, through the official Anthropic Java SDK.
 *  - Model: Claude Opus 5.5 by default (changeable in the app's settings).
 *  - The photo goes in as a base64 image block, followed by the instructions.
 *  - Structured outputs (`output_config.format` with a JSON schema) make the reply valid JSON of the
 *    expected shape; effort "high" because a careful reading of small silkscreen text matters here.
 *  - Server-side refusal fallback is turned on, so a request a safety classifier declines is retried on
 *    another model instead of failing; a refusal that remains is reported clearly.
 */
class ClaudeIdentifier(
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL,
    private val baseUrl: String? = null, // tests only
) : BoardIdentifier {
    override val label = "Claude ($model)"

    override fun identify(jpeg: ByteArray, hint: String, existing: Board?, today: String): Board {
        val client = AnthropicOkHttpClient.builder()
            .apiKey(apiKey)
            .timeout(Duration.ofMinutes(5))
            .maxRetries(2)
            .apply { baseUrl?.let { baseUrl(it) } }
            .build()
        try {
            val schema = JsonOutputFormat.Schema.builder()
                .putAllAdditionalProperties(BoardAi.SCHEMA.mapValues { JsonValue.from(it.value) })
                .build()
            val params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(16000L)
                .system(BoardAi.SYSTEM)
                .outputConfig(
                    OutputConfig.builder()
                        .effort(OutputConfig.Effort.HIGH)
                        .format(JsonOutputFormat.builder().schema(schema).build())
                        .build(),
                )
                .addUserMessageOfContentBlockParams(
                    listOf(
                        ContentBlockParam.ofImage(
                            ImageBlockParam.builder()
                                .source(
                                    Base64ImageSource.builder()
                                        .data(Base64.getEncoder().encodeToString(jpeg))
                                        .mediaType(Base64ImageSource.MediaType.IMAGE_JPEG)
                                        .build(),
                                )
                                .build(),
                        ),
                        ContentBlockParam.ofText(TextBlockParam.builder().text(BoardAi.userPrompt(hint, existing)).build()),
                    ),
                )
                // Server-side refusal fallback (beta): route a declined request to a fallback model.
                .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                .build()

            val response = client.messages().create(params)
            when (response.stopReason().orElse(null)) {
                StopReason.REFUSAL -> {
                    val why = response.stopDetails().flatMap { it.explanation() }.orElse("")
                    throw AiException("Claude declined to answer this request. $why".trim())
                }
                StopReason.MAX_TOKENS -> throw AiException("Claude's answer was cut off (too long). Try again with a closer photo.")
                else -> {}
            }
            val text = response.content().mapNotNull { b -> b.text().orElse(null)?.text() }.joinToString("")
            val json = try { JSONObject(text) } catch (_: Exception) { throw AiException("Claude returned an answer that isn't valid JSON") }
            return BoardAi.fromJson(json, today)
        } catch (e: UnauthorizedException) {
            throw AiException("Claude rejected the API key. Check it in Settings.")
        } catch (e: PermissionDeniedException) {
            throw AiException("This API key isn't allowed to use $model.")
        } catch (e: RateLimitException) {
            throw AiException("Claude rate limit reached. Wait a minute and try again.")
        } catch (e: OverloadedException) {
            throw AiException("Claude is overloaded right now. Try again in a moment.")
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

    companion object {
        const val DEFAULT_MODEL = "claude-opus-5-5"
    }
}

/**
 * Google Gemini through its REST API (`generateContent`) with the photo inline and a response schema,
 * so the reply is JSON of the expected shape. The key goes in the `x-goog-api-key` header.
 */
class GeminiIdentifier(
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL,
    private val baseUrl: String = "https://generativelanguage.googleapis.com", // overridable for tests
) : BoardIdentifier {
    override val label = "Gemini ($model)"

    override fun identify(jpeg: ByteArray, hint: String, existing: Board?, today: String): Board {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", BoardAi.SYSTEM))))
            .put(
                "contents", JSONArray().put(
                    JSONObject().put("role", "user").put(
                        "parts", JSONArray()
                            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", Base64.getEncoder().encodeToString(jpeg))))
                            .put(JSONObject().put("text", BoardAi.userPrompt(hint, existing))),
                    ),
                ),
            )
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("responseSchema", toGeminiSchema(BoardAi.SCHEMA)))
        val name = model.removePrefix("models/")
        val res = http("$baseUrl/v1beta/models/${URLEncoder.encode(name, "UTF-8")}:generateContent", body.toString())
        val cand = res.optJSONArray("candidates")?.optJSONObject(0)
            ?: throw AiException("Gemini gave no answer" + (res.optJSONObject("promptFeedback")?.optString("blockReason")?.let { " (blocked: $it)" } ?: ""))
        val finish = cand.optString("finishReason")
        if (finish == "SAFETY" || finish == "PROHIBITED_CONTENT") throw AiException("Gemini declined to answer ($finish)")
        if (finish == "MAX_TOKENS") throw AiException("Gemini's answer was cut off (too long)")
        val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: throw AiException("Gemini answer was empty")
        val text = (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text").orEmpty() }
        val json = try { JSONObject(text) } catch (_: Exception) { throw AiException("Gemini returned an answer that isn't valid JSON") }
        return BoardAi.fromJson(json, today)
    }

    /** Gemini uses an OpenAPI-style schema subset: uppercase types, no additionalProperties. */
    private fun toGeminiSchema(s: Map<String, Any>): JSONObject {
        val o = JSONObject()
        when (s["type"]) {
            "object" -> {
                o.put("type", "OBJECT")
                val props = JSONObject()
                @Suppress("UNCHECKED_CAST")
                (s["properties"] as Map<String, Map<String, Any>>).forEach { (k, v) -> props.put(k, toGeminiSchema(v)) }
                o.put("properties", props)
                (s["required"] as? List<*>)?.let { o.put("required", JSONArray(it)) }
                o.put("propertyOrdering", JSONArray((s["properties"] as Map<*, *>).keys.toList()))
            }
            "array" -> {
                o.put("type", "ARRAY")
                @Suppress("UNCHECKED_CAST")
                o.put("items", toGeminiSchema(s["items"] as Map<String, Any>))
            }
            else -> {
                o.put("type", "STRING")
                (s["enum"] as? List<*>)?.let { o.put("enum", JSONArray(it)); o.put("format", "enum") }
            }
        }
        return o
    }

    private fun http(url: String, body: String?): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000
            c.readTimeout = 180_000
            c.setRequestProperty("x-goog-api-key", apiKey)
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            if (code !in 200..299) {
                val msg = try { JSONObject(text).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
                throw AiException(
                    when (code) {
                        400 -> "Gemini rejected the request: ${msg ?: "bad request"}"
                        401, 403 -> "Gemini rejected the API key (${msg ?: code})"
                        404 -> "Gemini model \"$model\" not found. Pick one from the list in Settings."
                        429 -> "Gemini quota or rate limit reached. Try again later."
                        else -> "Gemini error $code: ${msg ?: text.take(200)}"
                    },
                )
            }
            return JSONObject(text)
        } catch (e: IOException) {
            throw AiException("Can't reach Gemini (network): ${e.message}")
        } finally {
            c.disconnect()
        }
    }

    /** Gemini models that accept images and generateContent, for the model picker. */
    fun listModels(): List<String> {
        val res = http("$baseUrl/v1beta/models?pageSize=200", null)
        val arr = res.optJSONArray("models") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).any { a.optString(it) == "generateContent" } } == true }
            .map { it.optString("name").removePrefix("models/") }
            .filter { it.startsWith("gemini") && !it.contains("embedding") && !it.contains("tts") && !it.contains("image-generation") }
            .sortedDescending()
    }

    companion object {
        /** Editable in Settings (with a list fetched from Google), since Gemini model names change often. */
        const val DEFAULT_MODEL = "gemini-2.5-flash"
    }
}

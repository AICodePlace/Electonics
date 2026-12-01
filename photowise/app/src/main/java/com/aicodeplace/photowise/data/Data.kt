package com.aicodeplace.photowise.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.aicodeplace.photowise.core.ClaudeVision
import com.aicodeplace.photowise.core.GeminiVision
import com.aicodeplace.photowise.core.LANGUAGES
import com.aicodeplace.photowise.core.Language
import com.aicodeplace.photowise.core.Turn
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.max

enum class Provider { Claude, Gemini, Manual }
enum class Mode { Translate, Explain }

/** AI and language settings. API keys are encrypted with a key that never leaves the Android Keystore. */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var provider: Provider
        get() = runCatching { Provider.valueOf(p.getString("provider", Provider.Manual.name)!!) }.getOrDefault(Provider.Manual)
        set(v) = p.edit().putString("provider", v.name).apply()
    var claudeModel: String
        get() = p.getString("claudeModel", null) ?: ClaudeVision.DEFAULT_MODEL
        set(v) = p.edit().putString("claudeModel", v).apply()
    var geminiModel: String
        get() = p.getString("geminiModel", null) ?: GeminiVision.DEFAULT_MODEL
        set(v) = p.edit().putString("geminiModel", v).apply()
    var claudeKey: String
        get() = secret("claudeKey")
        set(v) = setSecret("claudeKey", v)
    var geminiKey: String
        get() = secret("geminiKey")
        set(v) = setSecret("geminiKey", v)

    /** Language to translate into and to explain in; defaults to the phone's language. */
    var language: Language
        get() = p.getString("language", null)?.let { c -> LANGUAGES.firstOrNull { it.code == c } }
            ?: LANGUAGES.firstOrNull { it.code == Locale.getDefault().language } ?: LANGUAGES[0]
        set(v) = p.edit().putString("language", v.code).apply()

    var mode: Mode
        get() = runCatching { Mode.valueOf(p.getString("mode", Mode.Translate.name)!!) }.getOrDefault(Mode.Translate)
        set(v) = p.edit().putString("mode", v.name).apply()

    private fun secret(k: String) = p.getString(k, null)?.let { runCatching { decrypt(it) }.getOrNull() } ?: ""
    private fun setSecret(k: String, v: String) = p.edit().putString(k, if (v.isEmpty()) null else encrypt(v)).apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun encrypt(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(s: String): String {
        val all = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12)) }
        return String(c.doFinal(all, 12, all.size - 12))
    }

    companion object { private const val ALIAS = "photowise-ai-keys" }
}

/** One saved result: the photo, the AI's answer (JSON), and any follow-up chat. */
data class Entry(
    val id: String,
    val mode: Mode,
    val language: String,
    val createdAt: Long,
    val result: JSONObject,
    val chat: List<Turn>,
    val title: String,
)

/** Recent results kept on the phone (last 60), each in its own folder: photo.jpg + entry.json. */
class History(context: Context) {
    private val dir = File(context.filesDir, "history").apply { mkdirs() }

    fun photo(id: String) = File(dir, "$id/photo.jpg")

    fun list(): List<Entry> = (dir.listFiles() ?: emptyArray()).mapNotNull { load(it.name) }.sortedByDescending { it.createdAt }

    fun load(id: String): Entry? = try {
        val j = JSONObject(File(dir, "$id/entry.json").readText())
        val chat = j.optJSONArray("chat")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { Turn(it.getBoolean("user"), it.getString("text")) } } ?: emptyList()
        Entry(id, Mode.valueOf(j.getString("mode")), j.optString("language"), j.getLong("createdAt"), j.getJSONObject("result"), chat, j.optString("title"))
    } catch (_: Exception) { null }

    fun save(e: Entry, jpeg: ByteArray?) {
        val d = File(dir, e.id).apply { mkdirs() }
        if (jpeg != null) File(d, "photo.jpg").writeBytes(jpeg)
        val j = JSONObject().put("mode", e.mode.name).put("language", e.language).put("createdAt", e.createdAt).put("result", e.result).put("title", e.title)
            .put("chat", JSONArray(e.chat.map { JSONObject().put("user", it.fromUser).put("text", it.text) }))
        File(d, "entry.json").writeText(j.toString())
        // Keep the newest 60.
        list().drop(60).forEach { File(dir, it.id).deleteRecursively() }
    }

    fun delete(id: String) { File(dir, id).deleteRecursively() }
    fun clear() { dir.listFiles()?.forEach { it.deleteRecursively() } }
}

/** Reads any image (camera, gallery), fixes rotation, scales so the long side is ≤ [maxPx], JPEG-encodes. */
fun toJpeg(context: Context, uri: Uri, maxPx: Int = 1568): ByteArray {
    val bmp: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            val s = minOf(1f, maxPx.toFloat() / max(info.size.width, info.size.height))
            if (s < 1f) d.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1
        while (max(o.outWidth, o.outHeight) / (s * 2) >= maxPx) s *= 2
        context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }!!
    }
    return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
}

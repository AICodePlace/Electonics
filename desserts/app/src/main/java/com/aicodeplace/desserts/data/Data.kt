package com.aicodeplace.desserts.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.aicodeplace.desserts.core.ClaudeVision
import com.aicodeplace.desserts.core.GeminiVision
import com.aicodeplace.desserts.core.Item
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

/** The AI to use: which provider, its key and model. */
data class AiConfig(val provider: Provider, val claudeKey: String, val claudeModel: String, val geminiKey: String, val geminiModel: String)

/**
 * This app's own settings. API keys (used only when the AIChef link is off or AIChef isn't there) are
 * encrypted with a key that never leaves the Android Keystore.
 */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Use AIChef's AI settings, diet, language and "At home" list. */
    var useAichef: Boolean
        get() = p.getBoolean("useAichef", true)
        set(v) = p.edit().putBoolean("useAichef", v).apply()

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

    var language: String
        get() = p.getString("language", null) ?: Locale.getDefault().getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }
        set(v) = p.edit().putString("language", v).apply()
    var diet: String
        get() = p.getString("diet", "") ?: ""
        set(v) = p.edit().putString("diet", v).apply()
    /** Desserts are usually for more people than a dinner. */
    var servings: Int
        get() = p.getInt("servings", 6)
        set(v) = p.edit().putInt("servings", v).apply()

    fun own() = AiConfig(provider, claudeKey, claudeModel, geminiKey, geminiModel)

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

    companion object { private const val ALIAS = "dessert-ai-keys" }
}

/** What AIChef shares, or why it can't. Keys are read fresh each time and never stored here. */
sealed class AichefState {
    data object NotInstalled : AichefState()
    /** AIChef is installed but older than 1.0.17 (no sharing yet), or this app isn't signed with its key. */
    data object NeedsUpdate : AichefState()
    /** "Share with AIDessert" is off in AIChef's Settings. */
    data object Off : AichefState()
    data class Linked(val ai: AiConfig, val language: String, val diet: String) : AichefState()
}

/** Reads AIChef's shared AI settings and "At home" list (see AIChef's SharedAiProvider). */
object AichefLink {
    const val PACKAGE = "com.aicodeplace.aichef"
    private val AI = Uri.parse("content://com.aicodeplace.aichef.shared/ai")
    private val PANTRY = Uri.parse("content://com.aicodeplace.aichef.shared/pantry")

    fun installed(context: Context) = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess

    fun state(context: Context): AichefState {
        if (!installed(context)) return AichefState.NotInstalled
        if (context.packageManager.resolveContentProvider("com.aicodeplace.aichef.shared", 0) == null) return AichefState.NeedsUpdate
        return try {
            context.contentResolver.query(AI, null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return AichefState.Off
                fun s(col: String) = c.getColumnIndex(col).takeIf { it >= 0 }?.let { c.getString(it) }.orEmpty()
                val provider = runCatching { Provider.valueOf(s("provider")) }.getOrDefault(Provider.Manual)
                AichefState.Linked(
                    AiConfig(provider, s("claude_key"), s("claude_model").ifBlank { ClaudeVision.DEFAULT_MODEL }, s("gemini_key"), s("gemini_model").ifBlank { GeminiVision.DEFAULT_MODEL }),
                    s("language"), s("diet"),
                )
            } ?: AichefState.Off
        } catch (_: SecurityException) {
            AichefState.NeedsUpdate
        }
    }

    /** AIChef's "At home" rows (name, category, quantity, expires); empty if not shared. */
    fun pantry(context: Context): List<Map<String, String>> = try {
        context.contentResolver.query(PANTRY, null, null, null, null)?.use { c ->
            val out = ArrayList<Map<String, String>>()
            while (c.moveToNext() && out.size < 500) out += (0 until c.columnCount).associate { c.getColumnName(it) to (c.getString(it) ?: "") }
            out
        } ?: emptyList()
    } catch (_: Exception) { emptyList() }

    fun open(context: Context) {
        context.packageManager.getLaunchIntentForPackage(PACKAGE)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/** A saved favourite (stored as the AI's JSON so it can be re-checked against the cupboard). */
data class Favourite(val id: String, val json: JSONObject)

/** Cupboard and favourites as small JSON files in the app's private storage. */
class DessertStore(context: Context) {
    private val dir = context.filesDir
    private val itemsFile = File(dir, "cupboard.json")
    private val favFile = File(dir, "favourites.json")

    fun items(): List<Item> = read(itemsFile)?.let { Item.listFromJson(it) } ?: emptyList()
    fun saveItems(list: List<Item>) = write(itemsFile, Item.listToJson(list))

    fun favourites(): List<Favourite> = favouritesJson().let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o -> o.optJSONObject("recipe")?.let { Favourite(o.optString("id"), it) } } }
    fun favouritesJson(): JSONArray = read(favFile) ?: JSONArray()
    fun saveFavourites(list: List<Favourite>) = saveFavouritesJson(JSONArray(list.map { JSONObject().put("id", it.id).put("recipe", it.json) }))
    fun saveFavouritesJson(a: JSONArray) = write(favFile, a)

    private fun read(f: File): JSONArray? = if (f.exists()) runCatching { JSONArray(f.readText()) }.getOrNull() else null
    private fun write(f: File, a: JSONArray) {
        val tmp = File(f.path + ".tmp"); tmp.writeText(a.toString()); tmp.renameTo(f) // atomic replace
    }
}

/** Sends missing ingredients to SmartList's shopping list (SmartList's own AIChef-link switch must be on). */
object SmartListBridge {
    private const val PACKAGE = "com.aicodeplace.smartlist"
    fun installed(context: Context) = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess
    fun send(context: Context, names: List<String>) {
        context.sendBroadcast(
            Intent("com.aicodeplace.smartlist.ADD_ITEMS").setComponent(ComponentName(PACKAGE, "com.aicodeplace.smartlist.data.AddItemsReceiver"))
                .putStringArrayListExtra("names", ArrayList(names)).putExtra("source", "AIDessert"),
        )
    }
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

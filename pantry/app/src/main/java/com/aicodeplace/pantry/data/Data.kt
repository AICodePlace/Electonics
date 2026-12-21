package com.aicodeplace.pantry.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.aicodeplace.pantry.core.ClaudeVision
import com.aicodeplace.pantry.core.GeminiVision
import com.aicodeplace.pantry.core.Item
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
/** AI, language and diet settings. API keys are encrypted with a key that never leaves the Android Keystore. */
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

    /** Language for recipes and item names (free text, e.g. "English", "Greek"). */
    var language: String
        get() = p.getString("language", null) ?: Locale.getDefault().getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }
        set(v) = p.edit().putString("language", v).apply()
    /** Always-on diet / allergy rules, e.g. "vegetarian, no nuts". */
    var diet: String
        get() = p.getString("diet", "") ?: ""
        set(v) = p.edit().putString("diet", v).apply()
    var servings: Int
        get() = p.getInt("servings", 2)
        set(v) = p.edit().putInt("servings", v).apply()
    /**
     * The SmartList link, from AIChef's side: when on, running-low / missing items go to SmartList and
     * bought items from SmartList are accepted into the pantry; when off, AIChef ignores SmartList.
     */
    var useSmartList: Boolean
        get() = p.getBoolean("useSmartList", true)
        set(v) = p.edit().putBoolean("useSmartList", v).apply()
    /** Lets AIDessert use these AI settings (keys included) and read the "At home" list. */
    var shareWithDessert: Boolean
        get() = p.getBoolean("shareWithDessert", true)
        set(v) = p.edit().putBoolean("shareWithDessert", v).apply()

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

    companion object { private const val ALIAS = "pantry-ai-keys" }
}

/** One line of the shopping list. */
data class ShopItem(val name: String, val note: String = "", val done: Boolean = false)

/** A saved favourite recipe (stored as the AI's JSON so it can be re-checked against the pantry). */
data class Favourite(val id: String, val json: JSONObject)

/** Pantry, shopping list and favourites as small JSON files in the app's private storage. */
class PantryStore(context: Context) {
    private val dir = context.filesDir
    private val itemsFile = File(dir, "pantry.json")
    private val shopFile = File(dir, "shopping.json")
    private val favFile = File(dir, "favourites.json")

    fun items(): List<Item> = read(itemsFile)?.let { Item.listFromJson(it) } ?: emptyList()
    fun saveItems(list: List<Item>) = write(itemsFile, Item.listToJson(list))

    fun shopping(): List<ShopItem> = read(shopFile)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { ShopItem(it.getString("name"), it.optString("note"), it.optBoolean("done")) } } ?: emptyList()
    fun saveShopping(list: List<ShopItem>) = write(shopFile, JSONArray(list.map { JSONObject().put("name", it.name).put("note", it.note).put("done", it.done) }))

    fun favourites(): List<Favourite> = read(favFile)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { Favourite(it.getString("id"), it.getJSONObject("recipe")) } } ?: emptyList()
    fun saveFavourites(list: List<Favourite>) = write(favFile, JSONArray(list.map { JSONObject().put("id", it.id).put("recipe", it.json) }))

    /** Raw stored lists, for backup / restore. */
    fun shoppingJson(): JSONArray = read(shopFile) ?: JSONArray()
    fun favouritesJson(): JSONArray = read(favFile) ?: JSONArray()
    fun saveShoppingJson(a: JSONArray) = write(shopFile, a)
    fun saveFavouritesJson(a: JSONArray) = write(favFile, a)

    private fun read(f: File): JSONArray? = if (f.exists()) runCatching { JSONArray(f.readText()) }.getOrNull() else null
    private fun write(f: File, a: JSONArray) {
        val tmp = File(f.path + ".tmp"); tmp.writeText(a.toString()); tmp.renameTo(f) // atomic replace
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

/** Talks to the SmartList app: adds items to its shopping list. */
object SmartListBridge {
    private const val PACKAGE = "com.aicodeplace.smartlist"
    private const val RECEIVER = "com.aicodeplace.smartlist.data.AddItemsReceiver"

    fun installed(context: Context) = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess

    fun send(context: Context, names: List<String>) {
        context.sendBroadcast(
            android.content.Intent("com.aicodeplace.smartlist.ADD_ITEMS").setComponent(android.content.ComponentName(PACKAGE, RECEIVER))
                .putStringArrayListExtra("names", ArrayList(names)).putExtra("source", "AIChef"),
        )
    }

    fun open(context: Context) {
        context.packageManager.getLaunchIntentForPackage(PACKAGE)?.let { context.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/**
 * SmartList sends what you bought here when you finish shopping: new things are added to the
 * pantry (category and storage place guessed from the name); things you already have are kept once.
 * Another app is the sender, so names are cleaned and limited.
 */
class AddPantryReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        if (intent.action != "com.aicodeplace.aichef.ADD_PANTRY") return
        if (!Settings(context).useSmartList) return // link switched off in AIChef
        val names = intent.getStringArrayListExtra("names").orEmpty()
        val qty = intent.getStringArrayListExtra("quantities").orEmpty()
        val clean = names.mapIndexed { i, n -> n.replace(Regex("[\\p{Cntrl}]"), " ").trim().take(80) to qty.getOrNull(i)?.trim()?.take(30).orEmpty() }
            .filter { it.first.isNotEmpty() }.distinctBy { it.first.lowercase() }.take(100)
        if (clean.isEmpty()) return
        val store = PantryStore(context)
        val items = store.items()
        val today = java.time.LocalDate.now()
        val add = clean.filter { (n, _) -> com.aicodeplace.pantry.core.Match.find(n, items) == null }.map { (n, q) ->
            val cat = com.aicodeplace.pantry.core.normalizeCategory("", n)
            Item(name = n, category = cat, location = com.aicodeplace.pantry.core.defaultLocationFor(cat), quantity = q, added = today, notes = "from SmartList")
        }
        if (add.isNotEmpty()) store.saveItems(items + add)
    }
}

/**
 * Shares AIChef's AI settings and "At home" list with AIDessert, so the API key is typed only once.
 *
 * Only an app signed with AIChef's own key can read it: the provider needs a permission with
 * protectionLevel "signature", and the caller must also be AIDessert's package. The switch in
 * AIChef's Settings turns it off (then nothing is returned).
 *   content://com.aicodeplace.aichef.shared/ai     → one row: provider, keys, models, language, diet
 *   content://com.aicodeplace.aichef.shared/pantry → name, category, quantity, expires (expired items left out)
 */
class SharedAiProvider : android.content.ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): android.database.Cursor? {
        val ctx = context ?: return null
        if (callingPackage != ALLOWED) return null
        val s = Settings(ctx)
        if (!s.shareWithDessert) return null
        return when (uri.lastPathSegment) {
            "ai" -> android.database.MatrixCursor(arrayOf("provider", "claude_key", "claude_model", "gemini_key", "gemini_model", "language", "diet")).apply {
                addRow(arrayOf(s.provider.name, s.claudeKey, s.claudeModel, s.geminiKey, s.geminiModel, s.language, s.diet))
            }
            "pantry" -> android.database.MatrixCursor(arrayOf("name", "category", "quantity", "expires")).apply {
                val today = java.time.LocalDate.now()
                PantryStore(ctx).items().filter { (it.daysLeft(today) ?: 0) >= 0 }.forEach { addRow(arrayOf(it.name, it.category, it.quantity, it.expires?.toString() ?: "")) }
            }
            else -> null
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: android.content.ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val ALLOWED = "com.aicodeplace.desserts"
        fun dessertInstalled(context: Context) = runCatching { context.packageManager.getPackageInfo(ALLOWED, 0) }.isSuccess
    }
}

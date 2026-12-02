package com.aicodeplace.pantry

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.aicodeplace.pantry.core.AiException
import com.aicodeplace.pantry.core.Backup
import com.aicodeplace.pantry.core.BackupFormat
import com.aicodeplace.pantry.core.ImportResult
import com.aicodeplace.pantry.core.ClaudeVision
import com.aicodeplace.pantry.core.GeminiVision
import com.aicodeplace.pantry.core.Item
import com.aicodeplace.pantry.core.Match
import com.aicodeplace.pantry.core.Prompts
import com.aicodeplace.pantry.core.Recipe
import com.aicodeplace.pantry.core.RecipeRequest
import com.aicodeplace.pantry.core.VisionAi
import com.aicodeplace.pantry.data.Favourite
import com.aicodeplace.pantry.data.PantryStore
import com.aicodeplace.pantry.data.Provider
import com.aicodeplace.pantry.data.Settings
import com.aicodeplace.pantry.data.ShopItem
import com.aicodeplace.pantry.data.SmartListBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime

class PantryViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    private val store = PantryStore(app)

    private val _items = MutableStateFlow(store.items())
    val items: StateFlow<List<Item>> = _items
    private val _shopping = MutableStateFlow(store.shopping())
    val shopping: StateFlow<List<ShopItem>> = _shopping
    private val _favourites = MutableStateFlow(store.favourites())
    val favourites: StateFlow<List<Favourite>> = _favourites

    /** Last generated recipes (kept while the app is open). */
    private val _recipes = MutableStateFlow<List<JSONObject>>(emptyList())
    val recipes: StateFlow<List<JSONObject>> = _recipes

    fun ai(): VisionAi? = when (settings.provider) {
        Provider.Claude -> settings.claudeKey.takeIf { it.isNotBlank() }?.let { ClaudeVision(it, settings.claudeModel) }
        Provider.Gemini -> settings.geminiKey.takeIf { it.isNotBlank() }?.let { GeminiVision(it, settings.geminiModel) }
        Provider.Manual -> null
    }

    /** Items that recipes may use (expired ones are left out). */
    fun usable(): List<Item> = _items.value.filter { (it.daysLeft() ?: 0) >= 0 }

    /** A recipe from its JSON, with "have / buy" re-checked against the pantry right now. */
    fun recipe(j: JSONObject): Recipe = Recipe.fromJson(j, usable())

    // ---------------- pantry

    fun upsert(item: Item) = setItems(_items.value.filter { it.id != item.id } + item)
    fun addAll(list: List<Item>) = setItems(_items.value + list)
    fun delete(item: Item) = setItems(_items.value.filter { it.id != item.id })
    fun removeIds(ids: Set<String>) = setItems(_items.value.filter { it.id !in ids })
    private fun setItems(list: List<Item>) { _items.value = list.sortedBy { it.name.lowercase() }; store.saveItems(_items.value) }

    // ---------------- shopping

    /** True when shopping items go to the SmartList app. */
    fun usesSmartList() = settings.useSmartList && SmartListBridge.installed(getApplication())

    /** Re-reads the pantry (SmartList may have added bought items while this app was in the background). */
    fun reload() { _items.value = store.items().sortedBy { it.name.lowercase() }; _shopping.value = store.shopping() }

    fun addToShopping(names: List<Pair<String, String>>) {
        if (usesSmartList()) { SmartListBridge.send(getApplication(), names.map { it.first }); return }
        val have = _shopping.value.map { it.name.lowercase() }.toSet()
        setShopping(_shopping.value + names.filter { it.first.lowercase() !in have }.map { ShopItem(it.first, it.second) })
    }
    fun toggle(s: ShopItem) = setShopping(_shopping.value.map { if (it == s) it.copy(done = !it.done) else it })
    fun removeShop(s: ShopItem) = setShopping(_shopping.value - s)
    /** Ticked items go into the pantry (matched to an existing one by name if present) and leave the list. */
    fun boughtToPantry(): Int {
        val done = _shopping.value.filter { it.done }
        val newItems = done.filter { Match.find(it.name, _items.value) == null }.map { Item(name = it.name, added = LocalDate.now()) }
        addAll(newItems)
        setShopping(_shopping.value.filter { !it.done })
        return done.size
    }
    private fun setShopping(list: List<ShopItem>) { _shopping.value = list; store.saveShopping(list) }

    // ---------------- favourites

    fun isFavourite(j: JSONObject) = _favourites.value.any { it.json.optString("title") == j.optString("title") }
    fun toggleFavourite(j: JSONObject) {
        val list = if (isFavourite(j)) _favourites.value.filter { it.json.optString("title") != j.optString("title") }
        else _favourites.value + Favourite(System.currentTimeMillis().toString(), j)
        _favourites.value = list; store.saveFavourites(list)
    }

    // ---------------- AI

    fun request(meal: String, maxMinutes: Int, cuisine: String, maxToBuy: Int, wishes: String) =
        RecipeRequest(meal, maxMinutes, cuisine, settings.servings, maxToBuy, settings.diet, wishes, settings.language)

    suspend fun generate(req: RecipeRequest): Result<List<JSONObject>> = withContext(Dispatchers.IO) {
        val ai = ai() ?: return@withContext Result.failure(AiException("Add a Claude or Gemini API key in Settings, or use the Claude / Gemini app"))
        if (usable().isEmpty()) return@withContext Result.failure(AiException("Add some items to your pantry first"))
        try {
            val j = ai.json(null, Prompts.RECIPE_SYSTEM, Prompts.recipes(usable(), req), Prompts.RECIPE_SCHEMA)
            val list = j.optJSONArray("recipes")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
            if (list.isEmpty()) throw AiException("No recipes came back — try fewer restrictions")
            _recipes.value = list
            Result.success(list)
        } catch (e: AiException) { Result.failure(e) } catch (e: Exception) { Result.failure(AiException(e.message ?: "Failed")) }
    }

    fun usePasted(j: JSONObject): Boolean {
        val list = j.optJSONArray("recipes")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
        if (list.isNotEmpty()) _recipes.value = list
        return list.isNotEmpty()
    }

    suspend fun scan(jpeg: ByteArray): Result<List<Item>> = withContext(Dispatchers.IO) {
        val ai = ai() ?: return@withContext Result.failure(AiException("Photo scanning needs an API key (Settings), or use the Claude / Gemini app"))
        try {
            Result.success(Prompts.parseScan(ai.json(jpeg, Prompts.SCAN_SYSTEM, Prompts.scan(settings.language), Prompts.SCAN_SCHEMA)))
        } catch (e: AiException) { Result.failure(e) } catch (e: Exception) { Result.failure(AiException(e.message ?: "Failed")) }
    }

    // ---------------- backup / transfer

    /** The whole database as one JSON file (API keys are never included). */
    fun exportBackup(): String = BackupFormat.write(
        Backup(
            _items.value, store.shoppingJson(), store.favouritesJson(),
            JSONObject().put("diet", settings.diet).put("servings", settings.servings).put("language", settings.language)
                .put("provider", settings.provider.name).put("claudeModel", settings.claudeModel).put("geminiModel", settings.geminiModel),
            LocalDateTime.now().withNano(0).toString(),
        ),
    )

    /** Reads a backup without changing anything (throws IllegalArgumentException if it isn't one). */
    fun readBackup(text: String): Backup = BackupFormat.read(text)

    /**
     * [replace] = make this phone identical to the backup (items, shopping list, favourites, preferences).
     * Otherwise merge: add what's missing, update the same items, never duplicate; preferences stay as they are.
     */
    fun importBackup(b: Backup, replace: Boolean): ImportResult {
        val result = if (replace) {
            setItems(b.items)
            store.saveShoppingJson(b.shopping); store.saveFavouritesJson(b.favourites)
            b.prefs.optString("diet", null)?.let { settings.diet = it }
            b.prefs.optInt("servings", 0).takeIf { it > 0 }?.let { settings.servings = it }
            b.prefs.optString("language").takeIf { it.isNotBlank() }?.let { settings.language = it }
            b.prefs.optString("claudeModel").takeIf { it.isNotBlank() }?.let { settings.claudeModel = it }
            b.prefs.optString("geminiModel").takeIf { it.isNotBlank() }?.let { settings.geminiModel = it }
            runCatching { Provider.valueOf(b.prefs.optString("provider")) }.getOrNull()?.let { settings.provider = it }
            ImportResult(b.items.size, b.shopping.length(), b.favourites.length())
        } else {
            val (items, changed) = BackupFormat.mergeItems(_items.value, b.items)
            setItems(items)
            val (shop, s1) = BackupFormat.mergeArray(store.shoppingJson(), b.shopping) { it.optString("name") }
            val (fav, f1) = BackupFormat.mergeArray(store.favouritesJson(), b.favourites) { it.optJSONObject("recipe")?.optString("title").orEmpty() }
            store.saveShoppingJson(shop); store.saveFavouritesJson(fav)
            ImportResult(changed, s1, f1)
        }
        _shopping.value = store.shopping()
        _favourites.value = store.favourites()
        return result
    }

    suspend fun geminiModels(key: String): Result<List<String>> = withContext(Dispatchers.IO) { runCatching { GeminiVision(key).listModels() } }
}

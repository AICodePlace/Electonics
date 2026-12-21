package com.aicodeplace.desserts

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.aicodeplace.desserts.core.AiException
import com.aicodeplace.desserts.core.Backup
import com.aicodeplace.desserts.core.BackupFormat
import com.aicodeplace.desserts.core.ClaudeVision
import com.aicodeplace.desserts.core.Dessert
import com.aicodeplace.desserts.core.DessertRequest
import com.aicodeplace.desserts.core.GeminiVision
import com.aicodeplace.desserts.core.Item
import com.aicodeplace.desserts.core.Prompts
import com.aicodeplace.desserts.core.VisionAi
import com.aicodeplace.desserts.core.fromAichef
import com.aicodeplace.desserts.data.AiConfig
import com.aicodeplace.desserts.data.AichefLink
import com.aicodeplace.desserts.data.AichefState
import com.aicodeplace.desserts.data.DessertStore
import com.aicodeplace.desserts.data.Favourite
import com.aicodeplace.desserts.data.Provider
import com.aicodeplace.desserts.data.Settings
import com.aicodeplace.desserts.data.SmartListBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDateTime

class DessertViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    private val store = DessertStore(app)

    private val _items = MutableStateFlow(store.items())
    val items: StateFlow<List<Item>> = _items
    private val _favourites = MutableStateFlow(store.favourites())
    val favourites: StateFlow<List<Favourite>> = _favourites
    private val _recipes = MutableStateFlow<List<JSONObject>>(emptyList())
    val recipes: StateFlow<List<JSONObject>> = _recipes

    /** AIChef's link state and "At home" items, refreshed when the app comes to the front. */
    private val _aichef = MutableStateFlow<AichefState>(AichefState.NotInstalled)
    val aichef: StateFlow<AichefState> = _aichef
    private val _fromAichef = MutableStateFlow<List<Item>>(emptyList())
    val fromAichef: StateFlow<List<Item>> = _fromAichef

    init { refreshAichef() }

    fun refreshAichef() {
        val ctx = getApplication<Application>()
        val st = if (settings.useAichef) AichefLink.state(ctx) else AichefState.Off
        _aichef.value = st
        _fromAichef.value = if (settings.useAichef && st is AichefState.Linked) fromAichef(AichefLink.pantry(ctx), _items.value) else emptyList()
    }

    /** True when the AI comes from AIChef right now. */
    fun linked() = settings.useAichef && _aichef.value is AichefState.Linked

    private fun config(): AiConfig = (_aichef.value as? AichefState.Linked)?.takeIf { settings.useAichef }?.ai ?: settings.own()
    fun language(): String = (_aichef.value as? AichefState.Linked)?.takeIf { settings.useAichef }?.language?.ifBlank { null } ?: settings.language
    /** AIChef's diet rules plus any extra set here (e.g. "no gelatine" just for sweets). */
    fun diet(): String = listOfNotNull((_aichef.value as? AichefState.Linked)?.takeIf { settings.useAichef }?.diet?.ifBlank { null }, settings.diet.ifBlank { null }).joinToString(", ")

    fun ai(): VisionAi? = config().let { c ->
        when (c.provider) {
            Provider.Claude -> c.claudeKey.takeIf { it.isNotBlank() }?.let { ClaudeVision(it, c.claudeModel) }
            Provider.Gemini -> c.geminiKey.takeIf { it.isNotBlank() }?.let { GeminiVision(it, c.geminiModel) }
            Provider.Manual -> null
        }
    }
    fun aiLabel(): String = config().let { c -> when (c.provider) { Provider.Claude -> "Claude · ${c.claudeModel}"; Provider.Gemini -> "Gemini · ${c.geminiModel}"; Provider.Manual -> "no key" } }

    /** Everything recipes may use: own cupboard + AIChef's "At home" (expired items left out). */
    fun usable(): List<Item> = (_items.value + _fromAichef.value).filter { (it.daysLeft() ?: 0) >= 0 }
    fun dessert(j: JSONObject): Dessert = Dessert.fromJson(j, usable())

    // ---------------- cupboard

    fun upsert(item: Item) = setItems(_items.value.filter { it.id != item.id } + item)
    fun addAll(list: List<Item>) {
        val have = _items.value.map { it.name.lowercase() }.toSet()
        setItems(_items.value + list.filter { it.name.lowercase() !in have })
    }
    fun addName(name: String) = name.trim().takeIf { it.isNotEmpty() }?.let { addAll(listOf(Item(name = it))) }
    fun delete(item: Item) = setItems(_items.value.filter { it.id != item.id })
    fun removeIds(ids: Set<String>) = setItems(_items.value.filter { it.id !in ids })
    private fun setItems(list: List<Item>) {
        _items.value = list.sortedBy { it.name.lowercase() }; store.saveItems(_items.value)
        _fromAichef.value = _fromAichef.value.filter { a -> _items.value.none { it.name.equals(a.name, true) } }
    }

    // ---------------- favourites

    fun isFavourite(j: JSONObject) = _favourites.value.any { it.json.optString("title") == j.optString("title") }
    fun toggleFavourite(j: JSONObject) {
        val list = if (isFavourite(j)) _favourites.value.filter { it.json.optString("title") != j.optString("title") }
        else _favourites.value + Favourite(System.currentTimeMillis().toString(), j)
        _favourites.value = list; store.saveFavourites(list)
    }

    // ---------------- shopping

    fun smartListInstalled() = SmartListBridge.installed(getApplication())
    fun sendToSmartList(names: List<String>) = SmartListBridge.send(getApplication(), names)

    // ---------------- AI

    fun request(kind: String, maxMinutes: Int, noOven: Boolean, lighter: Boolean, style: String, maxToBuy: Int, wishes: String) =
        DessertRequest(kind, maxMinutes, noOven, lighter, style, settings.servings, maxToBuy, diet(), wishes, language())

    suspend fun generate(req: DessertRequest): Result<List<JSONObject>> = withContext(Dispatchers.IO) {
        val ai = ai() ?: return@withContext Result.failure(AiException("Turn on the AIChef link or add an API key in Settings, or use the Claude / Gemini app"))
        if (usable().isEmpty()) return@withContext Result.failure(AiException("Add a few ingredients to your cupboard first"))
        try {
            val list = Prompts.recipeList(ai.json(null, Prompts.SYSTEM, Prompts.recipes(usable(), req), Prompts.SCHEMA))
            if (list.isEmpty()) throw AiException("No desserts came back — try fewer restrictions")
            _recipes.value = list
            Result.success(list)
        } catch (e: AiException) { Result.failure(e) } catch (e: Exception) { Result.failure(AiException(e.message ?: "Failed")) }
    }

    fun usePasted(j: JSONObject): Boolean = Prompts.recipeList(j).also { if (it.isNotEmpty()) _recipes.value = it }.isNotEmpty()

    suspend fun scan(jpeg: ByteArray): Result<List<Item>> = withContext(Dispatchers.IO) {
        val ai = ai() ?: return@withContext Result.failure(AiException("Reading photos needs the AIChef link or an API key (Settings)"))
        try { Result.success(Prompts.parseScan(ai.json(jpeg, Prompts.SCAN_SYSTEM, Prompts.scan(language()), Prompts.SCAN_SCHEMA))) }
        catch (e: AiException) { Result.failure(e) } catch (e: Exception) { Result.failure(AiException(e.message ?: "Failed")) }
    }

    suspend fun geminiModels(key: String): Result<List<String>> = withContext(Dispatchers.IO) { runCatching { GeminiVision(key).listModels() } }

    // ---------------- backup

    fun exportBackup(): String = BackupFormat.write(Backup(
        _items.value, store.favouritesJson(),
        JSONObject().put("servings", settings.servings).put("diet", settings.diet).put("language", settings.language).put("useAichef", settings.useAichef)
            .put("provider", settings.provider.name).put("claudeModel", settings.claudeModel).put("geminiModel", settings.geminiModel),
        LocalDateTime.now().withNano(0).toString(),
    ))

    fun readBackup(text: String): Backup = BackupFormat.read(text)

    /** Returns how many things were imported. */
    fun importBackup(b: Backup, replace: Boolean): Int {
        val n = if (replace) {
            setItems(b.items); store.saveFavouritesJson(b.favourites)
            b.prefs.optInt("servings", 0).takeIf { it > 0 }?.let { settings.servings = it }
            b.prefs.optString("diet", null)?.let { settings.diet = it }
            b.prefs.optString("language").takeIf { it.isNotBlank() }?.let { settings.language = it }
            if (b.prefs.has("useAichef")) settings.useAichef = b.prefs.optBoolean("useAichef", true)
            runCatching { Provider.valueOf(b.prefs.optString("provider")) }.getOrNull()?.let { settings.provider = it }
            b.prefs.optString("claudeModel").takeIf { it.isNotBlank() }?.let { settings.claudeModel = it }
            b.prefs.optString("geminiModel").takeIf { it.isNotBlank() }?.let { settings.geminiModel = it }
            b.items.size + b.favourites.length()
        } else {
            val (items, favs, added) = BackupFormat.merge(_items.value, store.favouritesJson(), b)
            setItems(items); store.saveFavouritesJson(favs); added
        }
        _favourites.value = store.favourites()
        refreshAichef()
        return n
    }
}

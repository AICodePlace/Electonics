package com.aicodeplace.photowise

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.aicodeplace.photowise.core.AiException
import com.aicodeplace.photowise.core.ClaudeVision
import com.aicodeplace.photowise.core.Explain
import com.aicodeplace.photowise.core.GeminiVision
import com.aicodeplace.photowise.core.Translate
import com.aicodeplace.photowise.core.Turn
import com.aicodeplace.photowise.core.VisionAi
import com.aicodeplace.photowise.data.Entry
import com.aicodeplace.photowise.data.History
import com.aicodeplace.photowise.data.Mode
import com.aicodeplace.photowise.data.Provider
import com.aicodeplace.photowise.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

class PhotoViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    val history = History(app)

    private val _entries = MutableStateFlow(history.list())
    val entries: StateFlow<List<Entry>> = _entries

    fun ai(): VisionAi? = when (settings.provider) {
        Provider.Claude -> settings.claudeKey.takeIf { it.isNotBlank() }?.let { ClaudeVision(it, settings.claudeModel) }
        Provider.Gemini -> settings.geminiKey.takeIf { it.isNotBlank() }?.let { GeminiVision(it, settings.geminiModel) }
        Provider.Manual -> null
    }

    private fun titleOf(mode: Mode, j: JSONObject) = when (mode) {
        Mode.Translate -> Translate.parse(j).let { t -> t.items.firstOrNull()?.translation?.take(60) ?: t.summary.take(60) }
        Mode.Explain -> Explain.parse(j).title
    }

    /** Asks the AI about a photo; saves the result in history and returns its id. */
    suspend fun analyze(mode: Mode, jpeg: ByteArray, hint: String): Result<String> = withContext(Dispatchers.IO) {
        val ai = ai() ?: return@withContext Result.failure(AiException("Add a Claude or Gemini API key in Settings, or use the Claude / Gemini app"))
        val lang = settings.language.name
        try {
            val json = when (mode) {
                Mode.Translate -> ai.json(jpeg, Translate.system(lang), Translate.prompt(lang, hint), Translate.SCHEMA)
                Mode.Explain -> ai.json(jpeg, Explain.system(lang), Explain.prompt(hint), Explain.SCHEMA)
            }
            Result.success(store(mode, json, jpeg))
        } catch (e: AiException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(AiException(e.message ?: e.javaClass.simpleName))
        }
    }

    /** Saves an answer pasted back from the Claude / Gemini app. */
    fun savePasted(mode: Mode, json: JSONObject, jpeg: ByteArray): String = store(mode, json, jpeg)

    private fun store(mode: Mode, json: JSONObject, jpeg: ByteArray): String {
        val now = System.currentTimeMillis()
        val e = Entry(now.toString(), mode, settings.language.name, now, json, emptyList(), titleOf(mode, json))
        history.save(e, jpeg)
        _entries.value = history.list()
        return e.id
    }

    /** Follow-up question about a saved photo (keeps the photo and the whole conversation). */
    suspend fun ask(id: String, question: String): Result<Entry> = withContext(Dispatchers.IO) {
        val e = history.load(id) ?: return@withContext Result.failure(AiException("Not found"))
        val ai = ai() ?: return@withContext Result.failure(AiException("Follow-up questions need an API key (Settings)"))
        val jpeg = history.photo(id).readBytes()
        val first = when (e.mode) {
            Mode.Explain -> listOf(Turn(true, Explain.prompt("")), Turn(false, Explain.asText(Explain.parse(e.result))))
            Mode.Translate -> Translate.parse(e.result).let { t ->
                listOf(Turn(true, Translate.prompt(e.language, "")), Turn(false, t.summary + "\n\n" + t.items.joinToString("\n") { "${it.original} → ${it.translation}" + if (it.note.isNotBlank()) " (${it.note})" else "" }))
            }
        }
        val turns = first + e.chat + Turn(true, question)
        val system = if (e.mode == Mode.Explain) Explain.system(e.language) else Translate.system(e.language) + "\nAnswer follow-up questions in ${e.language}, in plain text."
        try {
            val answer = ai.chat(jpeg, system, turns)
            val updated = e.copy(chat = e.chat + Turn(true, question) + Turn(false, answer))
            history.save(updated, null)
            _entries.value = history.list()
            Result.success(updated)
        } catch (ex: AiException) {
            Result.failure(ex)
        } catch (ex: Exception) {
            Result.failure(AiException(ex.message ?: "Failed"))
        }
    }

    fun delete(id: String) { history.delete(id); _entries.value = history.list() }
    fun clearHistory() { history.clear(); _entries.value = emptyList() }

    suspend fun geminiModels(key: String): Result<List<String>> = withContext(Dispatchers.IO) { runCatching { GeminiVision(key).listModels() } }
}

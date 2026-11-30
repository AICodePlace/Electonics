package com.aicodeplace.boards

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aicodeplace.boards.core.AiException
import com.aicodeplace.boards.core.Board
import com.aicodeplace.boards.core.BoardIdentifier
import com.aicodeplace.boards.core.ClaudeIdentifier
import com.aicodeplace.boards.core.GeminiIdentifier
import com.aicodeplace.boards.data.AiSettings
import com.aicodeplace.boards.data.BoardStore
import com.aicodeplace.boards.data.Provider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

class BoardsViewModel(app: Application) : AndroidViewModel(app) {
    val store = BoardStore(app)
    val ai = AiSettings(app)

    private val _boards = MutableStateFlow(store.load())
    val boards: StateFlow<List<Board>> = _boards

    /** Bumped when photos change, so images reload. */
    private val _photoVersion = MutableStateFlow(0)
    val photoVersion: StateFlow<Int> = _photoVersion

    fun today(): String = LocalDate.now().toString()

    fun board(id: String) = _boards.value.firstOrNull { it.id == id }

    /**
     * Saves a board (new or edited). [originalId] is the id before editing, so a changed id renames
     * the entry and its photo. [newPhoto] is a fresh JPEG to store with it.
     */
    fun save(edited: Board, originalId: String?, newPhoto: ByteArray?): String? {
        val id = Board.slug(edited.id.ifBlank { edited.name })
        if (id.isEmpty()) return "Give the board a name"
        if (_boards.value.any { it.id == id && it.id != originalId }) return "A board with id \"$id\" already exists"
        var b = edited.copy(id = id, updated = today())
        if (newPhoto != null) b = b.copy(photo = store.savePhoto(id, newPhoto))
        else if (originalId != null && originalId != id) store.renamePhoto(originalId, id)?.let { b = b.copy(photo = it) }
        val list = _boards.value.filter { it.id != originalId && it.id != id } + b
        persist(list)
        if (newPhoto != null) _photoVersion.value++
        return null
    }

    fun delete(b: Board) {
        store.deletePhoto(b.id)
        persist(_boards.value.filter { it.id != b.id })
    }

    /** Adds or updates (by id) boards from an import; non-empty imported fields win. */
    fun merge(incoming: List<Board>): Pair<Int, Int> {
        var added = 0; var updated = 0
        val map = LinkedHashMap(_boards.value.associateBy { it.id })
        for (b in incoming) {
            val old = map[b.id]
            if (old == null) { map[b.id] = b; added++ } else { map[b.id] = old.mergedWith(b); updated++ }
        }
        persist(map.values.toList())
        _photoVersion.value++
        return added to updated
    }

    private fun persist(list: List<Board>) {
        store.save(list)
        _boards.value = list.sortedBy { it.name.lowercase() }
    }

    fun identifier(): BoardIdentifier? = when (ai.provider) {
        Provider.Claude -> ai.claudeKey.takeIf { it.isNotBlank() }?.let { ClaudeIdentifier(it, ai.claudeModel) }
        Provider.Gemini -> ai.geminiKey.takeIf { it.isNotBlank() }?.let { GeminiIdentifier(it, ai.geminiModel) }
        Provider.Manual -> null
    }

    suspend fun identify(jpeg: ByteArray, hint: String, existing: Board?): Result<Board> = withContext(Dispatchers.IO) {
        val id = identifier() ?: return@withContext Result.failure(AiException("Add a Claude or Gemini API key in Settings, or use \"Ask in app\""))
        try {
            Result.success(id.identify(jpeg, hint, existing, today()))
        } catch (e: AiException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(AiException(e.message ?: e.javaClass.simpleName))
        }
    }

    suspend fun geminiModels(key: String): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching { GeminiIdentifier(key).listModels() }
    }

    fun exportZip(): File = store.exportZip()

    suspend fun importFile(uri: Uri): Result<Pair<Int, Int>> = withContext(Dispatchers.IO) {
        runCatching { store.importFile(uri) }.mapCatching { if (it.isEmpty()) throw AiException("No boards found in that file") else withContext(Dispatchers.Main) { merge(it) } }
    }

    fun importFromWeb(onProgress: (String) -> Unit, onDone: (Result<Pair<Int, Int>>) -> Unit) {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { store.importFromWeb(BoardStore.WEBSITE_CSV) { m -> onProgress(m) } } }
            onDone(r.map { merge(it) })
        }
    }
}

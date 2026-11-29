package com.aicodeplace.gallery

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aicodeplace.gallery.data.MediaItem
import com.aicodeplace.gallery.data.MediaRepository
import com.aicodeplace.gallery.thumbs.Thumbs
import com.aicodeplace.gallery.data.MediaSnapshot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Progress of "Rebuild thumbnails"; null when no rebuild is shown. */
data class RebuildState(val label: String, val done: Int, val total: Int, val failed: Int, val finished: Boolean)

class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = MediaRepository(app.contentResolver)
    private val _state = MutableStateFlow<MediaSnapshot?>(null)
    val state: StateFlow<MediaSnapshot?> = _state

    private var loadJob: Job? = null
    private var observing = false

    // Re-read when photos are added/removed while the app is open (debounced: a camera burst fires many events).
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh(debounceMs = 800)
    }

    fun refresh(debounceMs: Long = 0) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            repo.load().collect { snap ->
                // Don't replace a complete list with a partial one on refresh (avoids flicker).
                if (snap.complete || _state.value?.complete != true) _state.value = snap
            }
        }
        if (!observing) {
            observing = true
            getApplication<Application>().contentResolver.registerContentObserver(
                MediaStore.Files.getContentUri("external"), true, observer,
            )
        }
    }

    private val _rebuild = MutableStateFlow<RebuildState?>(null)
    val rebuild: StateFlow<RebuildState?> = _rebuild
    private var rebuildJob: Job? = null

    fun rebuildThumbnails(label: String, items: List<MediaItem>, px: Int) {
        rebuildJob?.cancel()
        _rebuild.value = RebuildState(label, 0, items.size, 0, finished = items.isEmpty())
        if (items.isEmpty()) return
        rebuildJob = viewModelScope.launch {
            Thumbs.rebuild(getApplication<Application>().contentResolver, items, px) { done, failed ->
                _rebuild.value = RebuildState(label, done, items.size, failed, finished = false)
            }
            _rebuild.value = _rebuild.value?.copy(done = items.size, finished = true)
        }
    }

    fun cancelRebuild() {
        rebuildJob?.cancel()
        rebuildJob = null
        _rebuild.value = null
    }

    fun dismissRebuild() { _rebuild.value = null }

    override fun onCleared() {
        if (observing) getApplication<Application>().contentResolver.unregisterContentObserver(observer)
    }
}

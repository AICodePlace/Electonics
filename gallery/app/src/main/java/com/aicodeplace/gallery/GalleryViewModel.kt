package com.aicodeplace.gallery

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aicodeplace.gallery.data.MediaRepository
import com.aicodeplace.gallery.data.MediaSnapshot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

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

    override fun onCleared() {
        if (observing) getApplication<Application>().contentResolver.unregisterContentObserver(observer)
    }
}

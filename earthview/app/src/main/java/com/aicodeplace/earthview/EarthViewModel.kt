package com.aicodeplace.earthview

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.Geocoder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aicodeplace.earthview.core.Copernicus
import com.aicodeplace.earthview.core.Epic
import com.aicodeplace.earthview.core.EpicImage
import com.aicodeplace.earthview.core.EpicKind
import com.aicodeplace.earthview.core.Forecast
import com.aicodeplace.earthview.core.GeoResult
import com.aicodeplace.earthview.core.Geo
import com.aicodeplace.earthview.core.OpenMeteo
import com.aicodeplace.earthview.core.Place
import com.aicodeplace.earthview.core.Scene
import com.aicodeplace.earthview.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale

enum class Tab { EARTH, MAP, PLACE, SETTINGS }

/** Something that can load: idle, loading, done with a value, or failed with a message. */
sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Loading : Load<Nothing>
    data class Done<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

private fun Throwable.friendly(): String = when (this) {
    is java.net.UnknownHostException -> "No internet connection"
    is java.net.SocketTimeoutException -> "The server took too long to answer; try again"
    else -> message ?: javaClass.simpleName
}

class EarthViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)

    var tab by mutableStateOf(Tab.EARTH)

    // ---- Place ----
    var place by mutableStateOf(settings.place)
        private set
    var recent by mutableStateOf(settings.recent)
        private set

    fun choose(p: Place, open: Boolean = true) {
        place = p
        settings.place = p
        recent = settings.recent
        loadForecast()
        scenes = Load.Idle
        copPhoto = Load.Idle
        if (copernicusReady) loadScenes()
        if (open) tab = Tab.PLACE
    }

    fun forget(p: Place) { settings.forget(p); recent = settings.recent }

    /** Turns GPS coordinates into "Town, Country" with the phone's own geocoder, if it has one. */
    fun chooseHere(lat: Double, lon: Double) {
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) {
                runCatching {
                    @Suppress("DEPRECATION")
                    Geocoder(getApplication(), Locale.getDefault()).getFromLocation(lat, lon, 1)?.firstOrNull()?.let { a ->
                        listOfNotNull(a.locality ?: a.subAdminArea ?: a.adminArea, a.countryName).joinToString(", ")
                    }
                }.getOrNull()
            }
            choose(Place(name?.takeIf { it.isNotBlank() } ?: "My location", lat, lon))
        }
    }

    // ---- Search ----
    var searchResults by mutableStateOf<Load<List<GeoResult>>>(Load.Idle)
        private set
    private var searchJob: Job? = null

    fun search(q: String) {
        searchJob?.cancel()
        if (q.isBlank()) { searchResults = Load.Idle; return }
        searchResults = Load.Loading
        searchJob = viewModelScope.launch {
            searchResults = try {
                Load.Done(withContext(Dispatchers.IO) { OpenMeteo.search(q.trim(), Locale.getDefault().language.ifBlank { "en" }) })
            } catch (e: Exception) { Load.Failed(e.friendly()) }
        }
    }

    fun clearSearch() { searchResults = Load.Idle }

    // ---- Weather ----
    var forecast by mutableStateOf<Load<Forecast>>(Load.Idle)
        private set

    fun loadForecast() {
        val p = place ?: return
        forecast = Load.Loading
        viewModelScope.launch {
            forecast = try { Load.Done(withContext(Dispatchers.IO) { OpenMeteo.forecast(p.lat, p.lon) }) }
            catch (e: Exception) { Load.Failed(e.friendly()) }
        }
    }

    // ---- EPIC (whole Earth) ----
    var epicKind by mutableStateOf(EpicKind.NATURAL)
        private set
    var epicDates by mutableStateOf<List<LocalDate>>(emptyList())
        private set
    var epicDate by mutableStateOf<LocalDate?>(null)
        private set
    var epicImages by mutableStateOf<Load<List<EpicImage>>>(Load.Idle)
        private set
    val epic: Epic get() = Epic(settings.nasaKey)

    fun loadEpic(kind: EpicKind = epicKind, date: LocalDate? = epicDate) {
        epicKind = kind
        epicImages = Load.Loading
        viewModelScope.launch {
            try {
                val e = epic
                val imgs = withContext(Dispatchers.IO) { e.images(kind, date) }
                epicImages = Load.Done(imgs)
                epicDate = imgs.firstOrNull()?.time?.toLocalDate() ?: date
                if (epicDates.isEmpty()) epicDates = withContext(Dispatchers.IO) { runCatching { e.dates(kind) }.getOrDefault(emptyList()) }
            } catch (e: Exception) { epicImages = Load.Failed(e.friendly()) }
        }
    }

    /** Moves to the previous (+1) or next (-1) day that has pictures. */
    fun epicStep(older: Boolean) {
        val d = epicDate ?: return
        val target = if (older) epicDates.firstOrNull { it < d } ?: d.minusDays(1)
        else epicDates.lastOrNull { it > d } ?: return
        loadEpic(epicKind, target)
    }

    val epicHasNewer: Boolean get() = epicDate?.let { d -> epicDates.any { it > d } } ?: false

    // ---- Copernicus (recent Sentinel-2 photos) ----
    private var copClient: Copernicus? = null
    val copernicusReady: Boolean get() = settings.copernicusId.isNotBlank() && settings.copernicusSecret.isNotBlank()

    private fun cop(): Copernicus = copClient ?: Copernicus(settings.copernicusId, settings.copernicusSecret).also { copClient = it }

    var copWidthKm by mutableStateOf(10.0)
    var scenes by mutableStateOf<Load<List<Scene>>>(Load.Idle)
        private set
    var scene by mutableStateOf<Scene?>(null)
        private set
    var copPhoto by mutableStateOf<Load<Bitmap>>(Load.Idle)
        private set

    fun loadScenes() {
        val p = place ?: return
        if (!copernicusReady) return
        scenes = Load.Loading
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { cop().scenes(Geo.box(p.lat, p.lon, copWidthKm)) }
                scenes = Load.Done(list)
                // Start with the newest mostly-clear pass.
                (list.firstOrNull { it.cloudPct <= 20 } ?: list.firstOrNull())?.let { loadCopPhoto(it) }
            } catch (e: Exception) { scenes = Load.Failed(e.friendly()) }
        }
    }

    fun loadCopPhoto(s: Scene) {
        val p = place ?: return
        scene = s
        copPhoto = Load.Loading
        viewModelScope.launch {
            copPhoto = try {
                val bytes = withContext(Dispatchers.IO) { cop().photo(Geo.box(p.lat, p.lon, copWidthKm), s.date, 1024, 1024) }
                Load.Done(BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("The image could not be read"))
            } catch (e: Exception) { Load.Failed(e.friendly()) }
        }
    }

    fun setCopZoom(km: Double) {
        copWidthKm = km
        scene?.let { loadCopPhoto(it) }
    }

    // ---- Settings ----
    var copTest by mutableStateOf<Load<String>>(Load.Idle)
        private set

    fun saveKeys(nasa: String, copId: String, copSecret: String) {
        settings.nasaKey = nasa
        settings.copernicusId = copId
        settings.copernicusSecret = copSecret
        copClient = null
        copTest = Load.Idle
        if (copernicusReady && place != null) loadScenes()
    }

    fun testCopernicus() {
        copTest = Load.Loading
        viewModelScope.launch {
            copTest = try {
                withContext(Dispatchers.IO) { Copernicus(settings.copernicusId, settings.copernicusSecret).token() }
                Load.Done("Copernicus login works")
            } catch (e: Exception) { Load.Failed(e.friendly()) }
        }
    }

    init {
        loadEpic()
        if (place != null) {
            loadForecast()
            if (copernicusReady) loadScenes()
        }
    }
}

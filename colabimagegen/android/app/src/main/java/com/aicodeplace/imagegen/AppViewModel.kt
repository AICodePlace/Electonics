package com.aicodeplace.imagegen

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.aicodeplace.imagegen.core.ApiClient
import com.aicodeplace.imagegen.core.AppEvent
import com.aicodeplace.imagegen.core.ColabSessions
import com.aicodeplace.imagegen.core.ApiException
import com.aicodeplace.imagegen.core.Catalog
import com.aicodeplace.imagegen.core.CatalogEntry
import com.aicodeplace.imagegen.core.GenParams
import com.aicodeplace.imagegen.core.ImageInfo
import com.aicodeplace.imagegen.core.Job
import com.aicodeplace.imagegen.core.ServerState
import com.aicodeplace.imagegen.core.SizePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI

enum class Tab { SESSION, CREATE, GALLERY, EVENTS }

/** What the user is writing on the Create screen. Null fields mean "server default". */
data class Draft(
    val prompt: String = "",
    val negative: String? = null,
    val model: String? = null,
    val loras: Map<String, Double> = emptyMap(),
    val size: SizePreset = SizePreset.PORTRAIT,
    val steps: Int? = null,
    val cfg: Double? = null,
    val scheduler: String? = null,
    val seed: Long = -1,
    val count: Int = 1,
) {
    fun toJson(): String = JSONObject().apply {
        put("prompt", prompt); put("negative", negative); put("model", model)
        put("loras", JSONObject(loras)); put("size", size.name); put("steps", steps); put("cfg", cfg)
        put("scheduler", scheduler); put("seed", seed); put("count", count)
    }.toString()

    companion object {
        fun fromJson(s: String?): Draft = runCatching {
            val o = JSONObject(s!!)
            fun str(k: String) = if (o.isNull(k)) null else o.optString(k)
            val l = o.optJSONObject("loras")
            Draft(
                prompt = o.optString("prompt"), negative = str("negative"), model = str("model"),
                loras = l?.keys()?.asSequence()?.associateWith { l.getDouble(it) } ?: emptyMap(),
                size = runCatching { SizePreset.valueOf(o.optString("size")) }.getOrDefault(SizePreset.PORTRAIT),
                steps = if (o.isNull("steps")) null else o.optInt("steps"),
                cfg = if (o.isNull("cfg")) null else o.optDouble("cfg"),
                scheduler = str("scheduler"), seed = o.optLong("seed", -1), count = o.optInt("count", 1),
            )
        }.getOrDefault(Draft())
    }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("imagegen", 0)

    var client by mutableStateOf(makeClient(prefs.getString("url", null), prefs.getString("key", null)))
        private set
    var showSettings by mutableStateOf(client == null)
    var tab by mutableStateOf(Tab.SESSION)

    var state by mutableStateOf<ServerState?>(null)
        private set
    var connError by mutableStateOf<String?>(null)
        private set
    var actionBusy by mutableStateOf(false)
        private set
    var gpu by mutableStateOf(prefs.getString("gpu", "L4") ?: "L4")

    var draft by mutableStateOf(Draft.fromJson(prefs.getString("draft", null)))
        private set
    var job by mutableStateOf<Job?>(null)
        private set
    var results by mutableStateOf<List<String>>(emptyList())
        private set

    var gallery by mutableStateOf<List<ImageInfo>>(emptyList())
        private set
    var galleryTotal by mutableStateOf(0)
        private set
    var galleryLoading by mutableStateOf(false)
        private set
    private val infoCache = mutableMapOf<String, ImageInfo>()

    /** Full-screen viewer: image names and which one is open. */
    var viewer by mutableStateOf<Pair<List<String>, Int>?>(null)

    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    // Coil loader that adds the API key, but only to requests for our own server.
    val imageLoader: ImageLoader = ImageLoader.Builder(app)
        .okHttpClient {
            OkHttpClient.Builder().addInterceptor { chain ->
                val req = chain.request()
                val c = client
                val ours = c != null && runCatching { URI(c.base).host == req.url.host }.getOrDefault(false)
                chain.proceed(if (ours) req.newBuilder().header("Authorization", c!!.authHeader).build() else req)
            }.build()
        }
        .crossfade(true)
        .build()

    private fun makeClient(url: String?, key: String?) =
        if (url.isNullOrBlank() || key.isNullOrBlank()) null else ApiClient(url, key)

    private fun say(msg: String) { messages.tryEmit(msg) }

    private fun errorText(e: Throwable) = when (e) {
        is ApiException -> e.message ?: "Server error ${e.code}"
        is java.net.UnknownHostException -> "Can't find the server. Check the address and your internet."
        is java.net.ConnectException, is java.net.SocketTimeoutException -> "Can't reach the server."
        is javax.net.ssl.SSLException -> "Secure connection failed (HTTPS certificate problem?)."
        is IOException -> e.message ?: "Network error"
        else -> e.message ?: e.toString()
    }

    private suspend fun <T> call(block: (ApiClient) -> T): T {
        val c = client ?: throw IOException("Not connected")
        return withContext(Dispatchers.IO) { block(c) }
    }

    // ------------------------------------------------------------ settings
    fun connect(url: String, key: String, onDone: () -> Unit) {
        val c = makeClient(url, key) ?: return say("Enter the server address and key.")
        actionBusy = true
        viewModelScope.launch {
            try {
                val s = withContext(Dispatchers.IO) { c.state() }
                prefs.edit().putString("url", c.base).putString("key", key.trim()).apply()
                client = c
                state = s
                connError = null
                showSettings = false
                gallery = emptyList()
                events = emptyList(); lastEventId = -1; unseenProblems = 0; colabSessions = null
                onDone()
                say("Connected")
            } catch (e: Exception) {
                say(errorText(e))
            } finally {
                actionBusy = false
            }
        }
    }

    val savedUrl get() = prefs.getString("url", "") ?: ""
    val savedKey get() = prefs.getString("key", "") ?: ""

    // ------------------------------------------------------------ events
    /** Server events, oldest first (the last 300). */
    var events by mutableStateOf<List<AppEvent>>(emptyList())
        private set
    /** Warnings and errors that came in while the Events tab was not open. */
    var unseenProblems by mutableStateOf(0)
        private set
    private var lastEventId = -1L  // -1: not loaded yet (the first load shows no pop-ups)

    private suspend fun refreshEvents() {
        val serverLast = state?.lastEventId ?: return
        if (lastEventId >= 0 && serverLast == lastEventId) return
        try {
            // The server restarted (ids start again): load everything.
            val since = if (lastEventId < 0 || serverLast < lastEventId) 0 else lastEventId
            val page = call { it.events(since) }
            val fresh = page.events
            if (since == 0L) events = fresh.takeLast(300) else events = (events + fresh).takeLast(300)
            if (lastEventId >= 0) {
                val problems = fresh.filter { it.isProblem }
                if (tab != Tab.EVENTS) unseenProblems += problems.size
                problems.lastOrNull()?.let { say(it.text) }
            }
            lastEventId = page.lastId
        } catch (_: Exception) {
            // shown by refreshState already
        }
    }

    fun eventsSeen() { unseenProblems = 0 }

    // ------------------------------------------------------------ polling
    suspend fun pollLoop() {
        while (true) {
            if (client != null && !showSettings) {
                refreshState()
                refreshEvents()
            }
            val fast = state?.isBusy == true || state?.stuck == true || (job != null && job?.finished == false)
            delay(if (fast) 3_000 else 10_000)
        }
    }

    suspend fun refreshState() {
        try {
            state = call { it.state() }
            connError = null
        } catch (e: Exception) {
            connError = errorText(e)
        }
    }

    // ------------------------------------------------------------ session
    fun startSession() {
        prefs.edit().putString("gpu", gpu).apply()
        action { state = call { it.startSession(gpu) } }
    }

    fun stopSession() = action { state = call { it.stopSession() } }

    // ------------------------------------------------------------ Colab sessions on the account
    var colabSessions by mutableStateOf<ColabSessions?>(null)
        private set
    var sessionsLoading by mutableStateOf(false)
        private set
    var sessionsError by mutableStateOf<String?>(null)
        private set

    fun refreshColabSessions() {
        if (sessionsLoading || client == null) return
        sessionsLoading = true
        viewModelScope.launch {
            try {
                colabSessions = call { it.colabSessions() }
                sessionsError = null
            } catch (e: Exception) {
                sessionsError = errorText(e)
            } finally {
                sessionsLoading = false
            }
        }
    }

    /** Deleting is not blocked by other actions: it is the way out when something is stuck. */
    fun deleteColabSession(key: String, label: String) {
        sessionsLoading = true
        viewModelScope.launch {
            try {
                colabSessions = call { it.deleteColabSession(key) }
                say("Deleted $label")
                refreshState()
            } catch (e: Exception) {
                say(errorText(e))
            } finally {
                sessionsLoading = false
            }
        }
    }

    fun joinColabSession(key: String, label: String) = action {
        state = call { it.joinColabSession(key) }
        say("Joining $label…")
    }

    fun cancelStuck() = action {
        val n = call { it.cancelStuck() }
        say(if (n > 0) "Cancelled the stuck call. ImageGen tries again." else "Nothing is stuck right now.")
        refreshState()
    }

    fun loadModel(name: String) = action {
        call { it.loadModel(name) }
        say("Loading $name…")
        refreshState()
    }

    // ------------------------------------------------------------ models & LoRAs (server catalog)
    var showCatalog by mutableStateOf(false)
    var catalog by mutableStateOf<Catalog?>(null)
        private set
    var tokens by mutableStateOf<Map<String, Boolean>>(emptyMap())
        private set
    /** Result of a Civitai lookup, shown before adding. */
    var civitaiPreview by mutableStateOf<CatalogEntry?>(null)

    fun openCatalog() {
        showCatalog = true
        refreshCatalog()
    }

    fun refreshCatalog() {
        viewModelScope.launch {
            try {
                catalog = call { it.catalog() }
                tokens = call { it.tokens() }
            } catch (e: Exception) {
                say(errorText(e))
            }
        }
    }

    private suspend fun afterCatalogChange() {
        catalog = call { it.catalog() }
        refreshState()
    }

    fun lookupCivitai(url: String) = action {
        civitaiPreview = null
        civitaiPreview = call { it.civitai(url.trim(), dryRun = true) }
    }

    fun addFromCivitai(url: String, name: String, weight: Double, onOk: () -> Unit) = action {
        val e = call { it.civitai(url.trim(), name, weight) }
        civitaiPreview = null
        afterCatalogChange()
        say("Added ${e.name}")
        onOk()
    }

    fun addByLink(kind: String, name: String, source: String, arch: String, weight: Double, triggers: String,
                  onOk: () -> Unit) = action {
        val words = triggers.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val e = call { it.addEntry(kind, name, source, arch, weight, words) }
        afterCatalogChange()
        say("Added ${e.name}")
        onOk()
    }

    fun removeEntry(e: CatalogEntry) = action {
        call { it.removeEntry(e.kind, e.name) }
        if (e.kind == "loras") updateDraft(draft.copy(loras = draft.loras - e.name))
        afterCatalogChange()
        say("Removed ${e.name}")
    }

    fun setDefaultModel(name: String) = action {
        catalog = call { it.setDefaultModel(name) }
        refreshState()
    }

    fun setLoraWeight(name: String, weight: Double) = action {
        call { it.updateLora(name, weight = weight) }
        afterCatalogChange()
    }

    fun setToken(which: String, value: String) = action {
        tokens = call { it.setToken(which, value) }
        say(if (value.isBlank()) "Token removed" else "Token saved on the server")
    }

    fun setAutoStop(minutes: Double) = action { state = call { it.setAutoStop(minutes) } }

    suspend fun fetchLog(): String = try { call { it.log() } } catch (e: Exception) { errorText(e) }

    private fun action(block: suspend () -> Unit) {
        if (actionBusy) return
        actionBusy = true
        viewModelScope.launch {
            try { block() } catch (e: Exception) { say(errorText(e)) } finally { actionBusy = false }
        }
    }

    // ------------------------------------------------------------ create
    fun updateDraft(d: Draft) {
        draft = d
        prefs.edit().putString("draft", d.toJson()).apply()
    }

    val generating get() = job != null && job?.finished == false

    fun generate() {
        val s = state ?: return
        val d = draft
        if (d.prompt.isBlank()) return say("Write a prompt first.")
        if (!s.isReady) return say("Start the GPU session first.")
        val model = d.model?.takeIf { it in s.models } ?: s.model ?: s.defaultModel
        val arch = s.archOf(model)
        val (w, h) = d.size.size(arch)
        val loras = d.loras.filterKeys { n -> s.loras.any { it.name == n && it.arch == arch } }
        val params = GenParams(
            prompt = d.prompt.trim(), negativePrompt = d.negative, model = model,
            loras = loras.map { it.key to it.value }, width = w, height = h,
            steps = d.steps, cfg = d.cfg, scheduler = d.scheduler, seed = d.seed, count = d.count,
        )
        job = Job("queued", "Sending…", emptyList(), null, null, null)
        viewModelScope.launch {
            try {
                val id = call { it.generate(params) }
                while (true) {
                    val j = call { it.job(id) }
                    job = j
                    if (j.finished) break
                    delay(1_500)
                }
                val j = job!!
                if (j.status == "done") {
                    results = j.images
                    refreshGallery()
                } else {
                    say(j.error ?: "Generation failed")
                }
            } catch (e: Exception) {
                job = Job("error", "", emptyList(), errorText(e), null, null)
                say(errorText(e))
            }
        }
    }

    fun reuse(info: ImageInfo, sameSeed: Boolean) {
        val p = info.toParams()
        updateDraft(draft.copy(
            prompt = p.prompt, negative = p.negativePrompt, model = p.model,
            loras = p.loras.toMap(), size = if (p.width != null && p.height != null)
                SizePreset.closest(p.width!!, p.height!!) else draft.size,
            steps = p.steps, cfg = p.cfg, scheduler = p.scheduler,
            seed = if (sameSeed) p.seed else -1, count = 1,
        ))
        viewer = null
        tab = Tab.CREATE
    }

    // ------------------------------------------------------------ gallery
    fun info(name: String): ImageInfo? = infoCache[name]

    fun refreshGallery() = loadGallery(reset = true)
    fun loadMoreGallery() { if (!galleryLoading && gallery.size < galleryTotal) loadGallery(reset = false) }

    private fun loadGallery(reset: Boolean) {
        if (client == null) return
        galleryLoading = true
        viewModelScope.launch {
            try {
                val page = call { it.images(if (reset) 0 else gallery.size, 60) }
                page.images.forEach { infoCache[it.name] = it }
                gallery = if (reset) page.images else gallery + page.images
                galleryTotal = page.total
            } catch (e: Exception) {
                say(errorText(e))
            } finally {
                galleryLoading = false
            }
        }
    }

    fun deleteImage(name: String) = action {
        call { it.deleteImage(name) }
        gallery = gallery.filter { it.name != name }
        galleryTotal -= 1
        results = results - name
        viewer = viewer?.let { (names, i) ->
            val left = names - name
            if (left.isEmpty()) null else left to i.coerceAtMost(left.size - 1)
        }
        say("Deleted")
    }

    fun saveToPhone(name: String) = action {
        val bytes = call { it.downloadImage(name) }
        val ctx = getApplication<Application>()
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ImageGen")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val r = ctx.contentResolver
            val uri = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Could not create the file")
            r.openOutputStream(uri)!!.use { it.write(bytes) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            r.update(uri, values, null, null)
        }
        say("Saved to Pictures/ImageGen")
    }

    fun share(name: String) = action {
        val bytes = call { it.downloadImage(name) }
        val ctx = getApplication<Application>()
        val file = withContext(Dispatchers.IO) {
            File(ctx.cacheDir, "shared").apply { mkdirs() }.resolve(name).also { it.writeBytes(bytes) }
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, "Share image").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

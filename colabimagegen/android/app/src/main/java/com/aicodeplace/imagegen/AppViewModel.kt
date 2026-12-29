package com.aicodeplace.imagegen

import com.aicodeplace.imagegen.core.noStories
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
import com.aicodeplace.imagegen.core.ManagedLlm
import com.aicodeplace.imagegen.core.Album
import com.aicodeplace.imagegen.core.SavedChatInfo
import com.aicodeplace.imagegen.core.ApiClient
import com.aicodeplace.imagegen.core.MODES
import com.aicodeplace.imagegen.core.SearchItem
import com.aicodeplace.imagegen.core.Batch
import com.aicodeplace.imagegen.core.Story
import com.aicodeplace.imagegen.core.CastMember
import com.aicodeplace.imagegen.core.PromptTemplate
import com.aicodeplace.imagegen.core.StoryPreset
import com.aicodeplace.imagegen.core.splitIdeas
import com.aicodeplace.imagegen.core.SearchVersion
import com.aicodeplace.imagegen.core.modeLabel
import com.aicodeplace.imagegen.core.AppEvent
import com.aicodeplace.imagegen.core.ColabSessions
import com.aicodeplace.imagegen.core.ApiException
import com.aicodeplace.imagegen.core.Catalog
import com.aicodeplace.imagegen.core.CatalogEntry
import com.aicodeplace.imagegen.core.ChatMsg
import com.aicodeplace.imagegen.core.LlmModel
import com.aicodeplace.imagegen.core.PromptResult
import com.aicodeplace.imagegen.core.GenParams
import com.aicodeplace.imagegen.core.ImageInfo
import com.aicodeplace.imagegen.core.Job
import com.aicodeplace.imagegen.core.ServerState
import com.aicodeplace.imagegen.core.Train
import com.aicodeplace.imagegen.core.TrainFields
import com.aicodeplace.imagegen.core.SizePreset
import com.aicodeplace.imagegen.core.VideoShape
import com.aicodeplace.imagegen.core.framesFor
import com.aicodeplace.imagegen.core.isVideoName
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

/** Saves that must finish even when the app's screen is closed. */
private val WF_SCOPE = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

enum class Tab { SESSION, CREATE, VIDEO, PROMPT_AI, MULTI, STORY, CHAT, WORKFLOW, AGENT, GALLERY, LIBRARY, CAST, LORAS, EVENTS, MANAGE }

/** What the user is writing on the Video screen. Null fields mean "server default". */
data class VideoDraft(
    val prompt: String = "",
    val negative: String? = null,
    val model: String? = null,
    val loras: Map<String, Double> = emptyMap(),
    val shape: VideoShape = VideoShape.PORTRAIT,
    val seconds: Double = 3.0,
    val steps: Int? = null,
    val cfg: Double? = null,
    val seed: Long = -1,
    /** Gallery image to animate (image-to-video); null = make the video from the prompt alone. */
    val startImage: String? = null,
) {
    fun toJson(): String = JSONObject().apply {
        put("prompt", prompt); put("negative", negative); put("model", model)
        put("loras", JSONObject(loras)); put("shape", shape.name); put("seconds", seconds); put("steps", steps)
        put("cfg", cfg); put("seed", seed); put("start", startImage)
    }.toString()

    companion object {
        fun fromJson(s: String?): VideoDraft = runCatching {
            val o = JSONObject(s!!)
            fun str(k: String) = if (o.isNull(k)) null else o.optString(k)
            val l = o.optJSONObject("loras")
            VideoDraft(
                prompt = o.optString("prompt"), negative = str("negative"), model = str("model"),
                loras = l?.keys()?.asSequence()?.associateWith { l.getDouble(it) } ?: emptyMap(),
                shape = runCatching { VideoShape.valueOf(o.optString("shape")) }.getOrDefault(VideoShape.PORTRAIT),
                seconds = o.optDouble("seconds", 3.0),
                steps = if (o.isNull("steps")) null else o.optInt("steps"),
                cfg = if (o.isNull("cfg")) null else o.optDouble("cfg"),
                seed = o.optLong("seed", -1), startImage = str("start"),
            )
        }.getOrDefault(VideoDraft())
    }
}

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

fun splitWords(text: String) = text.split(",").map { it.trim() }.filter { it.isNotEmpty() }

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

    /** The mode (Sex, BDSM, Hentai, PixG, Gore, God): which LoRAs the tabs show, what Prompt AI may write, and the app's colours. */
    var mode by mutableStateOf((prefs.getString("mode", "sex") ?: "sex").takeIf { it in MODES } ?: "sex")
        private set
    fun selectMode(m: String) {
        if (m !in MODES || m == mode) return
        mode = m
        prefs.edit().putString("mode", m).apply()
        if (m != "god" && tab == Tab.MULTI) tab = Tab.CREATE  // the multi generator is a God mode tab
        if (noStories(m) && tab == Tab.STORY) tab = Tab.SESSION  // sex stories: not in gore mode
        if (noStories(m) && tab == Tab.LIBRARY) tab = Tab.GALLERY
    }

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

    fun say(msg: String) { messages.tryEmit(msg) }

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

    /** For following a job: a failed check (phone network, server restart) is tried again quietly for up to
     *  5 minutes; [waiting] gets told so the screen can say it is reconnecting. A server answer like 404 is final. */
    private suspend fun <T> patient(waiting: (String) -> Unit, block: (ApiClient) -> T): T {
        var since = 0L
        while (true) {
            try {
                return call(block)
            } catch (e: ApiException) {
                if (e.code in 400..499) throw e
                if (since == 0L) since = System.currentTimeMillis()
                if (System.currentTimeMillis() - since > 300_000) throw e
            } catch (e: IOException) {
                if (since == 0L) since = System.currentTimeMillis()
                if (System.currentTimeMillis() - since > 300_000) throw e
            }
            waiting("reconnecting to the server…")
            delay(3_000)
        }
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
    /** Events list filter: all | gpu (the GPU activity button) | problems. */
    var eventsFilter by mutableStateOf("all")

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
            if (state?.isReady == true) resumeJobs()
        } catch (e: Exception) {
            connError = errorText(e)
        }
    }

    // ------------------------------------------------------------ session
    fun startSession() {
        prefs.edit().putString("gpu", gpu).apply()
        action {
            state = call { it.startSession(gpu) }
            watch(WatchItem("gpu", "session", "GPU"))
        }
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
        watch(WatchItem("gpu", "session", "GPU"))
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

    // ------------------------------------------------------------ Models screen (Settings)
    var showModels by mutableStateOf(false)
    var modelsOverview by mutableStateOf<com.aicodeplace.imagegen.core.ModelsOverview?>(null)
        private set
    fun openModels() { showModels = true; refreshModels() }
    fun refreshModels() = viewModelScope.launch { runCatching { modelsOverview = call { it.modelsOverview() } } }
    fun modelAction(m: com.aicodeplace.imagegen.core.ModelRow, action: String) = viewModelScope.launch {
        try {
            modelsOverview = call { it.modelsAction(m.kind, m.name, action) }
            say(when (action) { "download" -> "Downloading ${m.name}…"; "start" -> "Starting ${m.name}…"; else -> "Stopping ${m.name}…" })
        } catch (e: Exception) { say(e.message ?: "That did not work") }
    }

    // ------------------------------------------------------------ models & LoRAs (server catalog)
    var showCatalog by mutableStateOf(false)
    var catalog by mutableStateOf<Catalog?>(null)
        private set
    var tokens by mutableStateOf<Map<String, Boolean>>(emptyMap())
        private set
    /** Manage's list order: default (as added), likes (Civitai's thumbs up) or downloads. */
    var manageSort by mutableStateOf(prefs.getString("manage_sort", "default") ?: "default")
        private set
    fun chooseManageSort(v: String) { manageSort = v; prefs.edit().putString("manage_sort", v).apply() }

    /** Most likes or downloads first (ones without Civitai numbers last), else as added. */
    fun <T> sortByCivitai(list: List<T>, name: (T) -> String): List<T> = when (manageSort) {
        "likes" -> list.sortedByDescending { civitaiStats[name(it)]?.up ?: -1L }
        "downloads" -> list.sortedByDescending { civitaiStats[name(it)]?.downloads ?: -1L }
        else -> list
    }
    /** Civitai's downloads and thumbs up/down per catalog name (shown on the Manage cards). */
    var civitaiStats by mutableStateOf<Map<String, com.aicodeplace.imagegen.core.CivitaiStats>>(emptyMap())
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
            try {
                civitaiStats = call { it.catalogStats() }
            } catch (_: Exception) { /* the numbers are extra */ }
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

    fun addFromCivitai(url: String, name: String, weight: Double, category: String, keywords: String?,
                       onOk: () -> Unit) = action {
        val e = call { it.civitai(url.trim(), name, weight, category = category, triggerWords = keywords?.let(::splitWords)) }
        civitaiPreview = null
        afterCatalogChange()
        say("Added ${e.name}")
        onOk()
    }

    fun addByLink(kind: String, name: String, source: String, arch: String, weight: Double, triggers: String,
                  family: String? = null, category: String? = null, onOk: () -> Unit) = action {
        val words = triggers.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val e = call { it.addEntry(kind, name, source, arch, weight, words, family, category) }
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

    fun setModelCategory(name: String, category: String) = action {
        call { it.updateModel(name, category) }
        afterCatalogChange()
    }

    // -- pre-downloads: models and LoRAs put on the VM's disk before they are needed
    fun startDownloads(items: List<Pair<String, String>>) = action {
        if (items.isEmpty()) return@action say("Choose something to download first.")
        call { it.startDownloads(items) }
        watch(WatchItem("downloads", "vm", "Downloads"))
        say("Downloading ${items.size} to the VM")
        refreshState()
    }

    fun cancelDownloads() = action {
        call { it.cancelDownloads() }
        say("The queued downloads are cancelled; the one running finishes.")
    }

    // -- multi generator (God mode): one idea per paragraph, each through Prompt AI and then made
    var multiText by mutableStateOf(prefs.getString("multi_text", "") ?: "")
        private set
    var multiCount by mutableStateOf(prefs.getInt("multi_count", 1))
        private set
    var batches by mutableStateOf<List<Batch>>(emptyList())
        private set
    fun updateMultiText(t: String) { multiText = t; prefs.edit().putString("multi_text", t).apply() }
    fun updateMultiCount(n: Int) { multiCount = n; prefs.edit().putInt("multi_count", n).apply() }
    /** Print the model and LoRAs in a band under each picture. */
    var multiLabel by mutableStateOf(prefs.getBoolean("multi_label", true))
        private set
    fun updateMultiLabel(on: Boolean) { multiLabel = on; prefs.edit().putBoolean("multi_label", on).apply() }
    /** Multi makes video clips instead of pictures. */
    var multiVideo by mutableStateOf(prefs.getBoolean("multi_video", false))
        private set
    fun updateMultiVideo(on: Boolean) { multiVideo = on; prefs.edit().putBoolean("multi_video", on).apply() }
    /** Length of each clip in seconds; 0: Prompt AI picks it. */
    var multiSeconds by mutableStateOf(prefs.getInt("multi_seconds", 0))
        private set
    fun updateMultiSeconds(n: Int) { multiSeconds = n; prefs.edit().putInt("multi_seconds", n).apply() }

    fun startBatch() = action {
        val ideas = splitIdeas(multiText)
        if (ideas.isEmpty()) return@action say("Write one idea per paragraph first.")
        if (state?.isReady != true) return@action say("Start the GPU session first.")
        val video = multiVideo
        val b = call { it.startBatch(ideas, mode, currentPromptModel?.name, multiCount, multiLabel, video,
            multiSeconds.takeIf { s -> s > 0 }) }
        batches = listOf(b) + batches.filter { it.id != b.id }
        watch(WatchItem("batch", b.id, if (video) "Multi video run" else "Multi run"))
        say("Started ${ideas.size} ideas: you can close the app, the ${if (video) "videos" else "pictures"} go to the gallery.")
    }

    fun cancelBatch(id: String) = action {
        call { it.cancelBatch(id) }
        refreshBatches()
    }

    suspend fun refreshBatches() {
        runCatching { call { it.batches() } }.onSuccess { batches = it }
    }

    // -- rules and keywords: the owner adds words to each rule and writes extra instructions
    var showRules by mutableStateOf(false)
    var rules by mutableStateOf<com.aicodeplace.imagegen.core.Rules?>(null)
        private set
    fun openRules() {
        showRules = true
        action { rules = call { it.rules() } }
    }
    fun saveRules(lists: Map<String, List<String>>, texts: Map<String, String>) = action {
        rules = call { it.saveRules(lists, texts) }
        say("Rules saved: they apply right away")
    }

    // -- stories: the chat model writes a sex story on the server, in parts; the app can be closed
    var storyWomen by mutableStateOf(prefs.getString("story_women", "") ?: "")
        private set
    var storyMen by mutableStateOf(prefs.getString("story_men", "") ?: "")
        private set
    var storyPlot by mutableStateOf(prefs.getString("story_plot", "") ?: "")
        private set
    var storyNotes by mutableStateOf(prefs.getString("story_notes", "") ?: "")
        private set
    var storyLength by mutableStateOf(prefs.getString("story_length", "medium") ?: "medium")
        private set
    var stories by mutableStateOf<List<Story>>(emptyList())
        private set
    /** The story open in full (its whole text), or null for the list. */
    var openStory by mutableStateOf<Story?>(null)
    fun updateStoryWomen(t: String) { storyWomen = t; prefs.edit().putString("story_women", t).apply() }
    fun updateStoryMen(t: String) { storyMen = t; prefs.edit().putString("story_men", t).apply() }
    fun updateStoryPlot(t: String) { storyPlot = t; prefs.edit().putString("story_plot", t).apply() }
    fun updateStoryNotes(t: String) { storyNotes = t; prefs.edit().putString("story_notes", t).apply() }
    fun updateStoryLength(l: String) { storyLength = l; prefs.edit().putString("story_length", l).apply() }

    fun startStory() = action {
        if (storyWomen.isBlank() && storyMen.isBlank() && storyPlot.isBlank())
            return@action say("Describe the characters and the plot first.")
        if (state?.isReady != true) return@action say("Start the GPU session first.")
        val st = call { it.startStory(storyWomen, storyMen, storyPlot, storyNotes, storyLength, currentChatModel?.name) }
        stories = listOf(st) + stories.filter { it.id != st.id }
        openStory = st
        watch(WatchItem("story", st.id, st.title))
        say("Writing the story with ${st.model}: you can close the app and come back.")
    }

    /** The AI goes on from where the story's text stops (about 500/1000/2000 more words) and ends it. */
    fun continueStory(id: String, length: String, notes: String) = action {
        if (state?.isReady != true) return@action say("Start the GPU session first.")
        val st = call { it.continueStory(id, length, notes, currentChatModel?.name) }
        putStory(st, open = true)
        watch(WatchItem("story", st.id, st.title))
        say("Continuing the story with ${st.model}: you can close the app and come back.")
    }

    fun cancelStory(id: String) = action { call { it.cancelStory(id) }; refreshStories() }

    fun deleteStory(id: String) = action {
        call { it.deleteStory(id) }
        if (openStory?.id == id) openStory = null
        if (libraryStory?.id == id) libraryStory = null
        refreshStories()
    }

    fun showStory(id: String) = action { openStory = call { it.story(id) } }

    // -- app lock (set by MainActivity) and following work in the background
    var appLock: AppLock? = null
    /** Follow work started from this phone; a notification says when it is done. */
    fun watch(item: WatchItem) = WatchService.watch(getApplication(), item)

    // -- the Files tab: Gallery or Stories, whichever was open last
    fun openFiles() {
        val v = prefs.getString("files_view", "GALLERY")
        tab = if (v == "CAST") Tab.CAST else if (v == "LORAS") Tab.LORAS else if (!noStories(mode) && v == "LIBRARY") Tab.LIBRARY else Tab.GALLERY
        if (tab == Tab.CAST) loadExtras()
        if (tab == Tab.LORAS) refreshCatalog()
    }
    fun openFilesView(t: Tab) { tab = t; prefs.edit().putString("files_view", t.name).apply(); if (t == Tab.CAST) loadExtras(); if (t == Tab.LORAS) refreshCatalog() }

    // -- the Cast, prompt templates and story presets (on the server, shared with the web app); null until loaded
    var cast by mutableStateOf<List<CastMember>?>(null)
        private set
    var templates by mutableStateOf<List<PromptTemplate>?>(null)
        private set
    var presets by mutableStateOf<List<StoryPreset>?>(null)
        private set

    fun loadExtras(force: Boolean = false) = viewModelScope.launch {
        if (client == null || (!force && cast != null && templates != null && presets != null)) return@launch
        try {
            cast = call { it.cast() }; templates = call { it.templates() }; presets = call { it.presets() }
        } catch (e: Exception) { say(errorText(e)) }
    }
    private suspend fun reloadExtras() {
        cast = call { it.cast() }; templates = call { it.templates() }; presets = call { it.presets() }
    }
    fun saveCastMember(c: CastMember, done: () -> Unit = {}) = action {
        call { it.saveCastMember(c) }; reloadExtras(); say(if (c.id != null) "Character saved" else "Added to the Cast"); done()
    }
    fun deleteCastMember(id: String) = action { call { it.deleteCastMember(id) }; reloadExtras(); say("Character deleted") }
    fun saveTemplate(t: PromptTemplate, done: () -> Unit = {}) = action { call { it.saveTemplate(t) }; reloadExtras(); say("Template saved"); done() }
    fun deleteTemplate(id: String) = action { call { it.deleteTemplate(id) }; reloadExtras(); say("Template deleted") }
    fun savePreset(name: String, text: String, done: () -> Unit = {}) = action {
        call { it.savePreset(name, text) }; reloadExtras(); say("Preset saved"); done()
    }
    fun deletePreset(id: String) = action { call { it.deletePreset(id) }; reloadExtras(); say("Preset deleted") }

    /** A filled-in template into Create (with its model, LoRAs, negative and shape when it has them). */
    fun useTemplateForImage(prompt: String, t: PromptTemplate) = updateDraft(draft.copy(prompt = prompt,
        negative = t.negative ?: draft.negative, model = t.model ?: draft.model, loras = t.loras.ifEmpty { draft.loras },
        size = SizePreset.entries.firstOrNull { it.name == t.size } ?: draft.size))
    fun useTemplateForVideo(prompt: String, t: PromptTemplate) = updateVideoDraft(videoDraft.copy(prompt = prompt,
        negative = t.negative ?: videoDraft.negative, model = t.model ?: videoDraft.model, loras = t.loras.ifEmpty { videoDraft.loras },
        shape = VideoShape.entries.firstOrNull { it.name == t.shape } ?: videoDraft.shape))

    /** Viewer → Story tab, with the plot started from the picture's prompt. */
    fun storyFromPicture(prompt: String) {
        updateStoryPlot("Inspired by this picture: " + prompt.trim())
        viewer = null; openStory = null; tab = Tab.STORY
        say("The plot starts from the picture: add the characters and write the story.")
    }

    /** The next part, as a new story with the same characters (it knows how this part ended). */
    fun nextChapter(id: String, length: String, notes: String) = action {
        if (state?.isReady != true) return@action say("Start the GPU session first.")
        val st = call { it.nextChapter(id, length, notes) }
        stories = listOf(st) + stories.filter { it.id != st.id }
        if (libraryStory != null) libraryStory = st else openStory = st
        watch(WatchItem("story", st.id, st.title))
        say("Writing ${st.title}: you can close the app and come back.")
    }

    /** The whole roleplay becomes a story with the given title; it opens on the Story tab and fills in live. */
    fun chatToStory(title: String, notes: String) = action {
        val c = character
        if (state?.isReady != true) return@action say("Start the GPU session first.")
        if (c == null || chatMessages.isEmpty()) return@action say("The chat is empty.")
        if (title.isBlank()) return@action say("Give the story a title.")
        val msgs = (if (c.greeting.isNotBlank()) listOf(ChatMsg("assistant", c.greeting)) else emptyList()) + chatMessages
        val st = call { it.storyFromChat(title.trim(), c.name, c.persona, c.scenario, c.userName, msgs, notes, currentChatModel?.name) }
        stories = listOf(st) + stories.filter { it.id != st.id }
        libraryStory = null
        openStory = st
        tab = Tab.STORY
        watch(WatchItem("story", st.id, st.title))
        say("Writing \"${st.title}\" from the chat: you can close the app and come back.")
    }

    /** A better version as a new story ("1 <title>"); it opens and fills in live. The original stays. */
    fun rewriteStory(id: String, notes: String) = action {
        if (state?.isReady != true) return@action say("Start the GPU session first.")
        val st = call { it.rewriteStory(id, notes) }
        stories = listOf(st) + stories.filter { it.id != st.id }
        if (libraryStory != null) libraryStory = st else openStory = st
        watch(WatchItem("story", st.id, st.title))
        say("Rewriting as ${st.title}: you can close the app and come back.")
    }

    /** Pictures for 4–8 moments of the story, shown between its paragraphs. */
    fun illustrate(id: String, count: Int) = action {
        if (state?.isReady != true) return@action say("Start the GPU session first.")
        val st = call { it.illustrate(id, count) }
        putStory(st, open = false)
        watch(WatchItem("illus", id, st.title))
        say("Choosing the scenes, then making the pictures: they appear in the story when ready.")
    }

    // -- the Library: kept stories, edited, exported and bookmarked
    /** The story open in the Library tab, or null for the Library list. */
    var libraryStory by mutableStateOf<Story?>(null)
    fun showLibraryStory(id: String) = action { libraryStory = call { it.story(id) } }

    /** Rename, edit or keep in the Library; the server keeps the previous text on an edit. */
    fun patchStory(id: String, title: String? = null, text: String? = null, kept: Boolean? = null, done: String? = null) =
        action {
            putStory(call { it.patchStory(id, title = title, text = text, kept = kept) }, open = false)
            done?.let { say(it) }
        }

    /** Files → Stories: best rated first instead of newest first. */
    var libraryBest: Boolean
        get() = prefs.getBoolean("library_best", false)
        set(v) { prefs.edit().putBoolean("library_best", v).apply() }

    /** 1-5 stars (0 clears): which stories are good. Fine while a story is still being written. */
    fun rateStory(id: String, rating: Int) = viewModelScope.launch {
        try { putStory(call { it.patchStory(id, rating = rating) }, open = false) } catch (e: Exception) { say(errorText(e)) }
    }

    /** A cover from the story's characters and plot (needs the GPU; Multi's rules apply). */
    fun makeCover(id: String) = action {
        if (state?.isReady != true) return@action say("Start the GPU session first.")
        putStory(call { it.makeCover(id) }, open = false)
        say("Making the cover: it appears here when it is ready.")
        watch(WatchItem("cover", id, "Cover"))
    }

    fun restoreStory(id: String) = action {
        putStory(call { it.patchStory(id, restore = true) }, open = false)
        say("Restored the previous version")
    }

    // -- reading settings (this phone): text size 0-4, page dark/sepia/light, spacing 0-2, play speed 0-4
    var readSize by mutableStateOf(prefs.getInt("read_size", 1))
        private set
    var readTheme by mutableStateOf(prefs.getString("read_theme", "dark") ?: "dark")
        private set
    var readSpacing by mutableStateOf(prefs.getInt("read_spacing", 1))
        private set
    var readSpeed by mutableStateOf(prefs.getInt("read_speed", 1))
        private set
    /** The reader's extras (status, Continue, Restore, cover, bookmark, play speed, Aa): hidden until Options. */
    var readOptions by mutableStateOf(prefs.getBoolean("read_options", false))
        private set
    fun toggleReadOptions() { readOptions = !readOptions; prefs.edit().putBoolean("read_options", readOptions).apply() }

    fun setReading(size: Int = readSize, theme: String = readTheme, spacing: Int = readSpacing, speed: Int = readSpeed) {
        readSize = size; readTheme = theme; readSpacing = spacing; readSpeed = speed
        prefs.edit().putInt("read_size", size).putString("read_theme", theme).putInt("read_spacing", spacing)
            .putInt("read_speed", speed).apply()
    }

    /** Saved quietly (never blocks the reader); null removes the bookmark. */
    fun bookmarkStory(id: String, paragraph: Int?) = viewModelScope.launch {
        try {
            putStory(call { it.patchStory(id, bookmark = paragraph ?: org.json.JSONObject.NULL) }, open = false)
            say(if (paragraph == null) "Bookmark removed" else "Bookmarked")
        } catch (e: Exception) { say(errorText(e)) }
    }

    /** A changed story into the list and into whichever reader shows it (or, with open, the Story tab's). */
    private fun putStory(st: Story, open: Boolean) {
        stories = if (stories.any { it.id == st.id }) stories.map { if (it.id == st.id) st else it } else listOf(st) + stories
        if (libraryStory?.id == st.id) libraryStory = st
        if (openStory?.id == st.id || (open && libraryStory?.id != st.id)) openStory = st
    }

    /** The list, and the open story's full text while it is being written. */
    suspend fun refreshStories() {
        runCatching { call { it.stories() } }.onSuccess { stories = it }
        openStory?.let { o ->
            if (o.isRunning || stories.firstOrNull { it.id == o.id }?.status != o.status)
                runCatching { call { it.story(o.id) } }.onSuccess { if (openStory?.id == it.id) openStory = it }
        }
        libraryStory?.let { o ->
            val listed = stories.firstOrNull { it.id == o.id }
            if (o.isRunning || o.coverStatus == "making" || o.illustrating || listed?.status != o.status
                || listed?.coverStatus != o.coverStatus || listed?.illusStatus != o.illusStatus)
                runCatching { call { it.story(o.id) } }.onSuccess { if (libraryStory?.id == it.id) libraryStory = it }
        }
    }

    fun storyFileName(st: Story, ext: String = "txt"): String =
        (st.title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().take(50).ifEmpty { "Story" }) + "." + ext

    /** Write the story to the file the user picked (Downloads or anywhere on the phone). */
    fun exportStory(context: android.content.Context, uri: android.net.Uri, st: Story, markdown: Boolean = false) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write((if (markdown) st.asMarkdown() else st.asText()).toByteArray()) }
                        ?: throw IOException("Can't write that file")
                }
                say("Story saved")
            } catch (e: Exception) {
                say("Saving failed: ${e.message}")
            }
        }
    }

    // -- search Civitai, civitai.red and Hugging Face
    var showSearch by mutableStateOf(false)
    var searchSource by mutableStateOf(prefs.getString("search_source", "civitai_red") ?: "civitai_red")
    var searchKind by mutableStateOf("loras")
    var searchQuery by mutableStateOf("")
    var searchResults by mutableStateOf<List<SearchItem>>(emptyList())
        private set
    var searchNext by mutableStateOf<String?>(null)
        private set
    var searching by mutableStateOf(false)
        private set
    var searchError by mutableStateOf<String?>(null)
        private set
    /** Names added from the search in this run of the app, to mark them. */
    var addedFromSearch by mutableStateOf<Set<String>>(emptySet())
        private set

    fun search(more: Boolean = false) {
        if (searching) return
        prefs.edit().putString("search_source", searchSource).apply()
        searching = true
        searchError = null
        val cursor = if (more) searchNext else null
        viewModelScope.launch {
            try {
                val page = call { it.search(searchSource, searchKind, searchQuery.trim(), cursor) }
                searchResults = if (more) searchResults + page.items else page.items
                searchNext = page.next
            } catch (e: Exception) {
                searchError = errorText(e)
            } finally {
                searching = false
            }
        }
    }

    fun addFromSearch(item: SearchItem, v: SearchVersion, name: String, category: String, keywords: String?) = action {
        val words = keywords?.let(::splitWords)
        val e = if (item.source == "hf") call { it.addFromHf(item.id, item.kind, name, category, words) }
                else call { it.civitai(v.url, name, if (item.kind == "loras") 0.8 else 1.0, category = category, triggerWords = words) }
        addedFromSearch = addedFromSearch + "${item.kind}/${item.id}/${v.id}"
        afterCatalogChange()
        say("Added ${e.name} to ${modeLabel(category)}")
    }

    /** Keywords typed as "a, b, c": what the prompt needs for a LoRA to take effect. */
    fun setLoraKeywords(name: String, keywords: String) = action {
        call { it.updateLora(name, triggerWords = splitWords(keywords)) }
        afterCatalogChange()
        say("Keywords saved for $name")
    }

    fun setFamily(kind: String, name: String, family: String) = action {
        call { it.setFamily(kind, name, family) }
        afterCatalogChange()
        say(if (family == "auto") "Family: from Civitai" else "Family saved")
    }

    // Manage → "Use with the Agent": a picture model and up to 4 LoRAs, gathered to go into the Agent's message.
    /** A LoRA gathered for the Agent, with the keywords picked for it (none: the agent picks). */
    data class AgentLora(val name: String, val weight: Double, val words: List<String>) {
        /** "name 0.8 [keywords: a, b]", as the Agent's + picker writes it. */
        val text get() = "$name $weight" + if (words.isEmpty()) "" else " [keywords: ${words.joinToString(", ")}]"
    }
    data class AgentPick(val model: String, val loras: List<AgentLora>)
    data class AgentChoosing(val lora: String, val weight: Double, val words: List<String>, val picked: List<String>,
                             val models: List<String>, val model: String)
    var agentPick by mutableStateOf<AgentPick?>(null)
    var agentChoosing by mutableStateOf<AgentChoosing?>(null)
    /** Text the Agent screen puts into its message box when it opens. */
    var agentInsert by mutableStateOf<String?>(null)

    /** The robot on a LoRA: opens the dialog with the models it works with (the one picked already first, if it fits)
     *  and its keywords to pick. */
    fun agentPickLora(lora: String, weight: Double, words: List<String>) {
        val s = state ?: return say("Not connected to the server.")
        val p = agentPick
        val models = s.modelsForLora(lora, mode).ifEmpty { s.modelsForLora(lora) }
        if (models.isEmpty()) return say("No picture model on the server fits $lora.")
        val had = p?.loras?.firstOrNull { it.name == lora }
        if (had == null && p != null && p.loras.size >= 4 && p.model in models) return say("Up to 4 LoRAs")
        val model = if (p != null && p.model in models) p.model else models.first()
        agentChoosing = AgentChoosing(lora, weight, words, had?.words.orEmpty(), models, model)
    }

    /** The dialog's Add: the LoRA with its keywords, on that model; LoRAs gathered before that don't fit it go. */
    fun agentAddLora(model: String, l: AgentLora) {
        val s = state
        val p = agentPick
        val others = p?.loras.orEmpty().filter { it.name != l.name }
        val kept = if (p?.model == model) others else others.filter { x -> s?.lorasFor(model)?.any { it.name == x.name } == true }
        val dropped = others.size - kept.size
        agentPick = AgentPick(model, (kept + l).takeLast(4))
        agentChoosing = null
        say("${l.name} on $model" + if (dropped > 0) " ($dropped LoRA${if (dropped > 1) "s" else ""} that don't fit it left out)" else "")
    }

    /** The robot on a model: the Agent starts with it; LoRAs gathered so far that fit it stay. */
    fun agentPickModel(model: String) {
        val s = state
        val before = agentPick?.loras.orEmpty()
        val kept = before.filter { l -> s?.lorasFor(model)?.any { it.name == l.name } == true }
        val dropped = before.size - kept.size
        agentPick = AgentPick(model, kept)
        agentChoosing = null
        say("Agent: $model" + if (dropped > 0) " ($dropped LoRA${if (dropped > 1) "s" else ""} that don't fit it left out)" else "")
    }

    fun agentPickClear() { agentPick = null; agentChoosing = null }

    /** Opens the Agent with the gathered model and LoRAs in its message box, to add what to make and send. */
    fun agentPickSend() {
        val p = agentPick ?: return
        agentInsert = "(model: ${p.model}" + (if (p.loras.isEmpty()) "" else "; LoRAs: " +
            p.loras.joinToString(", ") { it.text }) + ") "
        agentPick = null
        prefs.edit().putString("ai_view", "AGENT").apply()  // the AI icon opens the Agent from now on
        tab = Tab.AGENT
    }

    fun setLoraCategory(name: String, category: String) = action {
        call { it.updateLora(name, category = category) }
        afterCatalogChange()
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
    fun setStartWith(what: String) = action { state = call { it.setStartWith(what) } }
    // Manage tab: which view is open (models, loras, chat, find), and the chat models with removed ones.
    var manageView by mutableStateOf("models")
    var managedLlms by mutableStateOf<List<ManagedLlm>?>(null)
    fun loadManagedLlms() = action { managedLlms = call { it.llmManage() } }
    fun editLlm(name: String, title: String? = null, removed: Boolean? = null) = action {
        managedLlms = call { it.llmEdit(name, title, removed) }
        say(when (removed) { true -> "Removed $name"; false -> "$name is back"; null -> "Saved" })
        refreshState()
    }

    fun setGpuSettings(highMem: Boolean? = null, fallback: Boolean? = null) =
        action { state = call { it.setGpuSettings(highMem, fallback) } }
    fun unloadModel() = action {
        state = call { it.unloadModel() }
        say("Unloading the picture model…")
    }

    suspend fun fetchLog(): String = try { call { it.log() } } catch (e: Exception) { errorText(e) }

    // ------------------------------------------------------------ GPU tab: sub-tabs and LoRA training
    /** Which part of the GPU tab shows: server, manage or train. */
    var gpuSub by mutableStateOf(prefs.getString("gpu_sub", "server") ?: "server")
        private set
    fun updateGpuSub(sub: String) { gpuSub = sub; prefs.edit().putString("gpu_sub", sub).apply() }

    var trains by mutableStateOf<List<Train>?>(null)
        private set
    /** "Uploading 3 of 8…" for the training whose pictures are being sent. */
    var trainUpload by mutableStateOf<Pair<String, String>?>(null)
        private set

    private fun putTrain(t: Train) {
        trains = (listOf(t) + trains.orEmpty().filter { it.id != t.id }).sortedByDescending { it.created }
    }

    suspend fun refreshTrains() {
        try { trains = call { it.trains() } } catch (e: Exception) { if (trains == null) say(errorText(e)) }
    }

    private fun trainCall(block: suspend () -> Unit) {
        viewModelScope.launch { try { block() } catch (e: Exception) { say(errorText(e)) } }
    }

    fun newTrain(f: TrainFields, done: () -> Unit) = trainCall { putTrain(call { it.newTrain(f) }); done() }
    fun editTrain(id: String, f: TrainFields, done: () -> Unit = {}) = trainCall { putTrain(call { it.editTrain(id, f) }); done() }
    fun removeTrainImage(id: String, file: String) = trainCall { putTrain(call { it.removeTrainImage(id, file) }) }
    /** Where to train: "L4", "T4", "A100" (a Colab GPU of its own) or "main". */
    var trainGpu by mutableStateOf(prefs.getString("train_gpu", "L4") ?: "L4")
        private set
    fun updateTrainGpu(g: String) { trainGpu = g; prefs.edit().putString("train_gpu", g).apply() }

    fun startTrain(id: String) = trainCall {
        val gpu = trainGpu
        val t = call { it.startTrain(id, gpu) }
        putTrain(t)
        watch(WatchItem("train", id, t.name))
        say(if (gpu == "main") "Training started: it runs on the server, you can close the app."
            else "Starting a $gpu for the training: it runs on the server, you can close the app.")
    }
    fun cancelTrain(id: String) = trainCall { putTrain(call { it.cancelTrain(id) }) }
    fun deleteTrain(id: String) = trainCall { call { it.deleteTrain(id) }; trains = trains.orEmpty().filter { it.id != id } }

    /** Sends the picked pictures one by one; a bad one is reported and skipped. */
    /** The picture as a JPEG of at most 2048 px, upright: phones' HEIC photos too, which the server can't read.
     *  Falls back to the file's own bytes if Android can't decode it. */
    private fun trainJpeg(ctx: Application, uri: android.net.Uri): ByteArray {
        try {
            val bmp = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(ctx.contentResolver, uri)) { dec, info, _ ->
                dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width; val h = info.size.height
                val scale = 2048.0 / maxOf(w, h)
                if (scale < 1) dec.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
            }
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out)
            bmp.recycle()
            return out.toByteArray()
        } catch (_: Exception) {
            return ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Can't read the picture.")
        }
    }

    fun addTrainImages(id: String, uris: List<android.net.Uri>) {
        if (uris.isEmpty() || trainUpload != null) return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            try {
                uris.forEachIndexed { i, uri ->
                    trainUpload = id to "Uploading ${i + 1} of ${uris.size}…"
                    try {
                        val bytes = withContext(Dispatchers.IO) { trainJpeg(ctx, uri) }
                        putTrain(call { it.addTrainImage(id, bytes) })
                    } catch (e: Exception) { say("Picture ${i + 1}: ${errorText(e)}") }
                }
            } finally { trainUpload = null }
        }
    }

    private fun action(block: suspend () -> Unit) {
        if (actionBusy) return
        actionBusy = true
        viewModelScope.launch {
            try { block() } catch (e: Exception) { say(errorText(e)) } finally { actionBusy = false }
        }
    }


    // ------------------------------------------------------------ chat models (Chat + Prompt AI)
    val llms: List<LlmModel> get() = state?.llms.orEmpty()
    fun llmsFor(role: String) = llms.filter { it.role == role }
    private var llmPoll: kotlinx.coroutines.Job? = null

    fun startLlm(name: String) = viewModelScope.launch {
        try {
            val l = call { it.startLlm(name) }
            state = state?.copy(llms = l)
            watch(WatchItem("llm", name, name))
            pollLlms()
        } catch (e: Exception) { say(errorText(e)) }
    }

    fun stopLlm(name: String) = viewModelScope.launch {
        try {
            state = state?.copy(llms = call { it.stopLlm(name) })
            pollLlms()
        } catch (e: Exception) { say(errorText(e)) }
    }

    /** Follow a model while it downloads and loads (the regular state check is slower). */
    private fun pollLlms() {
        if (llmPoll?.isActive == true) return
        llmPoll = viewModelScope.launch {
            while (true) {
                delay(2_500)
                val l = runCatching { call { it.llms() } }.getOrNull() ?: continue
                state = state?.copy(llms = l)
                if (l.none { it.isBusy }) {
                    l.firstOrNull { it.state == "error" }?.error?.let { say(it) }
                    break
                }
            }
        }
    }

    // -- roleplay chat
    var characters by mutableStateOf(Character.listFromJson(prefs.getString("characters", null))
        .ifEmpty { listOf(Character.starter) })
        private set
    var characterId by mutableStateOf(prefs.getString("character", null) ?: characters.first().id)
        private set
    val character get() = characters.firstOrNull { it.id == characterId } ?: characters.firstOrNull()

    /** "Chat with Mia 2026-12-15 2310.txt": the file name offered when saving the chat. */
    fun chatFileName(): String {
        val name = ((if (chatPlain) chatModel else character?.name) ?: "chat").replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifEmpty { "chat" }
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HHmm", java.util.Locale.US).format(java.util.Date())
        return "Chat with $name $stamp.txt"
    }

    /** The conversation as plain text: who said what, the character's greeting first. */
    fun chatAsText(): String {
        val plain = chatPlain
        val c = if (plain) null else character
        val me = c?.userName?.ifBlank { "You" } ?: "You"
        val them = if (plain) chatModel ?: "Model" else c?.name?.ifBlank { "Character" } ?: "Character"
        val sb = StringBuilder()
        sb.append("Chat with ").append(them).append('\n')
        sb.append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date()))
        chatModel?.let { sb.append(" · ").append(it) }
        sb.append("\n\n")
        if (!c?.scenario.isNullOrBlank()) sb.append("Scenario: ").append(c!!.scenario.trim()).append("\n\n")
        if (!c?.greeting.isNullOrBlank()) sb.append(them).append(":\n").append(c!!.greeting.trim()).append("\n\n")
        chatMessages.forEach { m ->
            sb.append(if (m.role == "user") me else them).append(":\n").append(m.content.trim()).append("\n\n")
        }
        return sb.toString().trimEnd() + "\n"
    }

    /** Write the chat to the file the user picked (Downloads or anywhere on the phone). */
    fun exportChat(context: android.content.Context, uri: android.net.Uri) {
        viewModelScope.launch {
            try {
                val text = chatAsText()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                        ?: throw IOException("Can't write that file")
                }
                say("Chat saved")
            } catch (e: Exception) {
                say("Saving failed: ${e.message}")
            }
        }
    }
    /** Chat tab: plain chat (only the messages go to the model) instead of the roleplay with a character. */
    var chatPlain by mutableStateOf(prefs.getBoolean("chat_plain_mode", false))
        private set
    private val chatKey get() = if (chatPlain) "chat_plain" else "chat_$characterId"
    var chatMessages by mutableStateOf(messagesFromJson(prefs.getString(chatKey, null)))
        private set

    fun updateChatPlain(on: Boolean) {
        if (replying || on == chatPlain) return
        chatPlain = on
        prefs.edit().putBoolean("chat_plain_mode", on).apply()
        chatMessages = messagesFromJson(prefs.getString(chatKey, null))
        chatSavedId = prefs.getString("sid_$chatKey", null)
    }

    // ---- saved chats: kept on the server, to reopen and go on later (here or on the web)
    var savedChats by mutableStateOf<List<SavedChatInfo>>(emptyList())
        private set
    /** The saved chat the open conversation belongs to: it saves itself after every change. */
    var chatSavedId by mutableStateOf(prefs.getString("sid_$chatKey", null))
        private set
    private fun storeSavedId(id: String?) { chatSavedId = id; prefs.edit().putString("sid_$chatKey", id).apply() }
    private fun characterJson(c: Character) = org.json.JSONObject().put("id", c.id).put("name", c.name).put("persona", c.persona)
        .put("scenario", c.scenario).put("greeting", c.greeting).put("userName", c.userName)
    private suspend fun saveChatNow(title: String?) = call {
        it.saveChat(chatSavedId, title, chatPlain, if (chatPlain) null else character?.let(::characterJson),
            currentChatModel?.name, chatMessages)
    }
    private fun putSavedChat(info: SavedChatInfo) { savedChats = listOf(info) + savedChats.filter { it.id != info.id } }

    fun refreshSavedChats() = action { savedChats = call { it.savedChats() } }
    fun saveChatSession(title: String?) = action {
        val info = saveChatNow(title)
        storeSavedId(info.id); putSavedChat(info)
        say("Saved as \"${info.title}\": it keeps saving itself as you chat.")
    }
    fun openSavedChat(id: String) {
        if (replying) return
        action {
            val sc = call { it.savedChat(id) }
            if (sc.plain) {
                chatPlain = true; prefs.edit().putBoolean("chat_plain_mode", true).apply()
            } else sc.character?.let { o ->
                val ch = Character(o.optString("id"), o.optString("name"), o.optString("persona"), o.optString("scenario"),
                    o.optString("greeting"), o.optString("userName", "You").ifBlank { "You" })
                val have = characters.firstOrNull { it.id == ch.id } ?: characters.firstOrNull { it.name == ch.name && (it.persona == ch.persona || ch.persona.isBlank()) }
                val c = have ?: (if (ch.id.isBlank()) ch.copy(id = java.util.UUID.randomUUID().toString().take(8)) else ch).also {
                    characters = characters + it  // from the other device, or deleted here: add it back
                    prefs.edit().putString("characters", Character.listToJson(characters)).apply()
                    pushCharacter(it)
                }
                chatPlain = false; characterId = c.id
                prefs.edit().putBoolean("chat_plain_mode", false).putString("character", c.id).apply()
            }
            sc.model?.takeIf { m -> llmsFor("chat").any { it.name == m } }?.let { selectChatModel(it) }
            chatMessages = sc.messages
            prefs.edit().putString(chatKey, messagesToJson(sc.messages)).apply()
            storeSavedId(sc.id)
            say("Opened \"${sc.title}\"")
        }
    }
    /** A chat saved as .txt (Save .txt, here or on the web) becomes a saved chat, and opens. */
    fun importChatFile(context: android.content.Context, uri: android.net.Uri) {
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { s ->
                        val bytes = s.readBytes()
                        if (bytes.size > 3_000_000) throw IOException("This file is too big.")
                        bytes.toString(Charsets.UTF_8)
                    } ?: throw IOException("Can't read that file")
                }
                val info = call { it.importChat(text) }
                putSavedChat(info)
                say("Imported \"${info.title}\" (${info.count} messages)")
                openSavedChat(info.id)
            } catch (e: Exception) { say(errorText(e)) }
        }
    }
    fun renameSavedChat(id: String, title: String) = action {
        val info = call { it.renameChat(id, title) }
        savedChats = savedChats.map { if (it.id == id) info else it }
    }
    fun deleteSavedChat(id: String) = action {
        call { it.deleteSavedChat(id) }
        if (chatSavedId == id) storeSavedId(null)
        savedChats = savedChats.filter { it.id != id }
        say("Saved chat deleted")
    }
    var chatModel by mutableStateOf(prefs.getString("chat_model", null))
        private set
    var replying by mutableStateOf(false)
        private set
    var replyText by mutableStateOf("")
        private set
    var replyStatus by mutableStateOf("")
        private set

    val currentChatModel get() = llmsFor("chat").let { l -> l.firstOrNull { it.name == chatModel } ?: l.firstOrNull() }

    fun selectChatModel(name: String) { chatModel = name; prefs.edit().putString("chat_model", name).apply() }

    private fun setChat(list: List<ChatMsg>) {
        chatMessages = list
        prefs.edit().putString(chatKey, messagesToJson(list)).apply()
        if (chatSavedId != null && list.isNotEmpty()) viewModelScope.launch {  // a saved chat saves itself, quietly
            runCatching { saveChatNow(null) }.onSuccess { putSavedChat(it) }
        }
    }

    fun selectCharacter(id: String) {
        if (replying) return
        characterId = id
        prefs.edit().putString("character", id).apply()
        if (!chatPlain) {
            chatMessages = messagesFromJson(prefs.getString("chat_$id", null))
            chatSavedId = prefs.getString("sid_chat_$id", null)
        }
    }

    /** Role-play characters live on the server (shared with the web app); the phone keeps a copy for offline use.
     *  The first time, the characters made on this phone before are uploaded. */
    fun syncCharacters() = viewModelScope.launch {
        if (client == null) return@launch
        runCatching {
            var server = call { it.roleplayList() }.map(Character::fromServer)
            if (!prefs.getBoolean("rp_synced", false)) {
                val missing = characters.filter { c -> server.none { it.id == c.id } }
                missing.forEach { c -> call { it.saveRoleplay(c.toServer()) } }
                prefs.edit().putBoolean("rp_synced", true).apply()
                if (missing.isNotEmpty()) server = call { it.roleplayList() }.map(Character::fromServer)
            }
            if (server.isEmpty()) { call { it.saveRoleplay(Character.starter.toServer()) }; server = listOf(Character.starter) }
            characters = server
            prefs.edit().putString("characters", Character.listToJson(server)).apply()
            if (server.none { it.id == characterId } && !chatPlain && !replying) selectCharacter(server.first().id)
        }
    }

    private fun pushCharacter(c: Character) = viewModelScope.launch {
        runCatching { call { it.saveRoleplay(c.toServer()) } }.onFailure { say("The character is saved on this phone, not on the server: ${errorText(it as Exception)}") }
    }

    fun saveCharacter(c: Character) {
        characters = if (characters.any { it.id == c.id }) characters.map { if (it.id == c.id) c else it } else characters + c
        prefs.edit().putString("characters", Character.listToJson(characters)).apply()
        selectCharacter(c.id)
        pushCharacter(c)
    }

    fun deleteCharacter(id: String) {
        characters = characters.filter { it.id != id }.ifEmpty { listOf(Character.starter) }
        prefs.edit().putString("characters", Character.listToJson(characters)).remove("chat_$id").apply()
        selectCharacter(characters.first().id)
        viewModelScope.launch { runCatching { call { it.deleteRoleplay(id) } } }
        if (characters.first() === Character.starter) pushCharacter(Character.starter)
    }

    /** Start over / New chat: a saved copy stays in Saved chats. */
    fun clearChat() { if (!replying) { storeSavedId(null); setChat(emptyList()) } }

    /** Send a message (blank: let the character go on) and get the character's reply. */
    fun sendChat(text: String) {
        if (chatPlain && text.isBlank()) return
        val history = if (text.isBlank()) chatMessages else chatMessages + ChatMsg("user", text.trim())
        if (history.isEmpty() && character?.greeting.isNullOrBlank()) return
        setChat(history)
        reply(history)
    }

    /** Write the last reply again. */
    fun regenerate() {
        if (replying) return
        val history = chatMessages.dropLastWhile { it.role == "assistant" }
        setChat(history)
        reply(history)
    }

    /** Take back the last exchange (your message and the reply). */
    fun undoChat() {
        if (replying || chatMessages.isEmpty()) return
        val i = chatMessages.indexOfLast { it.role == "user" }
        setChat(if (i >= 0) chatMessages.take(i) else chatMessages.dropLast(1))
    }

    private fun reply(history: List<ChatMsg>) {
        val plain = chatPlain
        val c = character
        if (c == null && !plain) return
        val m = currentChatModel ?: return say("There is no chat model on the server.")
        if (replying) return  // a model that is off starts by itself on the server (after any pictures being made)
        replying = true; replyText = ""; replyStatus = if (m.isReady) "writing" else "starting ${m.name}"
        viewModelScope.launch {
            try {
                // Plain chat: only the conversation goes to the model (no system prompt, names or first message).
                val send = buildList {
                    if (!plain && c != null) {
                        add(ChatMsg("system", c.systemPrompt()))
                        if (c.greeting.isNotBlank()) add(ChatMsg("assistant", c.greeting))
                    }
                    addAll(history.takeLast(60))
                }
                val id = call { if (plain) it.chat(m.name, send, 0.7, 1200) else it.chat(m.name, send, 0.9, 450) }
                while (true) {
                    delay(1_200)
                    val j = patient({ replyStatus = it }) { it.chatJob(id) }
                    replyText = j.text
                    replyStatus = when {
                        j.status == "running" && j.text.isNotEmpty() -> "writing"
                        j.progress.isNotBlank() -> j.progress
                        j.status == "running" -> "writing"
                        else -> replyStatus
                    }
                    if (j.isDone) {
                        if (j.status == "error") say(j.error ?: "The reply failed.")
                        else if (j.text.isNotBlank()) setChat(history + ChatMsg("assistant", j.text.trim()))
                        break
                    }
                }
            } catch (e: Exception) {
                say(errorText(e))
            } finally {
                replying = false; replyText = ""; replyStatus = ""
            }
        }
    }

    // -- Prompt AI
    var aiIdea by mutableStateOf(prefs.getString("ai_idea", "") ?: "")
        private set
    var aiTarget by mutableStateOf(prefs.getString("ai_target", "image") ?: "image")
        private set
    var aiModel by mutableStateOf(prefs.getString("ai_model", null))
        private set
    var aiAutoSend by mutableStateOf(prefs.getBoolean("ai_auto", true))
        private set
    var aiBusy by mutableStateOf(false)
        private set
    var aiStatus by mutableStateOf("")
        private set
    var aiResult by mutableStateOf<PromptResult?>(null)
        private set

    val currentPromptModel get() = llmsFor("prompt").let { l -> l.firstOrNull { it.name == aiModel } ?: l.firstOrNull() }

    fun updateAi(idea: String = aiIdea, target: String = aiTarget, model: String? = aiModel, auto: Boolean = aiAutoSend) {
        aiIdea = idea; aiTarget = target; aiModel = model; aiAutoSend = auto
        prefs.edit().putString("ai_idea", idea).putString("ai_target", target).putString("ai_model", model)
            .putBoolean("ai_auto", auto).apply()
    }

    fun writePrompt() {
        val s = state ?: return
        if (aiIdea.isBlank()) return say("Describe your idea first.")
        if (!s.isReady) return say("Start the GPU session first.")
        if (aiBusy) return
        val m = currentPromptModel ?: return say("There is no prompt model on the server.")
        aiBusy = true; aiStatus = if (m.isReady) "writing the prompt" else "loading ${m.name} (first time: a few minutes)"
        viewModelScope.launch {
            try {
                val id = call { it.promptAi(aiIdea, aiTarget, m.name, mode) }
                while (true) {
                    delay(1_200)
                    val j = patient({ aiStatus = it }) { it.chatJob(id) }
                    aiStatus = when {
                        j.progress == "loading model" -> "loading ${m.name} (first time: a few minutes)"
                        j.text.isNotEmpty() -> "writing the prompt (${j.text.length} characters)"
                        else -> aiStatus
                    }
                    if (j.isDone) {
                        val r = j.result
                        if (j.status == "error" || r == null) {
                            say(j.error ?: "Prompt AI failed: try again.")
                        } else {
                            aiResult = r
                            if (aiAutoSend) {
                                applyPrompt(r, open = false)
                                say("Prompt, model and LoRAs are set in the ${if (r.isVideo) "Video" else "Create"} tab.")
                            }
                        }
                        break
                    }
                }
                state = state?.copy(llms = runCatching { call { it.llms() } }.getOrDefault(llms))
            } catch (e: Exception) {
                say(errorText(e))
            } finally {
                aiBusy = false; aiStatus = ""
            }
        }
    }

    /** Put Prompt AI's answer into the Create or Video tab: prompt, model, LoRAs, shape (and length). */
    // -- Prompt AI, Story tab: the reader's own words -> the Story creator's fields
    var stText by mutableStateOf(prefs.getString("st_text", "") ?: "")
        private set
    var stParts by mutableStateOf(prefs.getInt("st_parts", 0))
        private set
    var stBusy by mutableStateOf(false)
        private set
    var stStatus by mutableStateOf("")
        private set
    var stPlan by mutableStateOf(com.aicodeplace.imagegen.core.StoryPlan.fromJson(prefs.getString("st_plan", null)))
        private set
    fun updateSt(text: String = stText, parts: Int = stParts) {
        stText = text; stParts = parts
        prefs.edit().putString("st_text", text).putInt("st_parts", parts).apply()
    }
    fun editStoryPlan(p: com.aicodeplace.imagegen.core.StoryPlan) { stPlan = p; prefs.edit().putString("st_plan", p.toJson().toString()).apply() }
    fun planStory() {
        if (stText.isBlank()) return say("Write what the story should be about first.")
        if (state?.isReady != true) return say("Start the GPU session first.")
        if (stBusy) return
        val m = currentPromptModel ?: return say("There is no prompt model on the server.")
        val loading = "loading ${m.name} (first time: a few minutes)"
        stBusy = true; stStatus = if (m.isReady) "planning the story" else loading
        viewModelScope.launch {
            try {
                val id = call { it.promptStory(stText, stParts, m.name) }
                while (true) {
                    kotlinx.coroutines.delay(1200)
                    val j = patient({ stStatus = it }) { it.chatJob(id) }
                    stStatus = when {
                        j.progress == "loading model" -> loading
                        j.text.isNotEmpty() -> "planning the story (${j.text.length} characters)"
                        else -> stStatus
                    }
                    if (j.isDone) {
                        val p = j.storyPlan
                        if (j.status == "error" || p == null) say(j.error ?: "Prompt AI failed: try again.") else editStoryPlan(p)
                        break
                    }
                }
            } catch (e: Exception) { say(errorText(e)) } finally { stBusy = false; stStatus = "" }
        }
    }
    /** Fills the Story tab with the plan; write: starts writing it right away, with its title. */
    fun useStoryPlan(write: Boolean) {
        val p = stPlan ?: return
        updateStoryWomen(p.women); updateStoryMen(p.men); updateStoryPlot(p.plot); updateStoryNotes(p.notes); updateStoryLength(p.length)
        if (!write) { tab = Tab.STORY; say("The Story tab is filled in: check it and tap Write."); return }
        action {
            if (state?.isReady != true) return@action say("Start the GPU session first.")
            val st = call { it.startStory(p.women, p.men, p.plot, p.notes, p.length, currentChatModel?.name, p.title) }
            stories = listOf(st) + stories.filter { it.id != st.id }
            openStory = st
            tab = Tab.STORY
            watch(WatchItem("story", st.id, st.title))
            say("Writing \"${st.title}\" with ${st.model}: you can close the app and come back.")
        }
    }

    /** Create's Photo / Video switch: both live under one bottom-bar icon, which reopens the last one used. */
    var createKind by mutableStateOf(when (prefs.getString("create_kind", "CREATE")) { "VIDEO" -> Tab.VIDEO; "MULTI" -> Tab.MULTI; else -> Tab.CREATE })
        private set
    /** Where the Create icon goes: the last of Photo / Video / Multi (Multi only in God mode). */
    val createTab: Tab get() = if (createKind == Tab.MULTI && mode != "god") Tab.CREATE else createKind

    /** The AI icon: Prompt AI and the Agent, one switch apart; it opens the last one used. */
    val aiView: Tab get() = if (prefs.getString("ai_view", null) == "AGENT") Tab.AGENT else Tab.PROMPT_AI
    /** The Chat icon opens the view used last: plain chat, role play or stories. */
    var chatView by mutableStateOf(if (prefs.getString("chat_view", "CHAT") == "STORY") Tab.STORY else Tab.CHAT)
        private set
    fun openChatView(label: String) {
        if (label == "Story") { tab = Tab.STORY; chatView = Tab.STORY }
        else { if (!replying) updateChatPlain(label == "Chat"); tab = Tab.CHAT; chatView = Tab.CHAT }
        prefs.edit().putString("chat_view", chatView.name).apply()
    }

    fun openAi(t: Tab) {
        prefs.edit().putString("ai_view", t.name).apply()
        tab = t
    }
    fun rememberCreateKind(t: Tab) {
        if (t != Tab.CREATE && t != Tab.VIDEO && t != Tab.MULTI || t == createKind) return
        createKind = t; prefs.edit().putString("create_kind", t.name).apply()
    }

    // -- Prompt AI, Complex tab: many different prompts from one idea, then make them all
    var aiTab by mutableStateOf(prefs.getString("ai_tab", "simple") ?: "simple")
        private set
    var cxIdea by mutableStateOf(prefs.getString("cx_idea", "") ?: "")
        private set
    var cxMulti by mutableStateOf(prefs.getBoolean("cx_multi", true))
        private set
    var cxCount by mutableStateOf(prefs.getInt("cx_count", 10))
        private set
    var cxPer by mutableStateOf(prefs.getInt("cx_per", 1))
        private set
    /** Complex: true, the AI picks the model and LoRAs that fit the idea; false, the owner's pick ([cxPick]) is used. */
    var cxAuto by mutableStateOf(prefs.getBoolean("cx_auto", true))
        private set
    var cxPick by mutableStateOf(com.aicodeplace.imagegen.core.CxPick.load(prefs.getString("cx_pick", null)))
        private set
    fun updateCxPick(auto: Boolean = cxAuto, pick: com.aicodeplace.imagegen.core.CxPick? = cxPick) {
        cxAuto = auto; cxPick = pick
        prefs.edit().putBoolean("cx_auto", auto).putString("cx_pick", pick?.save()).apply()
    }
    var plan by mutableStateOf<com.aicodeplace.imagegen.core.Plan?>(null)
        private set
    var planItems by mutableStateOf(com.aicodeplace.imagegen.core.PlanItem.listFromJson(prefs.getString("cx_items", null)))
        private set
    var planBatch by mutableStateOf<String?>(null)
        private set
    fun updateCx(tab: String = aiTab, idea: String = cxIdea, multi: Boolean = cxMulti, count: Int = cxCount, per: Int = cxPer) {
        aiTab = tab; cxIdea = idea; cxMulti = multi; cxCount = count; cxPer = per
        prefs.edit().putString("ai_tab", tab).putString("cx_idea", idea).putBoolean("cx_multi", multi)
            .putInt("cx_count", count).putInt("cx_per", per).apply()
    }
    private fun storePlanItems(l: List<com.aicodeplace.imagegen.core.PlanItem>) {
        planItems = l
        prefs.edit().putString("cx_items", com.aicodeplace.imagegen.core.PlanItem.listToJson(l)).apply()
    }
    /** Plans the variations and writes every prompt on the server; the list fills as they come. */
    fun writePlan() {
        if (cxIdea.isBlank()) return say("Describe your idea first.")
        if (state?.isReady != true) return say("Start the GPU session first.")
        if (plan?.isRunning == true) return
        val m = currentPromptModel ?: return say("There is no prompt model on the server.")
        val count = if (cxMulti) cxCount.coerceIn(2, 30) else 1
        val pick = if (cxAuto) null else cxPick
        if (!cxAuto && (pick == null || pick.video != (aiTarget == "video")))
            return say("Manual: pick ${if (aiTarget == "video") "a video" else "a picture"} model and LoRAs with + first.")
        viewModelScope.launch {
            try {
                var p = call { it.startPlan(cxIdea, aiTarget, count, m.name, mode, pick) }
                plan = p; storePlanItems(emptyList()); planBatch = null
                if (count > 1) watch(WatchItem("plan", p.id, "Writing $count prompts"))
                while (p.isRunning) {
                    kotlinx.coroutines.delay(2000)
                    val id = p.id
                    p = patient({}) { it.plan(id) }
                    plan = p; storePlanItems(p.items)
                }
                when (p.status) {
                    "error" -> say(p.error ?: "Prompt AI failed: try again.")
                    "done" -> say("${p.items.size} prompt${if (p.items.size == 1) "" else "s"} ready" +
                        if (p.errors > 0) " (${p.errors} failed)" else "")
                }
            } catch (e: Exception) { say(errorText(e)); plan = null }
        }
    }
    /** Each prompt the owner liked becomes its own Workflow set, made as it is ([cxPer] pictures; clips: 1). */
    fun planToWorkflow(items: List<com.aicodeplace.imagegen.core.PlanItem>) = action {
        if (items.isEmpty()) return@action
        val n = call { c -> c.addWorkflowSets(items.map { com.aicodeplace.imagegen.core.WfImage.fromResult(it.result, cxPer) }) }
        say("Added $n set${if (n == 1) "" else "s"} to the Workflow tab: run them there.")
    }
    fun cancelPlan() { val p = plan ?: return; viewModelScope.launch { runCatching { call { it.cancelPlan(p.id) } } } }
    fun removePlanItem(i: Int) = storePlanItems(planItems.filterIndexed { k, _ -> k != i })
    fun clearPlan() { storePlanItems(emptyList()); plan = null; planBatch = null }
    /** Makes every prompt in the list (through Multi: it goes on with the app closed). */
    fun runPlan() = action {
        if (planItems.isEmpty()) return@action
        if (state?.isReady != true) return@action say("Start the GPU session first.")
        val video = planItems.first().result.isVideo
        val b = call { it.startPromptBatch(planItems, if (video) "video" else "image", mode, cxPer, multiLabel) }
        batches = listOf(b) + batches.filter { it.id != b.id }
        planBatch = b.id
        watch(WatchItem("batch", b.id, if (video) "Complex prompts (videos)" else "Complex prompts"))
        say("Making ${planItems.size} prompts: you can close the app, they go to the gallery.")
    }

    fun applyPrompt(r: PromptResult, open: Boolean) {
        if (r.isVideo) {
            val shape = when (r.shape) { "landscape" -> VideoShape.LANDSCAPE; "square" -> VideoShape.SQUARE; else -> VideoShape.PORTRAIT }
            updateVideoDraft(videoDraft.copy(prompt = r.prompt, negative = r.negativePrompt ?: videoDraft.negative,
                model = r.model, loras = r.loras.toMap(), shape = shape, seconds = r.seconds ?: videoDraft.seconds))
            if (open) tab = Tab.VIDEO
        } else {
            val size = when (r.shape) { "landscape" -> SizePreset.LANDSCAPE; "square" -> SizePreset.SQUARE; else -> SizePreset.PORTRAIT }
            updateDraft(draft.copy(prompt = r.prompt, negative = r.negativePrompt, model = r.model,
                loras = r.loras.toMap(), size = size))
            if (open) tab = Tab.CREATE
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
        val imageModels = s.imageModelsIn(mode)
        val model = d.model?.takeIf { it in imageModels } ?: s.model?.takeIf { it in imageModels }
            ?: s.defaultModel?.takeIf { it in imageModels } ?: imageModels.firstOrNull() ?: s.defaultModel
        val arch = s.archOf(model)
        val (w, h) = d.size.size(arch)
        val loras = d.loras.filterKeys { n -> s.lorasFor(model, mode).any { it.name == n } }
        val params = GenParams(
            prompt = d.prompt.trim(), negativePrompt = d.negative, model = model,
            loras = loras.map { it.key to it.value }, width = w, height = h,
            steps = d.steps, cfg = d.cfg, scheduler = d.scheduler, seed = d.seed, count = d.count,
        )
        job = Job("queued", "Sending…", emptyList(), null, null, null)
        viewModelScope.launch {
            try {
                val id = call { it.generate(params) }
                watch(WatchItem("image", id, "Pictures"))
                followImage(id)
            } catch (e: Exception) {
                job = Job("error", "", emptyList(), errorText(e), null, null)
                say(errorText(e))
            }
        }
    }

    private suspend fun followImage(id: String) {
        while (true) {
            val j = patient({ msg -> job = job?.copy(progress = msg) }) { it.job(id) }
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
    }

    private suspend fun followVideo(id: String) {
        while (true) {
            val j = patient({ msg -> videoJob = videoJob?.copy(progress = msg) }) { it.job(id) }
            videoJob = j
            if (j.finished) break
            delay(2_000)
        }
        val j = videoJob!!
        if (j.status == "done") {
            videoResult = j.images.firstOrNull()
            refreshGallery()
        } else {
            say(j.error ?: "The video failed")
        }
    }

    /** After the app was closed: follow the newest unfinished image and video jobs on the server again. */
    private var resumed = false
    private fun resumeJobs() {
        if (resumed || client == null) return
        resumed = true
        viewModelScope.launch {
            val list = runCatching { call { it.jobs() } }.getOrNull() ?: return@launch run { resumed = false }
            list.firstOrNull { it.second == "image" && !it.third.finished }?.let { (id, _, j) ->
                if (job == null) launch { job = j; runCatching { followImage(id) } }
            }
            list.firstOrNull { it.second == "video" && !it.third.finished }?.let { (id, _, j) ->
                if (videoJob == null) launch { videoJob = j; runCatching { followVideo(id) } }
            }
            runCatching { call { it.workflows() } }.getOrNull()?.let { runs -> wfRuns = runs; runs.forEach(::watchWorkflow) }
        }
    }

    // ------------------------------------------------------------ video
    var videoDraft by mutableStateOf(VideoDraft.fromJson(prefs.getString("vdraft", null)))
        private set
    var videoJob by mutableStateOf<Job?>(null)
        private set
    var videoResult by mutableStateOf<String?>(null)
        private set

    fun updateVideoDraft(d: VideoDraft) {
        videoDraft = d
        prefs.edit().putString("vdraft", d.toJson()).apply()
    }

    val makingVideo get() = videoJob != null && videoJob?.finished == false

    fun generateVideo() {
        val s = state ?: return
        val d = videoDraft
        if (d.prompt.isBlank()) return say("Describe the video (or the motion) first.")
        if (!s.isReady) return say("Start the GPU session first.")
        val model = d.model?.takeIf { it in s.videoModelsIn(mode) } ?: s.videoModelsIn(mode).firstOrNull()
            ?: return say("There is no video model on the server.")
        val arch = s.archOf(model)
        val loras = d.loras.filterKeys { n -> s.lorasFor(model, mode).any { it.name == n } }
        val params = GenParams(
            prompt = d.prompt.trim(), negativePrompt = d.negative, model = model,
            loras = loras.map { it.key to it.value }, width = d.shape.width, height = d.shape.height,
            steps = d.steps, cfg = d.cfg, seed = d.seed, image = d.startImage, frames = framesFor(d.seconds), fps = 24,
        )
        videoJob = Job("queued", "Sending…", emptyList(), null, null, null)
        videoResult = null
        viewModelScope.launch {
            try {
                val id = call { it.generate(params) }
                watch(WatchItem("video", id, "Video"))
                followVideo(id)
            } catch (e: Exception) {
                videoJob = Job("error", "", emptyList(), errorText(e), null, null)
                say(errorText(e))
            }
        }
    }

    // ------------------------------------------------------------ Inpaint (viewer)
    /** The picture being inpainted (the Inpaint screen is open), its job and the last error. */
    var inpaintFor by mutableStateOf<String?>(null)
    var inpaintJob by mutableStateOf<Job?>(null)
    var inpaintError by mutableStateOf<String?>(null)

    fun openInpaint(name: String) { inpaintFor = name; inpaintJob = null; inpaintError = null }

    fun inpaint(r: com.aicodeplace.imagegen.core.InpaintRequest) = viewModelScope.launch {
        inpaintError = null
        try {
            val id = call { it.inpaint(r) }
            inpaintJob = Job("queued", "Sending…", emptyList(), null, null, null)
            while (true) {
                delay(1_500)
                val j = patient({ m -> inpaintJob = inpaintJob?.copy(progress = m) }) { it.job(id) }
                inpaintJob = j
                if (j.finished) { if (j.status == "done") refreshGallery(); break }
            }
        } catch (e: Exception) {
            inpaintError = errorText(e); inpaintJob = null
        }
    }

    // ------------------------------------------------------------ Picture tools (viewer)
    /** The open tool (upscale|fix|vary|outpaint|pose) and its picture, its job and the last error. */
    var toolFor by mutableStateOf<Pair<String, String>?>(null)
    var toolJob by mutableStateOf<Job?>(null)
    var toolError by mutableStateOf<String?>(null)

    fun openTool(op: String, name: String) { toolFor = op to name; toolJob = null; toolError = null }

    fun runTool(body: org.json.JSONObject) = viewModelScope.launch {
        toolError = null
        try {
            body.put("mode", mode)
            val id = call { it.edit(body) }
            toolJob = Job("queued", "Sending…", emptyList(), null, null, null)
            while (true) {
                delay(1_500)
                val j = patient({ m -> toolJob = toolJob?.copy(progress = m) }) { it.job(id) }
                toolJob = j
                if (j.finished) { if (j.status == "done") refreshGallery(); break }
            }
        } catch (e: Exception) {
            toolError = errorText(e); toolJob = null
        }
    }

    /** "Animate" in the viewer: use this image as the start of a video. */
    fun animate(name: String) {
        val info = info(name)
        updateVideoDraft(videoDraft.copy(
            startImage = name,
            shape = if (info?.width != null && info.height != null) VideoShape.closest(info.width!!, info.height!!)
            else videoDraft.shape,
        ))
        viewer = null
        tab = Tab.VIDEO
    }

    /** The video file on the phone (downloaded once into the cache), for playing it. */
    suspend fun videoFile(name: String): File {
        val ctx = getApplication<Application>()
        val f = File(ctx.cacheDir, "videos").apply { mkdirs() }.resolve(name)
        if (!f.exists() || f.length() == 0L) {
            val bytes = call { it.downloadImage(name) }
            withContext(Dispatchers.IO) {
                val tmp = File(f.path + ".part")
                tmp.writeBytes(bytes)
                tmp.renameTo(f)
            }
        }
        return f
    }

    fun reuse(info: ImageInfo, sameSeed: Boolean) {
        if (info.isVideo) {
            updateVideoDraft(videoDraft.copy(
                prompt = info.prompt, negative = info.negativePrompt, model = info.model,
                loras = info.loras.toMap(),
                shape = if (info.width != null && info.height != null) VideoShape.closest(info.width!!, info.height!!)
                else videoDraft.shape,
                seconds = info.seconds ?: videoDraft.seconds, steps = info.steps, cfg = info.cfg,
                seed = if (sameSeed) info.seed ?: -1 else -1, startImage = info.startImage,
            ))
            viewer = null
            tab = Tab.VIDEO
            return
        }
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

    /** Favourites seen so far (the server keeps them); drives the hearts on the grid and in the viewer. */
    var favs by mutableStateOf(setOf<String>())
        private set
    fun toggleFav(name: String) = viewModelScope.launch {
        val was = name in favs
        try { call { it.favorite(name, !was) } } catch (e: Exception) { say(errorText(e)); return@launch }
        favs = if (was) favs - name else favs + name
        if (galleryKind == "fav" && was) { gallery = gallery.filter { it.name != name }; galleryTotal = (galleryTotal - 1).coerceAtLeast(0) }
        say(if (was) "Removed from favourites" else "Added to favourites")
    }

    /** Stars seen so far (the server keeps them); 0 = not rated. */
    var ratings by mutableStateOf(mapOf<String, Int>())
        private set
    /** Stars 0-5 on a picture or video (0 clears them). */
    fun rate(name: String, rating: Int) = viewModelScope.launch {
        try { call { it.rateImage(name, rating) } } catch (e: Exception) { say(errorText(e)); return@launch }
        ratings = ratings + (name to rating)
        infoCache[name]?.let { infoCache[name] = it.copy(rating = rating) }
    }
    /** "new": newest first; "best": most stars first. */
    var gallerySort by mutableStateOf(prefs.getString("gallery_sort", "new") ?: "new")
        private set
    fun setGallerySortTo(sort: String) {
        if (sort == gallerySort) return
        gallerySort = sort
        prefs.edit().putString("gallery_sort", sort).apply()
        gallery = emptyList(); galleryTotal = 0
        loadGallery(reset = true)
    }
    /** The album as a zip in Downloads/ImageGen, streamed straight to the file. */
    fun downloadAlbum(id: String, name: String) = action {
        say("Packing the album…")
        val ctx = getApplication<Application>()
        val c = client ?: throw IOException("Not connected")
        val file = (name.replace(Regex("[^\\w .-]+"), "_").trim().ifEmpty { "album" }) + ".zip"
        val bytes = withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ImageGen")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val r = ctx.contentResolver
            val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Could not create the file")
            try {
                val n = r.openOutputStream(uri)!!.use { out -> c.albumZip(id, out) }
                values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                r.update(uri, values, null, null)
                n
            } catch (e: Exception) { r.delete(uri, null, null); throw e }
        }
        say("Saved Downloads/ImageGen/$file (${bytes / 1_048_576} MB)")
    }

    /** Words that must be in the prompt; reloads shortly after typing stops. */
    var galleryQuery by mutableStateOf("")
        private set
    private var queryJob: kotlinx.coroutines.Job? = null
    fun setGalleryQueryTo(q: String) {
        galleryQuery = q
        queryJob?.cancel()
        queryJob = viewModelScope.launch { kotlinx.coroutines.delay(400); gallery = emptyList(); galleryTotal = 0; loadGallery(reset = true) }
    }

    fun refreshGallery() { loadGallery(reset = true); loadAlbums() }

    // -- albums
    // ------------------------------------------------------------ workflow
    var wfDraft by mutableStateOf<com.aicodeplace.imagegen.core.WfDraft?>(null)
        private set
    var wfRuns by mutableStateOf(listOf<com.aicodeplace.imagegen.core.WfRun>())
        private set
    /** The Workflow screen's tab: "build" (the lists) or "tasks" (the runs). Kept between visits. */
    var wfView by mutableStateOf(if (prefs.getString("wf_view", "build") == "tasks") "tasks" else "build")
        private set
    fun openWfView(v: String) { wfView = v; prefs.edit().putString("wf_view", v).apply() }
    private var wfSave: kotlinx.coroutines.Job? = null
    /** A change not yet on the server (it is already in the phone's copy). */
    private var wfPending: com.aicodeplace.imagegen.core.WfDraft? = null

    private fun wfLocal(): com.aicodeplace.imagegen.core.WfDraft? = prefs.getString("wf_draft", null)?.let {
        runCatching { com.aicodeplace.imagegen.core.WfDraft.parse(org.json.JSONObject(it)) }.getOrNull() }

    /** The lists from the server; a change not sent yet wins, and with no server the phone's copy is used. */
    fun loadWorkflow() = viewModelScope.launch {
        val pending = wfPending
        if (pending != null) { wfDraft = pending; flushWorkflow() } else {
            wfDraft = try { call { it.workflowDraft() }.also { d ->
                prefs.edit().putString("wf_draft", d.toJson().toString()).apply() }
            } catch (e: Exception) {
                say("Showing the copy on this phone: ${errorText(e)}")
                wfLocal() ?: com.aicodeplace.imagegen.core.WfDraft()
            }
        }
        refreshWorkflows(); loadAlbums()
    }

    /** Sends a change not yet on the server now (leaving the app); it finishes even if the screen goes. */
    fun flushWorkflow() {
        val d = wfPending ?: return
        val c = client ?: return
        wfSave?.cancel()
        WF_SCOPE.launch {
            runCatching { c.saveWorkflowDraft(d) }.onSuccess { if (wfPending === d) wfPending = null }
        }
    }

    fun refreshWorkflows() = viewModelScope.launch { runCatching { wfRuns = call { it.workflows() }; wfRuns.forEach(::watchWorkflow) } }

    /** A notification when a run ends: followed while it runs, or when it is set to start within 3 hours. */
    private fun watchWorkflow(r: com.aicodeplace.imagegen.core.WfRun) {
        val soon = r.scheduled && (r.at ?: 0.0) - System.currentTimeMillis() / 1000.0 < 3 * 3600
        if (r.running || r.queued || soon) watch(WatchItem("workflow", r.id, "Workflow"))
    }

    var wfSaved by mutableStateOf<List<com.aicodeplace.imagegen.core.WfSaved>?>(null)
        private set
    fun loadSavedWorkflows() = viewModelScope.launch {
        wfSaved = try { call { it.savedWorkflows() } } catch (e: Exception) { say(errorText(e)); emptyList() }
    }
    fun saveWorkflowAs(name: String) = viewModelScope.launch {
        val d = wfDraft ?: return@launch
        try { call { it.saveWorkflow(name.trim(), d) }; say("Saved."); loadSavedWorkflows() } catch (e: Exception) { say(errorText(e)) }
    }
    fun deleteSavedWorkflow(id: String) = viewModelScope.launch {
        try { call { it.deleteSavedWorkflow(id) }; loadSavedWorkflows() } catch (e: Exception) { say(errorText(e)) }
    }

    /** The lists are saved on the server a moment after each change (the web app shows the same). */
    fun updateWorkflow(d: com.aicodeplace.imagegen.core.WfDraft) {
        wfDraft = d
        wfPending = d
        prefs.edit().putString("wf_draft", d.toJson().toString()).apply()  // kept on the phone at once
        wfSave?.cancel()
        wfSave = viewModelScope.launch {
            kotlinx.coroutines.delay(400)
            runCatching { call { it.saveWorkflowDraft(d) } }.onSuccess { if (wfPending === d) wfPending = null }
        }
    }

    /** [at]: start then (seconds since 1970) instead of now. */
    fun runWorkflow(stories: List<String>, images: List<com.aicodeplace.imagegen.core.WfImage>, autoGpu: Boolean, at: Double? = null) = action {
        val d = wfDraft
        val body = org.json.JSONObject().put("stories", org.json.JSONArray(stories))
            .put("images", org.json.JSONArray().apply { images.forEach { put(it.toJson()) } })
            .put("auto_gpu", autoGpu || at != null).put("mode", mode).put("length", storyLength)
            .put("story_cover", d?.storyCover == true).put("story_pictures", d?.storyPictures == true)
            .put("story_model", currentChatModel?.name).put("prompt_model", currentPromptModel?.name)
        if (at != null) body.put("at", at)
        val r = call { it.startWorkflow(body) }
        wfRuns = listOf(r) + wfRuns
        watchWorkflow(r)
        openWfView("tasks")
        say(if (at != null) "Set for ${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date((at * 1000).toLong()))}: the server starts it, you can close the app."
            else if (r.queued) "Added to the queue: it starts by itself when the run before it ends. You get a notification when it ends."
            else "The workflow is running on the server: you can close the app. You get a notification when it ends.")
    }

    fun cancelWorkflow(id: String) = viewModelScope.launch {
        try { call { it.cancelWorkflow(id) } } catch (e: Exception) { say(errorText(e)) }
        refreshWorkflows()
    }

    private fun wfAct(done: String?, f: (com.aicodeplace.imagegen.core.ApiClient) -> Unit) = viewModelScope.launch {
        try { call { f(it) }; done?.let { say(it) } } catch (e: Exception) { say(errorText(e)) }
        refreshWorkflows()
    }
    fun pauseWorkflow(r: com.aicodeplace.imagegen.core.WfRun) =
        wfAct(if (r.running) "It pauses when the set it is on is done." else "Paused.") { it.pauseWorkflow(r.id) }
    fun resumeWorkflow(id: String) = wfAct("Started.") { it.resumeWorkflow(id) }
    fun rerunWorkflow(id: String) = wfAct("Added again as a new run.") { it.rerunWorkflow(id) }
    fun editWorkflowSet(id: String, n: Int, set: com.aicodeplace.imagegen.core.WfImage, done: () -> Unit) =
        wfAct("Set changed.") { it.editWorkflowSet(id, n, set); done() }

    /** A copy of a run that waits (paused) until Start: its sets can be changed or deleted first. */
    fun copyRunToNew(r: com.aicodeplace.imagegen.core.WfRun) =
        wfAct("Copied as a new run: it waits until you press Start. Tap a set to change or delete it.") { it.copyWorkflow(r.id) }
    fun deleteWorkflowSet(id: String, n: Int, done: () -> Unit) = wfAct("Set deleted.") { it.deleteWorkflowSet(id, n); done() }

    // ------------------------------------------------------------ agent
    var agentChat by mutableStateOf<com.aicodeplace.imagegen.core.AgentChat?>(null)
        private set
    var agentChats by mutableStateOf<List<com.aicodeplace.imagegen.core.AgentChat>?>(null)
        private set
    var agentModel by mutableStateOf(prefs.getString("agent_model", "") ?: "")
        private set
    var agentAutoGpu by mutableStateOf(prefs.getBoolean("agent_gpu", true))
        private set
    var agentSending by mutableStateOf(false)
        private set
    fun setAgentModelTo(n: String) { agentModel = n; prefs.edit().putString("agent_model", n).apply() }
    fun setAgentAutoGpuTo(on: Boolean) { agentAutoGpu = on; prefs.edit().putBoolean("agent_gpu", on).apply() }
    /** The model the agent thinks with: the one picked, else the prompt model (it runs beside pictures). */
    val agentBrain: String? get() {
        val l = state?.llms.orEmpty()
        return l.firstOrNull { it.name == agentModel }?.name ?: l.firstOrNull { it.role == "prompt" }?.name ?: l.firstOrNull()?.name
    }
    fun loadAgent() = viewModelScope.launch {
        val id = prefs.getString("agent_chat", null) ?: return@launch
        agentChat = try { call { it.agentChat(id) } } catch (_: Exception) { prefs.edit().remove("agent_chat").apply(); null }
    }
    fun refreshAgent() = viewModelScope.launch {
        val id = agentChat?.id ?: return@launch
        runCatching { agentChat = call { it.agentChat(id) } }
    }
    fun openAgentChat(id: String) { prefs.edit().putString("agent_chat", id).apply(); loadAgent() }
    fun newAgentChat() { agentChat = null; prefs.edit().remove("agent_chat").apply() }
    fun loadAgentChats() = viewModelScope.launch {
        agentChats = null
        agentChats = try { call { it.agentChats() } } catch (e: Exception) { say(errorText(e)); emptyList() }
    }
    fun agentSay(text: String, done: () -> Unit) = viewModelScope.launch {
        if (text.isBlank() || agentSending || agentChat?.thinking == true) return@launch
        agentSending = true
        try {
            val c = call { it.agentSay(agentChat?.id, text.trim(), agentBrain, mode, agentAutoGpu, storyLength) }
            agentChat = c
            prefs.edit().putString("agent_chat", c.id).apply()
            watch(WatchItem("agent", c.id, "Agent"))
            done()
        } catch (e: Exception) { say(errorText(e)) } finally { agentSending = false }
    }
    fun agentCancel() = viewModelScope.launch {
        val id = agentChat?.id ?: return@launch
        try { call { it.agentCancel(id) } } catch (e: Exception) { say(errorText(e)) }
    }
    fun agentDelete(id: String) = viewModelScope.launch {
        try {
            call { it.agentDelete(id) }
            agentChats = agentChats?.filter { it.id != id }
            if (agentChat?.id == id) newAgentChat()
        } catch (e: Exception) { say(errorText(e)) }
    }

    var albums by mutableStateOf(listOf<Album>())
        private set
    /** "" = everything, "none" = not in any album, else an album's id. */
    var galleryAlbum by mutableStateOf(prefs.getString("gallery_album", "") ?: "")
        private set
    /** null: no sort shown; "busy" while sorting; else the result (album -> added, checked) or an error. */
    var autoSort by mutableStateOf<Any?>(null)
    fun sortIntoAlbums(days: Int = 2) = viewModelScope.launch {
        autoSort = "busy"
        autoSort = try { call { it.autoAlbums(days) }.also { loadAlbums(); refreshGallery() } } catch (e: Exception) { e.message ?: "Sorting failed" }
    }
    fun loadAlbums() = viewModelScope.launch { try { albums = call { it.albums() } } catch (_: Exception) {} }
    fun setGalleryAlbumTo(id: String) {
        if (id == galleryAlbum) return
        galleryAlbum = id
        prefs.edit().putString("gallery_album", id).apply()
        gallery = emptyList(); galleryTotal = 0
        loadGallery(reset = true)
    }
    /** A new album with these items in it (may be none); shows it when open is set. */
    fun createAlbum(name: String, items: List<String> = emptyList(), open: Boolean = false) = action {
        val a = call { it.createAlbum(name, items) }
        loadAlbums()
        say(if (items.isEmpty()) "Album \"${a.name}\" made" else "Album \"${a.name}\" made with ${a.count} item${if (a.count == 1) "" else "s"}")
        if (open) setGalleryAlbumTo(a.id)
    }
    fun renameAlbum(id: String, name: String) = action { call { it.renameAlbum(id, name) }; loadAlbums(); say("Album renamed") }
    /** Deletes only the album: its pictures stay in the gallery. */
    fun deleteAlbum(id: String) = action {
        call { it.deleteAlbum(id) }
        if (galleryAlbum == id) setGalleryAlbumTo("")
        loadAlbums(); say("Album deleted; its pictures are still in the gallery")
    }
    fun addToAlbum(id: String, names: List<String>) = action {
        val a = call { it.albumItems(id, names) }
        loadAlbums(); say("Added to \"${a.name}\"")
        if (galleryAlbum == "none") dropFromGrid(names)
    }
    fun removeFromAlbum(id: String, names: List<String>) = action {
        val a = call { it.albumItems(id, emptyList(), names) }
        loadAlbums(); say("Removed from \"${a.name}\"")
        if (galleryAlbum == id) dropFromGrid(names)
    }
    private fun dropFromGrid(names: List<String>) {
        val gone = names.toSet()
        gallery = gallery.filter { it.name !in gone }
        galleryTotal = (galleryTotal - gone.size).coerceAtLeast(0)
    }

    /** All, only photos ("image") or only videos ("video"). */
    var galleryKind by mutableStateOf(prefs.getString("gallery_kind", "all") ?: "all")
        private set
    fun setGalleryKindTo(kind: String) {
        if (kind == galleryKind) return
        galleryKind = kind
        prefs.edit().putString("gallery_kind", kind).apply()
        gallery = emptyList(); galleryTotal = 0
        loadGallery(reset = true)
    }
    fun loadMoreGallery() { if (!galleryLoading && gallery.size < galleryTotal) loadGallery(reset = false) }

    private fun loadGallery(reset: Boolean) {
        if (client == null) return
        galleryLoading = true
        viewModelScope.launch {
            try {
                val kind = galleryKind
                val q = galleryQuery
                val album = galleryAlbum
                val sort = gallerySort
                val page = try { call { it.images(if (reset) 0 else gallery.size, 60, kind, q, album, sort) } } catch (e: Exception) {
                    if (album.isNotEmpty() && errorText(e).contains("no such album", ignoreCase = true)) {
                        galleryLoading = false; setGalleryAlbumTo(""); return@launch
                    }
                    throw e
                }
                if (kind != galleryKind || q != galleryQuery || album != galleryAlbum || sort != gallerySort) return@launch  // the filter changed meanwhile
                favs = favs + page.images.filter { it.fav }.map { it.name } - page.images.filter { !it.fav }.map { it.name }.toSet()
                page.images.forEach { infoCache[it.name] = it }
                ratings = ratings + page.images.associate { it.name to it.rating }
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
        if (videoResult == name) videoResult = null
        if (videoDraft.startImage == name) updateVideoDraft(videoDraft.copy(startImage = null))
        viewer = viewer?.let { (names, i) ->
            val left = names - name
            if (left.isEmpty()) null else left to i.coerceAtMost(left.size - 1)
        }
        say("Deleted")
    }

    /** Several gallery items at once (the grid's Select mode). */
    fun deleteImages(names: List<String>) = action {
        val (deleted, failed) = call { it.deleteImages(names) }
        val gone = deleted.toSet()
        gallery = gallery.filter { it.name !in gone }
        galleryTotal = (galleryTotal - gone.size).coerceAtLeast(0)
        results = results.filter { it !in gone }
        if (videoResult in gone) videoResult = null
        if (videoDraft.startImage in gone) updateVideoDraft(videoDraft.copy(startImage = null))
        say(if (failed.isEmpty()) "Deleted ${deleted.size}" else "Deleted ${deleted.size}; ${failed.size} could not be deleted")
    }

    fun saveToPhone(name: String) = action {
        val video = isVideoName(name)
        val bytes = if (video) withContext(Dispatchers.IO) { videoFile(name).readBytes() }
        else call { it.downloadImage(name) }
        val ctx = getApplication<Application>()
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH,
                    (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/ImageGen")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val r = ctx.contentResolver
            val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val uri = r.insert(collection, values) ?: throw IOException("Could not create the file")
            r.openOutputStream(uri)!!.use { it.write(bytes) }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            r.update(uri, values, null, null)
        }
        say(if (video) "Saved to Movies/ImageGen" else "Saved to Pictures/ImageGen")
    }

    fun share(name: String) = action {
        val video = isVideoName(name)
        val bytes = if (video) withContext(Dispatchers.IO) { videoFile(name).readBytes() }
        else call { it.downloadImage(name) }
        val ctx = getApplication<Application>()
        val file = withContext(Dispatchers.IO) {
            File(ctx.cacheDir, "shared").apply { mkdirs() }.resolve(name).also { it.writeBytes(bytes) }
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType(if (video) "video/mp4" else "image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, if (isVideoName(name)) "Share video" else "Share image").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

package com.aicodeplace.files

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aicodeplace.files.core.FoundHost
import com.aicodeplace.files.core.NetworkScanner
import com.aicodeplace.files.core.Paths
import com.aicodeplace.files.core.SizeInfo
import com.aicodeplace.files.core.Transfer
import com.aicodeplace.files.core.TransferCancelled
import com.aicodeplace.files.core.TransferProgress
import com.aicodeplace.files.core.Vfs
import com.aicodeplace.files.core.VfsEntry
import com.aicodeplace.files.core.Zip
import com.aicodeplace.files.core.deleteAll
import com.aicodeplace.files.core.folderSize
import com.aicodeplace.files.core.uniqueName
import com.aicodeplace.files.data.Bookmark
import com.aicodeplace.files.data.Place
import com.aicodeplace.files.data.Prefs
import com.aicodeplace.files.data.ServerConfig
import com.aicodeplace.files.data.ServerStore
import com.aicodeplace.files.data.Storage
import com.aicodeplace.files.ops.Operations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/** Files waiting to be pasted. */
data class Clip(val place: Place, val entries: List<VfsEntry>, val move: Boolean)

data class ScanState(
    val network: String,
    val found: List<FoundHost> = emptyList(),
    val done: Int = 0,
    val total: Int = 0,
    val running: Boolean = true,
)

/**
 * Open file systems, shared app-wide: the background queue keeps using them after the screen that
 * started an operation is gone.
 */
object VfsPool {
    private val open = HashMap<String, Vfs>()

    @Synchronized
    fun get(place: Place): Vfs = open.getOrPut(place.id) { Storage.openVfs(place) }

    @Synchronized
    fun close(id: String) { open.remove(id)?.close() }
}

class FilesViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ServerStore(app)
    val prefs = Prefs(app)

    private val _servers = MutableStateFlow(store.load())
    val servers: StateFlow<List<ServerConfig>> = _servers

    private val _bookmarks = MutableStateFlow(prefs.bookmarks())
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks

    /** Changes whenever files change (direct edits here or a finished queued operation), so folders reload. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = combine(_version, Operations.changes) { a, b -> a + b }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    private val _clip = MutableStateFlow<Clip?>(null)
    val clip: StateFlow<Clip?> = _clip

    private val _scan = MutableStateFlow<ScanState?>(null)
    val scan: StateFlow<ScanState?> = _scan
    private var scanCancel = AtomicBoolean(false)

    private val context get() = getApplication<Application>()

    // ---------- places & file systems ----------

    fun places(): List<Place> = Storage.volumes(context) + _servers.value.map { Place.Server(it) }
    fun place(id: String): Place? = places().firstOrNull { it.id == id }
    fun vfs(place: Place): Vfs = VfsPool.get(place)

    suspend fun list(place: Place, path: String): Result<List<VfsEntry>> = withContext(Dispatchers.IO) {
        runCatching { vfs(place).list(path) }
    }

    // ---------- servers ----------

    fun saveServer(s: ServerConfig) {
        val list = _servers.value.filter { it.id != s.id } + s
        _servers.value = list
        store.save(list)
        VfsPool.close("srv:" + s.id) // reconnect with the new settings
    }

    fun deleteServer(s: ServerConfig) {
        _servers.value = _servers.value.filter { it.id != s.id }
        store.save(_servers.value)
        VfsPool.close("srv:" + s.id)
        setBookmarks(_bookmarks.value.filter { it.placeId != "srv:" + s.id })
    }

    /** Connects and lists the top level; returns null on success or the error text. */
    suspend fun testServer(s: ServerConfig): String? = withContext(Dispatchers.IO) {
        try {
            Storage.openVfs(Place.Server(s)).use { it.list("/") }
            null
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
    }

    // ---------- bookmarks ----------

    fun isBookmarked(place: Place, path: String) = _bookmarks.value.any { it.placeId == place.id && it.path == path }

    fun toggleBookmark(place: Place, path: String, label: String) {
        setBookmarks(
            if (isBookmarked(place, path)) _bookmarks.value.filterNot { it.placeId == place.id && it.path == path }
            else _bookmarks.value + Bookmark(place.id, path, label),
        )
    }

    fun removeBookmark(b: Bookmark) = setBookmarks(_bookmarks.value - b)

    private fun setBookmarks(list: List<Bookmark>) { _bookmarks.value = list; prefs.saveBookmarks(list) }

    // ---------- file operations (queued, run in the background service) ----------

    fun setClip(c: Clip?) { _clip.value = c }

    fun paste(destPlace: Place, destDir: String) {
        val c = _clip.value ?: return
        if (c.move) _clip.value = null
        val src = vfs(c.place); val dest = vfs(destPlace)
        val what = if (c.entries.size == 1) "“${c.entries[0].name}”" else "${c.entries.size} items"
        Operations.enqueue(context, (if (c.move) "Moving " else "Copying ") + what) { cancelled, report ->
            Transfer(src, c.entries, dest, destDir, c.move, report, cancelled).run()
        }
    }

    fun delete(place: Place, entries: List<VfsEntry>) {
        val v = vfs(place)
        Operations.enqueue(context, "Deleting " + if (entries.size == 1) "“${entries[0].name}”" else "${entries.size} items") { cancelled, report ->
            deleteAll(v, entries, report, cancelled)
        }
    }

    fun compress(place: Place, entries: List<VfsEntry>, dir: String, zipName: String) {
        val v = vfs(place)
        Operations.enqueue(context, "Compressing to $zipName") { cancelled, report ->
            val existing = v.list(dir).map { it.name }.toSet()
            Zip.compress(v, entries, v, Paths.join(dir, uniqueName(zipName) { it in existing }), report, cancelled)
        }
    }

    /** Extracts into a new folder named after the ZIP (with " (1)" if that exists). */
    fun extract(place: Place, zip: VfsEntry, dir: String) {
        val v = vfs(place)
        Operations.enqueue(context, "Extracting “${zip.name}”") { cancelled, report ->
            val existing = v.list(dir).map { it.name }.toSet()
            val folder = uniqueName(zip.name.removeSuffix(".zip").removeSuffix(".ZIP")) { it in existing }
            Zip.extract(v, zip, v, Paths.join(dir, folder), report, cancelled)
        }
    }

    suspend fun mkdir(place: Place, dir: String, name: String): String? = fsCall { vfs(place).mkdir(Paths.join(dir, name)) }

    suspend fun rename(place: Place, e: VfsEntry, newName: String): String? =
        fsCall { vfs(place).rename(e.path, Paths.join(Paths.parent(e.path), newName)) }

    private suspend fun fsCall(block: () -> Unit): String? = withContext(Dispatchers.IO) {
        try {
            block(); _version.value++; null
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
    }

    suspend fun size(place: Place, entries: List<VfsEntry>, onProgress: (SizeInfo) -> Unit): SizeInfo? = withContext(Dispatchers.IO) {
        try { folderSize(vfs(place), entries, onProgress) } catch (_: Exception) { null }
    }

    /** Copies network files into the app cache (for opening in another app or sharing), queued with progress. */
    fun download(place: Place, entries: List<VfsEntry>, onReady: (List<File>) -> Unit) {
        val v = vfs(place)
        val dir = File(context.cacheDir, "open").apply { mkdirs() }
        val files = entries.filter { !it.isDir }.map { File(dir, it.name) to it }
        if (files.all { (f, e) -> f.exists() && f.length() == e.size && f.lastModified() >= e.modified }) { onReady(files.map { it.first }); return }
        val total = files.sumOf { it.second.size }
        Operations.enqueue(context, "Downloading " + if (files.size == 1) "“${files[0].second.name}”" else "${files.size} files", onDone = { onReady(files.map { it.first }) }) { cancelled, report ->
            var done = 0L; var n = 0; var last = 0L
            val buf = ByteArray(256 * 1024)
            for ((out, e) in files) {
                v.openRead(e.path).use { input ->
                    FileOutputStream(out).use { output ->
                        while (true) {
                            if (cancelled()) { out.delete(); throw TransferCancelled() }
                            val r = input.read(buf)
                            if (r < 0) break
                            output.write(buf, 0, r)
                            done += r
                            if (System.nanoTime() - last > 100_000_000) { last = System.nanoTime(); report(TransferProgress(n, files.size, done, total, e.name)) }
                        }
                    }
                }
                n++
            }
            report(TransferProgress(n, files.size, done, total, ""))
        }
    }

    // ---------- network scan ----------

    fun startScan() {
        val net = Storage.currentNetwork(context)
        if (net == null) {
            _scan.value = ScanState("No Wi-Fi or Ethernet network", running = false)
            return
        }
        scanCancel.set(true)
        val cancel = AtomicBoolean(false)
        scanCancel = cancel
        val hosts = NetworkScanner.hostsOf(net.first, net.second)
        _scan.value = ScanState("${net.first}/${net.second}", total = hosts.size)
        viewModelScope.launch(Dispatchers.IO) {
            NetworkScanner.scan(
                hosts,
                onFound = { h -> synchronized(this) { _scan.value = _scan.value?.let { s -> s.copy(found = (s.found + h).sortedBy { ipSortKey(it.ip) }) } } },
                onProgress = { d, t -> synchronized(this) { _scan.value = _scan.value?.copy(done = d, total = t) } },
                isCancelled = cancel::get,
            )
            _scan.value = _scan.value?.copy(running = false)
        }
    }

    fun stopScan() { scanCancel.set(true); _scan.value = _scan.value?.copy(running = false) }

    private fun ipSortKey(ip: String) = ip.split('.').fold(0L) { a, p -> a * 256 + (p.toLongOrNull() ?: 0) }
}

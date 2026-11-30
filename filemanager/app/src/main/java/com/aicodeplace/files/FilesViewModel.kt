package com.aicodeplace.files

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aicodeplace.files.core.FoundHost
import com.aicodeplace.files.core.NetworkScanner
import com.aicodeplace.files.core.Paths
import com.aicodeplace.files.core.Transfer
import com.aicodeplace.files.core.TransferCancelled
import com.aicodeplace.files.core.TransferProgress
import com.aicodeplace.files.core.Vfs
import com.aicodeplace.files.core.VfsEntry
import com.aicodeplace.files.core.deleteAll
import com.aicodeplace.files.data.Place
import com.aicodeplace.files.data.ServerConfig
import com.aicodeplace.files.data.ServerStore
import com.aicodeplace.files.data.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/** Files waiting to be pasted. */
data class Clip(val place: Place, val entries: List<VfsEntry>, val move: Boolean)

/** A running or finished background operation (copy, move, delete, download). */
data class OpState(
    val title: String,
    val progress: TransferProgress? = null,
    val finished: Boolean = false,
    val error: String? = null,
)

data class ScanState(
    val network: String,
    val found: List<FoundHost> = emptyList(),
    val done: Int = 0,
    val total: Int = 0,
    val running: Boolean = true,
)

class FilesViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ServerStore(app)

    private val _servers = MutableStateFlow(store.load())
    val servers: StateFlow<List<ServerConfig>> = _servers

    /** Bumped after anything that changes files, so open folders reload. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private val _clip = MutableStateFlow<Clip?>(null)
    val clip: StateFlow<Clip?> = _clip

    private val _op = MutableStateFlow<OpState?>(null)
    val op: StateFlow<OpState?> = _op
    private var opCancel = AtomicBoolean(false)
    private var opJob: Job? = null

    private val _scan = MutableStateFlow<ScanState?>(null)
    val scan: StateFlow<ScanState?> = _scan
    private var scanCancel = AtomicBoolean(false)

    // ---------- places & file systems ----------

    fun places(): List<Place> = Storage.volumes(getApplication()) + _servers.value.map { Place.Server(it) }

    fun place(id: String): Place? = places().firstOrNull { it.id == id }

    private val open = HashMap<String, Vfs>()

    @Synchronized
    fun vfs(place: Place): Vfs = open.getOrPut(place.id) { Storage.openVfs(place) }

    @Synchronized
    private fun closeVfs(id: String) { open.remove(id)?.close() }

    suspend fun list(place: Place, path: String): Result<List<VfsEntry>> = withContext(Dispatchers.IO) {
        runCatching { vfs(place).list(path) }
    }

    // ---------- servers ----------

    fun saveServer(s: ServerConfig) {
        val list = _servers.value.filter { it.id != s.id } + s
        _servers.value = list
        store.save(list)
        closeVfs("srv:" + s.id) // reconnect with new settings
    }

    fun deleteServer(s: ServerConfig) {
        _servers.value = _servers.value.filter { it.id != s.id }
        store.save(_servers.value)
        closeVfs("srv:" + s.id)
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

    // ---------- file operations ----------

    fun setClip(c: Clip?) { _clip.value = c }

    fun paste(destPlace: Place, destDir: String) {
        val c = _clip.value ?: return
        if (c.move) _clip.value = null
        runOp(if (c.move) "Moving" else "Copying") { cancel, report ->
            Transfer(vfs(c.place), c.entries, vfs(destPlace), destDir, c.move, report, cancel::get).run()
        }
    }

    fun delete(place: Place, entries: List<VfsEntry>) = runOp("Deleting") { cancel, report ->
        deleteAll(vfs(place), entries, report, cancel::get)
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

    /**
     * Copies a network file into the app cache (for "open with another app" / sharing), with progress.
     * Calls [onReady] on the main thread with the local file.
     */
    fun download(place: Place, e: VfsEntry, onReady: (File) -> Unit) {
        val dir = File(getApplication<Application>().cacheDir, "open").apply { mkdirs() }
        val out = File(dir, e.name)
        if (out.exists() && out.length() == e.size && out.lastModified() >= e.modified) { onReady(out); return }
        runOp("Downloading", onDone = { onReady(out) }) { cancel, report ->
            var done = 0L
            vfs(place).openRead(e.path).use { input ->
                FileOutputStream(out).use { output ->
                    val buf = ByteArray(256 * 1024)
                    var last = 0L
                    while (true) {
                        if (cancel.get()) { out.delete(); throw TransferCancelled() }
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (System.nanoTime() - last > 100_000_000) {
                            last = System.nanoTime()
                            report(TransferProgress(0, 1, done, e.size, e.name))
                        }
                    }
                }
            }
            report(TransferProgress(1, 1, done, e.size, e.name))
        }
    }

    private fun runOp(
        title: String,
        onDone: (() -> Unit)? = null,
        work: (cancel: AtomicBoolean, report: (TransferProgress) -> Unit) -> Unit,
    ) {
        if (_op.value?.finished == false) return // one at a time
        val cancel = AtomicBoolean(false)
        opCancel = cancel
        _op.value = OpState(title)
        opJob = viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    work(cancel) { p -> _op.value = OpState(title, p) }
                    null
                } catch (_: TransferCancelled) {
                    "Cancelled"
                } catch (_: InterruptedException) {
                    "Cancelled"
                } catch (e: Exception) {
                    e.message ?: e.javaClass.simpleName
                }
            }
            _op.value = _op.value?.copy(finished = true, error = error) ?: OpState(title, finished = true, error = error)
            _version.value++
            if (error == null) onDone?.invoke()
        }
    }

    fun cancelOp() = opCancel.set(true)
    fun dismissOp() { if (_op.value?.finished == true) _op.value = null }

    // ---------- network scan ----------

    fun startScan() {
        val net = Storage.currentNetwork(getApplication())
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

    override fun onCleared() {
        synchronized(this) { open.values.forEach { it.close() }; open.clear() }
    }
}

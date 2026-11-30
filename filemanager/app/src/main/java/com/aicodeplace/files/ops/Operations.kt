package com.aicodeplace.files.ops

import android.content.Context
import com.aicodeplace.files.core.TransferCancelled
import com.aicodeplace.files.core.TransferProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class OpStatus { Waiting, Running, Done, Failed, Cancelled }

/** One queued or running operation (copy, move, delete, zip, extract, download). */
data class Op(
    val id: Int,
    val title: String,
    val status: OpStatus = OpStatus.Waiting,
    val progress: TransferProgress? = null,
    val error: String? = null,
) {
    val active get() = status == OpStatus.Waiting || status == OpStatus.Running
}

/**
 * App-wide queue of file operations. Lives outside any screen, so work continues when you leave
 * the app; [TransferService] keeps the process alive and shows a notification while anything runs.
 * Operations run one at a time in the order they were added (like the queue in desktop file managers).
 */
@OptIn(ExperimentalCoroutinesApi::class)
object Operations {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val runner = Dispatchers.IO.limitedParallelism(1)
    private val mutex = Mutex()
    private val ids = AtomicInteger(0)
    private val cancels = HashMap<Int, AtomicBoolean>()

    private val _ops = MutableStateFlow<List<Op>>(emptyList())
    val ops: StateFlow<List<Op>> = _ops

    /** Bumped after every finished operation, so open folders reload. */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes

    fun enqueue(
        context: Context,
        title: String,
        onDone: (() -> Unit)? = null,
        work: (isCancelled: () -> Boolean, report: (TransferProgress) -> Unit) -> Unit,
    ): Int {
        val id = ids.incrementAndGet()
        val cancel = AtomicBoolean(false)
        synchronized(cancels) { cancels[id] = cancel }
        update(id) { Op(id, title) }
        TransferService.start(context.applicationContext)
        scope.launch {
            val result = withContext(runner) {
                mutex.withLock {
                    if (cancel.get()) return@withLock OpStatus.Cancelled to null
                    update(id) { it?.copy(status = OpStatus.Running) }
                    try {
                        work(cancel::get) { p -> update(id) { it?.copy(progress = p) } }
                        OpStatus.Done to null
                    } catch (_: TransferCancelled) {
                        OpStatus.Cancelled to null
                    } catch (_: InterruptedException) {
                        OpStatus.Cancelled to null
                    } catch (e: Exception) {
                        OpStatus.Failed to (e.message ?: e.javaClass.simpleName)
                    }
                }
            }
            synchronized(cancels) { cancels.remove(id) }
            update(id) { it?.copy(status = result.first, error = result.second) }
            _changes.value++
            if (result.first == OpStatus.Done) onDone?.invoke()
        }
        return id
    }

    fun cancel(id: Int) { synchronized(cancels) { cancels[id]?.set(true) } }
    fun cancelAll() { synchronized(cancels) { cancels.values.forEach { it.set(true) } } }

    /** Removes finished operations from the list (the card / notification hides them). */
    fun clearFinished() { _ops.value = _ops.value.filter { it.active } }
    fun dismiss(id: Int) { _ops.value = _ops.value.filter { it.id != id || it.active } }

    fun hasActive() = _ops.value.any { it.active }

    private fun update(id: Int, f: (Op?) -> Op?) {
        synchronized(this) {
            val list = _ops.value
            val i = list.indexOfFirst { it.id == id }
            val next = f(if (i >= 0) list[i] else null)
            _ops.value = when {
                next == null -> list.filter { it.id != id }
                i >= 0 -> list.toMutableList().also { it[i] = next }
                else -> list + next
            }
        }
    }

    private var lastNotified = 0

    /** Finished operations not yet reported in a "finished" notification (each is reported once). */
    @Synchronized
    fun takeFinishedForNotification(): List<Op> {
        val list = _ops.value.filter { !it.active && it.id > lastNotified }
        list.maxOfOrNull { it.id }?.let { lastNotified = it }
        return list
    }
}

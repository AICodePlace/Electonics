package com.aicodeplace.gallery.data

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Delete and rename through MediaStore, following each Android version's rules:
 *  - Android 11+: one system confirmation dialog for the whole batch (createDeleteRequest / createWriteRequest).
 *  - Android 10: per-file confirmation via RecoverableSecurityException.
 *  - Android 9 and older: direct, using the storage write permission.
 * The gallery's ContentObserver reloads the list after any change.
 */
class MediaEditor(
    private val context: Context,
    private val askUser: suspend (IntentSender) -> Boolean,
) {
    private val resolver get() = context.contentResolver

    /** Returns true if the files were deleted (false if the user cancelled or it failed). */
    suspend fun delete(items: List<MediaItem>): Boolean {
        if (items.isEmpty()) return true
        if (Build.VERSION.SDK_INT >= 30) {
            val req = MediaStore.createDeleteRequest(resolver, items.map { it.uri })
            return askUser(req.intentSender)
        }
        var all = true
        for (item in items) {
            all = withPermissionRetry { resolver.delete(item.uri, null, null) >= 0 } && all
        }
        return all
    }

    /** Renames one file, keeping its folder. [newName] should include the extension. */
    suspend fun rename(item: MediaItem, newName: String): Boolean = renameAll(listOf(item to newName))

    suspend fun renameAll(pairs: List<Pair<MediaItem, String>>): Boolean {
        val todo = pairs.filter { (item, name) -> name.isNotBlank() && name != item.name }
        if (todo.isEmpty()) return true
        if (Build.VERSION.SDK_INT >= 30) {
            val req = MediaStore.createWriteRequest(resolver, todo.map { it.first.uri })
            if (!askUser(req.intentSender)) return false
        }
        var all = true
        for ((item, name) in todo) {
            all = withPermissionRetry { renameOne(item, name) } && all
        }
        return all
    }

    private suspend fun renameOne(item: MediaItem, newName: String): Boolean = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= 29) {
            // MediaProvider moves the underlying file when DISPLAY_NAME changes.
            val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
            resolver.update(item.uri, values, null, null) > 0
        } else {
            val src = File(item.path)
            val dst = File(src.parentFile, newName)
            if (dst.exists() || !src.renameTo(dst)) return@withContext false
            @Suppress("DEPRECATION")
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DATA, dst.absolutePath)
                put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
            }
            resolver.update(item.uri, values, null, null)
            MediaScannerConnection.scanFile(context, arrayOf(src.absolutePath, dst.absolutePath), null, null)
            true
        }
    }

    /** Android 10 asks per file: catch the exception, show its dialog, then try once more. */
    private suspend fun withPermissionRetry(op: suspend () -> Boolean): Boolean = try {
        withContext(Dispatchers.IO) { op() }
    } catch (e: SecurityException) {
        if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException &&
            askUser(e.userAction.actionIntent.intentSender)
        ) {
            try { withContext(Dispatchers.IO) { op() } } catch (_: Exception) { false }
        } else {
            false
        }
    } catch (_: Exception) {
        false
    }
}

@Composable
fun rememberMediaEditor(): MediaEditor {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<CompletableDeferred<Boolean>>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        pending[0]?.complete(it.resultCode == Activity.RESULT_OK)
        pending[0] = null
    }
    return remember(context) {
        MediaEditor(context) { sender ->
            val d = CompletableDeferred<Boolean>()
            pending[0]?.complete(false)
            pending[0] = d
            launcher.launch(IntentSenderRequest.Builder(sender).build())
            d.await()
        }
    }
}

/** "IMG_1.jpg" → "dupli-IMG_1.jpg", "dupli2-IMG_1.jpg", … for the n-th extra copy (n starts at 1). */
fun dupliName(name: String, n: Int): String = (if (n <= 1) "dupli-" else "dupli$n-") + name

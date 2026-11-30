package com.aicodeplace.boards.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.aicodeplace.boards.core.Board
import com.aicodeplace.boards.core.BoardCsv
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.max

/**
 * The database on the phone: `boards.csv` plus `photos/<id>.jpg` in the app's private storage —
 * the same layout as the website's `docs/data/`, so an exported ZIP can be dropped straight into the repo.
 */
class BoardStore(private val context: Context) {
    val dir = File(context.filesDir, "db").apply { mkdirs() }
    private val csv = File(dir, "boards.csv")
    val photos = File(dir, "photos").apply { mkdirs() }

    fun load(): List<Board> = if (csv.exists()) BoardCsv.read(csv.readText()) else emptyList()

    fun save(boards: List<Board>) {
        val tmp = File(dir, "boards.csv.tmp")
        tmp.writeText(BoardCsv.write(boards.sortedBy { it.name.lowercase() }))
        tmp.renameTo(csv) // atomic replace: never a half-written database
    }

    /** Local file for a board's photo, if there is one. */
    fun photoFile(b: Board): File? {
        val p = b.photo
        if (p.isBlank() || p.startsWith("http")) return null
        return File(dir, p).takeIf { it.exists() }
    }

    /** Stores a photo for [id] as a JPEG of at most 1600 px; returns the CSV value ("photos/<id>.jpg"). */
    fun savePhoto(id: String, jpeg: ByteArray): String {
        File(photos, "$id.jpg").writeBytes(jpeg)
        return "photos/$id.jpg"
    }

    fun renamePhoto(oldId: String, newId: String): String? {
        val f = File(photos, "$oldId.jpg")
        if (!f.exists() || oldId == newId) return null
        f.renameTo(File(photos, "$newId.jpg"))
        return "photos/$newId.jpg"
    }

    fun deletePhoto(id: String) { File(photos, "$id.jpg").delete() }

    /** ZIP with boards.csv + photos/, ready to share, back up or copy into the repo's docs/data/. */
    fun exportZip(): File {
        val out = File(context.cacheDir, "boards-database.zip")
        ZipOutputStream(FileOutputStream(out)).use { z ->
            z.putNextEntry(ZipEntry("boards.csv")); z.write(BoardCsv.write(load()).toByteArray()); z.closeEntry()
            photos.listFiles()?.forEach { f ->
                z.putNextEntry(ZipEntry("photos/" + f.name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
        }
        return out
    }

    /** Imports a CSV or a ZIP exported by this app (or the repo's docs/data folder zipped). */
    fun importFile(uri: Uri): List<Board> {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return emptyList()
        if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            var boards = emptyList<Board>()
            ZipInputStream(bytes.inputStream()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val name = e.name.replace('\\', '/').substringAfterLast("data/")
                    when {
                        name.endsWith("boards.csv") -> boards = BoardCsv.read(z.readBytes().decodeToString())
                        name.startsWith("photos/") && !e.isDirectory && !name.contains("..") ->
                            File(photos, name.removePrefix("photos/").substringAfterLast('/')).writeBytes(z.readBytes())
                    }
                }
            }
            return boards
        }
        return BoardCsv.read(bytes.decodeToString())
    }

    /** Downloads the website's database and the photos it references. */
    fun importFromWeb(csvUrl: String, onProgress: (String) -> Unit): List<Board> {
        val boards = BoardCsv.read(String(fetch(csvUrl)))
        boards.forEachIndexed { i, b ->
            val p = b.photo
            if (p.isNotBlank() && !p.startsWith("http")) {
                onProgress("Photo ${i + 1} of ${boards.size}")
                try { File(dir, p).also { it.parentFile?.mkdirs() }.writeBytes(fetch(URL(URL(csvUrl), p).toString())) } catch (_: Exception) {}
            }
        }
        return boards
    }

    private fun fetch(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode} for $url")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    companion object {
        const val WEBSITE_CSV = "https://aicodeplace.github.io/electonics/data/boards.csv"

        /** Reads any image (camera, gallery), fixes rotation, scales to [maxPx] and encodes as JPEG. */
        fun toJpeg(context: Context, uri: Uri, maxPx: Int = 1600): ByteArray {
            val bmp: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                    val s = minOf(1f, maxPx.toFloat() / max(info.size.width, info.size.height))
                    if (s < 1f) d.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                var s = 1
                while (max(o.outWidth, o.outHeight) / (s * 2) >= maxPx) s *= 2
                context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }!!
            }
            return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
        }
    }
}

enum class Provider { Claude, Gemini, Manual }

/** AI settings. API keys are encrypted with a key that never leaves the Android Keystore. */
class AiSettings(context: Context) {
    private val p = context.getSharedPreferences("ai", Context.MODE_PRIVATE)

    var provider: Provider
        get() = runCatching { Provider.valueOf(p.getString("provider", Provider.Manual.name)!!) }.getOrDefault(Provider.Manual)
        set(v) = p.edit().putString("provider", v.name).apply()
    var claudeModel: String
        get() = p.getString("claudeModel", null) ?: com.aicodeplace.boards.core.ClaudeIdentifier.DEFAULT_MODEL
        set(v) = p.edit().putString("claudeModel", v).apply()
    var geminiModel: String
        get() = p.getString("geminiModel", null) ?: com.aicodeplace.boards.core.GeminiIdentifier.DEFAULT_MODEL
        set(v) = p.edit().putString("geminiModel", v).apply()
    var claudeKey: String
        get() = secret("claudeKey")
        set(v) = setSecret("claudeKey", v)
    var geminiKey: String
        get() = secret("geminiKey")
        set(v) = setSecret("geminiKey", v)

    private fun secret(k: String) = p.getString(k, null)?.let { runCatching { decrypt(it) }.getOrNull() } ?: ""
    private fun setSecret(k: String, v: String) = p.edit().putString(k, if (v.isEmpty()) null else encrypt(v)).apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
        }.generateKey()
    }

    private fun encrypt(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(s: String): String {
        val all = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12)) }
        return String(c.doFinal(all, 12, all.size - 12))
    }

    companion object { private const val ALIAS = "boards-ai-keys" }
}

package com.aicodeplace.earthview.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.aicodeplace.earthview.core.Place
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keys, the chosen place, recent places and map choices.
 * Keys are encrypted with a key that never leaves the Android Keystore.
 */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("earthview", Context.MODE_PRIVATE)

    var nasaKey: String
        get() = secret("nasa_key")
        set(v) = setSecret("nasa_key", v.trim())
    var copernicusId: String
        get() = secret("cop_id")
        set(v) = setSecret("cop_id", v.trim())
    var copernicusSecret: String
        get() = secret("cop_secret")
        set(v) = setSecret("cop_secret", v.trim())

    var baseLayer: String
        get() = p.getString("map_base", "s2") ?: "s2"
        set(v) = p.edit().putString("map_base", v).apply()
    var overlay: String
        get() = p.getString("map_overlay", "") ?: ""
        set(v) = p.edit().putString("map_overlay", v).apply()
    var overlayOpacity: Float
        get() = p.getFloat("map_opacity", 0.8f)
        set(v) = p.edit().putFloat("map_opacity", v).apply()

    var place: Place?
        get() = p.getString("place", null)?.let { runCatching { fromJson(JSONObject(it)) }.getOrNull() }
        set(v) {
            p.edit().putString("place", v?.let { toJson(it).toString() }).apply()
            if (v != null) recent = (listOf(v) + recent.filterNot { same(it, v) }).take(12)
        }

    var recent: List<Place>
        get() = p.getString("recent", null)?.let { s ->
            runCatching { JSONArray(s).let { a -> (0 until a.length()).map { fromJson(a.getJSONObject(it)) } } }.getOrNull()
        } ?: emptyList()
        set(v) = p.edit().putString("recent", JSONArray(v.map { toJson(it) }).toString()).apply()

    fun forget(place: Place) { recent = recent.filterNot { same(it, place) } }

    private fun same(a: Place, b: Place) = Math.abs(a.lat - b.lat) < 1e-4 && Math.abs(a.lon - b.lon) < 1e-4

    private fun toJson(pl: Place) = JSONObject().put("name", pl.name).put("lat", pl.lat).put("lon", pl.lon)
    private fun fromJson(o: JSONObject) = Place(o.getString("name"), o.getDouble("lat"), o.getDouble("lon"))

    private fun secret(k: String) = p.getString(k, null)?.let { runCatching { decrypt(it) }.getOrNull() } ?: ""
    private fun setSecret(k: String, v: String) = p.edit().putString(k, if (v.isEmpty()) null else encrypt(v)).apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return g.generateKey()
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

    private companion object { const val ALIAS = "earthview-keys" }
}

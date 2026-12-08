package com.aicodeplace.routermon

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class RouterSettings(
    val host: String = "192.168.88.1",
    val port: Int = 8728,
    val user: String = "admin",
    val password: String = "",
    /** Seconds between polls. */
    val intervalSec: Int = 2,
    /** Interface that carries the internet; blank = detect from the default route. */
    val wanOverride: String = "",
    val pingTarget: String = "1.1.1.1",
) {
    val isConfigured: Boolean get() = host.isNotBlank() && user.isNotBlank()
}

/** Settings in SharedPreferences; the password is encrypted with a key that never leaves the Android Keystore. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("router", Context.MODE_PRIVATE)

    fun load(): RouterSettings = RouterSettings(
        host = sp.getString("host", null) ?: RouterSettings().host,
        port = sp.getInt("port", 8728),
        user = sp.getString("user", null) ?: "admin",
        password = sp.getString("password", null)?.let { decrypt(it) } ?: "",
        intervalSec = sp.getInt("interval", 2),
        wanOverride = sp.getString("wan", "") ?: "",
        pingTarget = sp.getString("ping", null) ?: "1.1.1.1",
    )

    fun hasSaved(): Boolean = sp.contains("host")

    fun save(s: RouterSettings) {
        sp.edit()
            .putString("host", s.host.trim())
            .putInt("port", s.port)
            .putString("user", s.user.trim())
            .putString("password", encrypt(s.password))
            .putInt("interval", s.intervalSec)
            .putString("wan", s.wanOverride.trim())
            .putString("ping", s.pingTarget.trim())
            .apply()
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String? = try {
        val all = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
        String(c.doFinal(all, 12, all.size - 12), Charsets.UTF_8)
    } catch (_: Exception) { null }

    private companion object { const val ALIAS = "routermon-password" }
}

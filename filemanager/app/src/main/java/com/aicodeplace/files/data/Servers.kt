package com.aicodeplace.files.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class Protocol { SMB, NFS }

/** A saved network server. The password is kept encrypted (see [Secrets]). */
data class ServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val protocol: Protocol,
    val name: String,
    val host: String,
    val user: String = "",
    val password: String = "",
    val domain: String = "",
    val allowSmb1: Boolean = false,
) {
    val title: String get() = name.ifBlank { host }
    val url: String get() = "${protocol.name.lowercase()}://$host"
}

/** Saved servers, stored as JSON in private app preferences. */
class ServerStore(context: Context) {
    private val prefs = context.getSharedPreferences("servers", Context.MODE_PRIVATE)

    fun load(): List<ServerConfig> {
        val arr = JSONArray(prefs.getString("list", "[]"))
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            try {
                ServerConfig(
                    id = o.getString("id"),
                    protocol = Protocol.valueOf(o.getString("protocol")),
                    name = o.optString("name"),
                    host = o.getString("host"),
                    user = o.optString("user"),
                    password = o.optString("password").takeIf { it.isNotEmpty() }?.let { Secrets.decrypt(it) } ?: "",
                    domain = o.optString("domain"),
                    allowSmb1 = o.optBoolean("smb1"),
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    fun save(list: List<ServerConfig>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id).put("protocol", s.protocol.name).put("name", s.name).put("host", s.host)
                    .put("user", s.user).put("domain", s.domain).put("smb1", s.allowSmb1)
                    .put("password", if (s.password.isEmpty()) "" else Secrets.encrypt(s.password)),
            )
        }
        prefs.edit().putString("list", arr.toString()).apply()
    }
}

/** AES-GCM with a key that never leaves the Android Keystore. */
object Secrets {
    private const val ALIAS = "files-server-passwords"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    fun decrypt(enc: String): String {
        val all = Base64.decode(enc, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
        }
        return String(c.doFinal(all, 12, all.size - 12))
    }
}

package com.aicodeplace.dirsync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saved settings. */
class Prefs(context: Context) {
    private val p = context.getSharedPreferences("dirsync", Context.MODE_PRIVATE)

    /** The pairing code. Set over USB by the Ubuntu app, or made here on first launch. */
    var token: String
        get() = p.getString("token", null) ?: newToken().also { token = it }
        set(v) = p.edit().putString("token", v).apply()

    /** Accept connections over Wi-Fi as well as USB. */
    var allowWifi: Boolean
        get() = p.getBoolean("wifi", false)
        set(v) = p.edit().putBoolean("wifi", v).apply()

    /** Keep the server on until turned off (otherwise it stops after 10 idle minutes). */
    var keepRunning: Boolean
        get() = p.getBoolean("keep", false)
        set(v) = p.edit().putBoolean("keep", v).apply()

    companion object {
        fun newToken(): String {
            val b = ByteArray(16); SecureRandom().nextBytes(b)
            return b.joinToString("") { "%02x".format(it) }
        }
    }
}

/** Live server status, shared between the service and the screen. */
object ServerState {
    val running = MutableStateFlow(false)
    val clients = MutableStateFlow(0)
    val log = MutableStateFlow<List<String>>(emptyList())

    private val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    fun log(line: String) = log.update { (listOf("${time.format(Date())}  $line") + it).take(50) }
}

fun hasStorageAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
    else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

/** This phone's IPv4 addresses on Wi-Fi / Ethernet, for the Wi-Fi connection hint. */
fun localAddresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .map { it.hostAddress ?: "" }
        .filter { it.isNotEmpty() }
}.getOrDefault(emptyList())

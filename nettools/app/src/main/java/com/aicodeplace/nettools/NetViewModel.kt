package com.aicodeplace.nettools

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aicodeplace.nettools.core.Device
import com.aicodeplace.nettools.core.DeviceScanner
import com.aicodeplace.nettools.core.WakeOnLan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicBoolean

/** The phone's current network, as far as Android lets an app see it. */
data class NetInfo(
    val transport: String,
    val ip: String?,
    val prefix: Int,
    val gateway: String?,
    val dns: List<String>,
    val iface: String?,
    val ssid: String?,
    val bssid: String?,
    val rssi: Int?,
    val linkMbps: Int?,
    val freqMhz: Int?,
)

data class WifiNet(val ssid: String, val bssid: String, val rssi: Int, val freqMhz: Int, val security: String) {
    val channel: Int get() = channelOf(freqMhz)
    val band: String get() = when { freqMhz >= 5925 -> "6 GHz"; freqMhz >= 4900 -> "5 GHz"; else -> "2.4 GHz" }
}

fun channelOf(f: Int): Int = when {
    f == 2484 -> 14
    f in 2412..2472 -> (f - 2407) / 5
    f in 5000..5900 -> (f - 5000) / 5
    f in 5955..7115 -> (f - 5950) / 5
    else -> 0
}

data class ScanState(val network: String, val devices: List<Device> = emptyList(), val done: Int = 0, val total: Int = 0, val running: Boolean = true)

/** A machine saved for Wake-on-LAN. */
data class WolTarget(val name: String, val mac: String, val ip: String = "")

class NetViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()
    private val prefs = app.getSharedPreferences("nettools", Context.MODE_PRIVATE)

    private val _scan = MutableStateFlow<ScanState?>(null)
    val scan: StateFlow<ScanState?> = _scan
    private var scanCancel = AtomicBoolean(false)

    private val _wol = MutableStateFlow(loadWol())
    val wol: StateFlow<List<WolTarget>> = _wol

    // ---------------- network info

    @SuppressLint("MissingPermission")
    fun netInfo(): NetInfo? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(net)
        val lp = cm.getLinkProperties(net)
        val la = lp?.linkAddresses?.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress }
        val gw = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
        val transport = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Mobile data"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "VPN"
            else -> "Other"
        }
        val wifi: WifiInfo? = if (transport == "Wi-Fi") {
            (if (Build.VERSION.SDK_INT >= 31) caps?.transportInfo as? WifiInfo else null)
                ?: @Suppress("DEPRECATION") ctx.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo
        } else null
        val ssid = wifi?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        return NetInfo(
            transport, la?.address?.hostAddress, la?.prefixLength ?: 24, gw,
            lp?.dnsServers?.mapNotNull { it.hostAddress } ?: emptyList(), lp?.interfaceName,
            ssid, wifi?.bssid?.takeIf { it != "02:00:00:00:00:00" }, wifi?.rssi, wifi?.linkSpeed, wifi?.frequency,
        )
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun wifiScan(refresh: Boolean): List<WifiNet> {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: return emptyList()
        if (refresh) try { wm.startScan() } catch (_: Exception) {} // throttled by Android to a few per minute
        return try {
            wm.scanResults.map { r ->
                val name = if (Build.VERSION.SDK_INT >= 33) r.wifiSsid?.toString()?.trim('"') ?: "" else r.SSID
                val sec = r.capabilities.let { c -> when { "SAE" in c -> "WPA3"; "WPA2" in c || "RSN" in c -> "WPA2"; "WPA" in c -> "WPA"; "WEP" in c -> "WEP"; else -> "Open" } }
                WifiNet(name.ifBlank { "(hidden)" }, r.BSSID, r.level, r.frequency, sec)
            }.sortedByDescending { it.rssi }
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    // ---------------- device scan

    fun startScan() {
        val n = netInfo()
        if (n?.ip == null || n.transport == "Mobile data") {
            _scan.value = ScanState("Connect to Wi-Fi or Ethernet to scan the local network", running = false)
            return
        }
        scanCancel.set(true)
        val cancel = AtomicBoolean(false)
        scanCancel = cancel
        val hosts = DeviceScanner.hostsOf(n.ip, n.prefix)
        _scan.value = ScanState("${n.ip}/${n.prefix}", total = hosts.size)
        viewModelScope.launch(Dispatchers.IO) {
            DeviceScanner.scan(
                hosts, selfIp = n.ip, gatewayIp = n.gateway,
                onFound = { d -> synchronized(this) { _scan.value = _scan.value?.let { s -> s.copy(devices = (s.devices + d).sortedBy { ipKey(it.ip) }) } } },
                onProgress = { done, total -> synchronized(this) { _scan.value = _scan.value?.copy(done = done, total = total) } },
                isCancelled = cancel::get,
            )
            _scan.value = _scan.value?.copy(running = false)
        }
    }

    fun stopScan() { scanCancel.set(true); _scan.value = _scan.value?.copy(running = false) }

    private fun ipKey(ip: String) = ip.split('.').fold(0L) { a, p -> a * 256 + (p.toLongOrNull() ?: 0) }

    // ---------------- Wake-on-LAN

    private fun loadWol(): List<WolTarget> {
        val a = JSONArray(prefs.getString("wol", "[]"))
        return (0 until a.length()).map { a.getJSONObject(it) }.map { WolTarget(it.optString("name"), it.optString("mac"), it.optString("ip")) }
    }

    fun saveWol(t: WolTarget, old: WolTarget? = null) {
        val list = _wol.value.filter { it != old && it.mac != t.mac } + t
        _wol.value = list
        prefs.edit().putString("wol", JSONArray(list.map { JSONObject().put("name", it.name).put("mac", it.mac).put("ip", it.ip) }).toString()).apply()
    }

    fun deleteWol(t: WolTarget) {
        _wol.value = _wol.value - t
        prefs.edit().putString("wol", JSONArray(_wol.value.map { JSONObject().put("name", it.name).put("mac", it.mac).put("ip", it.ip) }).toString()).apply()
    }

    /** Sends the magic packet to the local broadcast address; returns an error text or null. */
    fun wake(t: WolTarget, done: (String?) -> Unit) {
        val n = netInfo()
        val bcast = n?.ip?.let { WakeOnLan.broadcastOf(it, n.prefix) } ?: "255.255.255.255"
        viewModelScope.launch(Dispatchers.IO) {
            val err = try { WakeOnLan.send(t.mac, bcast); null } catch (e: Exception) { e.message ?: "Failed" }
            launch(Dispatchers.Main) { done(err) }
        }
    }
}

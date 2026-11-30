package com.aicodeplace.files.core

import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** A machine found on the network and which file-sharing services it answers on. */
data class FoundHost(
    val ip: String,
    val name: String?,
    val smb: Boolean,
    val nfs: Boolean,
)

/**
 * Finds file servers on the local network:
 *  1. TCP-probes every address of the subnet on 445 (SMB), 139 (old SMB/NetBIOS) and 2049 (NFS),
 *     64 at a time with a short timeout, so a /24 network takes a few seconds.
 *  2. For each responder, looks up a friendly name (NetBIOS, then reverse DNS).
 * Share lists are fetched when the user opens a host (they may need a password).
 */
object NetworkScanner {
    private const val TIMEOUT_MS = 450

    /** All host addresses of an IPv4 network, e.g. ("192.168.1.23", 24) → .1 … .254. Large networks are cut to the own /24. */
    fun hostsOf(ip: String, prefix: Int): List<String> {
        val p = if (prefix < 22) 24 else prefix.coerceAtMost(30)
        val addr = InetAddress.getByName(ip).address.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xff) }
        val mask = (0xffffffffL shl (32 - p)) and 0xffffffffL
        val net = addr and mask
        val count = 1L shl (32 - p)
        return (1 until count - 1).map { i ->
            val a = net + i
            "${(a shr 24) and 0xff}.${(a shr 16) and 0xff}.${(a shr 8) and 0xff}.${a and 0xff}"
        }
    }

    fun scan(
        hosts: List<String>,
        onFound: (FoundHost) -> Unit,
        onProgress: (done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val pool = Executors.newFixedThreadPool(64)
        val done = AtomicInteger(0)
        try {
            for (ip in hosts) {
                pool.execute {
                    if (isCancelled()) return@execute
                    val smb = open(ip, 445) || open(ip, 139)
                    val nfs = open(ip, 2049)
                    if ((smb || nfs) && !isCancelled()) onFound(FoundHost(ip, nameOf(ip), smb, nfs))
                    onProgress(done.incrementAndGet(), hosts.size)
                }
            }
            pool.shutdown()
            while (!pool.awaitTermination(200, TimeUnit.MILLISECONDS)) {
                if (isCancelled()) { pool.shutdownNow(); break }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun open(ip: String, port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(ip, port), TIMEOUT_MS); true }
    } catch (_: Exception) {
        false
    }

    private val nbContext by lazy {
        BaseContext(PropertyConfiguration(Properties().apply { setProperty("jcifs.netbios.soTimeout", "800"); setProperty("jcifs.netbios.retryCount", "1") }))
    }

    /** NetBIOS name (what Windows / Samba call the machine), else reverse DNS, else null. */
    fun nameOf(ip: String): String? {
        try {
            val all = nbContext.nameServiceClient.getNbtAllByAddress(ip)
            all.firstOrNull { !it.isGroupAddress(nbContext) && it.nameType == 0x20 }?.hostName?.let { return it }
            all.firstOrNull { !it.isGroupAddress(nbContext) }?.hostName?.let { return it }
        } catch (_: Exception) {}
        return try {
            val n = InetAddress.getByName(ip).canonicalHostName
            n.takeIf { it != ip && it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    /** First non-loopback IPv4 address with its prefix, for running on a desktop JVM. */
    fun localNetwork(): Pair<String, Int>? = java.net.NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.interfaceAddresses }
        .firstOrNull { it.address is Inet4Address }
        ?.let { it.address.hostAddress to it.networkPrefixLength.toInt() }
}

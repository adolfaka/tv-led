package io.tvled.matter

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/** A device with an open commissioning window, as it announces itself on the LAN. */
internal data class Commissionable(val host: String, val port: Int, val discriminator: Int)

/**
 * Finds the device waiting for pairing whose discriminator matches: [short] (the 4 bits of an 11-digit code) or
 * [long] (12 bits, from a QR code). The SDK browses by subtype (`_matterc._udp,_S3`), which NsdManager takes only
 * from Android 14: here we browse all of `_matterc._udp` and read each one's TXT record (D = discriminator).
 */
internal suspend fun findCommissionable(context: Context, short: Int?, long: Int?, timeoutMs: Long): Commissionable? {
    val nsd = context.getSystemService(NsdManager::class.java) ?: return null
    val lock = context.applicationContext.getSystemService(WifiManager::class.java)
        ?.createMulticastLock("tvled-matter")?.apply { setReferenceCounted(false); acquire() }
    val found = Channel<NsdServiceInfo>(Channel.UNLIMITED)
    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) { found.trySend(info) }
        override fun onStartDiscoveryFailed(type: String, errorCode: Int) { Log.w(TAG, "browse failed: $errorCode"); found.close() }
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onServiceLost(info: NsdServiceInfo) = Unit
        override fun onStopDiscoveryFailed(type: String, errorCode: Int) = Unit
    }
    try {
        nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        return withTimeoutOrNull(timeoutMs) {
            for (info in found) {
                val r = resolve(nsd, info) ?: continue
                val d = r.attributes["D"]?.let { String(it).toIntOrNull() } ?: continue
                Log.i(TAG, "waiting for pairing: ${r.serviceName} D=$d at ${r.host?.hostAddress}:${r.port}")
                val match = when {
                    long != null -> d == long
                    short != null -> d shr 8 == short
                    else -> true
                }
                val host = r.host ?: continue
                if (match) return@withTimeoutOrNull Commissionable(address(host), r.port, d)
            }
            null
        }
    } finally {
        runCatching { nsd.stopServiceDiscovery(listener) }
        lock?.release()
    }
}

/** Android 11 resolves one service at a time; a busy resolver answers FAILURE_ALREADY_ACTIVE (3). */
private suspend fun resolve(nsd: NsdManager, info: NsdServiceInfo): NsdServiceInfo? {
    repeat(3) {
        val done = CompletableDeferred<NsdServiceInfo?>()
        var busy = false
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onServiceResolved(s: NsdServiceInfo) { done.complete(s) }
            override fun onResolveFailed(s: NsdServiceInfo, errorCode: Int) {
                busy = errorCode == NsdManager.FAILURE_ALREADY_ACTIVE
                done.complete(null)
            }
        })
        val r = withTimeoutOrNull(5_000) { done.await() }
        if (r != null || !busy) return r
        kotlinx.coroutines.delay(300)
    }
    return null
}

/** An IPv6 address keeps its scope ("%wlan0"), which the SDK needs for a link-local one. */
private fun address(host: java.net.InetAddress): String = host.hostAddress ?: host.toString().removePrefix("/")

private const val TAG = "Matter"
private const val TYPE = "_matterc._udp"

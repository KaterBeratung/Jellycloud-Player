package dev.jellycloud.player.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.InetAddress

// Ob das Geraet gerade im Heimnetz des Servers ist (Vorlage: HomeNetwork.swift der Apple-App, getStreamingLimits in jellyfin.js). Die Regel steht in
// `Bitrate.isHome`; hier steht, was Android dazu weiss: ueber welches Netz die Verbindung laeuft (WLAN/Kabel, Mobilfunk, VPN) und was das DNS des
// Geraets zu einem Namen sagt (".int" oder Split-DNS des Routers). Ein Ergebnis gilt, bis sich das Netz aendert, hoechstens zehn Minuten.

class HomeNetwork(context: Context) {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val lock = Mutex()
    private data class Entry(val network: Bitrate.Network, val signature: String, val at: Long)
    private val results = mutableMapOf<String, Entry>()
    /** Zuletzt bekannte Grenze je Profil: scheitert das Lesen, gilt sie weiter (eine Grenze wird nie erfunden). */
    private val lastLimit = mutableMapOf<String, Long?>()
    private val probes = mutableMapOf<String, NetworkMemo<Boolean>>()

    /** Kennzeichen des Netzes (Wechsel zwischen WLAN, Mobilfunk, VPN): ein Ergebnis gilt nur fuer das Netz, in dem es entstand. */
    fun signature(): String {
        val cm = connectivity ?: return "none"
        val net: Network = cm.activeNetwork ?: return "none"
        val caps = cm.getNetworkCapabilities(net) ?: return "none"
        val t = listOf(NetworkCapabilities.TRANSPORT_WIFI to "wifi", NetworkCapabilities.TRANSPORT_ETHERNET to "eth", NetworkCapabilities.TRANSPORT_CELLULAR to "cell",
            NetworkCapabilities.TRANSPORT_VPN to "vpn").filter { caps.hasTransport(it.first) }.joinToString(",") { it.second }
        return "$net|$t"
    }

    /**
     * Das Kennzeichen des Netzes bei jedem Wechsel (WLAN, Mobilfunk, VPN), zuerst das jetzige: ein Profil mit zweiter Adresse prueft dann, unter welcher
     * Adresse der Server antwortet (`AppModel.checkAddress`).
     */
    fun changes(): Flow<String> = callbackFlow {
        val cm = connectivity
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(signature()) }
            override fun onLost(network: Network) { trySend(signature()) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(signature()) }
        }
        val registered = cm != null && runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
        trySend(signature())
        awaitClose { if (registered) runCatching { cm?.unregisterNetworkCallback(callback) } }
    }.distinctUntilChanged()

    /**
     * Laeuft die Verbindung ueber das Netz vor Ort? false ueber Mobilfunk oder ein VPN (ueber WireGuard oder Tailscale erreicht man die Heimadresse
     * auch von unterwegs), true ueber WLAN oder Kabel, null unbekannt.
     */
    fun viaLocalInterface(): Boolean? {
        val cm = connectivity ?: return null
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return null
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return false
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return true
        return null
    }

    /** Die Adressen eines Namens laut DNS des Geraets. */
    suspend fun resolve(host: String): List<String> = withContext(Dispatchers.IO) {
        InetAddress.getAllByName(host).mapNotNull { it.hostAddress }
    }

    /** Heimnetz und Grenze des Servers fuer dieses Profil; gemerkt je Netz fuer zehn Minuten, wenn das Ergebnis feststeht. */
    suspend fun limits(client: JellyfinClient, now: Long = System.currentTimeMillis()): Bitrate.Network {
        val key = client.baseUrl + "|" + client.userId.orEmpty()
        val sig = signature()
        lock.withLock { results[key]?.let { if (it.signature == sig && now - it.at < Bitrate.HOME_TTL_MS) return it.network } }
        val memo = lock.withLock { probes.getOrPut(key) { NetworkMemo() } }
        val read = client.getStreamingLimits(viaLocalInterface(), ::resolve, JellyfinClient.ProbeMemo { run -> memo.get(sig, run) })
        return lock.withLock {
            val limit = if (read.home) 0L else (Bitrate.resolveLimit(read.limitRead ?: Bitrate.LimitRead.Unreadable, lastLimit[key]) ?: 0L)
            if (!read.home && read.limitRead is Bitrate.LimitRead.Value) lastLimit[key] = (read.limitRead as Bitrate.LimitRead.Value).bps
            val network = read.copy(limitBps = limit)
            if (read.settled) results[key] = Entry(network, sig, now)
            network
        }
    }

    suspend fun reset() = lock.withLock {
        results.clear()
        probes.values.forEach { it.reset() }
        probes.clear()
    }
}

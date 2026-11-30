package dev.jellycloud.player.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

// Bitratensteuerung und Heimnetz-Regel. Port von src/shared/bitrate.js (Vorlage: PlaybackPlanner.bitrateCeiling, HomeNetwork, Bandwidth der
// Apple-App). Grundsatz: im Heimnetz keine eigene Grenze der App; ueber das Internet hat die Grenze des Servers immer Vorrang.

object Bitrate {
    const val MBIT = 1_000_000L
    /** "Keine Grenze" als Zahl: ohne Angabe nimmt Jellyfin 8 Mbit/s und kodiert neu. Mindestens 400 Mbit/s, bei schnelleren Dateien das Doppelte. */
    const val UNLIMITED_FLOOR = 400 * MBIT
    /** Hoechstens die Haelfte des groessten 32-Bit-Werts: der Server rechnet mit der Zahl weiter. */
    const val SERVER_MAX = 2147483647L / 2
    const val AUTO_SHARE = 0.75
    const val AUTO_MAX_MBPS = 120
    const val HOME_TTL_MS = 10 * 60 * 1000L
    const val BANDWIDTH_TTL_MS = 30 * 60 * 1000L
    const val QUICK_WAIT_MS = 4000L

    /** Stufen der Einstellung "Bitratengrenze" in Mbit/s; 0 = Automatisch. */
    val SETTING_STEPS = listOf(0, 40, 20, 10, 5, 2)

    data class Step(val mbps: Int, val name: String)
    /** Stufen im Qualitaetsmenue des Players. */
    val PLAYER_STEPS = listOf(Step(40, "4k"), Step(20, "1080high"), Step(8, "1080"), Step(4, "720"), Step(2, "480"))

    private fun positive(n: Double?): Double = if (n != null && n.isFinite() && n > 0) n else 0.0
    private fun positive(n: Long?): Double = positive(n?.toDouble())

    fun unlimitedBitrate(sourceBps: Long?): Long =
        maxOf(UNLIMITED_FLOOR, minOf(positive(sourceBps).roundToLong() * 2, SERVER_MAX))

    /** Obergrenze einer Anfrage (bit/s): Grenze des Servers (nie mehr), sonst die Wahl der App, sonst keine Grenze. */
    fun bitrateCeiling(chosenMbps: Double = 0.0, serverLimit: Long? = null, sourceBitrate: Long? = null): Long {
        val chosen = positive(chosenMbps)
        val wanted = if (chosen > 0) (chosen * MBIT).roundToLong() else unlimitedBitrate(sourceBitrate)
        val limit = positive(serverLimit).roundToLong()
        return if (limit > 0) minOf(wanted, limit) else wanted
    }

    fun autoBitrateMbps(measured: Double): Int = maxOf(1, minOf(AUTO_MAX_MBPS, floor(measured * AUTO_SHARE).toInt()))

    data class Quality(val mbps: Double, val autoMbps: Int?)

    fun effectiveQuality(quality: Double, measured: Double?): Quality {
        val q = positive(quality)
        if (q > 0 || measured == null || !measured.isFinite() || measured < 0) return Quality(q, null)
        val auto = autoBitrateMbps(measured)
        return Quality(auto.toDouble(), auto)
    }

    fun hostOf(baseUrl: String?): String = baseUrl?.toHttpUrlOrNull()?.host?.lowercase()?.removePrefix("[")?.removeSuffix("]") ?: ""

    private val IPV4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    fun isIpLiteral(host: String): Boolean = IPV4.matches(host) || host.contains(':')

    /** Privat (10/8, 172.16/12, 192.168/16), link-lokal, eigener Rechner, IPv6 privat, auch IPv4 in IPv6; eine Zone zaehlt nicht mit. */
    fun ipIsPrivate(address: String?): Boolean {
        var ip = address.orEmpty().lowercase().removePrefix("[").removeSuffix("]").replace(Regex("%.*$"), "")
        Regex("^::ffff:(\\d{1,3}(?:\\.\\d{1,3}){3})$").find(ip)?.let { ip = it.groupValues[1] }
        IPV4.find(ip)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 169 && b == 254) || (a == 172 && b in 16..31)
        }
        if (!ip.contains(':')) return false
        return ip == "::1" || ip.startsWith("fe80:") || ip.startsWith("fc") || ip.startsWith("fd")
    }

    /** Zeigt schon der Name der Adresse aufs Heimnetz (private IP, ".local", einfacher Rechnername)? */
    fun addressLooksLocal(baseUrl: String?): Boolean {
        val host = hostOf(baseUrl)
        if (host.isEmpty()) return false
        if (host == "localhost" || Regex("\\.(local|lan|home\\.arpa|internal)$").containsMatchIn(host)) return true
        if (!host.contains('.') && !host.contains(':')) return true
        return isIpLiteral(host) && ipIsPrivate(host)
    }

    /** Loest der Name (nicht schon dem Namen nach lokal) im DNS auf eine private Adresse auf (".int", Split-DNS)? Hoechstens `timeoutMs` warten. */
    suspend fun hostResolvesLocal(baseUrl: String, resolve: (suspend (String) -> List<String>)?, timeoutMs: Long = 2000): Boolean {
        val host = hostOf(baseUrl)
        if (resolve == null || host.isEmpty() || isIpLiteral(host) || addressLooksLocal(baseUrl)) return false
        return try {
            withTimeoutOrNull(timeoutMs) { resolve(host) }?.any(::ipIsPrivate) ?: false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /** Gilt die Verbindung als Heimnetz? "Nicht im Heimnetz" des Servers gilt immer; sonst braucht es einen eigenen Beleg. */
    fun isHome(serverInNetwork: Boolean? = null, addressLooksLocal: Boolean = false, viaLocalInterface: Boolean? = null, homeAddressAnswers: Boolean = false): Boolean {
        if (serverInNetwork == false) return false
        if (addressLooksLocal) return viaLocalInterface ?: true
        return homeAddressAnswers
    }

    /** Sentinel fuer "nicht lesbar" (in JS undefined): das ist nicht "keine Grenze". */
    sealed interface LimitRead {
        data object Unreadable : LimitRead
        data class Value(val bps: Long?) : LimitRead
    }

    /** Grenze fuer Wiedergabe ueber das Internet wie Jellyfin: die des Kontos, ohne sie die des Servers. `me`/`config` null: Abfrage gescheitert. */
    fun readServerLimit(meLimit: Double?, meRead: Boolean, configLimit: Double?, configRead: Boolean): LimitRead {
        if (!meRead) return LimitRead.Unreadable
        val user = positive(meLimit).roundToLong()
        if (user > 0) return LimitRead.Value(user)
        if (!configRead) return LimitRead.Unreadable
        val server = positive(configLimit).roundToLong()
        return LimitRead.Value(if (server > 0) server else null)
    }

    fun resolveLimit(read: LimitRead, lastKnown: Long?): Long? = when (read) {
        is LimitRead.Value -> read.bps
        LimitRead.Unreadable -> lastKnown
    }

    data class Network(
        val home: Boolean,
        val serverView: Boolean? = null,
        val settled: Boolean = true,
        val user: Long = 0,
        val server: Long = 0,
        val serverKnown: Boolean = false,
        val limitRead: LimitRead? = null,
        /** Geltende Grenze des Servers in bit/s, 0 = keine; im Heimnetz 0. */
        val limitBps: Long = 0,
    ) {
        val remote: Boolean get() = !home
    }

    fun summarizeLimits(home: Boolean, serverView: Boolean?, settled: Boolean, meLimit: Double? = null, meRead: Boolean = false,
                        configLimit: Double? = null, configRead: Boolean = false): Network {
        if (home) return Network(home = true, serverView = serverView, settled = settled)
        val read = readServerLimit(meLimit, meRead, configLimit, configRead)
        return Network(
            home = false, serverView = serverView, settled = settled,
            user = positive(meLimit).roundToLong(), server = positive(configLimit).roundToLong(), serverKnown = configRead,
            limitRead = read, limitBps = (read as? LimitRead.Value)?.bps ?: 0,
        )
    }

    /** Grenze des Servers als Stufe in ganzen Mbit/s (aufgerundet); null ohne Grenze. */
    fun serverLimitMbps(limit: Long?): Int? {
        val l = positive(limit)
        return if (l > 0) maxOf(1, ceil(l / MBIT).toInt()) else null
    }

    fun needsMeasurement(quality: Double = 0.0, allowTranscode: Boolean = true, network: Network? = null): Boolean =
        positive(quality) == 0.0 && allowTranscode && network != null && !network.home

    data class Plan(val ceiling: Long, val chosenMbps: Double, val autoMbps: Int?, val serverLimit: Long?)

    fun planBitrate(quality: Double = 0.0, allowTranscode: Boolean = true, network: Network? = null, measured: Double? = null, sourceBitrate: Long? = null): Plan {
        val remote = network != null && !network.home
        val serverLimit = if (remote && network!!.limitBps > 0) network.limitBps else null
        val own = if (!allowTranscode) 0.0 else positive(quality)
        val chosen = effectiveQuality(own, if (needsMeasurement(own, allowTranscode, network)) measured else null)
        val ceiling = bitrateCeiling(chosen.mbps, serverLimit, sourceBitrate)
        var autoMbps = chosen.autoMbps
        if (own == 0.0 && serverLimit != null) autoMbps = minOf(autoMbps ?: Int.MAX_VALUE, maxOf(1, (serverLimit / MBIT).toInt()))
        return Plan(ceiling, chosen.mbps, autoMbps, serverLimit)
    }

    data class Choice(val mbps: Int, val name: String, val detailMbps: Double?)

    fun qualityChoices(qualityMbps: Int = 0, autoMbps: Int? = null, serverLimit: Long? = null): List<Choice> {
        val out = mutableListOf(Choice(0, "auto", autoMbps?.toDouble()))
        PLAYER_STEPS.forEach { out += Choice(it.mbps, it.name, it.mbps.toDouble()) }
        val cap = serverLimitMbps(serverLimit)
        if (cap != null) {
            out.removeAll { it.mbps > cap }
            if (out.none { it.mbps == cap }) out.add(1, Choice(cap, "server", Math.round(positive(serverLimit) / (MBIT / 10)) / 10.0))
        }
        val q = maxOf(0, qualityMbps)
        if (out.none { it.mbps == q }) out.add(1, Choice(q, "setting", q.toDouble()))
        return out
    }

    fun settingChoices(saved: Int): List<Int> {
        val list = SETTING_STEPS.toMutableList()
        if (saved > 0 && saved !in list) {
            list += saved
            list.sortWith { a, b -> if (a == 0) -1 else if (b == 0) 1 else b - a }
        }
        return list
    }

    /** Kanaele, die der Server beim Umwandeln des Tons liefern darf: 8 an einer 7.1-Ausgabe, sonst 6. */
    fun outputChannelLimit(outputChannels: Int?): Int = if ((outputChannels ?: 0) >= 8) 8 else 6

    /** Kanaele fuer die Wahl der Tonspur: Mehrkanal mit "Mehrkanalton behalten" oder an einer Ausgabe ab sechs Kanaelen, sonst Stereo. */
    fun trackChannels(keepSurround: Boolean = false, outputChannels: Int = 2): Int {
        val out = maxOf(0, outputChannels)
        return if (keepSurround || out >= 6) maxOf(6, out) else 2
    }

    /** Token aus der Adresse (ApiKey, api_key in jeder Schreibweise): Media3 sendet es im Kopf, die Adresse bleibt frei davon. */
    fun withoutAccessToken(url: String?): String? {
        if (url == null) return null
        val q = url.indexOf('?')
        if (q < 0) return url
        val hash = url.indexOf('#', q)
        val query = url.substring(q + 1, if (hash < 0) url.length else hash)
        val kept = query.split('&').filter { it.isNotEmpty() && !Regex("^api_?key(=|$)", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        return url.substring(0, q) + (if (kept.isNotEmpty()) "?" + kept.joinToString("&") else "") + (if (hash < 0) "" else url.substring(hash))
    }
}

/**
 * Misst die Bandbreite zum Server wie die Apple-App: erst 1 MB; zwischen 6 und 60 Mbit/s danach 3 MB genauer (im Hintergrund, 1:2). Das
 * Ergebnis gilt 30 Minuten; gleichzeitige Fragen teilen eine Messung. `quick` (Start der Wiedergabe) wartet hoechstens 4 s.
 */
class BandwidthMeter(
    private val test: suspend (bytes: Int, timeoutMs: Long) -> Double?,
    private val now: () -> Long = System::currentTimeMillis,
    private val quickMs: Long = Bitrate.QUICK_WAIT_MS,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val lock = Mutex()
    private var value: Double? = null
    private var at = 0L
    private var running: Deferred<Double?>? = null
    private var epoch = 0

    val current: Double? get() = value?.takeIf { now() - at < Bitrate.BANDWIDTH_TTL_MS }

    private fun store(mine: Int, v: Double?) {
        if (mine != epoch || v == null || !v.isFinite()) return
        value = v
        at = now()
    }

    suspend fun measure(quick: Boolean = false): Double? {
        current?.let { return it }
        val run = lock.withLock {
            // Eine Messung kann eben fertig geworden sein: ihr Wert steht dann schon fest
            current?.let { return it }
            running?.takeIf { it.isActive } ?: run {
                val mine = epoch
                scope.async {
                    val first = runCatching { test(1_000_000, if (quick) quickMs else 12_000) }.getOrNull()
                    if (first == null || first <= 0) return@async null
                    lock.withLock { store(mine, first) }
                    if (first >= 6 && first < 60) scope.launch {
                        val second = runCatching { test(3_000_000, 12_000) }.getOrNull()
                        if (second != null && second > 0) lock.withLock { store(mine, (first + second * 2) / 3) }
                    }
                    first
                }.also { running = it }
            }
        }
        val first = if (quick) withTimeoutOrNull(quickMs) { run.await() } else run.await()
        return if (first == null) null else current ?: first
    }

    suspend fun reset() = lock.withLock {
        epoch++
        value = null
        at = 0
        running = null
    }
}

/** Merkt sich das Ergebnis einer Pruefung je Netz fuer zehn Minuten; gleichzeitige Fragen teilen eine Pruefung, ein anderes Netz fragt neu. */
class NetworkMemo<T>(private val now: () -> Long = System::currentTimeMillis, private val ttlMs: Long = Bitrate.HOME_TTL_MS,
                     private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
    private val lock = Mutex()
    private var entry: Triple<String, T, Long>? = null
    private var running: Pair<String, Deferred<T>>? = null

    suspend fun get(signature: String, run: suspend () -> T): T {
        val task = lock.withLock {
            entry?.let { (sig, value, at) -> if (sig == signature && now() - at < ttlMs) return value }
            // Auch eine eben fertig gewordene Pruefung zaehlt (ihr Ergebnis ist nur noch nicht eingetragen); eine gescheiterte nicht
            running?.takeIf { it.first == signature && !it.second.isCancelled }?.second ?: scope.async { run() }.also { running = signature to it }
        }
        val value = try { task.await() } catch (e: Exception) {
            lock.withLock { if (running?.second === task) running = null }
            throw e
        }
        lock.withLock {
            if (running?.second === task) {
                entry = Triple(signature, value, now())
                running = null
            }
        }
        return value
    }

    suspend fun reset() = lock.withLock { entry = null; running = null }
}

package dev.jellycloud.player.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.math.roundToLong

// Bitratensteuerung und Heimnetz-Regel. Port von src/shared/bitrate.js (Vorlage: PlaybackPlanner.bitrateCeiling, HomeNetwork der Apple-App).
// Grundsatz: im Heimnetz keine eigene Grenze der App; ueber das Internet hat die Grenze des Servers immer Vorrang. "Automatisch" ist dort genau
// diese Grenze, ohne sie unbegrenzt: die App misst die Leitung nicht mehr selbst (Apple-App 122.1).

object Bitrate {
    const val MBIT = 1_000_000L
    /** "Keine Grenze" als Zahl: ohne Angabe nimmt Jellyfin 8 Mbit/s und kodiert neu. Mindestens 400 Mbit/s, bei schnelleren Dateien das Doppelte. */
    const val UNLIMITED_FLOOR = 400 * MBIT
    /** Hoechstens die Haelfte des groessten 32-Bit-Werts: der Server rechnet mit der Zahl weiter. */
    const val SERVER_MAX = 2147483647L / 2
    const val HOME_TTL_MS = 10 * 60 * 1000L

    data class Step(val mbps: Int, val name: String)
    /** Die festen Stufen, eine Liste fuer das Qualitaetsmenue des Players und die Einstellung "Bitratengrenze"; Namen: `PlaybackRules.qualityName`. */
    val STEPS = listOf(Step(40, "4k"), Step(20, "1080high"), Step(8, "1080"), Step(4, "720"), Step(2, "480"))

    private fun positive(n: Double?): Double = if (n != null && n.isFinite() && n > 0) n else 0.0
    private fun positive(n: Long?): Double = positive(n?.toDouble())

    fun unlimitedBitrate(sourceBps: Long?): Long =
        maxOf(UNLIMITED_FLOOR, minOf(positive(sourceBps).roundToLong() * 2, SERVER_MAX))

    /** Obergrenze einer Anfrage (bit/s): Grenze des Servers (nie mehr), sonst die Wahl der App, sonst ("Automatisch") keine eigene Grenze. */
    fun bitrateCeiling(chosenMbps: Double = 0.0, serverLimit: Long? = null, sourceBitrate: Long? = null): Long {
        val chosen = positive(chosenMbps)
        val wanted = if (chosen > 0) (chosen * MBIT).roundToLong() else unlimitedBitrate(sourceBitrate)
        val limit = positive(serverLimit).roundToLong()
        return if (limit > 0) minOf(wanted, limit) else wanted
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

    /** Liegt eine Wahl (Mbit/s) ueber der Grenze des Servers (bit/s)? Ohne Grenze und bei "Automatisch" (0) nie. */
    fun exceedsLimit(mbps: Int, serverLimit: Long?): Boolean {
        val limit = positive(serverLimit).roundToLong()
        return limit > 0 && maxOf(0, mbps) * MBIT > limit
    }

    /**
     * Die Wahl, wie sie fuer eine Wiedergabe gilt (Mbit/s, 0 = Automatisch): eine Stufe ueber der Grenze des Servers gilt als "Automatisch", das dort
     * genau diese Grenze ist (das Qualitaetsmenue bietet nichts darueber an).
     */
    fun effectiveQuality(quality: Int, serverLimit: Long?): Int = if (exceedsLimit(quality, serverLimit)) 0 else maxOf(0, quality)

    /** `serverLimit`: die Grenze des Servers (bit/s), nur ueber das Internet; sie ist zugleich, was "Automatisch" dort bedeutet. */
    data class Plan(val ceiling: Long, val chosenMbps: Double, val serverLimit: Long?)

    /** Obergrenze einer Anfrage aus Wahl und Netz. `allowTranscode` false: keine eigene Grenze der App, die des Servers gilt trotzdem. */
    fun planBitrate(quality: Double = 0.0, allowTranscode: Boolean = true, network: Network? = null, sourceBitrate: Long? = null): Plan {
        val remote = network != null && !network.home
        val serverLimit = if (remote && network!!.limitBps > 0) network.limitBps else null
        val chosen = if (!allowTranscode) 0.0 else positive(quality)
        return Plan(bitrateCeiling(chosen, serverLimit, sourceBitrate), chosen, serverLimit)
    }

    data class Choice(val mbps: Int, val name: String, val detailMbps: Double?)

    /**
     * Auswahl im Qualitaetsmenue des Players (name "auto" | "4k" | "1080high" | "1080" | "720" | "480" | "setting"): "Automatisch" nennt die Grenze
     * des Servers (`detailMbps` auf eine Nachkommastelle, null ohne Grenze: "Automatisch · bis 11 Mbit/s"), darunter nur Stufen bis zu ihr. Die
     * Einstellung (`settingMbps`) kommt dazu, wenn sie keine dieser Stufen ist und nicht ueber der Grenze liegt (dann gilt "Automatisch",
     * `effectiveQuality`). Sie bleibt stehen, auch wenn im Player gerade etwas anderes gewaehlt ist: so fuehrt der Weg zurueck zu ihr.
     */
    fun qualityChoices(settingMbps: Int = 0, serverLimit: Long? = null): List<Choice> {
        val limit = positive(serverLimit).roundToLong()
        val out = mutableListOf(Choice(0, "auto", if (limit > 0) Math.round(limit / (MBIT / 10.0)) / 10.0 else null))
        STEPS.filter { !exceedsLimit(it.mbps, limit) }.forEach { out += Choice(it.mbps, it.name, it.mbps.toDouble()) }
        val q = effectiveQuality(settingMbps, limit)
        if (out.none { it.mbps == q }) out.add(1, Choice(q, "setting", q.toDouble()))
        return out
    }

    /**
     * Auswahl der Einstellung (name wie bei `qualityChoices`), ohne Ruecksicht auf die Grenze des Servers. Ein gespeicherter Wert ausserhalb der Stufen
     * (10, 5 bis 1.2.124, noch aeltere) gilt weiter und steht absteigend einsortiert dabei, solange er gewaehlt ist.
     */
    fun settingChoices(saved: Int): List<Step> {
        val own = if (saved > 0 && STEPS.none { it.mbps == saved }) listOf(Step(saved, "setting")) else emptyList()
        return listOf(Step(0, "auto")) + (STEPS + own).sortedByDescending { it.mbps }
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

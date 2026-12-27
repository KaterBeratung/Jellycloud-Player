package dev.jellycloud.player.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.Normalizer
import kotlin.io.encoding.Base64
import kotlin.math.floor
import kotlin.math.roundToLong

// Uebertragen auf einen Chromecast (Plan-Chromecast.md), die Regeln ohne Netz und ohne Zustand. Dort spielt der Empfaenger des Jellyfin-Projekts: er holt
// sich den Titel selbst vom Server und meldet ihm, wo er steht. Hier steht, welche Nachrichten er bekommt, wie sein Stand zu lesen ist und unter welcher
// Adresse er den Server wohl erreicht. Der Ablauf steht in app/CastHub.kt; dieselben Regeln unter Windows: src/shared/google-cast.js, mit denselben Testfaellen.

/** Was die Uebertragung den Server fragt: der angemeldete `JellyfinClient`, in Tests ein nachgebauter Server. */
interface CastServer {
    val baseUrl: String
    val token: String?
    val userId: String?
    val deviceId: String
    suspend fun getMe(): UserDto
    suspend fun getPublicInfo(): PublicInfo
    suspend fun getItem(id: String): BaseItem
    suspend fun getEpisodes(seriesId: String, seasonId: String?, limit: Int? = null, full: Boolean = false, from: String? = null): List<BaseItem>
    suspend fun additionalParts(id: String): List<BaseItem>
    suspend fun lastSeen(deviceId: String): String?
    suspend fun reportStopped(report: String, identity: CastRules.Identity? = null)
}

object CastRules {
    /** Kennung des Empfaengers bei Google. */
    const val RECEIVER = "F007D354"
    /** So viele Folgen gehen hoechstens als Warteschlange mit: eine Nachricht darf 64 KB nicht ueberschreiten. */
    const val QUEUE_MAX = 100
    /** Mehr Datenrate (bit/s) verlangt die App fuer kein Geraet, auch ohne Grenze. */
    const val BITRATE_MAX = 120_000_000L
    /**
     * Einen Titel mit dieser Kennung gibt es auf keinem Server. Er steht am Ende jeder Warteschlange: folgte auf den letzten nichts, legte der Empfaenger
     * seinen Startbildschirm ueber einen neuen Film, der inzwischen laeuft.
     */
    val NO_ITEM = "f".repeat(32)

    private const val TICKS = Handoff.TICKS_PER_SECOND

    // ---------- Nachrichten an den Empfaenger ----------

    /** An wen der Empfaenger sich halten soll. Keine data class: ihr Text enthielte das Token. */
    class Who(
        val url: String?, val userId: String?, val deviceId: String, val token: String?, val serverId: String?, val serverVersion: String, val device: String,
        val maxBitrate: Long,
    ) {
        fun at(url: String) = Who(url, userId, deviceId, token, serverId, serverVersion, device, maxBitrate)
    }

    /** Der Empfaenger, den das Konto verlangt (eine Jellyfin-Einstellung), sonst der uebliche. me: Antwort auf /Users/Me. */
    fun receiverId(me: UserDto?): String = me?.configuration?.castReceiverId?.takeIf { APP_ID.matches(it) }?.uppercase() ?: RECEIVER

    private val APP_ID = Regex("[0-9A-Fa-f]{8}")
    private val SPELLED = mapOf('ä' to "ae", 'ö' to "oe", 'ü' to "ue", 'Ä' to "Ae", 'Ö' to "Oe", 'Ü' to "Ue", 'ß' to "ss", 'æ' to "ae", 'Æ' to "Ae",
        'ø' to "o", 'Ø' to "O", 'œ' to "oe", 'Œ' to "Oe", 'ł' to "l", 'Ł' to "L")

    /** Was der Empfaenger (JavaScript) unter Leerraum versteht, und was er behaelt. Ausgeschrieben, weil \w und \s auf Android mehr umfassen. */
    private const val SPACE = "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
    private val DROPPED = Regex("[^A-Za-z0-9_$SPACE]")
    private val SPACES = Regex("[$SPACE]+")

    /** Der Empfaenger streicht aus dem Namen des Geraets alles ausser diesen Zeichen. Umgeschrieben bleibt er lesbar ("Kueche" statt "Kche"), und leer wird er nie. */
    fun receiverName(name: String?): String {
        val spelled = Normalizer.normalize(name.orEmpty(), Normalizer.Form.NFC).map { SPELLED[it] ?: it.toString() }.joinToString("")
        return Normalizer.normalize(spelled, Normalizer.Form.NFD).replace(DROPPED, "").replace(SPACES, " ").trim().ifEmpty { "Chromecast" }
    }

    /** So heisst das Geraet beim Server (DeviceId): der Empfaenger bildet sie aus dem Namen, den er bekam. */
    fun serverDeviceId(name: String?): String =
        Base64.encode(name.orEmpty().replace(DROPPED, "").filter { it.code <= 0xFF }.toByteArray(Charsets.ISO_8859_1))

    /**
     * Eine Nachricht an den Empfaenger. Mit jeder stellt er sich auf Server und Konto des Absenders um: who muss deshalb eine ganze Uebertragung lang gleich
     * bleiben. command nur aus der Liste im Plan: einen unbekannten Befehl behandelt er als "Abspielen". Ohne maxBitrate misst er erst die Leitung, das dauert
     * bis zu fuenf Sekunden und kommt viel zu niedrig heraus. Enthaelt das Token: nie protokollieren.
     */
    fun message(command: String, options: JsonObject, who: Who): JsonObject = buildJsonObject {
        put("command", command)
        put("options", options)
        put("userId", who.userId)
        put("deviceId", who.deviceId)
        put("accessToken", who.token)
        put("serverAddress", who.url)
        put("serverId", who.serverId)
        put("serverVersion", who.serverVersion)
        put("receiverName", receiverName(who.device))
        put("maxBitrate", who.maxBitrate)
    }

    /**
     * Immer alle Felder: was fehlt, behielte er vom Titel davor. Eintraege ohne Type, sonst reihte er bei einer einzelnen Folge selbst weitere ein. Die Spuren
     * gelten nur mit einer Fassung; hat der Titel eine einzige, heisst sie wie er.
     */
    fun playOptions(ids: List<String>, startTicks: Long = 0, mediaSourceId: String? = null, audioIndex: Int? = null, subtitleIndex: Int? = null) = buildJsonObject {
        putJsonArray("items") { (ids + NO_ITEM).forEach { add(buildJsonObject { put("Id", it) }) } }
        put("startIndex", 0)
        put("startPositionTicks", startTicks)
        put("mediaSourceId", mediaSourceId ?: ids[0])
        put("audioStreamIndex", audioIndex)
        put("subtitleStreamIndex", subtitleIndex)
    }

    // ---------- Was das Geraet meldet ----------

    enum class Phase { LOADING, PLAYING, PAUSED, BUFFERING, IDLE }

    /**
     * Der Medienstand. Keine data class: ihr Text enthielte die Adresse des Films samt Token. id (mediaSessionId) ist nach jedem Laden eine neue und trennt so
     * den alten Stand vom neuen. ended: warum nichts mehr laeuft (FINISHED, CANCELLED, INTERRUPTED, ERROR).
     * Untertitel: Textspuren (texts) blendet das Geraet selbst ein und aus, die anderen brennt der Server ins Bild (burned). text: die Textspur, die zu sehen
     * ist, -1 ohne, null, solange das Geraet dazu nichts sagt. Beides zugleich gibt es auch, wenn nach dem Laden eine Textspur des Titels davor stehen blieb.
     */
    class Media(
        val id: Int, internal val media: JsonObject?, val phase: Phase, val ended: String?, val itemId: String?, val mediaSourceId: String?, val playSessionId: String?,
        val audioIndex: Int?, val active: List<Int>?, val texts: List<Int>, val text: Int?, val burned: Int?, val positionTicks: Long, val rate: Double,
        val runTimeTicks: Long, val canSeek: Boolean, val clientSeek: Boolean, val at: Long,
    ) {
        val subtitleIndex: Int? get() = burned ?: text
        val isIdle: Boolean get() = phase == Phase.IDLE
    }

    private fun JsonObject?.value(key: String): JsonPrimitive? = this?.get(key) as? JsonPrimitive
    private fun JsonObject?.text(key: String): String? = value(key)?.takeIf { it.isString }?.content
    private fun JsonObject?.int(key: String): Int? = value(key)?.takeIf { !it.isString }?.intOrNull
    private fun JsonObject?.number(key: String): Double = value(key)?.doubleOrNull?.takeIf { it.isFinite() } ?: 0.0
    private fun JsonObject?.isFalse(key: String): Boolean = value(key)?.booleanOrNull == false

    /** Die Nummer index, wenn sie Untertitel nennt, die im Bild stehen muessen, sonst null. */
    private fun burnedIn(texts: List<Int>, index: Int?): Int? = index?.takeIf { it >= 0 && it !in texts }

    /**
     * raw: ein Eintrag aus MEDIA_STATUS, hier `MediaStatus.toJson()` der Google-Bibliothek. before: der Stand davor; was gespielt wird (media), nennt das Geraet
     * nur, wenn es sich aendert. Waehrend der naechste Titel laedt, steht er in extendedStatus; die Bibliothek legt ihn darueber und nennt LOADING als Zustand.
     */
    fun mediaOf(raw: JsonObject?, before: Media? = null, now: Long = System.currentTimeMillis()): Media? {
        raw ?: return null
        val coming = listOf(raw["extendedStatus"] as? JsonObject, raw).firstOrNull { it.text("playerState") == "LOADING" }
        val stand = coming ?: raw
        val id = stand.int("mediaSessionId") ?: raw.int("mediaSessionId") ?: 0
        val same = before?.takeIf { it.id == id }
        val media = stand["media"] as? JsonObject ?: same?.media
        val custom = media?.get("customData") as? JsonObject
        val texts = (media?.get("tracks") as? JsonArray).orEmpty().map { it as? JsonObject }.filter { it.text("type") == "TEXT" }.mapNotNull { it.int("trackId") }
        val active = (if (coming == null) raw["activeTrackIds"] as? JsonArray else null)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull } ?: same?.active
        val phase = if (coming != null) Phase.LOADING else when (raw.text("playerState")) {
            "PLAYING" -> Phase.PLAYING
            "PAUSED" -> Phase.PAUSED
            "BUFFERING" -> Phase.BUFFERING
            else -> Phase.IDLE
        }
        // Einen umgewandelten Strom ohne Liste zaehlt der Empfaenger ab der Stelle, an der er begann
        val from = if (custom.isFalse("canClientSeek")) custom.number("startPositionTicks").roundToLong() else 0L
        val runTimeTicks = custom.number("runtimeTicks").roundToLong().takeIf { it > 0 } ?: (media.number("duration") * TICKS).roundToLong()
        return Media(
            id, media, phase, ended = if (phase == Phase.IDLE) raw.text("idleReason") else null,
            itemId = custom.text("itemId"), mediaSourceId = custom.text("mediaSourceId"), playSessionId = custom.text("playSessionId"),
            audioIndex = custom.int("audioStreamIndex"), active = active, texts = texts, text = active?.let { on -> on.firstOrNull { it in texts } ?: -1 },
            burned = burnedIn(texts, custom.int("subtitleStreamIndex")),
            positionTicks = from + if (coming != null) 0L else (raw.number("currentTime") * TICKS).roundToLong(),
            rate = raw.number("playbackRate").takeIf { it > 0 } ?: 1.0, runTimeTicks = runTimeTicks,
            canSeek = !custom.isFalse("canSeek") && runTimeTicks > 0, clientSeek = !custom.isFalse("canClientSeek"), at = now,
        )
    }

    /** Die Stelle jetzt: waehrend es laeuft, zaehlt sie seit der Meldung (ticks zur Zeit at) weiter. */
    fun positionAt(m: Media, now: Long = System.currentTimeMillis(), ticks: Long = m.positionTicks, at: Long = m.at): Long {
        val ran = if (m.phase == Phase.PLAYING) (maxOf(0L, now - at) * m.rate * (TICKS / 1000)).roundToLong() else 0L
        return if (m.runTimeTicks > 0) minOf(m.runTimeTicks, ticks + ran) else ticks + ran
    }

    private val KEY = Regex("[?&]api_?key=", RegexOption.IGNORE_CASE)

    /**
     * Laedt das Geraet m mit dem Zugang token? Daran und nicht am Titel erkennt die App, was sie selbst gestartet hat: dieselbe Folge startet auch jemand anderes
     * auf demselben Geraet. Nennt die Adresse des Stroms keinen Zugang (eine Datei, die er unmittelbar liest), sagt sie dazu nichts.
     */
    fun isOwn(m: Media, token: String?): Boolean {
        val address = m.media.text("contentId") ?: return true
        return !KEY.containsMatchIn(address) || (!token.isNullOrEmpty() && address.contains(token))
    }

    /** Der laufende Titel aus dem, was das Geraet anzeigt: fuer eine fremde Uebertragung, deren Eintrag dieses Konto nicht lesen darf. */
    fun itemOf(m: Media?): BaseItem? {
        val id = m?.itemId ?: return null
        val meta = m.media?.get("metadata") as? JsonObject
        val series = meta.text("seriesTitle")
        val episode = meta.int("metadataType") == 2 || !series.isNullOrEmpty()
        return BaseItem(id, name = meta.text("title"), type = if (episode) "Episode" else "Movie", seriesName = series, parentIndexNumber = meta.int("season"),
            indexNumber = meta.int("episode"), runTimeTicks = m.runTimeTicks)
    }

    /** Die Uebertragung in der Form der Sitzungen anderer Geraete: so gelten itemLines, titleId, titleThumb und livePositionTicks unveraendert. */
    fun sessionOf(device: String, userId: String?, item: BaseItem?, positionTicks: Long, isPaused: Boolean, now: Long = System.currentTimeMillis()) = Handoff.Session(
        id = "gcast", userId = userId, deviceId = serverDeviceId(receiverName(device)), userName = null, deviceName = device, client = "Chromecast",
        supportsRemoteControl = true,
        nowPlaying = item?.let { Handoff.NowPlaying(it.id, it.type, it.name, it.seriesName, it.parentIndexNumber, it.indexNumber, it.runTimeTicks ?: 0L, it) },
        positionTicks = positionTicks, isPaused = isPaused, lastActivity = now,
    )

    /** "Harbor Lights · S1 · E2" oder der Filmtitel, fuer Fragen und Fehlertexte. */
    fun titleOf(item: BaseItem?): String? = item?.let { Handoff.titleLine(sessionOf("", null, it, 0L, isPaused = false, now = 0L)) }

    /**
     * Ist diese Sitzung des Servers die Uebertragung auf das Geraet dieses Namens, die schon als Kapsel dasteht? "Läuft gerade" zaehlt sie nicht noch einmal.
     * Hat eine andere App sie gestartet, schickte die den Namen womoeglich, wie er ist.
     */
    fun isOwnCast(session: Handoff.Session, deviceName: String?): Boolean =
        !deviceName.isNullOrEmpty() && (session.deviceId == serverDeviceId(receiverName(deviceName)) || session.deviceId == serverDeviceId(deviceName))

    /**
     * Muss das Geraet neu laden, damit es das Gewaehlte spielt? Fassung, Ton und Untertitel im Bild lassen sich nicht umschalten, Textspuren schon (textTracks).
     * Was nicht genannt ist, ist recht. In der Warteschlange waehlt der Server je Folge neu.
     */
    fun needsReload(m: Media, mediaSourceId: String? = null, audioIndex: Int? = null, subtitleIndex: Int? = null): Boolean =
        (m.mediaSourceId != null && mediaSourceId != null && m.mediaSourceId != mediaSourceId) ||
            (audioIndex != null && m.audioIndex != null && m.audioIndex != audioIndex) ||
            (subtitleIndex != null && burnedIn(m.texts, subtitleIndex) != m.burned)

    /** Die Textspur, die zu den gewaehlten Untertiteln gehoert; -1: keine (aus, oder sie stehen im Bild). */
    fun textOf(m: Media, subtitleIndex: Int?): Int = subtitleIndex?.takeIf { it in m.texts } ?: -1

    /** Die Spuren, mit denen nur die Textspur text zu sehen ist: neben ihnen kann dort auch die Bildspur stehen. */
    fun textTracks(m: Media, text: Int): List<Int> = m.active.orEmpty().filter { it !in m.texts } + listOfNotNull(text.takeIf { it >= 0 })

    // ---------- Das Ende am Server ----------

    /**
     * Hat der Server die Stop-Meldung des Empfaengers abgelehnt? ticks: die Stelle, die er dabei nannte. Er rechnet sie aus Sekunden um, manchmal mit Rest, und
     * den nimmt der Server nicht. Dann haelt der die Wiedergabe noch Minuten fuer laufend, deshalb meldet die App das Ende selbst (stopped).
     */
    fun isRefused(ticks: Double?): Boolean = ticks != null && ticks != floor(ticks)

    /** Die Meldung fuer den Server, dass der Titel m an der Stelle positionTicks zu Ende ist. */
    fun stopped(m: Media, positionTicks: Long): String = buildJsonObject {
        put("ItemId", m.itemId)
        put("MediaSourceId", m.mediaSourceId)
        put("PlaySessionId", m.playSessionId)
        put("PositionTicks", positionTicks)
    }.toString()

    /** In wessen Namen: die Angaben, unter denen der Server den Empfaenger kennt. An "Chromecast" erkennt er auch, dass das Token einem anderen Geraet gehoert. */
    data class Identity(val client: String, val device: String, val deviceId: String)

    fun identity(device: String?) = Identity("Chromecast", receiverName(device), serverDeviceId(receiverName(device)))

    // ---------- Welche Adresse der Chromecast bekommt ----------
    // Er steht im selben Netz wie dieses Geraet, fragt aber meist Googles DNS und kennt weder "localhost" noch Namen, die nur das Heimnetz kennt, noch ein VPN

    /** plain: unverschluesselt, obwohl diese App ueber https verbunden ist; das geht nur mit Zustimmung. */
    data class Address(val url: String, val plain: Boolean)

    /** Wer unter einer Adresse antwortet. untrusted: mit einem Zertifikat, dem sonst niemand traut (der Chromecast lehnt es immer ab). */
    data class Found(val id: String?, val untrusted: Boolean = false)

    /**
     * Woraus die Adressen entstehen. used: die, die diese App benutzt; other: die zweite des Profils; home: LocalAddress des Servers; localAddress: die eigene
     * Adresse dieses Geraets in seinem Netz; worked: was mit diesem Geraet und Server zuletzt ging; plainAllowed: unverschluesselt hat jemand erlaubt.
     */
    data class From(
        val used: String, val other: String? = null, val home: String? = null, val serverId: String? = null, val localAddress: String? = null, val worked: String? = null,
        val plainAllowed: Boolean = false,
    )

    private fun HttpUrl.with(host: String): String = newBuilder().host(host).build().toString().trimEnd('/')

    private val LOOPBACK = Regex("localhost|.+\\.localhost|127\\.\\d+\\.\\d+\\.\\d+|::1", RegexOption.IGNORE_CASE)
    private fun isLoopback(host: String) = LOOPBACK.matches(host)

    /** Enger als `Bitrate.ipIsPrivate`, das auch 127.x und 169.254.x zum Heimnetz zaehlt. */
    private val PRIVATE = Regex("^(10\\.|192\\.168\\.|172\\.(1[6-9]|2\\d|3[01])\\.)")
    private fun isPrivate(ip: String) = PRIVATE.containsMatchIn(ip)

    /** Tailscale (100.64.0.0/10) und Adressen, die sich eine Netzwerkkarte ohne Router selbst gibt: erreicht der Fernseher fast nie. */
    private val WEAK = Regex("^(100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\.|169\\.254\\.)")
    private fun isWeak(ip: String) = WEAK.containsMatchIn(ip)

    /**
     * Unter welchen Adressen der Chromecast den Server versuchen soll, eine nach der anderen. Jede wird erst ermittelt, wenn die davor nicht ging.
     * resolve: Name -> IP-Adressen; probe: wer dort antwortet, null: niemand.
     */
    fun addresses(from: From, resolve: suspend (String) -> List<String>, probe: suspend (String) -> Found?): Flow<Address> = flow {
        val secure = from.used.toHttpUrlOrNull()?.isHttps == true
        val offered = mutableListOf<String>()
        val weak = mutableListOf<String>()
        fun isPlain(url: String) = secure && url.toHttpUrlOrNull()?.isHttps == false
        fun known(url: String) = offered.any { ServerAddresses.same(it, url) }
        suspend fun answers(url: String) = ServerAddresses.sameId(probe(url)?.id, from.serverId)
        suspend fun ipsOf(url: HttpUrl) = if (Bitrate.isIpLiteral(url.host)) listOf(url.host) else resolve(url.host)
        suspend fun offer(url: String) {
            // Die Zustimmung gilt dem Heimnetz: ins Internet geht der Zugang nie unverschluesselt, wenn die App selbst https benutzt
            if (known(url) || (isPlain(url) && url.toHttpUrlOrNull()?.let { ipsOf(it) }.orEmpty().let { it.isEmpty() || !it.all(::isPrivate) })) return
            offered += url
            emit(Address(url, isPlain(url)))
        }

        /** So, wie der Chromecast sie kennen kann. Die benutzte (sure) antwortet hier ja; dort zaehlt nur noch, ob ihr Zertifikat gilt. */
        suspend fun forDevice(address: String, sure: Boolean) {
            val url = address.toHttpUrlOrNull() ?: return
            if (isLoopback(url.host)) {
                from.localAddress?.let { url.with(it) }?.takeIf { answers(it) }?.let { offer(it) }
                return
            }
            val ips = ipsOf(url)
            if (!url.isHttps && !Bitrate.isIpLiteral(url.host)) {
                // Ein Rechner mit mehreren Netzen nennt mehrere; welche davon der Fernseher erreicht, zeigt erst der Versuch
                var found = false
                for (at in ips.filter(::isPrivate).map { url.with(it) }) if (answers(at)) { found = true; offer(at) }
                if (found) return
            }
            if (!sure || url.isHttps) {
                val found = probe(address)
                if (found?.untrusted == true || (!sure && !ServerAddresses.sameId(found?.id, from.serverId))) return
            }
            if (ips.isEmpty() || !ips.all(::isWeak)) offer(address) else weak += address
        }

        // Unverschluesselt nur vorweg, wenn es schon erlaubt ist: sonst fragte die App danach, ohne die sichere Adresse versucht zu haben
        if (from.worked != null && (from.plainAllowed || !isPlain(from.worked)) && answers(from.worked)) offer(from.worked)
        for (address in listOfNotNull(from.used, from.other)) forDevice(address, sure = address == from.used)
        // Im Heimnetz, wie der Server sich selbst nennt, oder an seinem ueblichen Port. In einem Container nennt er eine Adresse, die nur dort gilt: deshalb zuletzt
        fun real(address: String?) = address?.toHttpUrlOrNull()?.takeUnless { isLoopback(it.host) }
        val hosts = listOfNotNull(real(from.used), real(from.other), real(from.home))
        val lan = coroutineScope { hosts.map { async { ipsOf(it) } }.awaitAll() }.flatten().filter(::isPrivate).map { "http://$it:8096" }
        for (url in listOfNotNull(from.home?.takeIf { real(it) != null }) + lan + listOfNotNull(from.worked)) if (!known(url) && answers(url)) offer(url)
        for (url in weak) offer(url)
    }
}

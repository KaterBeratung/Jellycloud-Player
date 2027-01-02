package dev.jellycloud.player.app

import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.CastRules
import dev.jellycloud.player.core.CastServer
import dev.jellycloud.player.core.Handoff
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.MediaSource
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.core.PublicInfo
import dev.jellycloud.player.core.UserData
import dev.jellycloud.player.core.UserDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.roundToLong

// Ein Chromecast, Googles Bibliothek und ein Server aus Attrappen im Speicher (Vorbild: test/google-cast-flow.test.js), fuer den Ablauf in `CastHubTest`

internal const val SEC = Handoff.TICKS_PER_SECOND
internal const val HOME = "http://192.168.1.5:8096"

// ---------- Mediathek ----------

private fun audio(index: Int, language: String, default: Boolean = false) = MediaStream(index, "Audio", "aac", language = language, isDefault = default, channels = 2)
private fun subtitles(index: Int, language: String, codec: String = "subrip") = MediaStream(index, "Subtitle", codec, language = language)
private val BOTH = listOf(audio(1, "ger", default = true), audio(2, "eng"), subtitles(3, "ger"), subtitles(4, "eng"), subtitles(5, "eng", "PGSSUB"))
private fun file(id: String, streams: List<MediaStream> = BOTH, name: String = "Datei") = MediaSource(id, name, mediaStreams = listOf(MediaStream(0, "Video", "h264")) + streams)
private fun movie(id: String, name: String, vararg files: MediaSource) = BaseItem(id, name, "Movie", runTimeTicks = 5400 * SEC, mediaSources = files.toList())

/** Folge 2 hat Englisch an erster Stelle. */
internal val EPISODES = listOf(1, 2, 3).map { n ->
    val streams = if (n == 2) listOf(audio(1, "eng"), audio(2, "ger", default = true), subtitles(3, "ger")) else BOTH
    BaseItem("e$n", "Folge $n", "Episode", runTimeTicks = 1800 * SEC, seriesId = "show", seriesName = "Harbor Lights", parentIndexNumber = 1, indexNumber = n,
        mediaSources = listOf(file("e$n-1", streams)))
}
internal val ITEMS = (EPISODES + listOf(
    movie("film", "Iron Meridian", file("film-4k", name = "4K"), file("film-hd", name = "HD")).copy(userData = UserData(playbackPositionTicks = 600 * SEC)),
    movie("other", "Paper Moons", file("other-1")).copy(partCount = 3),
    movie("part2", "Paper Moons 2", file("part2-1")),
    movie("part3", "Paper Moons 3", file("part3-1")),
)).associateBy { it.id }

/** Derselbe Eintrag, nachdem am Server neben jeder Fassung eine arabische Untertiteldatei dazukam: die zaehlt er vor allen eigenen Spuren. */
internal fun BaseItem.withFileBeside() = copy(mediaSources = mediaSources!!.map { s ->
    s.copy(mediaStreams = listOf(subtitles(0, "ara").copy(isExternal = true)) + s.streams.map { it.copy(index = it.index + 1) })
})

/** Die Untertitel, die das Geraet selbst zeichnet; die anderen brennt der Server ins Bild. */
private fun BaseItem.texts() = mediaSources!![0].subtitles.filter { it.codec == "subrip" }.map { it.index }

private fun JsonObject.value(key: String) = this[key] as? JsonPrimitive
private fun JsonObject.at(key: String) = getValue(key) as JsonObject

// ---------- Fernseher ----------

/**
 * Ein Chromecast mit dem Jellyfin-Empfaenger und dessen Eigenheiten (Pruefstand, 27.12.2026): ein neuer Titel beendet den davor sofort, eine Textspur bleibt dabei
 * an, und was er nicht laden kann, sagt er nicht. Die Adresse des Stroms nennt das Token, mit dem geladen wurde. Was ankam: got (Nachrichten an Jellyfin) und
 * asked (alles andere).
 */
class Tv(private val scope: CoroutineScope, private val clock: () -> Long, val items: (String) -> BaseItem? = ITEMS::get) {
    val got = mutableListOf<JsonObject>()
    val asked = mutableListOf<String>()
    /** Unter welchen Adressen er den Server erreicht. */
    var reaches: (String) -> Boolean = { true }
    var loadMs = 5L
    /** Wie oft er sich beim Server gemeldet hat. */
    var seen = 0
    /** Ein Rest, den seine Umrechnung der Stelle laesst und den der Server nicht nimmt. */
    var rest = 0.0
    /** Befolgt keine Befehle. */
    var isDeaf = false
    /** So viele Starts gehen unterwegs verloren: was lief, laeuft weiter. */
    var loses = 0
    var isOff = false
    /** Darum startet er den Empfaenger nicht. */
    var refuses: CastEnd? = null
    var volume = CastVolume(0.5, muted = false, fixed = false, step = 0.05)
    /** Die Sitzung des Empfaengers, null: er laeuft nicht. */
    var sessionId: String? = null
        private set
    /** Die Textspur, die zu sehen ist. */
    var text: Int? = null
    var queue = emptyList<String>()
    var loading: Job? = null
    val libraries = mutableListOf<TvLibrary>()
    private var ids = 0
    private var token: String? = null
    private var playing: Playing? = null

    private class Playing(val id: Int, val item: BaseItem, val source: String, val audio: Int?, val sub: Int?, val token: String, val startTicks: Long) {
        var state = "LOADING"
        var ended: String? = null
        var at = 0.0
        var since = 0L
    }

    val commands get() = got.map { it.command }
    private val JsonObject.command get() = value("command")!!.content
    val itemId get() = playing?.item?.id
    val state get() = playing?.state

    /** Die Starts: Titel, Stelle in Sekunden, Fassung, Ton, Untertitel. Was die App seit der Meldung weitergezaehlt hat, faellt weg. */
    val plays get() = got.filter { it.command == "PlayNow" }.map { m ->
        val o = m.at("options")
        listOf(ids(o).dropLast(1).joinToString(","), (o.value("startPositionTicks")!!.longOrNull!! * 10.0 / SEC).roundToLong() / 10.0, o.value("mediaSourceId")?.content,
            o.value("audioStreamIndex")?.intOrNull, o.value("subtitleStreamIndex")?.intOrNull)
    }
    private fun ids(options: JsonObject) = (options["items"] as JsonArray).map { (it as JsonObject).value("Id")!!.content }
    /** Was zu hoeren und zu sehen ist (Sprachen): er zaehlt nach der Liste, die beim Laden galt. */
    val heard get() = playing!!.let { p ->
        listOf(p.audio, text ?: p.sub?.takeIf { it !in p.item.texts() }).map { n -> p.item.mediaSources!!.first { it.id == p.source }.streams.firstOrNull { it.index == n }?.language }
    }
    fun sent(key: String) = got.map { it.value(key)?.content }
    /** Wohin er springen sollte (Sekunden). */
    val seeks get() = got.filter { it.command == "Seek" }.map { it.at("options").value("position")!!.doubleOrNull }

    private fun Playing.position() = at + if (state == "PLAYING") (clock() - since) / 1000.0 else 0.0

    /** So, wie `GoogleCast` den Medienstand weitergibt: waehrend der naechste Titel laedt, steht der schon da. */
    fun status(): JsonObject? = playing?.let { p ->
        buildJsonObject {
            put("mediaSessionId", p.id)
            put("playerState", p.state)
            p.ended?.let { put("idleReason", it) }
            put("playbackRate", 1)
            put("currentTime", p.position())
            if (p.state != "LOADING") putJsonArray("activeTrackIds") { text?.let { add(it) } }
            putJsonObject("media") {
                put("contentId", "http://server/Videos/${p.item.id}/stream.mp4?ApiKey=${p.token}")
                put("duration", p.item.runTimeTicks!! / SEC)
                putJsonObject("metadata") { put("title", p.item.name) }
                putJsonArray("tracks") { p.item.texts().forEach { addJsonObject { put("trackId", it); put("type", "TEXT") } } }
                putJsonObject("customData") {
                    put("itemId", p.item.id)
                    put("mediaSourceId", p.source)
                    put("audioStreamIndex", p.audio)
                    put("subtitleStreamIndex", p.sub)
                    put("runtimeTicks", p.item.runTimeTicks)
                    put("startPositionTicks", p.startTicks)
                    put("canSeek", true)
                    put("canClientSeek", true)
                }
            }
        }
    }

    private fun tell() = libraries.toList().forEach { it.heard(this) }
    fun say(type: String, data: JsonObject = JsonObject(emptyMap())) {
        val message = buildJsonObject { put("type", type); put("data", data) }.toString()
        libraries.toList().forEach { it.messages.tryEmit(message) }
    }

    /** Meldet einen neuen Medienstand. */
    fun report(state: String? = null, ended: String? = null, at: Number? = null) {
        val p = playing ?: return
        p.at = at?.toDouble() ?: p.position()
        p.since = clock()
        if (state != null) p.state = state
        p.ended = ended
        tell()
    }

    /** Jemand startet den Empfaenger. */
    fun start() {
        playing = null
        token = null
        sessionId = "sitzung-${++ids}"
    }

    fun load(id: String, startTicks: Long = 0, source: String? = null, audio: Int? = null, sub: Int? = null, token: String = this.token ?: "fremd") {
        val item = items(id)!!
        val first = item.mediaSources!![0]
        begin(id, startTicks, source ?: first.id!!, audio ?: first.defaultAudio!!.index, sub, token)
        text = (sub.takeIf { it in item.texts() } ?: text)?.takeIf { it in item.texts() }
        report("PLAYING", at = startTicks.toDouble() / SEC)
    }

    /** Laedt einen Titel; bis `load` bleibt es dabei. */
    fun begin(id: String, startTicks: Long = 0, source: String = "", audio: Int? = null, sub: Int? = null, token: String = "geheim") {
        playing = Playing(++ids, items(id)!!, source, audio, sub, token, startTicks)
        tell()
    }

    /** Zu Ende, bevor der Titel es war; die Stelle meldet er dem Server. */
    fun end() {
        val p = playing?.takeIf { it.state != "IDLE" } ?: return
        report("IDLE", "CANCELLED")
        val ticks = p.at * SEC + rest
        say("playbackstop", buildJsonObject { putJsonObject("PlayState") { if (rest == 0.0) put("PositionTicks", ticks.roundToLong()) else put("PositionTicks", ticks) } })
    }

    /** Der Titel ist zu Ende; hat die Warteschlange noch einen, beginnt der nach ms mit den Spuren des Servers. null: er kommt nie. */
    fun finish(ms: Long? = 5) {
        report("IDLE", "FINISHED")
        val next = queue.firstOrNull()
        queue = queue.drop(1)
        if (next != null && next != CastRules.NO_ITEM && ms != null) scope.launch { delay(ms); load(next) }
    }

    /** Der Empfaenger ist fort: beendet (USER) oder von selbst bzw. durch eine andere App (TAKEN). */
    fun quit(why: CastEnd = CastEnd.TAKEN) {
        loading?.cancel()
        sessionId = null
        playing = null
        text = null
        libraries.toList().forEach { it.ended(why) }
    }

    fun told(m: JsonObject) {
        got += m
        val o = m.at("options")
        when (val command = m.command) {
            "PlayNow" -> {
                val ids = ids(o)
                check(ids.last() == CastRules.NO_ITEM) { "sonst liegt der Startbildschirm ueber dem naechsten Film" }
                if (loses-- > 0) return
                end()
                if (!reaches(m.value("serverAddress")!!.content)) return
                seen++
                token = m.value("accessToken")!!.content
                loading?.cancel()
                loading = scope.launch {
                    delay(loadMs)
                    queue = ids.drop(1)
                    load(ids[0], o.value("startPositionTicks")!!.longOrNull!!, o.value("mediaSourceId")?.content, o.value("audioStreamIndex")?.intOrNull, o.value("subtitleStreamIndex")?.intOrNull)
                }
            }
            else -> if (!isDeaf) when (command) {
                "Pause" -> report("PAUSED")
                "Unpause" -> report("PLAYING")
                "Seek" -> report(at = o.value("position")!!.doubleOrNull)
                "Stop" -> scope.launch { delay(5); end() }
                "SetSubtitleStreamIndex" -> show(o.value("index")!!.intOrNull!!)
                else -> error("unbekannter Befehl $command")
            }
        }
    }

    fun show(index: Int) {
        text = index.takeIf { it >= 0 }
        report()
    }
}

/**
 * Googles Bibliothek zwischen App und Fernsehern: sie haelt eine Verbindung, startet dafuer den Empfaenger oder tritt ihm bei, und nach einer Unterbrechung
 * meldet sie sich selbst wieder (`back`) oder gibt auf (`ended`).
 */
class TvLibrary(private val scope: CoroutineScope, private val tvs: Map<CastDevice, Tv>) : CastDevices {
    override val devices = MutableStateFlow(emptyList<CastDevice>())
    override val link = MutableStateFlow<CastLink>(CastLink.Off())
    override val media = MutableStateFlow<JsonObject?>(null)
    override val volume = MutableStateFlow<CastVolume?>(null)
    override val messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
    var receiver: String? = null
    val searches = mutableListOf<Boolean>()
    /** Haelt das Verbinden auf. */
    var gate: CompletableDeferred<Unit>? = null
    private var tv: Tv? = null
    private var dialing: Job? = null
    private var leaving: Job? = null

    override fun useReceiver(appId: String) { receiver = appId }
    override fun search(active: Boolean) {
        searches += active
        if (active) devices.value = tvs.keys.toList()
    }

    override fun report() = "nachgebaut"

    override fun connect(device: CastDevice) {
        check(link.value is CastLink.Off) { "erst trennen" }
        link.value = CastLink.Connecting(device)
        val tv = tvs.getValue(device)
        dialing = scope.launch {
            delay(20)
            gate?.await()
            if (tv.isOff) return@launch ended(CastEnd.FAILED)
            tv.refuses?.let { return@launch ended(it) }
            if (tv.sessionId == null) {
                tv.asked += "LAUNCH"
                tv.start()
            }
            bind(tv, device)
        }
    }

    private fun bind(tv: Tv, device: CastDevice) {
        this.tv = tv.also { it.libraries += this }
        media.value = tv.status()
        volume.value = tv.volume
        link.value = CastLink.On(device, tv.sessionId!!)
    }

    /** Hoert dem Fernseher nicht mehr zu, etwa weil die App zu ist. */
    fun drop() {
        tv?.libraries?.remove(this)
        tv = null
    }

    override fun disconnect(stop: Boolean) {
        dialing?.cancel()
        if (link.value is CastLink.Connecting) return ended(CastEnd.USER)
        if (leaving?.isActive == true) return // eine Sitzung endet nur einmal
        val tv = tv
        leaving = scope.launch {
            delay(5) // die Bibliothek sagt es erst gleich
            if (stop && tv != null) {
                tv.asked += "STOP"
                drop()
                tv.quit(CastEnd.USER)
            }
            ended(CastEnd.USER)
        }
    }

    fun ended(why: CastEnd) {
        drop()
        link.value = CastLink.Off(why)
        media.value = null
        volume.value = null
    }

    /** Das Netz ist weg. */
    fun cut() {
        val device = (link.value as? CastLink.On ?: return).device
        drop()
        link.value = CastLink.Lost(device)
    }

    /** Wieder da; beim Start der App die Verbindung, die sie zuletzt hatte. */
    fun back(device: CastDevice) = bind(tvs.getValue(device), device)

    fun heard(tv: Tv) { if (tv === this.tv) media.value = tv.status() }

    override suspend fun send(message: String): Boolean {
        val tv = tv ?: return false
        tv.told(JellyJson.parseToJsonElement(message) as JsonObject)
        return true
    }
    override suspend fun refresh() {
        delay(1)
        tv?.let(::heard)
    }

    private fun ask(text: String, then: Tv.() -> Unit = {}) { tv?.let { it.asked += text; it.then() } }
    override fun play() = ask("PLAY") { report("PLAYING") }
    override fun pause() = ask("PAUSE") { report("PAUSED") }
    override fun seek(ms: Long) = ask("SEEK $ms") { report(at = ms / 1000.0) }
    override fun setTracks(ids: List<Int>) = ask("TRACKS $ids") { show(ids.firstOrNull() ?: -1) }
    override fun setVolume(level: Double) = turn("VOLUME") { it.copy(level = level) }
    override fun setMuted(muted: Boolean) = turn("MUTE") { it.copy(muted = muted) }
    private fun turn(text: String, next: (CastVolume) -> CastVolume) = ask(text) {
        volume = next(volume)
        this@TvLibrary.volume.value = volume
    }
}

// ---------- Server ----------

/** Der angemeldete Server dieser App. stops: die Enden, die sie ihm an Stelle des Empfaengers gemeldet hat. */
class TvServer(private val tv: Tv, override val baseUrl: String = HOME, override val userId: String = "nutzer", override val token: String = "geheim") : CastServer {
    override val deviceId = "handy"
    /** Haelt die Antwort auf einen Eintrag auf. */
    var gate: CompletableDeferred<Unit>? = null
    /** Haelt die Antwort auf die Folgen auf. */
    var episodes: CompletableDeferred<Unit>? = null
    var isGone = false
    /** So viele Anfragen nach einem Eintrag erreichen ihn nicht: ein Aussetzer. */
    var drops = 0
    /** Zu diesen antwortet er nie. */
    val silent = mutableSetOf<String>()
    /** Die Eintraege, nach denen die App fragte. */
    val reads = mutableListOf<String>()
    val stops = mutableListOf<List<Any?>>()

    override suspend fun getMe() = UserDto(userId)
    override suspend fun getPublicInfo() = PublicInfo("S1", version = "12.4.0", localAddress = HOME)
    override suspend fun getItem(id: String): BaseItem {
        reads += id
        gate?.await()
        if (drops > 0 || id in silent) { drops--; throw JellyfinError("Netzwerkfehler", code = JellyfinError.Code.OFFLINE) }
        return tv.items(id)?.takeUnless { isGone } ?: throw JellyfinError("Server antwortet nicht")
    }
    override suspend fun getEpisodes(seriesId: String, seasonId: String?, limit: Int?, full: Boolean, from: String?): List<BaseItem> {
        episodes?.await()
        return EPISODES.map { tv.items(it.id)!! }
    }
    override suspend fun additionalParts(id: String) = listOf(ITEMS.getValue("part2"), ITEMS.getValue("part3"))
    override suspend fun lastSeen(deviceId: String) = "${tv.seen}"
    override suspend fun reportStopped(report: String, identity: CastRules.Identity?) {
        val o = JellyJson.parseToJsonElement(report) as JsonObject
        stops += listOf(o.value("ItemId")!!.content, o.value("PositionTicks")!!.longOrNull!! / SEC, identity!!.client, identity.device)
    }
}

package dev.jellycloud.player.app

import dev.jellycloud.player.app.CastState.AskKind
import dev.jellycloud.player.app.CastState.ErrorCode
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Bitrate
import dev.jellycloud.player.core.CastRules
import dev.jellycloud.player.core.CastServer
import dev.jellycloud.player.core.Handoff
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.Media
import dev.jellycloud.player.core.MediaSource
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.core.MovieParts
import dev.jellycloud.player.core.PlaybackPlanner
import dev.jellycloud.player.core.ServerAddresses
import dev.jellycloud.player.core.StopReports
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.core.TrackLabel
import dev.jellycloud.player.core.TrackWish
import dev.jellycloud.player.core.UiLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.math.abs

/** Was die Uebertragung vom Rest der App braucht (`AppModel`); Tests bauen es nach. */
interface CastHome {
    /** Das angemeldete Konto und sein Profil; null: niemand. */
    val server: CastServer?
    val account: StoredAccount?
    val prefs: AppPrefs
    /** Gibt es Google Cast auf diesem Geraet? */
    val isHere: Boolean
    /** Oeffnet Google Cast; null, wenn das nicht geht. */
    suspend fun open(): CastDevices?
    suspend fun network(): Bitrate.Network?
    suspend fun resolve(host: String): List<String>
    suspend fun probe(url: String): CastRules.Found?
    /** Gilt die Anmeldung nicht mehr, sagt das die App selbst: dann true. */
    suspend fun isExpired(server: CastServer, e: Exception): Boolean
    fun playHere(request: PlayRequest)
    /** Nur Befehl, Kennungen und Dauer, nie eine Nachricht im Ganzen: darin steht das Token. */
    fun log(text: String)
}

/**
 * Die Uebertragung auf ein Google-Cast-Geraet (Plan-Chromecast.md, Abschnitte 3 bis 7): ihr Zustand fuer die Oberflaeche und der ganze Ablauf. Es spielt der
 * Empfaenger des Jellyfin-Projekts; diese App sagt ihm nur, was. Die Regeln (Nachrichten, Medienstand, Adressen) stehen in `CastRules`, das Geraet liegt hinter
 * `CastDevices`. Derselbe Ablauf unter Windows: src/main/google-cast.js.
 *
 * Eine Verbindung (`Link`) und ein Titel darauf (`Run`) sind je ein eigenes Objekt mit allem, was dazugehoert, auch mit dem, was noch auf eine Antwort wartet:
 * das endet mit ihm. Den alten Medienstand vom neuen trennt seine Nummer (mediaSessionId).
 *
 * Google Cast selbst oeffnet sich erst, wenn jemand die Geraeteliste aufschlaegt oder eine Uebertragung vielleicht noch laeuft: ab dann sammelt Googles
 * Bibliothek eigene Nutzungsdaten. Von selbst beendet die App nichts: schliesst sie, spielt der Fernseher weiter. Nur vom Hauptthread benutzen.
 */
class CastHub(
    private val scope: CoroutineScope, private val home: CastHome, private val memory: CastMemory, private val online: Flow<Boolean>,
    private val t: Timings = Timings(), private val now: () -> Long = System::currentTimeMillis,
) {
    /** Fristen in ms, dieselben wie unter Windows; Tests verkuerzen sie. */
    data class Timings(
        /** So lange ohne neuen Medienstand: hat der Server etwas vom Empfaenger gehoert? */
        val silence: Long = 10_000,
        /** Wenn ja, hoechstens so lange. */
        val load: Long = 60_000,
        /** So lange gilt ein Befehl in der Anzeige, ohne dass das Geraet ihn bestaetigt. */
        val confirm: Long = 3_000,
        /** So lange zwischen zwei Titeln der Warteschlange. */
        val between: Long = 20_000,
        /** Angehalten, ohne dass diese App es wollte: folgt gleich etwas anderes? */
        val grace: Long = 2_000,
        /** So lange wartet "Beenden", bis der Empfaenger angehalten hat, und danach so lange, bis er dem Server die Stelle gemeldet hat. */
        val stop: Long = 1_500,
        val report: Long = 1_000,
        /** So lange wartet ein Titel darauf, dass die Verbindung wieder steht (`hurry`). */
        val reconnect: Long = 10_000,
        /** Eine Antwort, ohne die es auch weitergeht. */
        val answer: Long = 3_000,
        /** So oft fragt die App nach der Stelle: die Anzeige zaehlt hoechstens 12 s allein weiter. */
        val poll: Long = 10_000,
        /** Beim Ziehen geht in diesem Takt nur der letzte Wert hinaus. */
        val seek: Long = 400,
        val volume: Long = 100,
        /** So lange braucht das Geraet hoechstens, um die neue Lautstaerke zu melden. */
        val settle: Long = 1_000,
        /** Nach so viel vergeblicher Suche sagt die Geraeteliste, woran es liegen kann. */
        val patience: Long = 5_000,
        /** So lange kann eine Uebertragung noch laufen, von der die App beim Start weiss. */
        val remember: Long = 12 * 3_600_000L,
    )

    // ---------- Verbindung und Titel ----------

    private enum class Stage { CONNECTING, ON, LOST }

    /** Was gleich spielen soll: ein Titel oder der aus dem laufenden Player; dann haelt `handover` dort Stelle und Spuren fest und schliesst ihn. */
    private class Wanted(val title: String?, val play: PlayRequest?, val run: Run? = null, val handover: () -> PlayRequest? = { play })

    /** Ein Wert, den die Anzeige schon zeigt, bevor das Geraet ihn meldet; bleibt das aus, gilt wieder sein Stand. */
    private class Hope<T>(val value: T, val at: Long)
    private class Asked(val at: Long, val after: Int)
    private class Swap(val index: Int)
    private class Guest(val id: String?) { var item: BaseItem? = null }
    private class Failed(val device: CastDevice, val userId: String?, val wanted: Wanted)

    private inner class Link(val device: CastDevice, var server: CastServer, var wanted: Wanted?, var renewed: Boolean) {
        /** Was mit der Verbindung endet. */
        val scope = CoroutineScope(this@CastHub.scope.coroutineContext + SupervisorJob(this@CastHub.scope.coroutineContext[Job]))
        var stage = Stage.CONNECTING
        /** Ab jetzt gehoert ihr, was die Bibliothek verbunden haelt. */
        var isDialed = false
        /** Bereit, aber wie es weitergeht, steht noch nicht fest (`arrived`). */
        var arriving = false
        /** Die Sitzung des Empfaengers. */
        var sessionId: String? = null
        var media: CastRules.Media? = null
        /** Der letzte Stand, bei dem etwas lief. */
        var played: CastRules.Media? = null
        /** Der Eintrag zu einer fremden Uebertragung. */
        var guest: Guest? = null
        /** Unter dieser Adresse erreicht das Geraet den Server. */
        var url: String? = null
        var run: Run? = null
        val sent = mutableListOf<Run>()
        /** Ein Wechsel der Textspur ist unterwegs. */
        var swap: Swap? = null
        var paused: Hope<Boolean>? = null
        var position: Hope<Long>? = null
        /** Ein Titel ist geschickt, und der Empfaenger hat dazu noch nichts gesagt. */
        var asked: Asked? = null
        /** Der Empfaenger beginnt neu (`restart`). */
        var restart: Job? = null
        val isRestarting get() = restart != null
        /** Gibt gleich auf: ein Titel wartet, und die Verbindung ist weg (`hurry`). */
        var late: Job? = null
        /** Entscheidet gleich, ob noch etwas kommt (`idle`). */
        var over: Job? = null
        /** Die Stelle in seiner letzten Stop-Meldung an den Server. */
        var stopTicks: Double? = null
        /** Der Medienstand, dessen Ende die App dem Server gemeldet hat. */
        var reported: Int? = null
    }

    /** Ein Titel auf dem Geraet. Eine data class nur zum Abwandeln (`copy`): ob es derselbe ist, sagt `===`, und was im Rumpf steht, beginnt mit jeder Kopie neu. */
    private data class Run(
        /** Aendert sich nur, wenn die App die Spuren des Titels davor erst danach erfaehrt (`learn`). */
        var request: PlayRequest,
        var item: BaseItem = request.item,
        var partsOf: String? = request.partsOf,
        var source: MediaSource? = null,
        /** Der Name der Fassung, auch ueber einen Titel mit nur einer hinweg. */
        var version: String? = null,
        var choice: TrackWish.Choice = request.choice,
        var audio: Int? = null,
        /** -1: aus, null: der Server waehlt. */
        var subtitles: Int? = -1,
        var startTicks: Long = 0,
        /** Was der Empfaenger bekam; queue: was davon noch von selbst weiterspielt, auch wenn diese App zu ist; upcoming: die folgenden Folgen. */
        var ids: List<String> = emptyList(),
        var queue: List<BaseItem> = emptyList(),
        var upcoming: List<BaseItem> = emptyList(),
        /** An wen der Empfaenger sich halten soll: Adresse und Konto, fuer die ganze Wiedergabe dieselben. */
        var who: CastRules.Who? = null,
        /** So nennt sich der Server selbst (LocalAddress). */
        var home: String? = null,
        var loading: Boolean = true,
        /** War angehalten und soll es nach dem Laden wieder sein. */
        val hold: Boolean = false,
        /** Die Fassung, wie das Geraet sie beim Laden bekam, wenn die App das nur noch aus ihrer Ablage weiss (`recall`). */
        val loaded: MediaSource? = null,
    ) {
        /** Sein Medienstand und der davor. */
        var mediaId: Int? = null
        var after = 0
        /** Der Empfaenger meldet einen Fehler. */
        var trouble = false
        /** Eben geladen: die Textspur stimmt vielleicht noch nicht (`followText`). */
        var fresh = false
        /** Zu Ende, der naechste der Warteschlange kommt gleich. */
        var over = false
        /** Wann sich der Empfaenger zuletzt beim Server meldete. */
        var heard: String? = null
        /** Der Titel davor, solange die App dessen Spuren nicht kennt. */
        var before: Run? = null
        var job: Job? = null
        val playing get() = subtitles?.takeIf { source != null }?.let { Media.StreamChoice(audio, it) }
    }

    /** Der Titel laeuft dort nicht (code): kein weiterer Versuch. */
    private class Unplayable(val code: ErrorCode = ErrorCode.MEDIA) : Exception()

    private val isIdle: (CastRules.Media?) -> Boolean = { it == null || it.isIdle }
    /** Dort laeuft etwas, das nicht diese App gestartet hat. */
    private fun isForeign(link: Link) = link.run == null && !isIdle(link.media)
    /** Kann die App dort gleich etwas abspielen, ohne zu warten oder zu fragen? */
    private fun isReady(link: Link) = link.stage == Stage.ON && !link.arriving && !isForeign(link)
    private fun Link.hasSent(run: Run) = sent.any { it === run }
    /** Der Start, zu dem gehoert, was dort steht: der Titel ist dabei, der Medienstand juenger, und diese App hat ihn geladen. */
    private fun startOf(link: Link): Run? = link.media?.let { m -> link.sent.lastOrNull { m.itemId in it.ids && m.id > it.after && CastRules.isOwn(m, it.who?.token) } }
    /** Was das Geraet zuletzt von dieser App bekam: solange sie den naechsten Titel erst holt, der davor. */
    private fun sentRun(link: Link): Run? = link.run?.let { run -> startOf(link) ?: run.takeIf { link.hasSent(it) } }
    private val how get() = TrackWish.How(home.prefs.streamPrefs, Locale.getDefault().language, null)

    // ---------- Zustand ----------

    private val _state = MutableStateFlow(CastState(available = home.isHere))
    val state: StateFlow<CastState> = _state.asStateFlow()

    /** Der einzige Weg, den Zustand zu aendern; Tests der Oberflaeche setzen ihn damit unmittelbar. */
    internal fun change(next: CastState.() -> CastState) = _state.update(next)

    private var devices: CastDevices? = null
    private var opening: Deferred<CastDevices?>? = null
    private var link: Link? = null
    /** Zu wem gehoert, was die Bibliothek meldet, bis sie die Verbindung loest: auch zu einer, die hier schon vorbei ist ("Beenden" laeuft noch). */
    private var attached: Link? = null
    /** "Beenden" laeuft noch: erst danach verbindet sich die App neu. */
    private var ending: Job? = null
    private var asking: CompletableDeferred<Boolean>? = null
    /** Der Titel zum gezeigten Fehler: er laesst sich auch ohne Verbindung noch einmal versuchen oder hier abspielen. */
    private var failed: Failed? = null
    private var seq = 0
    private var search: Job? = null
    /** Fragt das Konto nach seinem Empfaenger. */
    private var receiver: Job? = null
    private var settling: Job? = null
    /** Schlaegt nach jeder Meldung des Geraets: so lange wartet `until`. */
    private val beat = MutableStateFlow(0)
    private val seeks = Latest(t.seek)
    private val volumes = Latest(t.volume)

    private fun phaseOf(link: Link): CastPhase {
        val (run, media) = link.run to link.media
        val shown = when (media?.phase) {
            null, CastRules.Phase.IDLE -> CastPhase.READY
            CastRules.Phase.LOADING -> CastPhase.LOADING
            CastRules.Phase.PLAYING -> CastPhase.PLAYING
            CastRules.Phase.PAUSED -> CastPhase.PAUSED
            CastRules.Phase.BUFFERING -> CastPhase.BUFFERING
        }
        return when {
            // Dort lief nichts: fuer den Nutzer beginnt die Verbindung von vorn
            link.stage == Stage.LOST -> if (link.wanted != null && run == null && isIdle(media)) CastPhase.CONNECTING else CastPhase.LOST
            link.stage == Stage.CONNECTING || (link.arriving && !isForeign(link)) -> CastPhase.CONNECTING
            run != null && (run.loading || isIdle(media)) -> CastPhase.LOADING
            shown == CastPhase.READY || shown == CastPhase.LOADING -> shown
            else -> when (link.paused.current()?.value) {
                null -> shown
                true -> CastPhase.PAUSED
                false -> if (shown == CastPhase.PAUSED) CastPhase.PLAYING else shown
            }
        }
    }

    /** Uebertraegt, was die Verbindung weiss, in den Zustand der Oberflaeche. */
    private fun publish() {
        val link = link ?: return change {
            copy(phase = CastPhase.OFF, device = null, mine = true, session = null, canSeek = false, hasNext = false, tracks = null, volume = null)
        }
        val phase = phaseOf(link)
        if (phase == CastPhase.CONNECTING) return change {
            copy(phase = phase, device = link.device, mine = true, session = null, canSeek = false, hasNext = false, tracks = null, volume = null)
        }
        val (run, media) = link.run to link.media
        // Zwischen zwei Folgen steht schon die naechste da
        val item = if (run != null) run.queue.firstOrNull()?.takeIf { run.over } ?: run.item else if (isIdle(media)) null else link.guest?.item ?: CastRules.itemOf(media)
        val isPaused = phase == CastPhase.PAUSED || (phase == CastPhase.LOST && media?.phase == CastRules.Phase.PAUSED)
        val level = devices?.volume?.value
        change {
            copy(
                phase = phase, device = link.device, mine = !isForeign(link),
                session = CastRules.sessionOf(link.device.name, link.server.userId, item, position(link), isPaused, now()),
                canSeek = canSeek(link), hasNext = run?.upcoming?.isNotEmpty() == true, tracks = tracks(link),
                // Solange der Regler sich bewegt, spraenge er sonst auf alte Werte, und waehrend der Empfaenger neu beginnt, verschwaende er
                volume = if (settling?.isActive == true || (level == null && link.isRestarting)) volume else level,
            )
        }
    }

    /** Wo der Titel steht; laeuft er nicht (mehr), wo er beginnt oder zuletzt war. */
    private fun position(link: Link, run: Run? = link.run): Long {
        val idle = isIdle(link.media)
        if (run != null && (run.over || idle || run.loading || run !== link.run)) return if (run.over) 0 else run.startTicks
        return if (idle) 0 else deviceAt(link)
    }

    /** Wo das Geraet gerade ist; ein Sprung gilt schon, bevor es ihn bestaetigt. */
    private fun deviceAt(link: Link): Long {
        val m = link.media ?: return 0
        val to = link.position.current() ?: return CastRules.positionAt(m, now())
        return CastRules.positionAt(m, now(), to.value, to.at)
    }

    private fun canSeek(link: Link): Boolean {
        val m = link.media?.takeUnless { it.isIdle || it.phase == CastRules.Phase.LOADING } ?: return false
        return link.run?.loading != true && m.canSeek && (link.run != null || m.clientSeek)
    }

    private fun tracks(link: Link): CastState.Tracks? {
        val run = link.run?.takeUnless { it.over } ?: return null
        val source = run.source ?: return null
        fun rows(list: List<MediaStream>, kind: String) = list.map { CastState.Track(it.index, TrackLabel.menuTitle(it, kind, list)) }
        return CastState.Tracks(rows(source.audios, UiLanguage.text("Ton", "Audio")), rows(source.subtitles, UiLanguage.text("Untertitel", "Subtitles")), run.audio,
            link.swap?.index ?: run.subtitles ?: -1, busy = link.swap != null || run.loading)
    }

    /**
     * missed: der Titel, der deshalb nicht laeuft. Den aus dem Player (`handover`) spielt der weiter, er ist nicht verloren. Ein Fehler ohne Titel verdraengt den
     * gezeigten mit einem nicht: der laesst sich noch versuchen, auch wenn die Verbindung inzwischen zu Ende ist.
     */
    private fun fail(code: ErrorCode, link: Link, missed: Wanted? = null) {
        home.log("Fehler $code")
        val lost = missed?.takeIf { it.play != null }
        if (lost == null && failed != null) return
        failed = lost?.let { Failed(link.device, link.server.userId, it) }
        change { copy(error = CastState.Error(++seq, code, link.device.name, lost?.title)) }
    }

    fun dismissError() {
        failed = null
        change { copy(error = null) }
    }

    /** Eine Frage an den Nutzer; true bei "ja". Eine neue ersetzt die alte, und mit dem, was auf die Antwort wartet, verfaellt sie. */
    private suspend fun question(link: Link, kind: AskKind, title: String? = null, next: String? = null): Boolean {
        val answer = CompletableDeferred<Boolean>()
        asking?.complete(false)
        asking = answer
        change { copy(ask = CastState.Ask(++seq, kind, link.device.name, title, next)) }
        try {
            return answer.await()
        } finally {
            if (asking === answer) {
                asking = null
                change { copy(ask = null) }
            }
        }
    }

    /** Antwort auf `state.ask`. */
    fun answer(yes: Boolean) { asking?.complete(yes) ?: change { copy(ask = null) } }

    // ---------- Von aussen ----------

    /**
     * Sucht nur, solange die Geraeteliste offen ist (C8); noch einmal true sucht von vorn. Oeffnet Google Cast, wenn es noch zu ist; geht das nicht, ist auch
     * nichts zu finden.
     */
    fun search(on: Boolean) {
        search?.cancel()
        change { copy(searching = on, nothingFound = false) }
        if (!on) {
            devices?.search(false)
            return
        }
        search = scope.launch {
            launch { online.collect { change { copy(noNetwork = !it) } } }
            val d = opened()
            if (d != null) {
                if (link == null) askReceiver(d)
                d.search(true)
                delay(t.patience)
            }
            change { copy(nothingFound = devices.isEmpty()) }
            // Warum nichts da ist, sieht man der Liste nicht an; teilen laesst es sich unter "Info"
            if (state.value.nothingFound) home.log("Suche ohne Geraet: " + (d?.report() ?: "die Bibliothek laesst sich nicht oeffnen"))
        }
    }

    /** Welchen Empfaenger das Konto verlangt; ohne Antwort bleibt es beim bisherigen. Er steht vor dem Verbinden fest: ein Wechsel beendet eine Verbindung. */
    private fun askReceiver(d: CastDevices) {
        receiver?.cancel()
        receiver = scope.launch {
            val me = orNull { home.server?.getMe() }
            if (me != null && link?.stage != Stage.ON) d.useReceiver(CastRules.receiverId(me))
        }
    }

    /** Ein Geraet der Liste gewaehlt. Was auf dem davor lief, geht dort weiter. */
    fun connect(id: String) { found(id)?.let { join(it, null) } }

    private fun found(id: String) = state.value.devices.firstOrNull { it.id == id }

    /** Geht diese Wiedergabe auf den Fernseher? Sobald ein Geraet gewaehlt ist, ausser jemand will sie ausdruecklich hier. */
    fun takes(request: PlayRequest): Boolean = link != null && !request.here

    /** Spielt einen Titel auf dem verbundenen Geraet. Steht die Verbindung noch nicht, wartet er auf sie. */
    fun play(request: PlayRequest) {
        val link = link ?: return
        if (link.wanted?.play == request) return // ein zweiter Tipp
        if (link.run?.let { it.loading && it.request == request } != true) return queue(link, Wanted(CastRules.titleOf(request.item), request))
        // Er laedt schon. Ohne Verbindung wartet er ab jetzt nicht laenger als ein neuer
        if (link.stage != Stage.LOST) return
        link.wanted = null
        hurry(link)
    }

    /** Spielt wanted, sobald es geht: nach dem Verbinden oder der Frage, ob es dort etwas ersetzen darf. */
    private fun queue(link: Link, wanted: Wanted) {
        if (isReady(link) && wanted.play != null) return start(link, wanted.play)
        link.wanted = wanted
        if (link.stage == Stage.LOST) hurry(link)
        if (link.arriving) asking?.complete(false) // die offene Frage galt dem Titel davor
        else if (link.stage == Stage.ON) link.scope.launch { arrived(link) }
        publish()
    }

    /**
     * Die Verbindung ist weg, und ein Titel wartet auf sie: kommt sie nicht bald wieder, laeuft er nicht. Von neuem verbinden darf sich die App dafuer nicht, das
     * startete den Empfaenger auch ueber einer anderen App, die dort inzwischen laeuft.
     */
    private fun hurry(link: Link) {
        link.late?.cancel()
        link.late = link.scope.launch {
            delay(t.reconnect)
            leave(link, ErrorCode.UNREACHABLE)
        }
    }

    /**
     * Der Titel aus dem laufenden Player geht auf diesem Geraet weiter: erst verbinden, dann `handover` (der Player haelt Stelle und Spuren fest und schliesst),
     * dann dort abspielen. Scheitert das Verbinden oder will jemand den Titel dort nicht ersetzen, bleibt der Player, wie er ist.
     */
    fun takeOver(id: String, title: String?, handover: () -> PlayRequest?) {
        join(found(id) ?: return, Wanted(title, null, handover = handover))
    }

    /** Der Player ist zu: was er dort weiterspielen lassen wollte (`takeOver`), beginnt nicht mehr, und danach fragt auch niemand mehr. Die Verbindung bleibt. */
    fun dropTakeOver() {
        val link = link?.takeIf { it.wanted != null && it.wanted?.play == null } ?: return
        link.wanted = null
        if (link.run?.loading != true) link.late?.cancel() // sonst wartet noch ein eigener Titel auf die Verbindung
        if (link.arriving) asking?.complete(false)
        publish()
    }

    /**
     * Ist das die Sitzung, die der Empfaenger waehrend dieser Uebertragung beim Server hat? Er meldet sich dort als "Chromecast" unter dem Konto, mit dem
     * gestartet wurde.
     */
    fun shows(s: Handoff.Session): Boolean {
        val here = state.value.session?.takeIf { state.value.playing } ?: return false
        if (CastRules.isOwnCast(s, state.value.device?.name)) return true
        return s.client == "Chromecast" && Handoff.sameId(s.nowPlaying?.id, here.nowPlaying?.id) && (here.userId == null || Handoff.sameId(s.userId, here.userId))
    }

    /** "Übertragung beenden". Eine eigene haelt erst an, damit der Server die Stelle erfaehrt; von einer fremden trennt sich die App nur. */
    fun stop() {
        val link = link ?: return
        if (link.stage == Stage.CONNECTING || link.arriving) leave(link) else finish(link)
    }

    /** "Trennen" (der Fernseher spielt weiter) oder das Verbinden abbrechen. */
    fun disconnect() {
        val link = link ?: return
        if (link.stage == Stage.CONNECTING || link.arriving) leave(link) else detach(link)
    }

    /** "Hier fortsetzen": dort ist Schluss, hier geht es an derselben Stelle weiter. */
    fun here() {
        val link = steerable() ?: return
        val request = carry(link, link.run ?: return)?.play ?: return
        finish(link)
        home.playHere(request.copy(here = true))
    }

    /** "Hier abspielen": der Titel, den der Fehler nennt (dort laeuft vielleicht noch der davor). */
    fun failedHere() {
        val request = failed?.wanted?.play ?: return
        dismissError()
        link?.let(::finish)
        home.playHere(request.copy(here = true))
    }

    /** "Erneut versuchen": der Titel, den der Fehler nennt, auf dem Geraet, auf dem er spielen sollte. */
    fun retry() {
        val failed = failed ?: return
        dismissError()
        join(failed.device, failed.wanted, renewed = true)
    }

    /**
     * Dieses Konto meldet sich ab: seine Uebertragung endet vorher, danach gilt ihr Zugang nicht mehr. Beginnt sofort; der Rueckgabewert ist fertig, wenn der
     * Fernseher angehalten hat, spaetestens nach `stop` und `report`.
     */
    fun accountLeaving(server: CastServer): Job {
        forget(server.userId)
        link?.takeIf { sameAccount(it.server.userId, server.userId) }?.let(::finish)
        return scope.launch(NonCancellable) { withTimeoutOrNull(t.stop + t.report) { ending?.join() } }
    }

    /** Ein Konto ist fort: von seiner Uebertragung bleibt nichts gemerkt. */
    fun forget(userId: String?) = memory.forget(userId)

    /** Neue Verbindung der App: ein anderes Profil loest nur die Verbindung zum Geraet, der Fernseher spielt weiter. */
    fun accountChanged(server: CastServer?) {
        if (failed?.let { sameAccount(it.userId, server?.userId) } == false) dismissError()
        link?.let { if (server != null && sameAccount(it.server.userId, server.userId)) it.server = server else detach(it) }
        rejoin()
    }

    private fun sameAccount(a: String?, b: String?) = ServerAddresses.sameId(a, b)

    // ---------- Verbindung ----------

    /** Google Cast, geoeffnet beim ersten Mal, dass es jemand braucht. Ging es nicht, versucht es der naechste noch einmal. */
    private suspend fun opened(): CastDevices? =
        devices ?: (opening?.takeIf { it.isActive } ?: scope.async { home.open()?.also(::follow) }.also { opening = it }).await()

    private fun follow(d: CastDevices) {
        devices = d
        scope.launch { d.devices.collect { found -> change { copy(devices = inPlace(devices, found)) } } }
        scope.launch { d.messages.collect { text -> attached?.let { onMessage(it, text) } } }
        scope.launch { d.media.collect { raw -> attached?.let { onMedia(it, raw) } } }
        scope.launch { d.volume.collect { publish() } }
        scope.launch { d.link.collect { onLink(d, it) } }
    }

    /** Bekannte Geraete behalten ihren Platz, neue kommen unten dazu: unter dem Finger springt keine Zeile. */
    private fun inPlace(known: List<CastDevice>, found: List<CastDevice>): List<CastDevice> {
        val byId = found.associateBy { it.id }
        return known.mapNotNull { byId[it.id] } + found.filter { new -> known.none { it.id == new.id } }
    }

    /**
     * Verbindet mit dem Geraet, wenn es nicht schon das gewaehlte ist, und spielt dort wanted, sonst, was gerade noch auf dem davor lief: die Bibliothek haelt nur
     * eine Verbindung, dort endet es zuerst.
     */
    private fun join(device: CastDevice, wanted: Wanted?, renewed: Boolean = false) {
        val server = home.server ?: return
        val now = link
        if (now?.device?.id == device.id) {
            if (wanted != null) queue(now, wanted)
            return
        }
        val next = wanted ?: now?.let { it.wanted ?: carry(it, it.run) }
        dismissError()
        now?.let(::finish)
        val link = Link(device, server, next, renewed).also { link = it }
        publish()
        link.scope.launch { open(link) }
    }

    private suspend fun open(link: Link) {
        val since = now()
        val d = opened()
        ending?.join()
        if (d == null) return leave(link, ErrorCode.UNREACHABLE)
        receiver?.let {
            withTimeoutOrNull(t.answer) { it.join() }
            it.cancel()
        }
        if (d.link.value !is CastLink.Off) {
            d.disconnect(stop = false)
            until(t.answer) { d.link.value as? CastLink.Off }
        }
        enter(link, d)?.let { return leave(link, codeOf(it)) }
        home.log("verbunden mit ${link.device.id} nach ${now() - since} ms")
        link.arriving = true
        poll(link, d)
        recall(link)
        arrived(link)
    }

    /** Verbindet und liest, was dort laeuft; null: es steht, sonst warum nicht. */
    private suspend fun enter(link: Link, d: CastDevices): CastEnd? {
        link.isDialed = true
        d.connect(link.device)
        val stand = until { d.link.value.takeUnless { it is CastLink.Connecting } }
        if (stand is CastLink.Off) return stand.end ?: CastEnd.FAILED
        attached = link
        withTimeoutOrNull(t.answer) { d.refresh() }
        if (attached !== link) return (d.link.value as? CastLink.Off)?.end ?: CastEnd.LOST
        link.media = CastRules.mediaOf(d.media.value, null, now())
        val on = d.link.value as? CastLink.On
        link.sessionId = on?.sessionId ?: (stand as? CastLink.On)?.sessionId
        link.stage = if (on != null) Stage.ON else Stage.LOST
        return null
    }

    private fun codeOf(end: CastEnd): ErrorCode? = when (end) {
        CastEnd.USER -> null
        CastEnd.REFUSED -> ErrorCode.REFUSED
        CastEnd.LAUNCH -> ErrorCode.LAUNCH
        else -> ErrorCode.UNREACHABLE
    }

    private fun poll(link: Link, d: CastDevices) = link.scope.launch {
        while (true) {
            delay(t.poll)
            if (link.stage == Stage.ON && !isIdle(link.media) && !link.isRestarting) d.refresh()
        }
    }

    /**
     * Das Geraet ist bereit: spielt, was darauf gewartet hat. Laeuft dort etwas Fremdes, fragt die App, bevor sie es ersetzt; bei "nein" bleibt es, und nichts
     * beginnt.
     */
    private suspend fun arrived(link: Link) {
        link.arriving = true
        while (true) {
            publish()
            val wanted = link.wanted ?: break
            val go = !isForeign(link) || question(link, AskKind.REPLACE, CastRules.titleOf(link.guest?.item ?: CastRules.itemOf(link.media)), wanted.title)
            if (go && link.stage == Stage.LOST) {
                hurry(link)
                until { true.takeIf { link.stage == Stage.ON } }
            }
            if (link.wanted !== wanted) continue // inzwischen soll etwas anderes laufen
            val request = if (go) wanted.handover() else null
            link.wanted = null
            link.arriving = false
            if (request != null) start(link, request)
            break
        }
        link.arriving = false
        publish()
    }

    /** Die gemerkte Uebertragung dieses Kontos, wenn es die in dieser Sitzung ist: ein anderes Geraet oder Profil hat seine eigene. */
    private fun noted(server: CastServer, sessionId: String?): CastMemory.Last? = memory.last(server.userId)?.takeIf { it.sessionId == sessionId }

    /** Von der Uebertragung auf dieser Verbindung gibt es nichts mehr, woran sich die App spaeter anschliessen koennte. */
    private fun unnote(link: Link) { if (noted(link.server, link.sessionId) != null) forget(link.server.userId) }

    /** Ist das, was dort laeuft, noch die gemerkte Uebertragung last? */
    private fun isLast(media: CastRules.Media, last: CastMemory.Last, server: CastServer) = media.itemId in last.ids && CastRules.isOwn(media, server.token)

    /** Was dort schon laeuft: die eigene Uebertragung von vorhin oder die eines anderen. */
    private fun recall(link: Link) {
        val media = link.media?.takeUnless { it.isIdle } ?: return
        val server = link.server
        val last = noted(server, link.sessionId)?.takeIf { isLast(media, it, server) }
        val item = CastRules.itemOf(media)
        if (last == null || item == null) return lookUp(link)
        // Das Geraet zaehlt nach der Liste, die es beim Laden bekam, der Server inzwischen vielleicht anders. Eine leere sagt nichts: da kannte er sie noch nicht
        val loaded = last.source?.takeIf { last.itemId == item.id && it.id == media.mediaSourceId && it.streams.isNotEmpty() }
        // Was laeuft, gilt als gewaehlt und geht zur naechsten Folge mit
        val choice = TrackWish.Choice(media.mediaSourceId, media.audioIndex, media.subtitleIndex, streams = loaded?.mediaStreams)
        val run = Run(PlayRequest(item, choice, partsOf = last.partsOf), audio = media.audioIndex, subtitles = media.subtitleIndex, ids = last.ids,
            who = last.who(server.token, server.deviceId), loading = false, loaded = loaded)
        // Auch ohne eine Antwort des Servers gehoert ihr, was danach von selbst kommt
        run.queue = run.ids.drop(run.ids.indexOf(item.id) + 1).map { BaseItem(it) }
        run.mediaId = media.id
        link.run = run
        link.url = last.url
        link.sent += run
        if (last.at == 0L) memory.note(last.copy(at = now()))
        run.job = link.scope.launch {
            if (!learn(link, run, isNew = true)) return@launch // Titel und Bedienung stehen auch ohne den Eintrag da
            link.media?.takeUnless { it.isIdle }?.let { adopt(run, it) }
            followText(link, run)
            publish()
        }
    }

    /**
     * Eintrag und Spuren zu einem Titel, der dort schon laeuft, und davor (isNew), was danach folgt. Ein Aussetzer jetzt naehme ihm sonst bis zu seinem Ende die
     * Spuren und die gewaehlte Sprache. Erst zum Schluss gibt es Spuren zu waehlen: solange etwas fehlt, gaelte die Wahl gleich nicht mehr. Falsch, wenn dort
     * inzwischen etwas anderes laeuft.
     */
    private suspend fun learn(link: Link, run: Run, isNew: Boolean): Boolean {
        // link.server jedes Mal neu: antwortet er nicht, wechselt die App derweil vielleicht die Adresse
        val item = PlaybackPlanner.untilAnswered { link.server.getItem(run.item.id) } ?: return false
        run.before?.let { last ->
            val was = orNull { link.server.getItem(last.item.id) } ?: return@let // ein Versuch: eben hat der Server geantwortet
            val past = last.copy().also { choose(it, asLoaded(it, was)) }
            run.request = onward(past.copy(audio = last.audio, subtitles = last.subtitles), run.item) // womit er zuletzt lief, nannte das Geraet
        }
        if (isNew) follow(link.server, run, item)
        // Ist die Verbindung gerade weg, steht der Fernseher danach vielleicht an anderer Stelle oder schon bei der Folge danach; laedt gerade ein anderer Titel, kann
        // der noch scheitern (`start`)
        until { true.takeIf { link.stage == Stage.ON && (link.run === run || link.run?.loading != true) } }
        if (link.run !== run) return false
        choose(run, asLoaded(run, item))
        return true
    }

    /** Der frische Eintrag, darin die laufende Fassung mit den Spuren von run.loaded: das Geraet zaehlt sie so, bis es den Titel neu laedt. */
    private fun asLoaded(run: Run, item: BaseItem): BaseItem {
        val loaded = run.loaded ?: return item
        return PlaybackPlanner.withVersion(item, item.mediaSources?.firstOrNull { it.id == loaded.id }?.copy(mediaStreams = loaded.mediaStreams,
            defaultAudioStreamIndex = loaded.defaultAudioStreamIndex, defaultSubtitleStreamIndex = loaded.defaultSubtitleStreamIndex))
    }

    /** Eine fremde Uebertragung: Titel und Bild wie in der App, wenn dieses Konto den Eintrag lesen darf. */
    private fun lookUp(link: Link) {
        val id = link.media?.itemId
        if (link.guest?.id == id) return
        val guest = Guest(id).also { link.guest = it }
        if (id != null) link.scope.launch {
            guest.item = orNull { link.server.getItem(id) }
            publish()
        }
    }

    /**
     * Beim Start der App: laeuft vielleicht noch, was sie zuletzt uebertrug? Dann oeffnet sie Google Cast, und dessen Bibliothek nimmt ihre letzte Verbindung von
     * selbst wieder auf (`resumed`). Selbst verbinden darf die App nicht: das startete den Empfaenger, auch ueber etwas anderem, das dort laeuft.
     */
    private fun rejoin() {
        val last = memory.last(home.server?.userId) ?: return
        if (state.value.available && link == null && now() - last.at <= t.remember) scope.launch { opened() }
    }

    /**
     * Die Bibliothek hat ihre letzte Verbindung wieder aufgenommen. Ist es nicht die eigene Uebertragung dieses Kontos, trennt sich die App nur: eine andere
     * Sitzung, oder in derselben hat inzwischen jemand anderes etwas gestartet.
     */
    private suspend fun resumed(d: CastDevices, on: CastLink.On) {
        withTimeoutOrNull(t.answer) { d.refresh() }
        if (link != null || attached != null || d.link.value != on) return
        val server = home.server
        val last = server?.let { noted(it, on.sessionId) }
        if (server == null || last == null) return d.disconnect(stop = false)
        val media = CastRules.mediaOf(d.media.value, null, now())
        if (media != null && !media.isIdle && !isLast(media, last, server)) {
            forget(server.userId)
            return d.disconnect(stop = false)
        }
        val link = Link(on.device, server, null, renewed = false)
        link.isDialed = true
        link.stage = Stage.ON
        link.sessionId = on.sessionId
        link.media = media
        attached = link
        this.link = link
        home.log("wieder verbunden mit ${link.device.id}")
        poll(link, d)
        recall(link)
        publish()
    }

    private fun onLink(d: CastDevices, stand: CastLink) {
        val link = attached
        val isMine = link != null && link === this.link
        when (stand) {
            is CastLink.Connecting -> Unit
            is CastLink.On ->
                if (link == null) { if (this.link == null) scope.launch { resumed(d, stand) } }
                else if (isMine && link.stage == Stage.LOST) link.scope.launch { back(link, d) }
            is CastLink.Lost -> if (isMine && link.stage == Stage.ON) {
                home.log("Verbindung weg")
                link.stage = Stage.LOST
            }
            is CastLink.Off -> {
                attached = null
                if (isMine && link.stage != Stage.CONNECTING && !link.isRestarting) gone(link, stand.end ?: CastEnd.LOST)
            }
        }
        stir()
        publish()
    }

    /** Die Bibliothek hat nach einer Unterbrechung wieder verbunden. */
    private suspend fun back(link: Link, d: CastDevices) {
        withTimeoutOrNull(t.answer) { d.refresh() }
        if (link !== this.link || d.link.value !is CastLink.On) return
        home.log("wieder verbunden")
        link.media = CastRules.mediaOf(d.media.value, link.media, now())
        link.stage = Stage.ON
        link.late?.cancel()
        sort(link)
        stir()
        publish()
        if (link.wanted != null && !link.arriving) arrived(link)
    }

    /**
     * Die Verbindung ist zu Ende, ohne dass diese App es wollte, oder jemand hat sie in der Mitteilung des Systems beendet (USER). Hat das Geraet den Titel, der
     * jetzt spielen soll, noch gar nicht bekommen, verbindet sie sich dafuer neu, aber nur einmal, nicht solange sie dazu noch etwas fragt, und nie ueber eine
     * andere App hinweg: die hat ihn dort abgeloest (TAKEN), oder nach einer Unterbrechung laeuft vielleicht eine.
     */
    private fun gone(link: Link, end: CastEnd) {
        val run = link.run
        val played = sentRun(link)?.takeUnless { it.loading }
        val media = link.played
        // Mitten im Titel beendet, meldet der Empfaenger dem Server nichts mehr. Nach einer Unterbrechung ist unbekannt, wann das war
        val isUntold = link.over?.isActive == true && link.stopTicks?.let(CastRules::isRefused) != false
        val isCut = link.stage == Stage.ON && played != null && !played.over && (!isIdle(link.media) || isUntold)
        if (isCut && played != null && media != null) reportEnd(link, played, media, if (isIdle(link.media)) played.startTicks else deviceAt(link))
        val isUnsent = link.wanted != null || (run?.loading == true && (!link.hasSent(run) || link.asked != null))
        val again = isUnsent && link.stage == Stage.ON && asking == null && !link.renewed
        val missed = missed(link)
        home.log("Verbindung zu Ende ($end)")
        close(link)
        when {
            end == CastEnd.USER -> unnote(link)
            end == CastEnd.TAKEN -> {
                unnote(link)
                if (missed != null || isCut) fail(ErrorCode.TAKEN, link, missed)
            }
            again && missed != null -> join(link.device, missed, renewed = true)
            else -> fail(ErrorCode.LOST, link, missed)
        }
    }

    /** Der Titel, der auf dieser Verbindung noch beginnen sollte. */
    private fun missed(link: Link): Wanted? = link.wanted ?: link.run?.takeIf { it.loading }?.let { carry(link, it) }

    /** Die Verbindung kam nicht zustande oder ist nicht mehr gewollt; code: warum, wenn es niemand gewollt hat. */
    private fun leave(link: Link, code: ErrorCode? = null) {
        val missed = missed(link)
        close(link)
        release(link)
        if (code != null) fail(code, link, missed)
        publish()
    }

    /**
     * Nur trennen, dort laeuft alles weiter. Verbindet jemand neu, kennt die App ihre Uebertragung noch (`recall`); von selbst nimmt die Bibliothek eine geloeste
     * Verbindung nicht wieder auf, deshalb oeffnet auch die App Google Cast dafuer nicht (at).
     */
    private fun detach(link: Link) {
        noted(link.server, link.sessionId)?.let { memory.note(it.copy(at = 0)) }
        close(link)
        release(link)
        publish()
    }

    /** Was an dieser Verbindung noch wartet, verfaellt. */
    private fun close(link: Link) {
        if (this.link === link) this.link = null
        link.scope.cancel()
    }

    private fun release(link: Link) { devices?.takeIf { link.isDialed && it.link.value !is CastLink.Off }?.disconnect(stop = false) }

    /** "Beenden": die Anzeige ist gleich weg. */
    private fun finish(link: Link) {
        if (link.stage == Stage.CONNECTING) return leave(link)
        if (link.stage != Stage.ON || isForeign(link)) return detach(link)
        unnote(link)
        val isRestarting = link.isRestarting
        close(link)
        publish()
        // Auch wenn die App gerade schliesst: sonst bliebe der Fernseher auf dem angehaltenen Titel stehen
        ending = scope.launch(NonCancellable) { end(link, isRestarting) }
    }

    /** Haelt an, damit der Empfaenger dem Server die Stelle meldet, und beendet ihn dann. */
    private suspend fun end(link: Link, isRestarting: Boolean) {
        val d = devices ?: return
        val since = now()
        val media = link.media
        val run = sentRun(link)?.takeUnless { isRestarting }
        val isPlaying = run != null && !isIdle(media)
        val ticks = if (!isPlaying) media?.runTimeTicks ?: 0 else if (run.loading) run.startTicks else deviceAt(link)
        if (run != null) tell(link, run, "Stop")
        if (isPlaying) {
            until(t.stop) { true.takeIf { isIdle(link.media) } }
            delay(t.report)
        }
        d.disconnect(stop = true)
        until(t.answer) { d.link.value as? CastLink.Off }
        // Gleich gilt vielleicht das Token nicht mehr (`accountLeaving`)
        val isUntold = if (isPlaying) CastRules.isRefused(link.stopTicks) else media?.ended == "FINISHED"
        if (run != null && media != null && isUntold) withTimeoutOrNull(t.answer) { reportEnd(link, run, media, ticks)?.join() }
        home.log("beendet nach ${now() - since} ms")
    }

    /** Sagt dem Server an Stelle des Empfaengers, dass der Titel zu Ende ist: der hat es nicht getan, oder der Server nahm es nicht an (`isRefused`). */
    private fun reportEnd(link: Link, run: Run, media: CastRules.Media, ticks: Long): Job? {
        if (link.reported == media.id) return null
        link.reported = media.id
        val server = link.server
        return scope.launch(NonCancellable) { orNull { server.reportStopped(CastRules.stopped(media, ticks), CastRules.identity(run.who?.device)) } }
    }

    // ---------- Nachrichten ----------

    private fun tell(link: Link, run: Run, command: String, options: JsonObject = JsonObject(emptyMap())) {
        val who = run.who ?: return
        val d = devices ?: return
        home.log("$command an ${link.device.id}")
        val message = CastRules.message(command, options, who).toString()
        scope.launch { d.send(message) }
    }

    private fun stir() { beat.value++ }

    /** Wartet, bis test etwas ergibt (nach jeder Meldung des Geraets), hoechstens ms; dann null. */
    private suspend fun <T : Any> until(ms: Long, test: () -> T?): T? = test() ?: withTimeoutOrNull(ms) { until(test) }
    private suspend fun <T : Any> until(test: () -> T?): T = beat.mapNotNull { test() }.first()

    private suspend fun <T> orNull(ask: suspend () -> T): T? = try { ask() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    private fun onMedia(link: Link, raw: JsonObject?) {
        val media = CastRules.mediaOf(raw, link.media, now())
        val before = link.media
        // Das Ende des alten Titels, das erst nach dem Anfang des neuen ankommt
        if (media?.isIdle == true && before != null && media.id < before.id) return
        if (isIdle(media) && !isIdle(before)) {
            link.stopTicks = null // seine Meldung an den Server folgt erst
            link.run?.takeUnless { it.loading }?.let { it.startTicks = position(link) } // danach nennt das Geraet die Stelle nicht mehr
        }
        link.media = media
        if (media != null && !media.isIdle) link.played = media
        if (media != null && link.asked?.let { media.id > it.after } == true) link.asked = null
        if (link === this.link && link.stage == Stage.ON) sort(link)
        if (link.paused?.value == (link.media?.phase == CastRules.Phase.PAUSED)) link.paused = null
        if (link.position?.let { to -> link.media?.takeUnless { it.isIdle }?.let { abs(it.positionTicks - to.value) < 3 * Handoff.TICKS_PER_SECOND } } == true) link.position = null
        stir()
        publish()
    }

    /**
     * Der Empfaenger erzaehlt, was er tut; nur der zuletzt sprechende Absender erfaehrt es. Gebraucht werden Fehler und die Stelle, die er dem Server beim Ende
     * nennt. Erreicht er den Server gar nicht, sagt er nichts: "connectionerror" heisst, dass der eine Anfrage abgelehnt hat.
     */
    private fun onMessage(link: Link, text: String) {
        val message = runCatching { JellyJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
        val type = (message["type"] as? JsonPrimitive)?.content
        if (type == "playbackstop") {
            val state = (message["data"] as? JsonObject)?.get("PlayState") as? JsonObject
            link.stopTicks = (state?.get("PositionTicks") as? JsonPrimitive)?.doubleOrNull
        }
        if (type != "connectionerror" && type != "playbackerror" && type != "error") return
        home.log("Empfaenger meldet $type")
        link.asked = null
        val run = link.run
        if (run?.loading == true) run.trouble = true else if (run?.over == true) broke(link, run, ErrorCode.MEDIA)
        stir()
        publish()
    }

    // ---------- Was laeuft ----------

    /** Ordnet den neuen Medienstand dem Titel zu, der laufen soll. Solange der laedt, entscheidet `attempt`. */
    private fun sort(link: Link) {
        val media = link.media
        val idle = isIdle(media)
        link.run?.let { if (link.hasSent(it) && media != null && !idle && media.id > it.after && !CastRules.isOwn(media, it.who?.token)) return taken(link) }
        // Was diese App schickte und aufgegeben hat, kann doch noch anlaufen; und nach einem gescheiterten Start laeuft vielleicht der Titel davor weiter
        if (link.run == null && !idle) {
            val found = startOf(link) ?: return lookUp(link)
            found.loading = false
            found.fresh = true
            link.run = found
            if (failed?.wanted?.run === found) dismissError()
        }
        val run = link.run ?: return
        if (run.loading) return
        if (media == null || idle) return idle(link, run)
        goesOn(link)
        run.over = false
        when {
            media.itemId == run.item.id || media.itemId == null -> {
                if (media.id != run.mediaId) adopt(run, media)
                followText(link, run)
            }
            run.queue.any { it.id == media.itemId } -> advance(link, run, media)
            else -> taken(link)
        }
    }

    /** Jemand anderes hat dort etwas gestartet: ab jetzt gehoert die Uebertragung ihm. */
    private fun taken(link: Link) {
        begin(link, null)
        lookUp(link)
    }

    private fun goesOn(link: Link) {
        link.over?.cancel()
        link.over = null
    }

    /** Neu geladen: Fassung und Ton, wie das Geraet sie nennt. */
    private fun adopt(run: Run, media: CastRules.Media) {
        run.mediaId = media.id
        if (media.itemId == null) return
        val source = run.item.mediaSources?.firstOrNull { it.id == media.mediaSourceId }
        if (source != null && source.id != run.source?.id) {
            run.source = source
            run.choice = run.choice.inside(source) // ihre Nummern zaehlten nach der anderen
        }
        run.audio = media.audioIndex ?: run.audio
    }

    /**
     * Untertitel: es gilt, was das Geraet zeigt, auch wenn jemand sie dort umstellt. Nur gleich nach dem Laden (fresh) gilt die Wahl: der Empfaenger laesst eine
     * Textspur des Titels davor stehen, auch wenn keine gewaehlt ist oder die gewaehlten schon im Bild stehen.
     */
    private fun followText(link: Link, run: Run) {
        val media = link.media ?: return
        if (link.swap != null || media.text == null) return
        val chosen = run.subtitles
        val text = CastRules.textOf(media, chosen)
        val isWrong = run.fresh && chosen != null && media.text != text
        run.fresh = false
        if (!isWrong || chosen == null) run.subtitles = media.subtitleIndex
        else link.scope.launch { switchText(link, run, chosen) { devices?.setTracks(CastRules.textTracks(media, text)) } }
    }

    /** Nichts laeuft mehr: zu Ende, abgebrochen, oder die naechste Folge kommt gleich. */
    private fun idle(link: Link, run: Run) {
        val media = link.media
        if (media?.ended == "ERROR") return broke(link, run, ErrorCode.MEDIA)
        if (link.over?.isActive == true) return
        val isDone = media?.ended == "FINISHED"
        run.over = isDone && run.queue.isNotEmpty()
        link.over = link.scope.launch {
            delay(if (run.over) t.between else if (isDone) 0 else t.grace)
            if (link.run !== run || run.loading) return@launch
            link.run = null
            unnote(link)
            // Laeuft ein Titel bis zum Schluss, nimmt der Server die Meldung des Empfaengers nie an; folgt ein anderer, ist es gleich
            if (media != null && (isDone || CastRules.isRefused(link.stopTicks))) reportEnd(link, run, media, if (isDone) media.runTimeTicks else run.startTicks)
            publish()
        }
    }

    /**
     * Der naechste Titel der Warteschlange hat begonnen. Fassung, Ton und Untertitel hat der Server gewaehlt; gehoeren andere dazu, laedt er gleich noch einmal.
     * Nicht, wenn gerade ein anderer Titel dort nicht ankam (asked): dafuer begaenne der Empfaenger neu (`settled`), und er bliebe vielleicht ganz stehen.
     */
    private fun advance(link: Link, last: Run, media: CastRules.Media) {
        val at = last.queue.indexOfFirst { it.id == media.itemId }
        val isKnown = !last.queue[at].name.isNullOrEmpty() // `recall` kennt vielleicht nur die Kennung, und nicht, was danach folgt
        val next = last.queue[at].let { if (isKnown) it else CastRules.itemOf(media) ?: it }
        val request = onward(last, next)
        val run = last.copy(
            request = request, item = next, source = null, choice = request.choice, queue = last.queue.drop(at + 1), upcoming = last.upcoming.drop(last.upcoming.indexOfFirst { it.id == next.id } + 1),
            startTicks = 0, hold = false, loaded = null,
        )
        run.mediaId = media.id
        run.after = last.after
        if (last.source == null && last.choice.wish == null) run.before = last.before ?: last
        begin(link, run)
        link.sent += run
        run.job = link.scope.launch {
            if (!learn(link, run, isNew = !isKnown)) return@launch
            val now = link.media?.takeIf { !it.isIdle && it.itemId == next.id }
            if (now != null) {
                val source = run.source
                if (source != null && link.asked == null && CastRules.needsReload(now, source.id, run.audio, run.subtitles)) return@launch reload(link, run)
                run.fresh = true
                adopt(run, now)
                noted(link.server, link.sessionId)?.takeIf { next.id in it.ids }?.let { memory.note(it.counting(next.id, run.source)) }
                followText(link, run)
            }
            publish()
        }
    }

    /** Der Titel danach (naechste Folge, naechster Teil) von Anfang an: mit der Sprache, den Untertiteln und der Fassung von diesem (`TrackWish`). */
    private fun onward(run: Run, next: BaseItem): PlayRequest {
        val wish = if (run.source == null) run.choice.wish else TrackWish.forNextTitle(run.source, run.choice, how, run.playing)
        return PlayRequest(next, TrackWish.Choice(wish = wish), fromStart = true, partsOf = run.partsOf, versionName = run.version)
    }

    // ---------- Start ----------

    /** Ab jetzt soll run laufen, und wer noch fuer den davor wartet, hoert auf. Was fuer den gewaehlt war, gilt nicht mehr. */
    private fun begin(link: Link, run: Run?) {
        link.run?.job?.cancel()
        link.run = run
        link.swap = null
        link.paused = null
        link.position = null
        goesOn(link)
    }

    /** Beginnt einen Titel; die Karte klappt dabei einmal auf. */
    private fun start(link: Link, request: PlayRequest) {
        cardWanted.value = true
        val last = link.run?.takeUnless { it.loading }
        last?.startTicks = position(link) // endet er, solange der neue noch nicht feststeht, fragt danach niemand mehr
        val waiting = last?.job?.also { last.job = null } // holt vielleicht noch nach, was zu last fehlt (`learn`)
        val run = Run(request)
        begin(link, run)
        dismissError()
        publish()
        run.job = link.scope.launch {
            try {
                prepare(link, run)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Der eigene Server nennt den Eintrag nicht: dann bleibt, was lief
                val isExpired = home.isExpired(link.server, e)
                last?.job = waiting
                link.run = last
                sort(link)
                stir()
                publish()
                if (!isExpired) fail(ErrorCode.LOAD, link, Wanted(CastRules.titleOf(run.item), request, run))
                return@launch
            }
            StopReports.started(link.server.userId, run.item.id)
            deliver(link, run)
            // Kam er dort nicht an, laeuft vielleicht der davor weiter (`broke`)
            if (link.run === last) last?.job = waiting else waiting?.cancel()
        }
    }

    /**
     * Laedt den laufenden Titel an seiner Stelle noch einmal, mit anderem Ton oder Untertiteln im Bild: eigene Befehle dafuer befolgt der Empfaenger nicht sicher.
     * change: eine Wahl in der Karte. Sie zaehlt nach der Liste vom Laden davor, der Empfaenger bekommt aber die, die der Server jetzt nennt: darum liest die App
     * den Eintrag vorher frisch. Antwortet der Server nicht gleich, bleibt es beim bekannten Stand.
     */
    private fun reload(link: Link, last: Run, change: (Run.() -> Unit)? = null) {
        val run = last.copy(ids = listOf(last.item.id) + last.queue.map { it.id }, startTicks = position(link), hold = phaseOf(link) == CastPhase.PAUSED, loading = true)
        change?.invoke(run)
        begin(link, run)
        publish()
        run.job = link.scope.launch {
            if (change != null) {
                val since = now()
                val item = withTimeoutOrNull(t.answer) { orNull { link.server.getItem(run.item.id) } }
                val media = link.media
                if (media == null || media.isIdle || (media.itemId != null && media.itemId != run.item.id)) {
                    // Inzwischen ist er dort zu Ende: es gilt, was da steht, und die Wahl geht an die naechste Folge
                    change(last)
                    last.startTicks = run.startTicks
                    link.run = last
                    sort(link)
                    stir()
                    return@launch publish()
                }
                run.startTicks = CastRules.positionAt(media, now(), run.startTicks, since) // so lange lief er dort weiter
                val request = carry(link, run)?.play
                if (item != null && request != null) choose(run, item, request)
                publish()
            }
            deliver(link, run)
        }
    }

    /** Holt den Eintrag und waehlt Stelle, Fassung und Spuren wie der Player; danach, was folgt. */
    private suspend fun prepare(link: Link, run: Run) = coroutineScope {
        val server = link.server
        val request = run.request
        val info = async { orNull { server.getPublicInfo() } }
        val network = async { orNull { home.network() } }
        val item = server.getItem(request.item.id)
        choose(run, item)
        run.startTicks = request.startTicks ?: if (request.fromStart) 0 else item.userData?.playbackPositionTicks ?: 0
        publish()
        follow(server, run, item)
        run.ids = listOf(item.id) + run.queue.map { it.id }
        val at = info.await()
        run.home = at?.localAddress
        val ceiling = Bitrate.planBitrate(home.prefs.maxBitrateMbps.coerceAtLeast(0).toDouble(), network.await(), run.source?.bitrate?.toLong()).ceiling
        run.who = CastRules.Who(null, server.userId, server.deviceId, server.token, at?.id ?: home.account?.serverId, at?.version.orEmpty(), link.device.name,
            minOf(ceiling, CastRules.BITRATE_MAX))
    }

    /** Fassung und Spuren im frischen Eintrag. Lief genau diese Fassung schon (request.playing), zieht sie auf ihre neue Spurliste um, mit der Vorgabe von davor. */
    private fun choose(run: Run, item: BaseItem, request: PlayRequest = run.request) {
        val fresh = PlaybackPlanner.version(item, request.choice, request.versionName)
        val last = request.item.mediaSources?.firstOrNull { it.id == fresh?.id && it.id == request.choice.mediaSourceId }.takeIf { request.playing != null }
        // Zur Wahl steht dort alles, auch wenn der Player nur spielen konnte, was in der Datei steckt (`playable`)
        val source = if (fresh == null || last == null) fresh else TrackWish.renewed(last, request.choice, fresh).copy(mediaStreams = fresh.mediaStreams)
        run.item = PlaybackPlanner.withVersion(item, source)
        run.source = source
        run.version = if (item.mediaSources.orEmpty().size > 1) source?.name else request.versionName
        // Eine Datei, die der Server noch nie gelesen hat (.strm), nennt ihre Spuren erst beim Abspielen: dann waehlt er
        val tracks = source?.takeIf { it.streams.isNotEmpty() }?.let { TrackWish.tracks(it, PlaybackPlanner.running(request.choice, request.playing), how) }
        run.choice = if (tracks == null) request.choice else request.choice.inside(source)
        run.audio = tracks?.audioIndex
        run.subtitles = tracks?.subtitleIndex
    }

    /** Was danach folgt. Laeuft die Uebertragung schon (who), bleibt in ihrer Warteschlange, was der Empfaenger bekam. */
    private suspend fun follow(server: CastServer, run: Run, item: BaseItem) {
        val given = run.queue
        orNull { following(server, run, item) } // ohne das spielt wenigstens dieser Titel
        if (run.who == null) return
        val known = (run.upcoming + run.queue).associateBy { it.id }
        run.queue = given.map { known[it.id] ?: it }
    }

    /** Was von selbst weiterspielt: Folgen nur nach Einstellung, die Teile eines Films immer. */
    private suspend fun following(server: CastServer, run: Run, item: BaseItem) {
        if (item.isEpisode) {
            // Die Liste beginnt mit dieser Folge, auch wenn sie dort anders heisst (`PlaybackPlanner.nextEpisode`)
            val list = server.getEpisodes(item.seriesId ?: return, null, limit = CastRules.QUEUE_MAX + 1, from = item.id)
            run.upcoming = list.drop(maxOf(0, list.indexOfFirst { it.id == item.id }) + 1)
            run.queue = if (home.prefs.autoPlayNext) run.upcoming else emptyList()
            return
        }
        val owner = (if (MovieParts.hasParts(item)) item.id else run.partsOf)?.takeIf { item.isMovie } ?: return
        val (first, more) = coroutineScope {
            val others = async { server.additionalParts(owner) }
            (if (owner == item.id) item else server.getItem(owner)) to others.await()
        }
        val parts = MovieParts.create(first, more) ?: return
        run.partsOf = owner
        run.queue = parts.following(parts.indexOf(item.id))
    }

    /** Versucht es unter einer Adresse nach der anderen, bis der Titel dort laeuft. */
    private suspend fun deliver(link: Link, run: Run) {
        val since = now()
        val code = try {
            if (transmit(link, run)) null else ErrorCode.SERVER
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            (e as? Unplayable)?.code ?: ErrorCode.MEDIA
        }
        if (code != null) return broke(link, run, code)
        home.log("spielt nach ${now() - since} ms")
        if (run.hold) pause(link, true)
    }

    private suspend fun transmit(link: Link, run: Run): Boolean = coroutineScope {
        val who = run.who ?: return@coroutineScope false
        val first = launch { hasReported(link, run) }
        var isDenied = false
        val at = addresses(link, run, who).firstOrNull { (url, plain) ->
            if (plain && !memory.allowsPlain(who.serverId)) {
                isDenied = isDenied || !question(link, AskKind.PLAIN)
                if (isDenied) return@firstOrNull false // die sicheren, die noch kommen, duerfen es weiter versuchen
                memory.allowPlain(who.serverId)
            }
            if (url != link.url) first.join()
            run.who = who.at(url)
            attempt(link, run).also { plays ->
                link.url = url.takeIf { plays }
                if (!plays) home.log("der Server ist dort nicht erreichbar")
            }
        }
        first.cancel()
        if (at != null) memory.worked(link.device.id, who.serverId, at.url)
        at != null
    }

    /** Zuerst die Adresse, die auf dieser Verbindung schon ging, ohne weitere Fragen; dann die der Regel. */
    private fun addresses(link: Link, run: Run, who: CastRules.Who): Flow<CastRules.Address> = flow {
        val known = link.url
        if (known != null) emit(CastRules.Address(known, plain = false))
        val used = link.server.baseUrl
        val other = home.account?.let { ServerAddresses.other(used, it.url, it.alternateUrl) }
        val from = CastRules.From(used, other, run.home, who.serverId, worked = memory.worked(link.device.id, who.serverId), plainAllowed = memory.allowsPlain(who.serverId))
        emitAll(CastRules.addresses(from, { orNull { home.resolve(it) }.orEmpty() }, home::probe).filter { it.url != known })
    }

    private enum class Sign { PLAYS, LOADS, FAILED, LOST }

    /** Schickt den Titel und wartet, bis er laeuft: true. false: der Empfaenger erreicht den Server unter dieser Adresse nicht; das sagt er nicht, er schweigt nur. */
    private suspend fun attempt(link: Link, run: Run): Boolean {
        while (true) {
            do {
                until { true.takeIf { link.stage == Stage.ON } }
                settled(link)
            } while (link.stage != Stage.ON)
            val before = link.media?.id ?: 0
            run.after = before
            run.trouble = false
            link.asked = Asked(now(), before)
            link.sent += run
            tell(link, run, "PlayNow", CastRules.playOptions(run.ids, run.startTicks, run.source?.id, run.audio, run.subtitles))
            note(link, run)
            when (follows(link, run)) {
                true -> break
                false -> return false
                null -> Unit // es kam wohl nicht an: noch einmal
            }
        }
        run.loading = false
        run.fresh = true
        link.renewed = false
        link.media?.let { adopt(run, it) }
        followText(link, run)
        publish()
        return true
    }

    /**
     * Wartet auf den geschickten Titel: true, er laeuft; false, der Empfaenger hat den Server nicht erreicht; null: die Verbindung riss, bevor er etwas dazu sagte.
     * Hatte er ihn da schon, und ist dort inzwischen Schluss (jemand hat ihn beendet), beginnt er von selbst nicht noch einmal.
     */
    private suspend fun follows(link: Link, run: Run): Boolean? {
        fun isThere() = link.media?.let { !it.isIdle && it.id != run.after } == true
        var heard = false // er laedt oder hat sich beim Server gemeldet: dann hat er mehr Zeit
        var end = now() + t.load
        while (true) {
            when (until(if (heard) end - now() else t.silence) { sign(link, run, heard) }) {
                Sign.PLAYS -> return true
                Sign.FAILED -> throw Unplayable()
                Sign.LOADS -> heard = true
                Sign.LOST -> {
                    until { true.takeIf { link.stage == Stage.ON } }
                    if (!isThere()) return if (link.asked != null) null else throw Unplayable(ErrorCode.LOST)
                    end = now() + t.load
                }
                null -> when {
                    heard && isThere() -> return true
                    heard -> throw Unplayable()
                    hasReported(link, run) -> heard = true
                    else -> return false
                }
            }
        }
    }

    private fun sign(link: Link, run: Run, heard: Boolean): Sign? {
        val m = link.media
        return when {
            run.trouble -> Sign.FAILED
            link.stage != Stage.ON -> Sign.LOST
            m == null || m.id == run.after || (m.itemId != null && m.itemId != run.item.id) -> null
            m.phase == CastRules.Phase.PLAYING || m.phase == CastRules.Phase.PAUSED -> Sign.PLAYS
            m.isIdle -> Sign.FAILED.takeIf { m.ended == "ERROR" }
            else -> Sign.LOADS.takeUnless { heard } // puffert er, nennt er die Stelle noch nicht
        }
    }

    /** Merkt sich die Uebertragung, sobald sie geschickt ist: vielleicht schliesst jemand die App, bevor der Titel dort laeuft. Das Token bleibt nur im Speicher. */
    private fun note(link: Link, run: Run) {
        val who = run.who ?: return
        memory.note(CastMemory.Last(who.device, link.sessionId.orEmpty(), who.userId, who.serverId, who.serverVersion, who.url.orEmpty(), who.maxBitrate, run.ids,
            run.partsOf, now()).counting(run.item.id, run.source))
    }

    /** Hat sich der Empfaenger seit der letzten Frage beim Server gemeldet? */
    private suspend fun hasReported(link: Link, run: Run): Boolean {
        val at = orNull { link.server.lastSeen(CastRules.serverDeviceId(CastRules.receiverName(link.device.name))) }
        return (at != null && at != run.heard).also { run.heard = at }
    }

    /**
     * Wartet, bis der Empfaenger zu dem Titel davor etwas gesagt hat. Haengt der (sein Server antwortet nicht), beginnt der Empfaenger neu: sonst laedt er ihn
     * irgendwann doch noch und verdraengt den neuen.
     */
    private suspend fun settled(link: Link) {
        link.asked?.let { asked -> until(asked.at + t.confirm - now()) { true.takeIf { link.asked == null } } }
        if (link.asked != null && link.stage == Stage.ON && !link.isRestarting) {
            // Gemerkt, bevor er beginnt: das Ende der alten Sitzung meldet sich vielleicht sofort
            link.restart = link.scope.launch(start = CoroutineStart.LAZY) {
                restart(link)
                link.restart = null
                publish()
            }
        }
        link.restart?.join()
    }

    /** Beendet die Sitzung und verbindet dasselbe Geraet neu. Die Anzeige bleibt dabei stehen: fuer sie laedt der Titel noch. */
    private suspend fun restart(link: Link) {
        val d = devices ?: return
        home.log("Empfaenger beginnt neu")
        unnote(link)
        d.disconnect(stop = true)
        until(t.answer) { d.link.value as? CastLink.Off }
        link.media = null
        link.asked = null
        link.reported = null
        link.sent.clear()
        enter(link, d)?.let { leave(link, codeOf(it)) }
    }

    /** Der Titel laeuft dort nicht (weiter). "Erneut versuchen" und "Hier abspielen" setzen an seiner Stelle an. */
    private fun broke(link: Link, run: Run, code: ErrorCode) {
        val missed = carry(link, run)
        link.run = null
        sort(link)
        stir()
        if (link.run !== run) fail(code, link, missed)
        publish()
    }

    /** Wo und womit ein Titel anderswo weitergeht: hier, auf einem anderen Geraet oder noch einmal. */
    private fun carry(link: Link, run: Run?): Wanted? {
        run ?: return null
        val request = when {
            run.over -> onward(run, run.queue.first())
            run.source == null && run.loading -> run.request
            else -> PlayRequest(run.item, run.choice.copy(mediaSourceId = run.source?.id ?: run.choice.mediaSourceId), startTicks = position(link, run), partsOf = run.partsOf,
                playing = run.playing, versionName = run.version)
        }
        return Wanted(CastRules.titleOf(request.item), request, run)
    }

    // ---------- Befehle ----------

    private fun <T> Hope<T>?.current(): Hope<T>? = this?.takeIf { now() - it.at < t.confirm }

    private fun <T> hope(link: Link, value: T): Hope<T> {
        link.scope.launch {
            delay(t.confirm)
            publish()
        }
        return Hope(value, now())
    }

    /** Schickt gleich, danach hoechstens alle ms den letzten Wert. */
    private inner class Latest(private val ms: Long) {
        private var pause: Job? = null
        private var next: (() -> Unit)? = null

        fun send(value: () -> Unit) {
            if (pause?.isActive == true) {
                next = value
                return
            }
            next = null
            value()
            pause = scope.launch {
                while (true) {
                    delay(ms)
                    val last = next ?: break
                    next = null
                    last()
                }
            }
        }
    }

    /** Die Verbindung, solange das Geraet Befehle zu dem annimmt, was dort laeuft. */
    private fun steerable(): Link? = link?.takeIf { it.stage == Stage.ON && !it.arriving && !isIdle(it.media) && phaseOf(it) != CastPhase.LOADING }

    /**
     * Pause und Weiter. Was laeuft, steuert die App ueber den Empfaenger; etwas Fremdes nur ueber die Medienbefehle des Geraets: sonst stellte der Empfaenger
     * sich auf dieses Konto um.
     */
    fun toggle() { steerable()?.let { pause(it, phaseOf(it) != CastPhase.PAUSED) } }

    private fun pause(link: Link, want: Boolean) {
        if ((phaseOf(link) == CastPhase.PAUSED) == want) return
        link.paused = hope(link, want)
        val run = link.run
        if (run != null) tell(link, run, if (want) "Pause" else "Unpause") else if (want) devices?.pause() else devices?.play()
        publish()
    }

    /** Gilt sofort in der Anzeige; das Geraet meldet danach seine Stelle. */
    fun seekTo(ticks: Long) {
        val link = steerable()?.takeIf(::canSeek) ?: return
        val run = link.run
        val to = ticks.coerceIn(0, link.media?.runTimeTicks ?: return)
        link.position = hope(link, to)
        publish()
        seeks.send {
            if (link !== this.link || link.run !== run || run?.loading == true || isIdle(link.media)) return@send
            if (run != null) tell(link, run, "Seek", buildJsonObject { put("position", to.toDouble() / Handoff.TICKS_PER_SECOND) })
            else devices?.seek(to * 1000 / Handoff.TICKS_PER_SECOND)
        }
    }

    fun skip(seconds: Int) { steerable()?.let { seekTo(position(it) + seconds * Handoff.TICKS_PER_SECOND) } }

    /** Die naechste Folge, auch ohne "Nächste Folge automatisch". */
    fun next() {
        val link = steerable() ?: return
        val run = link.run ?: return
        start(link, onward(run, run.upcoming.firstOrNull() ?: return))
    }

    fun setAudio(index: Int) = pick(index, isAudio = true)

    /** -1: aus. */
    fun setSubtitles(index: Int) = pick(index, isAudio = false)

    /** Andere Tonspur oder andere Untertitel. Bis der Wechsel angekommen ist, zaehlt kein zweiter: der Empfaenger kaeme durcheinander. */
    private fun pick(index: Int, isAudio: Boolean) {
        val link = steerable()?.takeIf { it.swap == null } ?: return
        val run = link.run ?: return
        val source = run.source ?: return
        val media = link.media ?: return
        if (!(index == -1 && !isAudio) && (if (isAudio) source.audios else source.subtitles).none { it.index == index }) return
        val asked = run.choice.copy(mediaSourceId = source.id).let { if (isAudio) it.copy(audioIndex = index) else it.copy(subtitleIndex = index) }
        when {
            index == (if (isAudio) run.audio else run.subtitles) -> run.choice = asked
            isAudio -> reload(link, run) { choice = asked; audio = index }
            CastRules.needsReload(media, subtitleIndex = index) -> reload(link, run) { choice = asked; subtitles = index }
            else -> link.scope.launch {
                // So erfaehrt es auch der Server
                switchText(link, run, index) { tell(link, run, "SetSubtitleStreamIndex", buildJsonObject { put("index", index) }) }
                if (run.subtitles == index) run.choice = asked
            }
        }
    }

    /** Eine andere Textspur (index: die Untertitel, die dann gelten). Fertig, wenn das Geraet sie zeigt oder nach der Frist; dann gilt sein Stand. */
    private suspend fun switchText(link: Link, run: Run, index: Int, send: () -> Unit) {
        val swap = Swap(index).also { link.swap = it }
        val text = link.media?.let { CastRules.textOf(it, index) }
        publish()
        send()
        until(t.confirm) { true.takeIf { link.swap !== swap || link.media?.text == text } }
        if (link.swap !== swap) return
        link.swap = null
        link.media?.takeUnless { it.isIdle }?.let { run.subtitles = it.subtitleIndex }
        publish()
    }

    /** Lauter hebt die Stummschaltung auf. */
    fun setVolume(level: Double) = volume {
        val to = level.coerceIn(0.0, 1.0)
        val isMuted = it.muted && to <= it.level
        if (it.muted && !isMuted) devices?.setMuted(false)
        volumes.send { devices?.setVolume(to) }
        it.copy(level = to, muted = isMuted)
    }

    fun setMuted(muted: Boolean) = volume { devices?.setMuted(muted); it.copy(muted = muted) }

    /** Eine Lautstaerketaste: gedrueckt ein Schritt auf dem Fernseher. false: sie gilt hier (nicht verbunden, dort nicht regelbar). */
    fun volumeKey(up: Boolean, pressed: Boolean): Boolean {
        val s = state.value
        val v = s.volume?.takeIf { s.louder } ?: return false
        if (pressed) setVolume(v.level + if (up) v.step else -v.step)
        return true
    }

    /** Gilt sofort in der Anzeige. Das Geraet meldet jeden Schritt etwas spaeter zurueck: solange der Regler sich bewegt, spraenge er sonst auf alte Werte. */
    private fun volume(next: (CastVolume) -> CastVolume) {
        val to = next(state.value.volume?.takeUnless { it.fixed } ?: return) // hier und nicht in change: das wiederholt sich vielleicht, der Befehl nicht
        change { copy(volume = to) }
        settling?.cancel()
        settling = scope.launch {
            delay(t.settle)
            settling = null
            if (link != null) publish()
        }
    }

    companion object {
        /** Ein Tipp auf die Mitteilung der Uebertragung: die Karte soll offen stehen, sobald die Oberflaeche da ist (sie nimmt den Wunsch zurueck). */
        val cardWanted = MutableStateFlow(false)
    }
}

package dev.jellycloud.player.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import dev.jellycloud.player.R
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.Artwork
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Bitrate
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.DeviceProfile
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.MediaSegment
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.MovieParts
import dev.jellycloud.player.core.PlaybackPlanner
import dev.jellycloud.player.core.PlaybackProblem
import dev.jellycloud.player.core.PlaybackRules
import dev.jellycloud.player.core.SeasonChoice
import dev.jellycloud.player.core.UiLanguage
import dev.jellycloud.player.playback.DeviceCodecs
import dev.jellycloud.player.playback.DeviceInfo
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.playback.PlayerHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.function.Consumer

/**
 * Wiedergabe ueber den gemeinsamen Player (android/player; Vorlage: play() in mobile/host-capacitor.js, PlayerModel der Apple-App). Der Player
 * oeffnet sofort mit dem Ladekreis und bittet um den ersten Plan ("start"); diese Huelle plant beim Server (`PlaybackPlanner`) und gibt ihm den Plan mit
 * `load`. Abschnitte, naechste Folge und Teile holt sie daneben und reicht sie nach (`loadExtras`). Naechste Folge, andere Spur (HLS), andere Qualitaet
 * und Rueckfall auf Transcode erbittet der Player ebenso, er bleibt dabei offen; gibt es fuer eine andere Spur, Fassung oder Qualitaet keinen Plan, spielt
 * er weiter wie bisher. Meldungen an den Server, Steuerkanal und Lebenszyklus (Ende nach 20 s im Hintergrund) erledigt der Player selbst.
 * Nach dem Schliessen: sofort die neue Stelle auf den Karten (`AppModel.playbackStopped`), nach den Meldungen ein stilles Nachlesen
 * (`playbackConfirmed`). Zustand nur auf dem Hauptfaden; eine Antwort zaehlt nur fuer die juengste Bitte.
 */
object PlaybackHost : PlayerHost {
    /** Was geplant wird: Eintrag, Fassung, Spuren und Stelle. */
    private data class Wish(
        val request: PlaybackPlanner.Request,
        /** Rueckfall auf Transcode. */
        val forced: Boolean = false,
        /** Qualitaet aus dem Menue des Players (Mbit/s, 0 = Automatisch): gilt bis zum Ende dieser Wiedergabe, auch fuer folgende Folgen; null: die Einstellung. */
        val quality: Int? = null,
    )

    private class Run(
        val app: Context, val model: AppModel, val client: JellyfinClient, val prefs: AppPrefs, val lang: String, val hdr: Boolean,
        var known: BaseItem, var wish: Wish,
        /** Film aus mehreren Dateien: der erste Teil, wie ihn die Detailseite nennt (startet dort ein spaeterer, kennt nur der erste die Teile). */
        val partsOf: String?,
    ) {
        /** Der Wunsch, dessen Plan der Player geladen hat: er gilt wieder, wenn es fuer einen neuen keinen Plan gibt (`plan`). */
        var playing: Wish? = null
        var plan: PlaybackPlanner.Plan? = null
        var next: BaseItem? = null
        /** Alle Teile dieser Wiedergabe (Liste "Teile", der naechste am Ende); null bei einem gewoehnlichen Titel. */
        var parts: MovieParts? = null
        var segments: List<MediaSegment> = emptyList()
        var outputChannels = 2
        var job: Job? = null
        /** Laedt neben dem Plan, was zum Eintrag gehoert (`loadExtras`). */
        var extras: Job? = null
        var revision = 0
        val played = linkedSetOf<String>()
        val series = linkedSetOf<String>()

        /** Ein anderer Eintrag beginnt: was zum vorigen gehoert oder noch fuer ihn laedt, gilt nicht mehr. */
        fun leaveItem() {
            extras?.cancel()
            next = null
            segments = emptyList()
        }
    }

    /** Neue Ansaetze fuer einen Plan nach einem Netzaussetzer (`prepare`): Pausen (ms) und wie lange nach der Bitte noch einer beginnt. */
    private val PLAN_PAUSES = listOf(1_000L, 3_000L, 6_000L)
    private const val PLAN_RETRY_FOR_MS = 20_000L

    private val scope = MainScope()
    private val main = Handler(Looper.getMainLooper())
    private var active: Run? = null
        set(value) {
            field = value
            _open.value = value != null
        }

    /** Laeuft gerade eine Wiedergabe (Player offen oder beim Oeffnen)? */
    val isActive: Boolean get() = active != null

    /** `isActive` zum Beobachten: der Hinweis "Verbunden über …" entfaellt bzw. weicht, sobald der Player aufgeht (Apple 115.9). */
    private val _open = MutableStateFlow(false)
    val open: StateFlow<Boolean> = _open.asStateFlow()

    fun start(activity: Activity, model: AppModel, request: PlayRequest) {
        if (activity.isFinishing || activity.isDestroyed || active != null || PlayerActivity.current() != null) return
        val client = model.client.value ?: return
        val prefs = model.prefs.value
        val lang = Locale.getDefault().language
        val item = request.item
        val run = Run(
            activity.applicationContext, model, client, prefs, lang, DeviceInfo.isHdr(activity), item,
            Wish(PlaybackPlanner.Request(item.id, request.mediaSourceId, request.audioIndex, request.subtitleIndex,
                startMs = request.startTicks?.let { it / 10_000 }, resume = !request.fromStart)),
            request.partsOf,
        )
        try {
            active = run
            PlayerActivity.setHost(this)
            model.playbackLog.begin("Art ${item.type}, Laufzeit ${(item.runTimeTicks ?: 0) / 10_000_000} s, fortsetzen ${if (request.fromStart) "nein" else "ja"}")
            // Nur Sitzung und Darstellung: ohne "url" oeffnet der Player sofort und fragt nach dem Plan
            val session = Bundle().apply {
                putString("authorization", client.authHeader)
                putString("baseUrl", client.baseUrl)
                putString("deviceId", client.deviceId)
                // Texte des Players in der Sprache der Oberflaeche (Deutsch oder Englisch, P9); die Sprache des Geraets gilt nur fuer die Wahl der Spuren
                putString("lang", UiLanguage.code)
                putString("accent", PlaybackRules.accentOnDark(prefs.accentHex))
                putString("videoFormat", PlaybackRules.videoFormat(prefs.videoFormat))
                putFloat("autoFillTolerance", PlaybackRules.AUTO_FILL_TOLERANCE)
                putLong("startMs", request.startTicks?.let { it / 10_000 } ?: if (request.fromStart) 0L else (item.userData?.playbackPositionTicks ?: 0L) / 10_000)
                // „Laeuft gerade“ des Systems: Symbol der Mitteilung in der Statusleiste (die Wolke wie bei den Mitteilungen zu Anfragen)
                putInt("nowPlayingIcon", R.drawable.ic_stat_notify)
            }
            activity.startActivity(Intent(activity, PlayerActivity::class.java).putExtras(session))
        } catch (e: Exception) {
            active = null
            model.playbackLog.note("ende", "Start fehlgeschlagen: ${e.javaClass.simpleName}")
            showError(activity.applicationContext, e)
        }
    }

    override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int): Boolean {
        val run = active ?: return false
        val wish = run.wish
        when (kind) {
            "start" -> Unit
            "next" -> {
                val next = run.next ?: return false
                run.known = next
                run.wish = Wish(PlaybackPlanner.Request(next.id, resume = false), quality = wish.quality)
                run.leaveItem()
            }
            "switch" -> run.wish = wish.copy(request = wish.request.copy(audioIndex = audioIndex, subtitleIndex = subtitleIndex, startMs = maxOf(0L, positionMs)))
            "transcode" -> {
                if (wish.forced) return false
                // Ein Fehler vor dem ersten Bild meldet die Stelle 0: dann gilt weiter die des Plans
                run.wish = wish.copy(request = wish.request.keeping(audioIndex, subtitleIndex, if (positionMs > 0) positionMs else wish.request.startMs), forced = true)
            }
            else -> return false
        }
        run.model.playbackLog.note("bitte", "$kind bei ${positionMs / 1000} s" + if (kind == "switch") ", Ton $audioIndex, Untertitel $subtitleIndex" else "")
        plan(run, full = kind == "start" || kind == "next", keep = kind == "switch")
        return true
    }

    /**
     * Film aus mehreren Teilen und Fassungen (Apple-App 112.35/112.37, unter Windows `_playPart` und "version" in src/main/player.js): ein Teil aus der Liste
     * "Teile" beginnt am Anfang, am Ende eines Teils folgt der naechste (der alte steht gleich als gesehen in der Liste, der Server bestaetigt es mit der
     * Meldung); eine andere Fassung spielt an derselben Stelle weiter, Ton und Untertitel waehlt der Plan fuer ihre Datei neu (eigene Spurnummern).
     */
    override fun requestItem(kind: String, id: String, positionMs: Long): Boolean {
        val run = active ?: return false
        val wish = run.wish
        when (kind) {
            "part", "nextPart" -> {
                val parts = run.parts ?: return false
                val part = parts.parts.firstOrNull { it.id == id } ?: return false
                if (part.id == run.known.id) return false
                if (kind == "nextPart") run.parts = parts.markPlayed(run.known.id)
                run.known = part
                run.wish = Wish(PlaybackPlanner.Request(part.id, resume = false, startMs = 0L), quality = wish.quality)
                run.leaveItem()
            }
            "version" -> {
                val sources = run.plan?.item?.mediaSources.orEmpty()
                if (sources.none { it.id == id } || id == wish.request.mediaSourceId) return false
                run.wish = wish.copy(request = wish.request.copy(mediaSourceId = id, audioIndex = null, subtitleIndex = null, startMs = maxOf(0L, positionMs)), forced = false)
            }
            else -> return false
        }
        val version = kind == "version"
        run.model.playbackLog.note("bitte", "$kind bei ${positionMs / 1000} s" +
            if (version) "" else ", Teil ${(run.parts?.indexOf(id) ?: -1) + 1} von ${run.parts?.count ?: 0}")
        plan(run, full = !version, keep = version)
        return true
    }

    /**
     * Qualitaet waehrend der Wiedergabe (Menue "Qualitaet & Bildformat", Apple-App 122.1; unter Windows der Befehl "quality" in src/main/player.js): eine
     * neue Obergrenze an derselben Stelle und mit denselben Spuren, der Server liefert die Datei oder wandelt um. "Automatisch" (0) ist im Heimnetz
     * ohne Grenze, ueber das Internet die Grenze des Servers; ueber ihr laesst sich nichts waehlen. Die Einstellung bleibt unveraendert.
     */
    override fun requestQuality(mbps: Int, positionMs: Long, audioIndex: Int, subtitleIndex: Int): Boolean {
        val run = active ?: return false
        val current = run.plan ?: return false
        val limit = current.bitrate.serverLimit
        if (mbps !in 0..500 || !current.allowTranscode || Bitrate.exceedsLimit(mbps, limit)) return false
        if (mbps == Bitrate.effectiveQuality(current.qualityMbps, limit)) return false
        run.wish = run.wish.copy(request = run.wish.request.keeping(audioIndex, subtitleIndex, maxOf(0L, positionMs)), quality = mbps)
        run.model.playbackLog.note("bitte", "quality bei ${positionMs / 1000} s, ${if (mbps > 0) "$mbps Mbit/s" else "Automatisch"}")
        plan(run, full = false, keep = true)
        return true
    }

    /**
     * Derselbe Eintrag an dieser Stelle mit den Spuren, die im Player gerade laufen: bei Direct Play waehlt man sie in seinem Menue, ohne dass die
     * Huelle davon erfaehrt (FileTracks im Player-Modul), ein neuer Plan (andere Qualitaet, Rueckfall auf Transcode) muss sie behalten. -1 heisst beim
     * Untertitel "aus", beim Ton "unbekannt" (es bleibt der bisherige).
     */
    private fun PlaybackPlanner.Request.keeping(audioIndex: Int, subtitleIndex: Int, startMs: Long?) =
        copy(audioIndex = audioIndex.takeIf { it >= 0 } ?: this.audioIndex, subtitleIndex = subtitleIndex, startMs = startMs)

    /**
     * Plant beim Server (eine neue Bitte bricht die laufende ab) und gibt dem Player den Plan. Scheitert es, schliesst er mit der Meldung. `keep`: der Eintrag
     * lief schon (andere Spur, Fassung, Qualitaet), dann spielt der Player weiter wie bisher und nennt den Grund (wie unter Windows; bis 1.2.127 schloss er
     * auch dann). Eine abgelaufene Sitzung beendet ihn immer.
     */
    private fun plan(run: Run, full: Boolean, keep: Boolean = false) {
        run.job?.cancel()
        val revision = ++run.revision
        run.job = scope.launch {
            val result = try {
                Result.success(prepare(run, full))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (run !== active || run.revision != revision) return@launch
            val player = PlayerActivity.current() ?: return@launch // schon zu: finished() raeumt auf
            result.fold(onSuccess = { plan ->
                run.plan = plan
                // Weitere Bitten (Spur, Rueckfall) behalten Fassung, Spuren und Stelle dieses Plans
                val asked = run.wish.request
                run.wish = run.wish.copy(request = asked.copy(
                    itemId = plan.item.id, mediaSourceId = plan.resolved.mediaSourceId, audioIndex = plan.audio?.index ?: asked.audioIndex,
                    subtitleIndex = plan.subtitle?.index ?: -1, startMs = plan.startMs,
                ))
                run.playing = run.wish
                run.played += plan.item.id
                plan.item.seriesId?.let { run.series += it }
                val part = run.parts?.indexOf(plan.item.id) ?: -1
                run.model.playbackLog.note("geladen", "${plan.outlook.label}, ${if (plan.hls) "HLS" else "Datei"}, Start bei ${plan.startMs / 1000} s" +
                    if (part >= 0) ", Teil ${part + 1} von ${run.parts?.count}" else "")
                player.load(bundle(run, plan))
            }, onFailure = { e ->
                run.model.playbackLog.note("fehler", "${e.javaClass.simpleName}: ${e.message.orEmpty()}")
                val expired = e is JellyfinError && e.isUnauthorized
                val playing = run.playing
                if (!keep || expired || playing == null) {
                    if (expired) run.model.sessionExpired(run.client)
                    showError(player, e)
                    player.closeFromHost()
                    return@launch
                }
                run.wish = playing
                player.keepPlaying(if (ConnectionTrouble.isConnectionError(e)) ConnectionTrouble.shortReason(e, ConnectionTrouble.current) else message(e))
            })
            // Nannte der Eintrag beim Start keine Teile (Karte einer Liste ohne diese Angabe), der vollstaendige des Plans aber schon: jetzt holen. Eine neue
            // Bitte (Spur, Qualitaet) bricht das ab, dann holt sie ihr Plan
            val item = run.plan?.item ?: return@launch
            if (run.parts == null && run.known.partCount == null && MovieParts.hasParts(item)) {
                run.parts = loadParts(run, item)
                supply(run, item.id)
            }
        }
    }

    /**
     * Die Teile eines Films aus mehreren Dateien (nur der erste nennt ihre Zahl; startet ein spaeterer von der Detailseite, nennt sie den ersten: partsOf).
     * Gehoert der Eintrag schon zu den bekannten Teilen (Wechsel zwischen ihnen), bleibt die Liste. Ohne Teile oder bei einem fremden Eintrag null; ohne
     * Hinweis auf Teile keine Anfrage. Wirft nur beim Abbruch.
     */
    private suspend fun loadParts(run: Run, item: BaseItem): MovieParts? {
        run.parts?.let { if (it.indexOf(item.id) >= 0) return it }
        return PlaybackPlanner.untilAnswered {
            val owner = if (MovieParts.hasParts(item)) item else run.partsOf?.let { run.client.getItem(it) }
            MovieParts.create(owner, owner?.let { run.client.additionalParts(it.id) })?.takeIf { it.indexOf(item.id) >= 0 }
        }
    }

    /**
     * Abschnitte, naechste Folge und Teile des Eintrags, jedes fuer sich: der Film beginnt, sobald der Plan steht, und bekommt sie nachgereicht, nach einem
     * Aussetzer eben spaeter (`untilAnswered`). Bis 1.2.127 wartete jeder Start auf alle drei, bei einer langen Serie auf ihre ganze Folgenliste.
     */
    private fun loadExtras(run: Run, item: BaseItem) {
        run.extras?.cancel()
        run.extras = scope.launch {
            coroutineScope {
                launch { run.segments = PlaybackPlanner.untilAnswered { PlaybackPlanner.segments(run.client, item.id) }.orEmpty(); supply(run, item.id) }
                launch { run.next = PlaybackPlanner.untilAnswered { PlaybackPlanner.nextEpisode(run.client, item) }; supply(run, item.id) }
                launch { run.parts = loadParts(run, item); supply(run, item.id) }
            }
            run.model.playbackLog.note("dazu", "${run.segments.size} Abschnitte" + (if (run.next != null) ", nächste Folge vorhanden" else "") +
                (run.parts?.let { ", ${it.count} Teile" } ?: ""))
        }
    }

    /** Reicht dem Player nach, was neben dem Plan kam. Steht der Plan dieses Eintrags noch aus, nimmt `bundle` es mit. */
    private fun supply(run: Run, itemId: String) {
        if (run !== active || run.known.id != itemId || run.plan?.item?.id != itemId) return
        PlayerActivity.current()?.supply(Bundle().apply { putString("itemId", itemId); putExtras(run, itemId) })
    }

    /** Der Plan; beim ersten eines Eintrags laedt daneben, was zu ihm gehoert (`loadExtras`). */
    private suspend fun prepare(run: Run, full: Boolean): PlaybackPlanner.Plan {
        // "Abspielen" einer Serie: die naechste Folge an ihrer Stelle, sonst die erste der ersten richtigen Staffel. Sie kommt gleich mit ihren
        // Mediendateien (Apple-App 122.2): der Plan fragt nicht noch einmal nach dem Eintrag
        var fresh: BaseItem? = null
        if (run.known.isSeries) {
            val target = SeasonChoice.seriesTarget(run.client, run.known.id, full = true)
            val episode = target.episode ?: throw PlaybackProblem(UiLanguage.text("Diese Serie hat noch keine Folgen.", "This TV show doesn’t have any episodes yet."))
            run.known = episode
            run.wish = run.wish.copy(request = run.wish.request.copy(itemId = episode.id, mediaSourceId = null, audioIndex = null, subtitleIndex = null, resume = target.resume))
            fresh = episode
        }
        if (full) loadExtras(run, run.known)
        val device = device(run.app, run.hdr)
        run.outputChannels = device.outputChannels
        // Bat der laufende Player darum (naechste Folge, Teil, Spur, Qualitaet …), beendet ein kurzer Netzaussetzer das nicht: er laedt, bis der Plan da ist,
        // hoechstens etwa 20 s (schon eine Anfrage darf so lange dauern). Der allererste Plan meldet den Fehler gleich
        val asked = SystemClock.elapsedRealtime()
        val wish = run.wish
        return PlaybackPlanner.retrying({ tries, e ->
            PLAN_PAUSES.getOrNull(tries)
                ?.takeIf { run.plan != null && ConnectionTrouble.isConnectionError(e) && SystemClock.elapsedRealtime() - asked < PLAN_RETRY_FOR_MS }
                ?.also { run.model.playbackLog.note("erneut", "in ${it / 1000} s, ${ConnectionTrouble.shortReason(e, ConnectionTrouble.current)}") }
        }) {
            PlaybackPlanner.plan(
                run.client, wish.request, run.prefs, device, run.lang,
                network = { withTimeoutOrNull(8_000) { run.model.homeNetwork.limits(run.client) } },
                forceTranscode = wish.forced,
                log = { run.model.playbackLog.note("plan", it) },
                quality = wish.quality, known = fresh,
            )
        }
    }

    /** Was das Geraet gerade abspielt und ausgibt; die Durchleitung haengt davon ab, was angeschlossen ist, darum je Plan neu. */
    suspend fun device(context: Context, hdr: Boolean = false): PlaybackPlanner.Device = withContext(Dispatchers.Default) {
        val caps = runCatching { DeviceProfile.caps(JellyJson.parseToJsonElement(DeviceCodecs.read(context).toString())) }.getOrNull()
        PlaybackPlanner.Device(caps, DeviceInfo.audioChannels(context), hdr)
    }

    private fun bundle(run: Run, plan: PlaybackPlanner.Plan): Bundle = Bundle().apply {
        val item = plan.item
        val r = plan.resolved
        putString("itemId", item.id)
        putString("title", item.name.orEmpty())
        putString("subtitle", PlaybackRules.subtitleLine(item))
        putString("nowPlayingTitle", PlaybackRules.nowPlayingTitle(item))
        putString("nowPlayingArtist", PlaybackRules.nowPlayingArtist(item))
        putString("url", r.url)
        putString("method", plan.method)
        putBoolean("hls", r.hls)
        putBoolean("loosePieces", r.hls && PlaybackRules.loosePieces(r.source))
        putString("playSessionId", r.playSessionId.orEmpty())
        putString("mediaSourceId", r.mediaSourceId)
        putLong("durationMs", (item.runTimeTicks ?: r.source.runTimeTicks ?: 0L) / 10_000)
        putLong("startMs", plan.startMs)
        putInt("audioIndex", plan.audio?.index ?: -1)
        putString("audioLang", plan.audio?.language.orEmpty())
        putInt("subtitleIndex", plan.subtitle?.index ?: -1)
        putString("subtitleLang", plan.subtitle?.language.orEmpty())
        putString("subtitles", PlaybackRules.subtitlesJson(r.external, plan.subtitle?.index))
        putString("skip", PlaybackRules.skipJson(run.prefs))
        putExtras(run, item.id)
        val delivery = MediaTags.delivery(plan.method, r.url, if (run.outputChannels > 2) 8 else 2)
        fun tags(audio: MediaStream?) = MediaTags.player(r.source, audio, delivery, run.hdr, null)
        putString("tags", PlaybackRules.tagsJson(tags(plan.audio)))
        putString("subtitleStyle", PlaybackRules.subtitleStyleJson(run.prefs))
        // Spuren: bei HLS die Liste des Servers (Wechsel = neuer Plan), sonst die Nummern der Spuren der Datei. Dort waehlt der Player selbst; die Tags je
        // Tonspur kennt er darum schon
        if (r.hls) putString("tracks", PlaybackRules.tracksJson(r.source.streams))
        else if (r.direct) {
            putString("fileTracks", PlaybackRules.fileTracksJson(r.source.streams))
            putString("audioTags", PlaybackRules.audioTagsJson(r.source.streams.filter { it.isAudio }.associate { it.index to tags(it) }))
        }
        // Fassungen des Titels (Apple-App 112.37)
        putString("versions", PlaybackRules.versionsJson(item, r.mediaSourceId))
        // Abschnitt "Qualitaet" im Menue "Qualitaet & Bildformat": "Automatisch" und die Stufen bis zur Grenze des Servers (Apple-App 122.1)
        putString("quality", PlaybackRules.qualityJson(plan.qualityMbps, run.prefs.maxBitrateMbps, plan.bitrate.serverLimit, plan.allowTranscode))
        // Scheitert der Decoder, darf der Player einmal um Transcode bitten (bleibt dabei offen)
        putBoolean("canTranscode", !plan.forced && plan.allowTranscode)
    }

    /** Was `loadExtras` holt: Abschnitte, naechste Folge, Liste "Teile" und der Teil fuer das Ende (Film aus mehreren Dateien, Apple-App 112.35). */
    private fun Bundle.putExtras(run: Run, itemId: String) {
        putString("segments", PlaybackRules.segmentsJson(run.segments))
        putString("next", PlaybackRules.nextJson(run.next, run.client.baseUrl, run.prefs.spoilerProtection))
        putString("parts", PlaybackRules.partsJson(run.parts, itemId))
        putString("nextPart", PlaybackRules.nextPartId(run.parts, itemId))
    }

    /**
     * Bild fuer „Laeuft gerade“ (`NowPlayingArtwork`): nur fuer den Eintrag des laufenden Plans, ueber den Bildlader der App (Logo zugeschnitten, aus
     * ihrem Zwischenspeicher). Kommt die Antwort, wenn die Wiedergabe schon zu ist, verfaellt sie.
     */
    override fun artwork(itemId: String, done: Consumer<Bitmap?>) {
        val run = active ?: return done.accept(null)
        val item = run.plan?.item?.takeIf { it.id == itemId } ?: return done.accept(null)
        val art = Artwork(run.client.baseUrl)
        scope.launch {
            val image = try {
                NowPlayingArtwork.load(run.app, art.logo(item, NowPlayingArtwork.SIDE)?.url, art.poster(item, NowPlayingArtwork.SIDE)?.url)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (run === active) done.accept(image)
        }
    }

    override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) {
        val run = active ?: return
        active = null
        run.job?.cancel()
        run.extras?.cancel()
        // Waehrend der Wiedergabe wechselt die Adresse nicht (`AppModel.checkAddress`): wechselte das Netz, gilt es jetzt, auch nach einem Start ohne Plan
        run.model.checkAddress()
        run.model.playbackLog.note("ende", "bei ${positionMs / 1000} von ${durationMs / 1000} s" + (if (ended) ", Dateiende" else "") +
            (if (!error.isNullOrBlank()) ", Fehler ($errorKind): $error" else ""))
        if (!error.isNullOrBlank()) Toast.makeText(run.app, error, Toast.LENGTH_LONG).show()
        val item = run.plan?.item
        if (item != null && !ended && positionMs > 0) run.model.playbackStopped(AppModel.PlaybackStop(item, positionMs / 1000.0))
        if (run.played.isEmpty()) return
        val done = AppModel.PlaybackDone(run.played.toSet(), run.series.toSet())
        // Erst wenn die Meldungen beim Server sind, stimmt sein Stand: dann lesen die Seiten nach
        PlayerActivity.afterReports { main.post { run.model.playbackConfirmed(done) } }
    }

    private fun showError(context: Context, e: Throwable) = Toast.makeText(context.applicationContext, message(e), Toast.LENGTH_LONG).show()

    private fun message(e: Throwable): String = when (e) {
        is PlaybackProblem, is JellyfinError -> e.message
        else -> null
    } ?: UiLanguage.text("Wiedergabe fehlgeschlagen. Prüfe die Verbindung zum Server.", "Playback failed. Check the connection to the server.")
}

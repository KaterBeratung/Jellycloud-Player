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
import dev.jellycloud.player.core.CastRules
import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.DeviceProfile
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.Media
import dev.jellycloud.player.core.MediaSegment
import dev.jellycloud.player.core.MediaSource
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.MovieParts
import dev.jellycloud.player.core.PlaybackPlanner
import dev.jellycloud.player.core.PlaybackProblem
import dev.jellycloud.player.core.PlaybackRules
import dev.jellycloud.player.core.SeasonChoice
import dev.jellycloud.player.core.StopReports
import dev.jellycloud.player.core.TrackWish
import dev.jellycloud.player.core.UiLanguage
import dev.jellycloud.player.playback.CastView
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
import java.util.function.IntConsumer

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
    /**
     * Was geplant wird: Eintrag, Fassung, Spuren und Stelle. Verlangt (`Request.choice`) und nur gelaufen (`Request.playing`) bleiben getrennt: was niemand
     * gewaehlt hat, entscheiden im naechsten Titel wieder die Einstellungen.
     */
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
        /** Die Fassung mit der Spurliste des Plans und der Vorgabe vom Beginn: spaeter nennt der Server als seine, was hier inzwischen laeuft. */
        var source: MediaSource? = null
        var next: BaseItem? = null
        /** Alle Teile dieser Wiedergabe (Liste "Teile", der naechste am Ende); null bei einem gewoehnlichen Titel. */
        var parts: MovieParts? = null
        var segments: List<MediaSegment> = emptyList()
        var outputChannels = 2
        var job: Job? = null
        /** Gibt dem Player jeden neuen Stand der Uebertragung (`followCast`). */
        var cast: Job? = null
        /** Laedt neben dem Plan, was zum Eintrag gehoert (`loadExtras`). */
        var extras: Job? = null
        var revision = 0
        /** Wo der Player schloss (ms) und ob der Titel da zu Ende war (`handOver`). */
        var stoppedAt = 0L
        var ended = false
        val played = linkedSetOf<String>()
        val series = linkedSetOf<String>()

        /** Was gerade laeuft, fuer Fragen der Uebertragung. */
        val title: String? get() = CastRules.titleOf(plan?.item ?: known)

        /** Ein anderer Eintrag beginnt: was zum vorigen gehoert oder noch fuer ihn laedt, gilt nicht mehr. */
        fun leaveItem() {
            extras?.cancel()
            source = null
            next = null
            segments = emptyList()
        }

        val how: TrackWish.How get() = PlaybackPlanner.how(prefs, lang, outputChannels)

        /** Der Titel danach (naechste Folge, anderer Teil) von Anfang an: mit der Sprache, den Untertiteln und der Fassung von diesem (`TrackWish`). */
        fun onward(id: String): Wish = wish.request.let { r ->
            val choice = TrackWish.Choice(wish = TrackWish.forNextTitle(source, r.choice, how, r.playing))
            Wish(PlaybackPlanner.Request(id, choice, r.versionName, resume = false), quality = wish.quality)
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

    /** `isActive` zum Beobachten: geht der Player auf, weichen die Kapseln ueber der Reiterleiste (`BottomCapsules`). */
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
            Wish(PlaybackPlanner.Request(item.id, request.choice, request.versionName, request.playing, request.startTicks?.let { it / 10_000 }, !request.fromStart)),
            request.partsOf,
        )
        if (request.playing != null) run.source = item.mediaSources?.firstOrNull { it.id == request.choice.mediaSourceId } // lief eben auf dem anderen Geraet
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
            run.cast = followCast(model)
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
                run.wish = run.onward(next.id)
                run.leaveItem()
            }
            "switch" -> {
                // Gewaehlt ist, was anders ist, als es lief
                val now = wish.request.playing
                if (audioIndex >= 0 && audioIndex != now?.audioIndex) run.wish = run.wish.picked(true, audioIndex)
                if (subtitleIndex != now?.subtitleIndex) run.wish = run.wish.picked(false, subtitleIndex)
                run.wish = run.wish.copy(request = run.wish.request.keeping(audioIndex, subtitleIndex, maxOf(0L, positionMs)))
            }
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
     * Meldung); eine andere Fassung spielt an derselben Stelle weiter, mit denselben Spuren unter ihren Nummern dort (`TrackWish`).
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
                run.wish = run.onward(part.id)
                run.leaveItem()
            }
            "version" -> {
                val item = run.plan?.item ?: return false
                val asked = wish.request
                if (item.mediaSources.orEmpty().none { it.id == id } || id == asked.choice.mediaSourceId) return false
                val choice = TrackWish.forVersion(id, item, run.source, asked.choice, run.how, asked.playing)
                run.wish = wish.copy(request = asked.copy(choice = choice, playing = null, startMs = maxOf(0L, positionMs)), forced = false)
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
        if (mbps !in 0..500 || Bitrate.exceedsLimit(mbps, limit)) return false
        if (mbps == Bitrate.effectiveQuality(current.qualityMbps, limit)) return false
        run.wish = run.wish.copy(request = run.wish.request.keeping(audioIndex, subtitleIndex, maxOf(0L, positionMs)), quality = mbps)
        run.model.playbackLog.note("bitte", "quality bei ${positionMs / 1000} s, ${if (mbps > 0) "$mbps Mbit/s" else "Automatisch"}")
        plan(run, full = false, keep = true)
        return true
    }

    /** Eine Wahl im Menue des Players, fuer die er keinen Plan braucht. Sie gilt auch, wenn die Spur ohnehin lief: verlangt hat sie jetzt jemand. */
    override fun picked(audio: Boolean, streamIndex: Int) {
        val run = active ?: return
        run.wish = run.wish.picked(audio, streamIndex)
        run.playing = run.wish
    }

    /** Ton bzw. Untertitel verlangt; laufen sollen sie damit auch. */
    private fun Wish.picked(audio: Boolean, index: Int): Wish {
        val r = request
        val runs = r.playing ?: Media.StreamChoice(r.choice.audioIndex, r.choice.subtitleIndex ?: -1)
        return copy(request = if (audio) r.copy(choice = r.choice.copy(audioIndex = index), playing = runs.copy(audioIndex = index))
            else r.copy(choice = r.choice.copy(subtitleIndex = index), playing = runs.copy(subtitleIndex = index)))
    }

    /**
     * Derselbe Eintrag an dieser Stelle mit den Spuren, die im Player gerade laufen: ein neuer Plan (andere Qualitaet, Rueckfall auf Transcode) behaelt sie,
     * ohne dass sie damit gewaehlt waeren. -1 heisst beim Untertitel "aus", beim Ton "unbekannt" (es bleibt der bisherige).
     */
    private fun PlaybackPlanner.Request.keeping(audioIndex: Int, subtitleIndex: Int, startMs: Long?) =
        copy(playing = Media.StreamChoice(audioIndex.takeIf { it >= 0 } ?: playing?.audioIndex, subtitleIndex), startMs = startMs)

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
                val asked = run.wish.request
                // Der Plan zaehlt nach der Spurliste, die der Server jetzt nennt: Fassung, Wahl und Spuren ziehen gemeinsam auf sie um
                val whole = plan.item.mediaSources.orEmpty().firstOrNull { it.id == plan.source.id } ?: plan.source
                val source = run.source?.takeIf { it.id == whole.id }?.let { TrackWish.renewed(it, asked.choice, whole) } ?: plan.source
                run.source = source
                // Weitere Bitten (Spur, Rueckfall) behalten Fassung, Spuren und Stelle dieses Plans. Der Name der Fassung bleibt ueber einen Titel mit nur einer
                // hinweg gemerkt
                run.wish = run.wish.copy(request = asked.copy(
                    itemId = plan.item.id, choice = asked.choice.inside(whole).inside(source),
                    versionName = if (plan.item.mediaSources.orEmpty().size > 1) source.name else asked.versionName,
                    playing = Media.StreamChoice(plan.audio?.index ?: asked.choice.counted(asked.playing?.audioIndex, whole.streams), plan.subtitle?.index ?: -1),
                    startMs = plan.startMs,
                ))
                run.playing = run.wish
                run.played += plan.item.id
                plan.item.seriesId?.let { run.series += it }
                val part = run.parts?.indexOf(plan.item.id) ?: -1
                run.model.playbackLog.note("geladen", "${plan.outlook.label}, ${if (plan.hls) "HLS" else "Datei"}, Start bei ${plan.startMs / 1000} s" +
                    if (part >= 0) ", Teil ${part + 1} von ${run.parts?.count}" else "")
                StopReports.started(run.client.userId, plan.item.id)
                player.load(bundle(run, plan))
            }, onFailure = { e ->
                run.model.playbackLog.note("fehler", "${e.javaClass.simpleName}: ${e.message.orEmpty()}")
                // Ein 401 allein heisst nicht, dass die Sitzung abgelaufen ist; ist sie es (null), steht gleich die Anmeldung da
                val reason = if (e is JellyfinError) run.model.refused(run.client, e) else e
                if (run !== active || run.revision != revision) return@launch
                val playing = run.playing
                if (!keep || reason == null || playing == null) {
                    reason?.let { showError(player, it) }
                    player.closeFromHost()
                    return@launch
                }
                run.wish = playing
                StopReports.started(run.client.userId, playing.request.itemId)
                player.keepPlaying(problem(reason) ?: ConnectionTrouble.notDoneReason(reason))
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

    /** Die Folge, mit der eine Serie beginnt, und ob an ihrer Stelle. */
    private suspend fun episodeOf(client: JellyfinClient, series: BaseItem): Pair<BaseItem, Boolean> {
        val target = SeasonChoice.seriesTarget(client, series.id, full = true)
        val episode = target.episode ?: throw PlaybackProblem(UiLanguage.text("Diese Serie hat noch keine Folgen.", "This TV show doesn’t have any episodes yet."))
        return episode to target.resume
    }

    /**
     * Was "Abspielen" einer Seite startet, die von der Serie keine Folge kennt (Kollektion, ihre Folgen kamen nicht): die Folge, gesucht, bevor der Player
     * aufgeht. Gibt es keine oder antwortet der Server nicht, sagt ein Hinweis den Grund (null); sonst ginge der Player auf und gleich wieder zu.
     */
    suspend fun seriesRequest(context: Context, model: AppModel, series: BaseItem): PlayRequest? {
        val client = model.client.value ?: return null
        return try {
            episodeOf(client, series).let { (episode, resume) -> PlayRequest(episode, fromStart = !resume) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            (if (e is JellyfinError) model.refused(client, e) else e)?.let { showError(context, it) }
            null
        }
    }

    /** Der Plan; beim ersten eines Eintrags laedt daneben, was zu ihm gehoert (`loadExtras`). */
    private suspend fun prepare(run: Run, full: Boolean): PlaybackPlanner.Plan {
        // "Abspielen" einer Serie: die naechste Folge an ihrer Stelle, sonst die erste der ersten richtigen Staffel. Sie kommt gleich mit ihren
        // Mediendateien (Apple-App 122.2): der Plan fragt nicht noch einmal nach dem Eintrag, ausser bei mehreren Fassungen: welche davon lief, sagt nur er
        var fresh: BaseItem? = null
        if (run.known.isSeries) {
            val (episode, resume) = episodeOf(run.client, run.known)
            run.known = episode
            run.wish = run.wish.copy(request = run.wish.request.copy(itemId = episode.id, choice = TrackWish.Choice(), resume = resume))
            fresh = episode.takeIf { it.mediaSources?.size == 1 }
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
                ?.also { run.model.playbackLog.note("erneut", "in ${it / 1000} s, ${ConnectionTrouble.shortReason(e)}") }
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
        putString("quality", PlaybackRules.qualityJson(plan.qualityMbps, run.prefs.maxBitrateMbps, plan.bitrate.serverLimit))
        // Scheitert der Decoder, darf der Player einmal um Transcode bitten (bleibt dabei offen)
        putBoolean("canTranscode", !plan.forced)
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

    /** Nimmt der Server das Ende nicht an, holt StopReports es nach, ueber die Verbindung, die das Konto dann hat; danach lesen die Seiten den Stand noch einmal. */
    override fun stopReport(itemId: String, report: String): IntConsumer? {
        val run = active ?: return null
        val item = run.plan?.item?.takeIf { it.id == itemId } ?: return null
        val parts = run.parts?.takeIf { it.indexOf(itemId) >= 0 }?.parts.orEmpty().map { it.id }
        val done = AppModel.PlaybackDone(setOf(itemId), setOfNotNull(item.seriesId))
        val first = StopReports.ended(
            itemId, setOfNotNull(itemId, item.seasonId, item.seriesId) + parts, report, run.client, run.model.client,
            arrived = {
                run.model.playbackLog.note("ende", "nachgemeldet")
                run.model.playbackConfirmed(done)
            },
        )
        return IntConsumer { first(it) }
    }

    // ---------- Uebertragen (Google Cast) aus dem Player ----------

    /** Bei jeder Aenderung ein neues Symbol und eine neue Geraeteliste; ein gescheitertes Verbinden sagt der Player selbst, der Film laeuft weiter. */
    private fun followCast(model: AppModel): Job = scope.launch {
        model.cast.state.collect { cast ->
            val player = PlayerActivity.current() ?: return@collect
            player.castChanged(cast.error?.text(player))
            if (cast.error != null) model.cast.dismissError()
        }
    }

    override fun castView(): CastView? {
        val run = active ?: return null
        val cast = run.model.cast.state.value.takeIf { it.available } ?: return null
        val again = cast.devices.isEmpty() && cast.nothingFound && !cast.noNetwork
        fun text(id: Int) = run.app.getString(id)
        val here = if (run.app.resources.configuration.smallestScreenWidthDp >= 600) R.string.casting_none_tablet else R.string.casting_none_phone
        return CastView(
            when { cast.connected -> CastView.CONNECTED; cast.phase == CastPhase.CONNECTING -> CastView.CONNECTING; else -> CastView.OFF },
            cast.label(run.app),
            text(R.string.casting_to),
            when { cast.devices.isNotEmpty() -> null; cast.noNetwork -> text(R.string.casting_no_network); again -> text(R.string.casting_none) + "\n" + text(here)
                else -> text(R.string.casting_searching) },
            if (again) arrayOf("") else cast.devices.map { it.id }.toTypedArray(),
            if (again) arrayOf(text(R.string.casting_search_again)) else cast.devices.map { it.name }.toTypedArray(),
            if (again) null else cast.devices.map { it.detail }.toTypedArray(),
            cast.devices.indexOfFirst { it.id == cast.device?.id },
        ).apply {
            // Seit der Frage kann hier die naechste Folge begonnen haben: uebertragen wuerde die
            cast.replaces?.let {
                ask(text(R.string.casting_symbol), run.app.getString(R.string.casting_replace_title, it.device, it.title.orEmpty()) + " " +
                    run.app.getString(R.string.casting_replace_text, run.title.orEmpty()), text(R.string.casting_replace), text(R.string.cancel))
            }
        }
    }

    override fun castList(open: Boolean) { active?.model?.cast?.search(open) }

    /** Bis der Fernseher bereit ist, laeuft der Film hier weiter; geht dort etwas schief, einfach weiter (`followCast`). */
    override fun castPick(id: String) {
        val run = active ?: return
        val cast = run.model.cast
        val now = cast.state.value
        if (now.phase == CastPhase.CONNECTING && now.device?.id == id) cast.disconnect() // doch nicht
        else cast.takeOver(id, run.title) { handOver(run) }
    }

    /** Das Einzige, was die Uebertragung fragt, solange der Player offen ist: ob der Titel ersetzen darf, was dort laeuft. */
    private val CastState.replaces get() = ask?.takeIf { it.kind == CastState.AskKind.REPLACE }

    override fun castAnswer(yes: Boolean) { active?.model?.cast?.answer(yes) }

    /** Der Fernseher uebernimmt: hier schliesst der Player, dort geht es an dieser Stelle mit diesen Spuren weiter. null: hier laeuft nichts mehr. */
    private fun handOver(run: Run): PlayRequest? {
        val player = PlayerActivity.current()?.takeIf { run === active } ?: return null
        if (run.known.isSeries) return null // ihre Folge steht noch nicht fest
        player.closeFromHost()
        // Stelle und Ende gelten dem Titel, dessen Plan geladen ist. Steht der Plan noch aus (naechste Folge, Teil), beginnt der neue, wo er sollte
        val loaded = run.plan?.item?.takeIf { it.id == run.known.id }
        val next = run.next?.takeIf { loaded != null && run.ended }
        val asked = (if (next == null) run.wish else run.onward(next.id)).request
        return PlayRequest(
            next ?: loaded?.let { PlaybackPlanner.withVersion(it, run.source) } ?: run.known, asked.choice, fromStart = !asked.resume,
            startTicks = (if (next == null && loaded != null) run.stoppedAt else asked.startMs)?.times(10_000),
            partsOf = run.parts?.parts?.firstOrNull()?.id ?: run.partsOf, playing = asked.playing, versionName = asked.versionName,
        )
    }

    override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) {
        val run = active ?: return
        active = null
        run.stoppedAt = positionMs
        run.ended = ended
        run.model.cast.dropTakeOver()
        run.job?.cancel()
        run.extras?.cancel()
        run.cast?.cancel()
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

    /** Der Start gelang nicht (auch der naechsten Folge): was nicht geschah und kurz der Grund, wie bei jeder Aktion (Windows `toastNotDone`). */
    private fun showError(context: Context, e: Throwable) = Toast.makeText(context.applicationContext,
        problem(e) ?: ConnectionTrouble.notDone(UiLanguage.text("Die Wiedergabe konnte nicht gestartet werden.", "Playback couldn’t be started."), e),
        Toast.LENGTH_LONG).show()

    /** Was der Plan selbst zu sagen hat ("Diese Serie hat noch keine Folgen."): das genuegt. */
    private fun problem(e: Throwable): String? = (e as? PlaybackProblem)?.message
}

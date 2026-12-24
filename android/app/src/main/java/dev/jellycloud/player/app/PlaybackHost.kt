package dev.jellycloud.player.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import dev.jellycloud.player.R
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.Artwork
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Bitrate
import dev.jellycloud.player.core.DeviceProfile
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.MediaSegment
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
import kotlinx.coroutines.async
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
 * oeffnet sofort mit dem Ladekreis und bittet um den ersten Plan ("start"); diese Huelle plant beim Server (`PlaybackPlanner`), holt daneben naechste
 * Folge und Abschnitte und gibt ihm alles mit `load`. Naechste Folge, andere Spur (HLS), andere Qualitaet und Rueckfall auf Transcode erbittet der
 * Player ebenso, er bleibt dabei offen. Meldungen an den Server, Steuerkanal und Lebenszyklus (Ende nach 20 s im Hintergrund) erledigt der Player selbst.
 * Nach dem Schliessen: sofort die neue Stelle auf den Karten (`AppModel.playbackStopped`), nach den Meldungen ein stilles Nachlesen
 * (`playbackConfirmed`). Zustand nur auf dem Hauptfaden; eine Antwort zaehlt nur fuer die juengste Bitte.
 */
object PlaybackHost : PlayerHost {
    private class Run(
        val app: Context, val model: AppModel, val client: JellyfinClient, val prefs: AppPrefs, val lang: String, val hdr: Boolean,
        var known: BaseItem, var request: PlaybackPlanner.Request,
        /** Film aus mehreren Dateien: der erste Teil, wie ihn die Detailseite nennt (startet dort ein spaeterer, kennt nur der erste die Teile). */
        val partsOf: String?,
    ) {
        var forced = false
        /** Qualitaet aus dem Menue des Players (Mbit/s, 0 = Automatisch): gilt bis zum Ende dieser Wiedergabe, auch fuer folgende Folgen; null: die Einstellung. */
        var quality: Int? = null
        var plan: PlaybackPlanner.Plan? = null
        var next: BaseItem? = null
        /** Alle Teile dieser Wiedergabe (Liste "Teile", der naechste am Ende); null bei einem gewoehnlichen Titel. */
        var parts: MovieParts? = null
        var segments: List<MediaSegment> = emptyList()
        var outputChannels = 2
        var job: Job? = null
        var revision = 0
        val played = linkedSetOf<String>()
        val series = linkedSetOf<String>()
    }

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
            PlaybackPlanner.Request(item.id, request.mediaSourceId, request.audioIndex, request.subtitleIndex, startMs = request.startTicks?.let { it / 10_000 },
                resume = !request.fromStart),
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
        when (kind) {
            "start" -> Unit
            "next" -> {
                val next = run.next ?: return false
                run.known = next
                run.request = PlaybackPlanner.Request(next.id, resume = false)
                run.forced = false
                run.next = null
                run.segments = emptyList()
            }
            "switch" -> run.request = run.request.copy(audioIndex = audioIndex, subtitleIndex = subtitleIndex, startMs = maxOf(0L, positionMs))
            "transcode" -> {
                if (run.forced) return false
                run.forced = true
                // Ein Fehler vor dem ersten Bild meldet die Stelle 0: dann gilt weiter die des Plans
                run.request = run.request.keeping(audioIndex, subtitleIndex, if (positionMs > 0) positionMs else run.request.startMs)
            }
            else -> return false
        }
        run.model.playbackLog.note("bitte", "$kind bei ${positionMs / 1000} s" + if (kind == "switch") ", Ton $audioIndex, Untertitel $subtitleIndex" else "")
        plan(run, full = kind == "start" || kind == "next")
        return true
    }

    /**
     * Film aus mehreren Teilen und Fassungen (Apple-App 112.35/112.37, unter Windows `_playPart` und "version" in src/main/player.js): ein Teil aus der Liste
     * "Teile" beginnt am Anfang, am Ende eines Teils folgt der naechste (der alte steht gleich als gesehen in der Liste, der Server bestaetigt es mit der
     * Meldung); eine andere Fassung spielt an derselben Stelle weiter, Ton und Untertitel waehlt der Plan fuer ihre Datei neu (eigene Spurnummern).
     */
    override fun requestItem(kind: String, id: String, positionMs: Long): Boolean {
        val run = active ?: return false
        val full: Boolean
        when (kind) {
            "part", "nextPart" -> {
                val parts = run.parts ?: return false
                val part = parts.parts.firstOrNull { it.id == id } ?: return false
                if (part.id == run.known.id) return false
                if (kind == "nextPart") run.parts = parts.markPlayed(run.known.id)
                run.known = part
                run.request = PlaybackPlanner.Request(part.id, resume = false, startMs = 0L)
                run.forced = false
                run.next = null
                run.segments = emptyList()
                full = true
            }
            "version" -> {
                val sources = run.plan?.item?.mediaSources.orEmpty()
                if (sources.none { it.id == id } || id == run.request.mediaSourceId) return false
                run.request = run.request.copy(mediaSourceId = id, audioIndex = null, subtitleIndex = null, startMs = maxOf(0L, positionMs))
                run.forced = false
                full = false
            }
            else -> return false
        }
        run.model.playbackLog.note("bitte", "$kind bei ${positionMs / 1000} s" +
            if (kind == "version") "" else ", Teil ${(run.parts?.indexOf(id) ?: -1) + 1} von ${run.parts?.count ?: 0}")
        plan(run, full)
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
        run.quality = mbps
        run.request = run.request.keeping(audioIndex, subtitleIndex, maxOf(0L, positionMs))
        run.model.playbackLog.note("bitte", "quality bei ${positionMs / 1000} s, ${if (mbps > 0) "$mbps Mbit/s" else "Automatisch"}")
        plan(run, full = false)
        return true
    }

    /**
     * Derselbe Eintrag an dieser Stelle mit den Spuren, die im Player gerade laufen: bei Direct Play waehlt man sie in seinem Menue, ohne dass die
     * Huelle davon erfaehrt (FileTracks im Player-Modul), ein neuer Plan (andere Qualitaet, Rueckfall auf Transcode) muss sie behalten. -1 heisst beim
     * Untertitel "aus", beim Ton "unbekannt" (es bleibt der bisherige).
     */
    private fun PlaybackPlanner.Request.keeping(audioIndex: Int, subtitleIndex: Int, startMs: Long?) =
        copy(audioIndex = audioIndex.takeIf { it >= 0 } ?: this.audioIndex, subtitleIndex = subtitleIndex, startMs = startMs)

    /** Plant beim Server (eine neue Bitte bricht die laufende ab) und gibt dem Player den Plan; scheitert es, schliesst er mit der Meldung. */
    private fun plan(run: Run, full: Boolean) {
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
                run.request = run.request.copy(
                    itemId = plan.item.id, mediaSourceId = plan.resolved.mediaSourceId, audioIndex = plan.audio?.index ?: run.request.audioIndex,
                    subtitleIndex = plan.subtitle?.index ?: -1, startMs = plan.startMs,
                )
                run.played += plan.item.id
                plan.item.seriesId?.let { run.series += it }
                val part = run.parts?.indexOf(plan.item.id) ?: -1
                run.model.playbackLog.note("geladen", "${plan.outlook.label}, ${if (plan.hls) "HLS" else "Datei"}, Start bei ${plan.startMs / 1000} s" +
                    (if (run.next != null) ", nächste Folge vorhanden" else "") + (if (part >= 0) ", Teil ${part + 1} von ${run.parts?.count}" else "") +
                    ", ${run.segments.size} Abschnitte")
                player.load(bundle(run, plan))
            }, onFailure = { e ->
                run.model.playbackLog.note("fehler", "${e.javaClass.simpleName}: ${e.message.orEmpty()}")
                if (e is JellyfinError && e.isUnauthorized) run.model.sessionExpired(run.client)
                showError(player, e)
                player.closeFromHost()
            })
        }
    }

    /**
     * Die Teile eines Films aus mehreren Dateien (nur der erste nennt ihre Zahl; startet ein spaeterer von der Detailseite, nennt sie den ersten: partsOf).
     * Gehoert der Eintrag schon zu den bekannten Teilen (Wechsel zwischen ihnen), bleibt die Liste. Ohne Teile, bei einem fremden Eintrag oder einem
     * Fehler null; ohne Hinweis auf Teile keine Anfrage.
     */
    private suspend fun loadParts(run: Run, item: BaseItem): MovieParts? {
        run.parts?.let { if (it.indexOf(item.id) >= 0) return it }
        val owner = when {
            MovieParts.hasParts(item) -> item
            run.partsOf != null -> try {
                run.client.getItem(run.partsOf)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return null
            }
            else -> return null
        }
        return MovieParts.create(owner, run.client.additionalParts(owner.id))?.takeIf { it.indexOf(item.id) >= 0 }
    }

    /** Plan, und beim ersten Plan eines Eintrags daneben naechste Folge, Abschnitte und Teile (ohne sie spielt der Player trotzdem). */
    private suspend fun prepare(run: Run, full: Boolean): PlaybackPlanner.Plan = coroutineScope {
        // "Abspielen" einer Serie: die naechste Folge an ihrer Stelle, sonst die erste der ersten richtigen Staffel. Sie kommt gleich mit ihren
        // Mediendateien (Apple-App 122.2): der Plan fragt nicht noch einmal nach dem Eintrag
        var fresh: BaseItem? = null
        if (run.known.isSeries) {
            val target = SeasonChoice.seriesTarget(run.client, run.known.id, full = true)
            val episode = target.episode ?: throw PlaybackProblem(UiLanguage.text("Diese Serie hat noch keine Folgen.", "This TV show doesn’t have any episodes yet."))
            run.known = episode
            run.request = run.request.copy(itemId = episode.id, mediaSourceId = null, audioIndex = null, subtitleIndex = null, resume = target.resume)
            fresh = episode
        }
        val known = run.known
        val extras = if (full) async {
            val segments = async { runCatching { PlaybackPlanner.segments(run.client, known.id) }.getOrDefault(emptyList()) }
            val next = async { PlaybackPlanner.nextEpisode(run.client, known) }
            val parts = async { loadParts(run, known) }
            Triple(segments.await(), next.await(), parts.await())
        } else null
        val device = device(run.app, run.hdr)
        run.outputChannels = device.outputChannels
        val plan = PlaybackPlanner.plan(
            run.client, run.request, run.prefs, device, run.lang,
            network = { withTimeoutOrNull(8_000) { run.model.homeNetwork.limits(run.client) } },
            forceTranscode = run.forced,
            log = { run.model.playbackLog.note("plan", it) },
            quality = run.quality, known = fresh,
        )
        extras?.await()?.let { (segments, next, parts) ->
            run.segments = segments
            run.next = next
            // Nannte der Eintrag beim Start keine Teile (Karte einer Liste ohne diese Angabe), der vollstaendige des Plans aber schon: jetzt holen
            run.parts = parts ?: if (known.partCount == null && MovieParts.hasParts(plan.item)) loadParts(run, plan.item) else null
        }
        plan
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
        putString("segments", PlaybackRules.segmentsJson(run.segments))
        putString("skip", PlaybackRules.skipJson(run.prefs))
        putString("next", PlaybackRules.nextJson(run.next, run.client.baseUrl, run.prefs.spoilerProtection))
        val delivery = MediaTags.delivery(plan.method, r.url, if (run.outputChannels > 2) 8 else 2)
        putString("tags", PlaybackRules.tagsJson(MediaTags.player(r.source, plan.audio, delivery, run.hdr, null)))
        putString("subtitleStyle", PlaybackRules.subtitleStyleJson(run.prefs))
        // Spuren: bei HLS die Liste des Servers (Wechsel = neuer Plan), sonst die Nummern der Spuren der Datei (der Player waehlt und merkt sie selbst)
        if (r.hls) putString("tracks", PlaybackRules.tracksJson(r.source.streams, plan.audio?.index ?: -1, plan.subtitle?.index ?: -1))
        else if (r.direct) putString("fileTracks", PlaybackRules.fileTracksJson(r.source.streams))
        // Film aus mehreren Teilen und Fassungen (Apple-App 112.35/112.37): Liste "Teile", der Teil fuer das Ende und die Fassungen
        putString("parts", PlaybackRules.partsJson(run.parts, item.id))
        putString("nextPart", PlaybackRules.nextPartId(run.parts, item.id))
        putString("versions", PlaybackRules.versionsJson(item, r.mediaSourceId))
        // Abschnitt "Qualitaet" im Menue "Qualitaet & Bildformat": "Automatisch" und die Stufen bis zur Grenze des Servers (Apple-App 122.1)
        putString("quality", PlaybackRules.qualityJson(plan.qualityMbps, run.prefs.maxBitrateMbps, plan.bitrate.serverLimit, plan.allowTranscode))
        // Scheitert der Decoder, darf der Player einmal um Transcode bitten (bleibt dabei offen)
        putBoolean("canTranscode", !plan.forced && plan.allowTranscode)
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

    private fun showError(context: Context, e: Throwable) {
        val text = when (e) {
            is PlaybackProblem -> e.message
            is JellyfinError -> e.message
            else -> null
        } ?: UiLanguage.text("Wiedergabe fehlgeschlagen. Prüfe die Verbindung zum Server.", "Playback failed. Check the connection to the server.")
        Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
    }
}

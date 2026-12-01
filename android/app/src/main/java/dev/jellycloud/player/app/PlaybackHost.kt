package dev.jellycloud.player.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.DeviceProfile
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.MediaSegment
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.PlaybackPlanner
import dev.jellycloud.player.core.PlaybackProblem
import dev.jellycloud.player.core.PlaybackRules
import dev.jellycloud.player.core.SeasonChoice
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Wiedergabe ueber den gemeinsamen Player (android/player; Vorlage: play() in mobile/host-capacitor.js, PlayerModel der Apple-App). Der Player
 * oeffnet sofort mit dem Ladekreis und bittet um den ersten Plan ("start"); diese Huelle plant beim Server (`PlaybackPlanner`), holt daneben naechste
 * Folge und Abschnitte und gibt ihm alles mit `load`. Naechste Folge, andere Spur (HLS) und Rueckfall auf Transcode erbittet der Player ebenso, er
 * bleibt dabei offen. Meldungen an den Server, Steuerkanal und Lebenszyklus (Ende nach 20 s im Hintergrund) erledigt der Player selbst.
 * Nach dem Schliessen: sofort die neue Stelle auf den Karten (`AppModel.playbackStopped`), nach den Meldungen ein stilles Nachlesen
 * (`playbackConfirmed`). Zustand nur auf dem Hauptfaden; eine Antwort zaehlt nur fuer die juengste Bitte.
 */
object PlaybackHost : PlayerHost {
    private class Run(
        val app: Context, val model: AppModel, val client: JellyfinClient, val prefs: AppPrefs, val lang: String, val hdr: Boolean,
        var known: BaseItem, var request: PlaybackPlanner.Request,
    ) {
        var forced = false
        var plan: PlaybackPlanner.Plan? = null
        var next: BaseItem? = null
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

    /** Laeuft gerade eine Wiedergabe (Player offen oder beim Oeffnen)? */
    val isActive: Boolean get() = active != null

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
                // Texte des Players in der Sprache der Oberflaeche (Deutsch); die Sprache des Geraets gilt nur fuer die Wahl der Spuren
                putString("lang", "de")
                putString("accent", PlaybackRules.accentOnDark(prefs.accentHex))
                putString("videoFormat", PlaybackRules.videoFormat(prefs.videoFormat))
                putFloat("autoFillTolerance", PlaybackRules.AUTO_FILL_TOLERANCE)
                putLong("startMs", request.startTicks?.let { it / 10_000 } ?: if (request.fromStart) 0L else (item.userData?.playbackPositionTicks ?: 0L) / 10_000)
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
                if (positionMs > 0) run.request = run.request.copy(startMs = positionMs)
            }
            else -> return false
        }
        run.model.playbackLog.note("bitte", "$kind bei ${positionMs / 1000} s" + if (kind == "switch") ", Ton $audioIndex, Untertitel $subtitleIndex" else "")
        run.job?.cancel()
        val revision = ++run.revision
        val full = kind == "start" || kind == "next"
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
                run.model.playbackLog.note("geladen", "${plan.outlook.label}, ${if (plan.hls) "HLS" else "Datei"}, Start bei ${plan.startMs / 1000} s" +
                    (if (run.next != null) ", nächste Folge vorhanden" else "") + ", ${run.segments.size} Abschnitte")
                player.load(bundle(run, plan))
            }, onFailure = { e ->
                run.model.playbackLog.note("fehler", "${e.javaClass.simpleName}: ${e.message.orEmpty()}")
                if (e is JellyfinError && e.isUnauthorized) run.model.sessionExpired(run.client)
                showError(player, e)
                player.closeFromHost()
            })
        }
        return true
    }

    /** Plan, und beim ersten Plan eines Eintrags daneben naechste Folge und Abschnitte (ohne sie spielt der Player trotzdem). */
    private suspend fun prepare(run: Run, full: Boolean): PlaybackPlanner.Plan = coroutineScope {
        // "Abspielen" einer Serie: die naechste Folge an ihrer Stelle, sonst die erste der ersten richtigen Staffel
        if (run.known.isSeries) {
            val target = SeasonChoice.seriesTarget(run.client, run.known.id)
            val episode = target.episode ?: throw PlaybackProblem("Diese Serie hat noch keine Folgen.")
            run.known = episode
            run.request = run.request.copy(itemId = episode.id, mediaSourceId = null, audioIndex = null, subtitleIndex = null, resume = target.resume)
        }
        val known = run.known
        val extras = if (full) async {
            val segments = async { runCatching { PlaybackPlanner.segments(run.client, known.id) }.getOrDefault(emptyList()) }
            val next = async { PlaybackPlanner.nextEpisode(run.client, known) }
            segments.await() to next.await()
        } else null
        val device = device(run.app, run.hdr)
        run.outputChannels = device.outputChannels
        val plan = PlaybackPlanner.plan(
            run.client, run.request, run.prefs, device, run.lang,
            network = { withTimeoutOrNull(8_000) { run.model.homeNetwork.limits(run.client) } },
            measure = { run.model.bandwidth.measure(quick = true) },
            forceTranscode = run.forced,
            log = { run.model.playbackLog.note("plan", it) },
        )
        extras?.await()?.let { (segments, next) -> run.segments = segments; run.next = next }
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
        putString("url", r.url)
        putString("method", plan.method)
        putBoolean("hls", r.hls)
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
        if (r.hls) putString("tracks", PlaybackRules.tracksJson(r.source.streams, plan.audio?.index ?: -1, plan.subtitle?.index ?: -1))
        // Scheitert der Decoder, darf der Player einmal um Transcode bitten (bleibt dabei offen)
        putBoolean("canTranscode", !plan.forced && plan.allowTranscode)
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
        } ?: "Wiedergabe fehlgeschlagen. Prüfe die Verbindung zum Server."
        Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
    }
}

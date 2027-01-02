package dev.jellycloud.player.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.Cast
import com.google.android.gms.cast.CastStatusCodes
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastReasonCodes
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.MediaIntentReceiver
import com.google.android.gms.cast.framework.media.NotificationOptions
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import dev.jellycloud.player.R
import dev.jellycloud.player.core.CastRules
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.design.isTelevision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.json.JSONObject
import kotlin.coroutines.resume
import com.google.android.gms.cast.CastDevice as GoogleDevice

// Google Cast unter Android: die einzige Datei mit Klassen der Google-Bibliothek (Plan-Chromecast.md, C2). Geraete findet MediaRouter, verbunden wird
// durch die Wahl der Route, danach meldet der SessionManager jede Aenderung. Mitteilung, Sperrbildschirm und Wiederverbinden macht die Bibliothek selbst.
// Alles laeuft auf dem Hauptthread, das verlangt sie. Sobald ihr CastContext offen ist, sammelt sie eigene Nutzungsdaten: geoeffnet wird er deshalb erst mit
// der Geraeteliste oder fuer eine laufende Uebertragung (`CastHub`), nie beim Start.

private const val NAMESPACE = "urn:x-cast:com.connectsdk"
private const val KEY_RECEIVER = "castReceiver"
/** MediaRouter beendet eine aktive Suche nach 30 s, solange man sie nicht erneuert. */
private const val RESCAN_MS = 25_000L
/** So lange versucht `connect` es nach einem Netzfehler erneut (ein Fernseher, der gerade erst angeht). */
private const val RETRY_MS = 15_000L

private fun prefs(context: Context) = context.getSharedPreferences("jellycloud", Context.MODE_PRIVATE)

class GoogleCast private constructor(private val app: Application, private val context: CastContext) : CastDevices {
    private val scope = MainScope()
    private val router = MediaRouter.getInstance(app)
    private val sessions = context.sessionManager

    private val _devices = MutableStateFlow(emptyList<CastDevice>())
    override val devices = _devices.asStateFlow()
    private val _link = MutableStateFlow<CastLink>(CastLink.Off())
    override val link = _link.asStateFlow()
    private val _media = MutableStateFlow<JsonObject?>(null)
    override val media = _media.asStateFlow()
    private val _volume = MutableStateFlow<CastVolume?>(null)
    override val volume = _volume.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
    override val messages = _messages.asSharedFlow()

    // ---------- Suche ----------

    private var searching = false
    private var scan: Job? = null
    private val routes = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = readRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = readRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = readRoutes()
        override fun onRouteVolumeChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = readVolume()
    }

    override fun useReceiver(appId: String) {
        if (appId == context.castOptions.receiverApplicationId) return
        // Gemerkt fuer den naechsten Start: kaeme die Kennung erst nach dem Anmelden, beendete der Wechsel eine eben wieder aufgenommene Verbindung
        prefs(app).edit().putString(KEY_RECEIVER, appId).apply()
        context.setReceiverApplicationId(appId)
        scan?.let { stopScan(); updateScan() }
    }

    override fun search(active: Boolean) {
        searching = active
        stopScan()
        updateScan()
    }

    /** Gesucht wird nur bei offener Geraeteliste und waehrend des Verbindens (C8). */
    private fun updateScan() {
        if (!searching && wanted == null) return stopScan()
        if (scan != null) return
        scan = scope.launch {
            while (true) {
                router.addCallback(context.mergedSelector ?: MediaRouteSelector.EMPTY, routes, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
                readRoutes()
                delay(RESCAN_MS)
            }
        }
    }

    private fun stopScan() {
        scan?.cancel()
        scan = null
        router.removeCallback(routes)
    }

    /** Die Geraete mit Bild, auf denen der Empfaenger laeuft; keine Lautsprecher, keine Mitglieder einer Gruppe, keine Sitzung statt eines Geraets. */
    private fun castRoutes(): List<Pair<MediaRouter.RouteInfo, GoogleDevice>> {
        val selector = context.mergedSelector ?: return emptyList()
        return router.routes.mapNotNull { route ->
            // Zuerst das Geraet: dabei bekommen die Angaben der Route den Lader, mit dem sie sich lesen lassen
            val device = GoogleDevice.getFromBundle(route.extras)
            device?.takeIf { rejected(route, selector, it) == null }?.let { route to it }
        }
    }

    /** Woran eine Route fuer die Liste ausscheidet; null: sie steht fuer ein Geraet. */
    private fun rejected(route: MediaRouter.RouteInfo, selector: MediaRouteSelector, device: GoogleDevice?): String? = when {
        route.isDefaultOrBluetooth -> "am Handy selbst"
        !route.isEnabled -> "abgeschaltet"
        route.playbackType != MediaRouter.RouteInfo.PLAYBACK_TYPE_REMOTE -> "nicht entfernt"
        !route.matchesSelector(selector) -> "ohne den Empfaenger"
        route.description == "Google Cast Multizone Member" -> "Mitglied einer Gruppe"
        device == null -> "kein Cast-Geraet"
        isSessionRoute(route.extras) -> "laufende Sitzung"
        !device.hasCapability(GoogleDevice.CAPABILITY_VIDEO_OUT) -> "ohne Bild"
        else -> null
    }

    override fun report(): String {
        val selector = context.mergedSelector ?: return "die Bibliothek nennt keine Auswahl"
        val routes = router.routes.filterNot { it.isDefaultOrBluetooth }
        val why = routes.groupingBy { rejected(it, selector, GoogleDevice.getFromBundle(it.extras)) ?: "in der Liste" }.eachCount()
        return "Empfaenger ${context.castOptions.receiverApplicationId}, ${routes.size} Wege" + why.entries.joinToString("") { (reason, count) -> ", $count $reason" }
    }

    private fun readRoutes() {
        _devices.value = castRoutes().map { (route, device) -> CastDevice(device.deviceId, route.name, route.description?.takeIf { it.isNotBlank() }) }
    }

    // ---------- Verbinden ----------

    private class Wanted(val device: CastDevice, val until: Long)
    /** Das gewaehlte Geraet, bis die Verbindung steht oder nicht zustande kam. */
    private var wanted: Wanted? = null
    private var attempt: Job? = null
    private var starting = false
    /** Das Ende kam von hier (`disconnect`). */
    private var leaving = false

    override fun connect(device: CastDevice) {
        val w = Wanted(device, SystemClock.elapsedRealtime() + RETRY_MS)
        wanted = w
        leaving = false
        _link.value = CastLink.Connecting(device)
        updateScan()
        attempt(w, 0)
    }

    /** Die Route gilt nur im Augenblick: ein Geraet, das kurz fehlte, hat danach eine neue, deshalb wird sie erst jetzt geholt. */
    private fun attempt(w: Wanted, after: Long) {
        attempt?.cancel()
        starting = false
        attempt = scope.launch {
            delay(after)
            while (true) {
                val route = castRoutes().firstOrNull { it.second.deviceId == w.device.id }?.first
                if (route != null) {
                    // Nach einem gescheiterten Versuch ist sie noch gewaehlt, eine zweite Wahl taete nichts
                    if (route.isSelected) router.unselect(MediaRouter.UNSELECT_REASON_DISCONNECTED)
                    route.select()
                    break
                }
                if (SystemClock.elapsedRealtime() >= w.until) return@launch failed(CastEnd.FAILED)
                delay(500)
            }
            // Nahm die Bibliothek die Wahl nicht an, meldet sich keine Sitzung
            delay(RETRY_MS)
            if (wanted === w && !starting) failed(CastEnd.FAILED)
        }
    }

    private fun failed(why: CastEnd) {
        settle()
        _link.value = CastLink.Off(why)
    }

    /** Das Verbinden ist vorbei, so oder so. */
    private fun settle() {
        attempt?.cancel()
        wanted = null
        updateScan()
    }

    override fun disconnect(stop: Boolean) {
        leaving = _link.value is CastLink.On || _link.value is CastLink.Lost
        settle()
        sessions.endCurrentSession(stop)
        // Steht die Verbindung, sagt die Bibliothek gleich, dass sie zu Ende ist
        if (!leaving) _link.value = CastLink.Off(CastEnd.USER)
    }

    private val listener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) { starting = true }

        override fun onSessionStarted(session: CastSession, sessionId: String) = connected(session, sessionId)

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            val w = wanted ?: return
            // Abgebrochen meldet sich oft der Versuch davor, wenn jemand gleich noch einmal waehlt
            val again = error == CastStatusCodes.NETWORK_ERROR || error == CastStatusCodes.TIMEOUT || error == CastStatusCodes.CANCELED
            if (again && SystemClock.elapsedRealtime() < w.until) return attempt(w, after = 1_000)
            failed(when (error) {
                CastStatusCodes.NOT_ALLOWED -> CastEnd.REFUSED
                CastStatusCodes.APPLICATION_NOT_FOUND, CastStatusCodes.APPLICATION_NOT_RUNNING -> CastEnd.LAUNCH
                else -> CastEnd.FAILED
            })
        }

        override fun onSessionEnding(session: CastSession) {}

        override fun onSessionEnded(session: CastSession, error: Int) = ended(if (leaving) CastEnd.USER else endOf(error))

        // Nach dem Start der App sucht die Bibliothek die letzte Verbindung selbst; bis sie steht, bleibt alles wie ohne
        override fun onSessionResuming(session: CastSession, sessionId: String) {}

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = connected(session, session.sessionId.orEmpty())

        override fun onSessionResumeFailed(session: CastSession, error: Int) = ended(endOf(error))

        override fun onSessionSuspended(session: CastSession, reason: Int) {
            unbind()
            if (wanted == null) _link.value = CastLink.Lost(deviceOf(session))
        }
    }

    /** Erst der Grund, dann ist auch der Stand fort: sonst saehe der Ablauf den Titel enden, bevor er weiss, warum. */
    private fun ended(why: CastEnd) {
        unbind()
        leaving = false
        // Ein anderes Geraet ist schon gewaehlt (die Bibliothek nahm gerade noch eine alte Verbindung wieder auf)
        if (wanted == null) _link.value = CastLink.Off(why)
        _media.value = null
        _volume.value = null
    }

    private fun connected(session: CastSession, id: String) {
        val device = deviceOf(session)
        if (wanted != null && wanted?.device?.id != device.id) return
        settle()
        bind(session)
        _link.value = CastLink.On(device, id)
    }

    private fun deviceOf(session: CastSession): CastDevice {
        val device = session.castDevice
        return CastDevice(device?.deviceId.orEmpty(), device?.friendlyName.orEmpty(), device?.modelName)
    }

    /** Warum das Geraet die Verbindung beendet hat (`CastReasonCodes`). */
    private fun endOf(error: Int): CastEnd = when (context.getCastReasonCodeForCastStatusCode(error)) {
        CastReasonCodes.CASTING_STOPPED, CastReasonCodes.CAST_CANCELLED, CastReasonCodes.CASTING_ROUTE_CHANGED -> CastEnd.USER
        CastReasonCodes.RECEIVER_APP_NOT_RUNNING -> CastEnd.TAKEN
        else -> if (error == CastStatusCodes.SUCCESS) CastEnd.USER else CastEnd.LOST
    }

    // ---------- Stand und Befehle ----------

    private var bound: CastSession? = null
    private var player: RemoteMediaClient? = null
    private val volumeListener = object : Cast.Listener() { override fun onVolumeChanged() = readVolume() }
    private val mediaListener = object : RemoteMediaClient.Callback() { override fun onStatusUpdated() = readMedia() }

    private fun bind(session: CastSession) {
        unbind()
        bound = session
        session.addCastListener(volumeListener)
        runCatching { session.setMessageReceivedCallbacks(NAMESPACE) { _, _, message -> _messages.tryEmit(message) } }
        player = session.remoteMediaClient?.also { it.registerCallback(mediaListener) }
        readVolume()
        readMedia()
    }

    private fun unbind() {
        bound?.let {
            it.removeCastListener(volumeListener)
            // Ohne Verbindung wirft die Bibliothek; dann gibt es auch nichts abzumelden
            runCatching { it.removeMessageReceivedCallbacks(NAMESPACE) }
        }
        player?.unregisterCallback(mediaListener)
        bound = null
        player = null
    }

    private fun readMedia() {
        val p = player ?: return
        _media.value = p.mediaStatus?.toJson()?.let { castMediaOf(it, p.approximateStreamPosition) }
    }

    private fun readVolume() {
        val session = bound ?: return
        val route = router.selectedRoute
        val fixed = route.volumeHandling == MediaRouter.RouteInfo.PLAYBACK_VOLUME_FIXED
        val step = if (route.volumeMax > 0) 1.0 / route.volumeMax else VOLUME_STEP
        runCatching { CastVolume(session.volume, session.isMute, fixed, step.coerceAtMost(VOLUME_STEP)) }.onSuccess { _volume.value = it }
    }

    override suspend fun send(message: String): Boolean {
        val pending = bound?.let { runCatching { it.sendMessage(NAMESPACE, message) }.getOrNull() } ?: return false
        return suspendCancellableCoroutine { c -> pending.setResultCallback { c.resume(it.isSuccess) } }
    }

    override suspend fun refresh() {
        val pending = player?.requestStatus() ?: return
        suspendCancellableCoroutine { c -> pending.setResultCallback { c.resume(Unit) } }
        readMedia()
    }

    override fun play() { player?.play() }
    override fun pause() { player?.pause() }
    override fun seek(ms: Long) { player?.seek(MediaSeekOptions.Builder().setPosition(ms).build()) }
    override fun setTracks(ids: List<Int>) { player?.setActiveMediaTracks(ids.map { it.toLong() }.toLongArray()) }
    override fun setVolume(level: Double) { runCatching { bound?.volume = level } }
    override fun setMuted(muted: Boolean) { runCatching { bound?.isMute = muted } }

    init {
        sessions.addSessionManagerListener(listener, CastSession::class.java)
        // Schon verbunden, bevor hier jemand zuhoerte (die Bibliothek nimmt die letzte Verbindung von sich aus wieder auf)
        sessions.currentCastSession?.takeIf { it.isConnected }?.let { connected(it, it.sessionId.orEmpty()) }
    }

    companion object {
        private const val VOLUME_STEP = 0.05
        private var instance: GoogleCast? = null

        /**
         * Gibt es Google Cast hier: nicht auf dem Fernseher und nicht ohne (oder mit zu alten) Google-Diensten. Fragt nur nach ihnen und oeffnet nichts; das
         * Symbol steht also schon da, bevor die App Google das erste Mal braucht.
         */
        fun isHere(app: Application): Boolean =
            !isTelevision(app) && runCatching { GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app) == ConnectionResult.SUCCESS }.getOrDefault(false)

        /** Das eine Google Cast der App (die Bibliothek ist es je Prozess auch); null, wenn es sich nicht oeffnen laesst. */
        suspend fun open(app: Application): CastDevices? {
            instance?.let { return it }
            val context = try {
                suspendCancellableCoroutine<CastContext?> { c ->
                    CastContext.getSharedInstance(app, Dispatchers.IO.asExecutor()).addOnCompleteListener { c.resume(if (it.isSuccessful) it.result else null) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return null
            return instance ?: GoogleCast(app, context).also { instance = it }
        }
    }
}

/**
 * Steht die Route fuer eine laufende Sitzung statt fuer ein Geraet: dann nennt sie deren Nummer. Es zaehlt der Wert; eine Angabe ohne Wert nimmt kein
 * Geraet aus der Liste.
 */
internal fun isSessionRoute(extras: Bundle?) = extras?.getString("com.google.android.gms.cast.EXTRA_SESSION_ID") != null

/**
 * Der Medienstand der Bibliothek in der Form, die `CastRules.mediaOf` liest. Er gilt fuer den Augenblick, in dem er kam; positionMs ist die Stelle jetzt.
 */
internal fun castMediaOf(status: JSONObject, positionMs: Long): JsonObject =
    JellyJson.parseToJsonElement(status.put("currentTime", positionMs / 1000.0).toString()).jsonObject

/** Liest die Bibliothek beim Start aus dem Manifest: Empfaenger, Mitteilung und Sperrbildschirm. */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions {
        val notification = NotificationOptions.Builder()
            .setActions(listOf(MediaIntentReceiver.ACTION_REWIND, MediaIntentReceiver.ACTION_TOGGLE_PLAYBACK, MediaIntentReceiver.ACTION_FORWARD,
                MediaIntentReceiver.ACTION_STOP_CASTING), intArrayOf(0, 1, 2))
            .setSkipStepMs(NotificationOptions.SKIP_STEP_TEN_SECONDS_IN_MS)
            .setSmallIconDrawableResId(R.drawable.ic_stat_notify)
            .setTargetActivityClassName(CastNotificationActivity::class.java.name)
            .build()
        return CastOptions.Builder()
            .setReceiverApplicationId(prefs(context).getString(KEY_RECEIVER, null) ?: CastRules.RECEIVER)
            .setCastMediaOptions(CastMediaOptions.Builder().setNotificationOptions(notification).build())
            .build()
    }

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/**
 * Ein Tipp auf die Mitteilung der Uebertragung. Die Bibliothek leert die Aufgabe, in die sie startet; deshalb diese unsichtbare Zwischenstation in einer
 * eigenen, die die App nach vorn holt, wie sie war, und die Karte aufklappt (wie `QuickActionActivity`).
 */
class CastNotificationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CastHub.cardWanted.value = true
        bringAppToFront()
        finish()
    }
}

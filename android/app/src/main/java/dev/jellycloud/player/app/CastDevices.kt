package dev.jellycloud.player.app

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

// Der Weg zu einem Google-Cast-Geraet ohne Google-Klassen (Plan-Chromecast.md, Abschnitt 7): `CastHub` kennt nur diese Schnittstelle, Tests geben einen
// nachgebauten Fernseher (`AppModel.castDevices`), die App `GoogleCast`. Es gibt immer nur eine Verbindung.

/** detail: Modell oder was dort gerade laeuft, in den Worten des Systems. */
data class CastDevice(val id: String, val name: String, val detail: String? = null)

sealed interface CastLink {
    /** end: warum die letzte Verbindung endete oder nicht zustande kam. */
    data class Off(val end: CastEnd? = null) : CastLink
    data class Connecting(val device: CastDevice) : CastLink
    data class On(val device: CastDevice, val sessionId: String) : CastLink
    /** Das Netz ist weg; die Bibliothek baut die Verbindung selbst wieder auf. */
    data class Lost(val device: CastDevice) : CastLink
}

/**
 * USER: hier beendet, auch in der Mitteilung des Systems. FAILED: es antwortet nicht. REFUSED: am Fernseher abgelehnt. LAUNCH: der Empfaenger startet nicht.
 * TAKEN: er laeuft dort nicht mehr (beendet oder von einer anderen App abgeloest). LOST: nach einer Unterbrechung nicht wiedergekommen.
 */
enum class CastEnd { USER, FAILED, REFUSED, LAUNCH, TAKEN, LOST }

/** level 0 bis 1; fixed: das Geraet laesst sich nur mit seiner Fernbedienung regeln. */
data class CastVolume(val level: Double, val muted: Boolean, val fixed: Boolean, val step: Double)

/** Nur vom Hauptthread benutzen. */
interface CastDevices {
    val devices: StateFlow<List<CastDevice>>
    val link: StateFlow<CastLink>
    /** Der Medienstand, wie ihn `CastRules.mediaOf` liest; null: dort spielt nichts. Enthaelt das Zugangs-Token: nie protokollieren. */
    val media: StateFlow<JsonObject?>
    val volume: StateFlow<CastVolume?>
    /** Nachrichten des Empfaengers im Namensraum `urn:x-cast:com.connectsdk`. */
    val messages: SharedFlow<String>

    /** Kennung des Empfaengers (C1). Ein Wechsel beendet eine laufende Verbindung, also vor dem Verbinden setzen. */
    fun useReceiver(appId: String)
    /** Noch einmal true sucht von vorn. */
    fun search(active: Boolean)
    /** Fuer das Verbindungsprotokoll, wenn die Suche nichts fand: woran die Wege ausschieden, ohne Namen und Kennungen. */
    fun report(): String
    /** Nur ohne Verbindung (`Off`); danach ist `link` sofort `Connecting`. */
    fun connect(device: CastDevice)
    /** stop: auch die App auf dem Fernseher beenden; sonst laeuft er weiter. Bricht auch ein Verbinden ab. */
    fun disconnect(stop: Boolean)
    /** Schickt dem Empfaenger eine Nachricht; false, wenn sie nicht ankam. Sie enthaelt das Zugangs-Token: nie protokollieren. */
    suspend fun send(message: String): Boolean
    /** Fragt das Geraet nach seinem Stand; danach ist `media` neu. */
    suspend fun refresh()
    fun play()
    fun pause()
    fun seek(ms: Long)
    /** Nur diese Spuren (trackId) sind danach zu sehen; ohne eine Nachricht an den Empfaenger, der sich dabei auf dieses Konto umstellte. */
    fun setTracks(ids: List<Int>)
    fun setVolume(level: Double)
    fun setMuted(muted: Boolean)
}

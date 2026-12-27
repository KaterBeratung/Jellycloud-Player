package dev.jellycloud.player.app

import android.content.Context
import dev.jellycloud.player.R
import dev.jellycloud.player.core.Handoff

enum class CastPhase { OFF, CONNECTING, READY, LOADING, PLAYING, PAUSED, BUFFERING, LOST }

/**
 * Der Stand der Uebertragung fuer die Oberflaeche (Plan-Chromecast.md, Abschnitt 5; dieselben Felder wie `gcast:state` der Windows-App). Echtheit des Geraets
 * und die Zustimmung am Fernseher prueft hier die Google-Bibliothek, danach fragt die App nicht.
 */
data class CastState(
    /** Google Cast gibt es hier: nicht ohne Google-Dienste und nicht auf dem Fernseher. Ohne das zeigt die App nichts davon. */
    val available: Boolean = false,
    val phase: CastPhase = CastPhase.OFF,
    val device: CastDevice? = null,
    /** Diese App hat gestartet, was laeuft; sonst gibt es nur "Trennen" und kein "Hier fortsetzen". */
    val mine: Boolean = true,
    /** Was laeuft, in der Form der Sitzungen anderer Geraete: Bild, Titel und Stelle kommen aus denselben Bausteinen wie "Läuft auf …". */
    val session: Handoff.Session? = null,
    val canSeek: Boolean = true,
    val hasNext: Boolean = false,
    val tracks: Tracks? = null,
    val volume: CastVolume? = null,
    val searching: Boolean = false,
    /** Eine Weile gesucht und nichts gefunden: Zeit fuer den Hinweis, woran es liegen kann. */
    val nothingFound: Boolean = false,
    val noNetwork: Boolean = false,
    val devices: List<CastDevice> = emptyList(),
    val ask: Ask? = null,
    val error: Error? = null,
) {
    data class Track(val index: Int, val label: String)
    /** subtitleIndex -1: aus. busy: ein Wechsel ist unterwegs, ein zweiter zaehlt solange nicht. */
    data class Tracks(val audio: List<Track>, val subtitles: List<Track>, val audioIndex: Int?, val subtitleIndex: Int, val busy: Boolean = false)
    /** PLAIN: der Fernseher erreicht den Server nur unverschluesselt. REPLACE: dort laeuft schon etwas (title), stattdessen soll next laufen. */
    enum class AskKind { PLAIN, REPLACE }
    data class Ask(val seq: Int, val kind: AskKind, val device: String, val title: String? = null, val next: String? = null)
    /** SERVER: der Fernseher erreicht ihn nicht. LOAD: dieses Geraet bekam den Titel nicht von ihm. */
    enum class ErrorCode { UNREACHABLE, REFUSED, LAUNCH, LOST, TAKEN, SERVER, MEDIA, LOAD }
    /** title: der Titel, der deshalb nicht laeuft. Er laesst sich noch einmal versuchen oder hier abspielen (`CastHub.retry`, `failedHere`). */
    data class Error(val seq: Int, val code: ErrorCode, val device: String, val title: String? = null) {
        fun text(context: Context): String = when (code) {
            ErrorCode.UNREACHABLE -> context.getString(R.string.casting_unreachable, device)
            ErrorCode.REFUSED -> context.getString(R.string.casting_refused, device)
            ErrorCode.LAUNCH -> context.getString(R.string.casting_launch_failed, device)
            ErrorCode.LOST -> context.getString(R.string.casting_lost, device)
            ErrorCode.TAKEN -> context.getString(R.string.casting_taken, device)
            ErrorCode.SERVER -> context.getString(R.string.casting_server_failed, device)
            ErrorCode.MEDIA -> context.getString(R.string.casting_media_failed, device, title.orEmpty())
            ErrorCode.LOAD -> context.getString(R.string.casting_load_failed)
        }
    }

    /** Die Verbindung steht (auch waehrend das Netz kurz weg ist): Symbol gefuellt, Kapsel da. */
    val connected: Boolean get() = phase != CastPhase.OFF && phase != CastPhase.CONNECTING
    /** Laesst sich seine Lautstaerke gerade von hier regeln? */
    val louder: Boolean get() = connected && phase != CastPhase.LOST && volume?.fixed == false
    /** Auf dem Fernseher laeuft ein Titel oder wird geladen. */
    val playing: Boolean get() = connected && phase != CastPhase.READY && session?.nowPlaying != null
    /** Nimmt der Fernseher gerade Befehle an? Beim Laden und ohne Verbindung nicht. */
    val listens: Boolean get() = phase == CastPhase.PLAYING || phase == CastPhase.PAUSED || phase == CastPhase.BUFFERING
    /** Laesst sich von hier beenden, was dort laeuft? Von einer fremden Wiedergabe und solange die Verbindung weg ist, trennt sich die App nur. */
    val endable: Boolean get() = mine && phase != CastPhase.LOST

    /** Beschriftung des Symbols, in der App und im Player. */
    fun label(context: Context): String = when (phase) {
        CastPhase.OFF -> context.getString(R.string.casting_symbol)
        CastPhase.CONNECTING -> context.getString(R.string.casting_symbol_connecting, device?.name.orEmpty())
        else -> context.getString(R.string.casting_symbol_connected, device?.name.orEmpty())
    }
}

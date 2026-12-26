package dev.jellycloud.player.core

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Das Ende einer Wiedergabe, das der Server nicht angenommen hat. Sonst bleibt dort die letzte Stelle aus dem Film stehen, eine zu Ende gesehene Folge gilt
 * als offen. Den ersten Versuch macht der Player selbst.
 *   - Es kam nicht an (Neustart, Funkloch): nach 3, 10, 30 und 60 s noch einmal, hoechstens zwei Minuten lang.
 *   - Der Server lehnt die Anmeldung ab (401; der Film lief trotzdem weiter): es wartet auf die naechste Verbindung desselben Kontos (neu angemeldet,
 *     zurueck im Profil, andere Adresse) und geht dann gleich hinaus, damit "Fortsetzen" schon dort beginnt.
 * Nach zehn Minuten verfaellt es: beim Server gewinnt die letzte Meldung, auch ueber eine neuere von einem anderen Geraet. Je Konto und Titel zaehlt nur das
 * juengste Ende, und es verfaellt, sobald er dort wieder laeuft oder jemand ihn, seine Staffel oder seine Serie als gesehen oder nicht gesehen setzt: es
 * ueberschriebe den neuen Stand. Nur auf dem Hauptfaden.
 */
object StopReports {
    private val PAUSES = listOf(3_000L, 10_000L, 30_000L, 60_000L)
    private const val RETRY_FOR_MS = 120_000L
    private const val KEEP_FOR_MS = 600_000L

    /** marks: was als gesehen gesetzt werden kann und diesen Titel mit setzt. */
    private class Report(val userId: String?, val itemId: String, val marks: Set<String>) {
        var job: Job? = null
    }

    private val scope = MainScope()
    private val open = mutableListOf<Report>()

    /**
     * Das Ende (`body`) geht gerade ueber `client` hinaus; die Antwort gehoert in den Empfaenger (0: keine). Kam es nicht an, folgt es ueber die Verbindung,
     * die das Konto dann hat (`clients`: die des aktiven Profils), nach dem Gelingen `arrived`.
     */
    fun ended(
        itemId: String, marks: Set<String>, body: String, client: JellyfinClient, clients: StateFlow<JellyfinClient?>, arrived: () -> Unit,
    ): (status: Int) -> Unit {
        started(client.userId, itemId)
        val since = SystemClock.elapsedRealtime()
        val report = Report(client.userId, itemId, marks).also { open += it }
        return { status ->
            if (report in open) {
                val answer = JellyfinError("", status)
                if (status > 0 && !answer.isUnauthorized && !ConnectionTrouble.isConnectionError(answer)) open -= report
                else report.job = scope.launch {
                    val done = withTimeoutOrNull(KEEP_FOR_MS) { deliver(body, since, client, clients, answer.isUnauthorized) } == true
                    open -= report
                    if (done) arrived()
                }
            }
        }
    }

    /** true: angekommen; false: der Server lehnt es ab, blieb zu lange weg, oder es ist zu alt. */
    private suspend fun deliver(body: String, since: Long, client: JellyfinClient, clients: StateFlow<JellyfinClient?>, unauthorized: Boolean): Boolean {
        var used = client
        var rejected = unauthorized
        while (true) {
            // Der Versuch des Players zaehlt mit; nach dem Warten auf eine Verbindung beginnt es von vorn
            val before = if (rejected) 0 else 1
            if (rejected) used = clients.filterNotNull().first { it !== used && it.userId == client.userId }
            try {
                return withTimeoutOrNull(RETRY_FOR_MS) {
                    if (before > 0) delay(PAUSES.first())
                    PlaybackPlanner.retrying({ tries, e -> PAUSES.getOrElse(tries + before) { PAUSES.last() }.takeIf { ConnectionTrouble.isConnectionError(e) } }) {
                        // Die Uhr der Fristen steht, waehrend das Geraet schlaeft
                        if (SystemClock.elapsedRealtime() - since > KEEP_FOR_MS) return@retrying false
                        used = clients.value?.takeIf { it.userId == client.userId } ?: used
                        used.reportStopped(body)
                        true
                    }
                } == true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if ((e as? JellyfinError)?.isUnauthorized != true) return false
                rejected = true
            }
        }
    }

    /** Der Titel laeuft bei diesem Konto wieder. */
    fun started(userId: String?, itemId: String) = drop { it.userId == userId && it.itemId == itemId }

    /** "Gesehen" oder "Nicht gesehen" steht beim Server: am Titel, an seiner Staffel oder Serie. */
    fun marked(userId: String?, id: String) = drop { it.userId == userId && id in it.marks }

    private fun drop(which: (Report) -> Boolean) {
        val gone = open.filter(which)
        open -= gone.toSet()
        gone.forEach { it.job?.cancel() }
    }
}

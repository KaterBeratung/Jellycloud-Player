package dev.jellycloud.player.app

import dev.jellycloud.player.core.Handoff
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.UiLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Stand der letzten Abfrage der Sitzungen und die Fernbedienung (Vorlage: AppModel+Handoff.swift der Apple-App, sessions-feed.js der Windows-App,
 * Regeln 13 bis 18): eine Abfrage fuer "Auf diesem Geraet fortsetzen" und "Laeuft gerade". Die Hauptansicht fragt ab, solange beides zu sehen sein kann
 * (`HandoffPolling`); ruht die Abfrage, ist alles leer (nichts Veraltetes bleibt stehen). Gesteuert und angehalten werden nur Sitzungen des eigenen Kontos
 * aus der letzten Abfrage.
 * Nur vom Hauptthread benutzen.
 *
 * casting: gehoert diese Sitzung zur eigenen Uebertragung (`CastHub.shows`)? Sie hat ihre eigene Kapsel und kommt hier nicht noch einmal vor.
 */
class HandoffHub(private val casting: (Handoff.Session) -> Boolean = { false }, private val client: () -> JellyfinClient?) {
    /** own: eigenes Geraet und Konto; streams: was gerade laeuft; offers: was sich uebernehmen und steuern laesst. */
    data class Feed(val own: Handoff.Own? = null, val streams: List<Handoff.Session> = emptyList(), val offers: List<Handoff.Session> = emptyList())

    private val _feed = MutableStateFlow(Feed())
    val feed: StateFlow<Feed> = _feed.asStateFlow()
    /** Befehle unterwegs (je Sitzung): der Knopf nimmt solange keinen zweiten an. */
    private val _sending = MutableStateFlow(emptySet<String>())
    val sending: StateFlow<Set<String>> = _sending.asStateFlow()
    /** Erwarteter Stand nach einem angenommenen Befehl (hoechstens 12 s gegen die Abfrage). */
    private val _expected = MutableStateFlow(emptyMap<String, Handoff.Expected>())
    val expected: StateFlow<Map<String, Handoff.Expected>> = _expected.asStateFlow()
    /** Eine Uebernahme laeuft (die Kapsel zeigt den Kreisel, nimmt nichts an). */
    private val _takingOver = MutableStateFlow(false)
    val takingOver: StateFlow<Boolean> = _takingOver.asStateFlow()

    /** Zaehlt Wechsel (Profil, Ende der Abfrage): eine aeltere Antwort zaehlt nicht mehr. */
    private var generation = 0
    private var takeSeq = 0

    /** Gilt die Anmeldung noch, mit der ein Befehl begann? Nur ihre Adresse darf inzwischen eine andere sein (`AppModel.checkAddress`). */
    private fun same(c: JellyfinClient) = client()?.token == c.token

    private fun publish(next: Feed) {
        _feed.value = next
        // Erwartungen fuer Sitzungen, die es nicht mehr gibt, verfallen
        val ids = (next.streams + next.offers).map { it.id }.toSet()
        if (_expected.value.keys.any { it !in ids }) _expected.value = _expected.value.filterKeys { it in ids }
    }

    /** Eine Abfrage (alle 5 s, `HandoffPolling`). Scheitert sie, bleibt nur, was selbst noch frisch ist. */
    suspend fun poll() {
        val c = client() ?: return clear()
        val mine = generation
        try {
            val all = Handoff.sessionsOf(c.sessionsOverview()).filterNot(casting)
            if (mine != generation || client() !== c) return
            val own = Handoff.Own(c.deviceId, c.userId.orEmpty())
            val now = System.currentTimeMillis()
            publish(Feed(own, Handoff.streams(all, c.deviceId, now), Handoff.offers(Handoff.ownAccount(all, c.userId), own, now)))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (mine != generation) return
            val now = System.currentTimeMillis()
            val fresh = { s: Handoff.Session -> s.lastActivity != null && now - s.lastActivity <= Handoff.IDLE_S * 1000L }
            val f = _feed.value
            publish(f.copy(streams = f.streams.filter(fresh), offers = f.offers.filter(fresh)))
        }
    }

    /** Die Abfrage ruht (Suche oder Unterseite vorn, App im Hintergrund, Wiedergabe hier, anderes Profil). Eine laufende Uebernahme behaelt ihr Angebot. */
    fun clear() {
        generation++
        val f = _feed.value
        publish(Feed(f.own, emptyList(), if (_takingOver.value) f.offers else emptyList()))
    }

    /** Neues Profil: nichts vom vorigen, eine laufende Uebernahme gilt nicht mehr. */
    fun reset() {
        generation++
        takeSeq++
        _takingOver.value = false
        _sending.value = emptySet()
        _expected.value = emptyMap()
        publish(Feed())
    }

    /** Laesst sich diese Sitzung von hier steuern (ein Angebot der letzten Abfrage)? */
    fun controllable(s: Handoff.Session?): Boolean = s != null && _feed.value.offers.any { it.id == s.id }

    /** Der gezeigte Stand: der erwartete nach einem Befehl (hoechstens 12 s), sonst der des Servers. */
    fun pausedOf(s: Handoff.Session, now: Long = System.currentTimeMillis()): Boolean = Handoff.shownPaused(s, _expected.value[s.id], now).first

    /** Pause oder Abspielen auf dem anderen Geraet, ohne die Wiedergabe zu uebernehmen. `onError` mit dem Namen des Geraets, wenn er nicht ankam. */
    suspend fun togglePause(s: Handoff.Session, onError: (String) -> Unit) {
        val c = client() ?: return
        if (!controllable(s) || s.id in _sending.value) return
        val paused = pausedOf(s)
        _sending.value = _sending.value + s.id
        try {
            c.sendPlaystate(s.id, Handoff.toggleCommand(paused))
            if (same(c)) _expected.value = _expected.value + (s.id to Handoff.Expected(s.id, !paused, System.currentTimeMillis()))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Nach einem Profilwechsel waehrend des Sendens wird nichts mehr angezeigt
            if (same(c)) onError(s.deviceName ?: UiLanguage.text("Das andere Gerät", "The other device"))
        } finally {
            _sending.value = _sending.value - s.id
        }
    }

    /**
     * "Hier fortsetzen": haelt die Wiedergabe dort an und liefert, wo es hier weitergeht. `stillWanted` prueft nach jedem Warten, ob die Uebernahme noch
     * gilt (Vordergrund, kein eigener Player); ein Profilwechsel beendet sie ebenso.
     */
    suspend fun takeOver(s: Handoff.Session, stillWanted: () -> Boolean): Handoff.Result {
        val c = client() ?: return Handoff.Result.Abort
        val own = _feed.value.own ?: return Handoff.Result.Abort
        if (_takingOver.value) return Handoff.Result.Abort
        val mine = ++takeSeq
        _takingOver.value = true
        val wanted = { mine == takeSeq && same(c) && stillWanted() }
        val result = try {
            Handoff.takeOver(
                s, own,
                item = { id, timeout -> c.handoffItem(id, timeout) },
                sessions = { Handoff.ownAccount(Handoff.sessionsOf(c.remoteSessions()), c.userId) },
                // Nur eine Sitzung des eigenen Kontos auf einem anderen Geraet (die Entscheidung davor prueft beides)
                stop = { id -> c.stopRemotePlayback(id) },
                stillWanted = wanted,
            ).let { if (it is Handoff.Result.Play && !wanted()) Handoff.Result.Abort else it }
        } catch (e: CancellationException) {
            if (mine == takeSeq) _takingOver.value = false
            throw e
        } catch (_: Exception) {
            Handoff.Result.Fail("offline", s.deviceName)
        }
        if (mine == takeSeq) {
            _takingOver.value = false
            // Uebernommen: das Angebot ist erledigt (dort laeuft nichts mehr); gescheitert bleibt es stehen
            if (result is Handoff.Result.Play) publish(_feed.value.copy(offers = _feed.value.offers.filter { it.id != s.id }))
        }
        return result
    }
}

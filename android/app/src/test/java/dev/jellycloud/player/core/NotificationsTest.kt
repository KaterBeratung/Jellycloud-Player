package dev.jellycloud.player.core

import dev.jellycloud.player.core.Notifications.Kind
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Faelle aus test/notifications.test.js der Windows-App (dort aus NotificationRulesTests, NotificationCenterTests und SystemNotificationTests der
 * Apple-App): Erkennung, Wortlaut, Ablage, Abgleich, Mitteilungen des Systems.
 */
class NotificationsTest {
    private val me = 7
    private val then = 1_800_000_000_000L
    private val now = then + 600_000
    private fun iso(ms: Long) = Instant.ofEpochMilli(ms).toString()
    private val status = mapOf("pending" to 1, "approved" to 2, "declined" to 3, "failed" to 4, "completed" to 5)

    /** Eine Anfrage wie parseRequest. ready: so viele der angefragten Staffeln fuehrt Seerr als geliefert; modifiedBy: wer zuletzt entschieden hat. */
    private fun request(id: Int, st: String, media: Int, by: Int? = null, created: Long? = null, tv: List<Int> = emptyList(), ready: Int = 0, modifiedBy: Int? = null) =
        SeerrRequest(id, status[st], false, iso(created ?: (then - 3_600_000)), if (tv.isNotEmpty()) "tv" else "movie", 1000 + id, media, tv, ready,
            by ?: me, if (by == null) "ich" else "Anna", modifiedBy, "", null, null)

    /** Erkennung von einem Stand zum naechsten (old null: erster Abgleich). */
    private fun detect(old: List<SeerrRequest>?, next: List<SeerrRequest>, manages: Boolean = false, quiet: Set<Int> = emptySet()): List<Notifications.Change> {
        val before = old?.let { Notifications.detect(null, it, me, manages, null).snapshot }
        return Notifications.detect(before, next, me, manages, if (old != null) then else null, quiet).changes
    }
    private fun kinds(c: List<Notifications.Change>) = c.map { it.kind }

    // ---------- Erkennung ----------

    @Test fun erstesVerbindenStill() {
        val all = listOf(request(1, "completed", 5), request(2, "approved", 3), request(3, "declined", 1), request(4, "pending", 2, by = 9))
        assertEquals(emptyList<Notifications.Change>(), detect(null, all, manages = true))
    }

    @Test fun verfuegbarNurWennDa() {
        assertEquals(listOf(Kind.APPROVED), kinds(detect(listOf(request(1, "pending", 2)), listOf(request(1, "approved", 3)))))
        assertEquals(0, detect(listOf(request(1, "approved", 3)), listOf(request(1, "approved", 3))).size)
        assertEquals(listOf(Kind.AVAILABLE), kinds(detect(listOf(request(1, "approved", 3)), listOf(request(1, "completed", 5)))))
        assertEquals("zwischen zwei Abgleichen genehmigt und geliefert: die wichtigere", listOf(Kind.AVAILABLE),
            kinds(detect(listOf(request(1, "pending", 2)), listOf(request(1, "completed", 5)))))
    }

    @Test fun abgelehntFehlgeschlagenTeilweise() {
        assertEquals(listOf(Kind.DECLINED), kinds(detect(listOf(request(1, "pending", 2)), listOf(request(1, "declined", 1)))))
        assertEquals(listOf(Kind.FAILED), kinds(detect(listOf(request(1, "approved", 3)), listOf(request(1, "failed", 3)))))
        assertEquals(listOf(Kind.PARTIALLY_AVAILABLE), kinds(detect(listOf(request(1, "approved", 3, tv = listOf(1, 2))), listOf(request(1, "approved", 4, tv = listOf(1, 2))))))
        assertEquals(listOf(Kind.AVAILABLE), kinds(detect(listOf(request(1, "approved", 4, tv = listOf(1, 2))), listOf(request(1, "completed", 5, tv = listOf(1, 2))))))
        assertEquals("erneut versucht: keine Nachricht", 0, detect(listOf(request(1, "failed", 3)), listOf(request(1, "approved", 3))).size)
    }

    @Test fun mehrereTitelZugleich() {
        val old = listOf(request(1, "approved", 3), request(2, "approved", 3, tv = listOf(2, 3)), request(3, "approved", 3))
        val next = listOf(request(1, "completed", 5), request(2, "completed", 5, tv = listOf(2, 3)), request(3, "approved", 3))
        val changes = detect(old, next)
        assertEquals(listOf(Kind.AVAILABLE, Kind.AVAILABLE), kinds(changes))
        assertEquals(listOf(1, 2), changes.map { it.request.id })
        assertEquals(listOf(2, 3), changes.last().request.seasons)
    }

    @Test fun neueAnfragenAnderer() {
        val old = listOf(request(1, "approved", 3))
        val fresh = request(2, "pending", 2, by = 9, created = then + 120_000)
        assertEquals(listOf(Kind.NEW_REQUEST), kinds(detect(old, listOf(fresh) + old, manages = true)))
        assertEquals(0, detect(old, listOf(fresh) + old, manages = false).size)
        assertEquals("aelter als der letzte Abgleich", 0, detect(old, listOf(request(3, "pending", 2, by = 9)) + old, manages = true).size)
        assertEquals("schon entschieden", 0, detect(old, listOf(request(4, "approved", 3, by = 9, created = then + 120_000)) + old, manages = true).size)
        assertEquals("Aenderungen an fremden Anfragen", 0, detect(listOf(request(5, "pending", 2, by = 9)), listOf(request(5, "completed", 5, by = 9)), manages = true).size)
    }

    @Test fun eigeneNochNieGesehene() {
        val old = listOf(request(1, "approved", 3))
        val fresh = then + 60_000
        assertEquals(listOf(Kind.AVAILABLE), kinds(detect(old, listOf(request(2, "completed", 5, created = fresh)) + old)))
        assertEquals(listOf(Kind.APPROVED), kinds(detect(old, listOf(request(3, "approved", 3, created = fresh, modifiedBy = 9)) + old)))
        assertEquals(listOf(Kind.DECLINED), kinds(detect(old, listOf(request(4, "declined", 1, created = fresh, modifiedBy = 9)) + old)))
        assertEquals(listOf(Kind.FAILED), kinds(detect(old, listOf(request(5, "failed", 3, created = fresh)) + old)))
        assertEquals("wartet noch", 0, detect(old, listOf(request(6, "pending", 2, created = fresh)) + old).size)
        assertEquals("alte Anfrage, die nur wieder in die Liste rutscht", 0, detect(old, listOf(request(7, "completed", 5)) + old).size)
        assertEquals(0, detect(old, listOf(request(8, "approved", 3, modifiedBy = 9)) + old).size)
    }

    @Test fun eigeneEntscheidungenKeineNachricht() {
        val old = listOf(request(1, "approved", 3))
        val fresh = then + 60_000
        assertEquals("automatisch genehmigt", 0, detect(old, listOf(request(2, "approved", 3, created = fresh, modifiedBy = me)) + old).size)
        assertEquals(0, detect(listOf(request(1, "pending", 2)), listOf(request(1, "approved", 3, modifiedBy = me))).size)
        assertEquals(0, detect(listOf(request(1, "pending", 2)), listOf(request(1, "declined", 1, modifiedBy = me))).size)
        assertEquals(listOf(Kind.APPROVED), kinds(detect(listOf(request(1, "pending", 2)), listOf(request(1, "approved", 3, modifiedBy = 9)))))
        assertEquals(listOf(Kind.AVAILABLE), kinds(detect(listOf(request(1, "pending", 2)), listOf(request(1, "completed", 5, modifiedBy = me)))))
        assertEquals(listOf(Kind.FAILED), kinds(detect(listOf(request(1, "approved", 3, modifiedBy = me)), listOf(request(1, "failed", 3, modifiedBy = me)))))
    }

    @Test fun folgestaffel() {
        assertEquals(listOf(Kind.APPROVED), kinds(detect(listOf(request(1, "pending", 4, tv = listOf(3))), listOf(request(1, "approved", 4, tv = listOf(3), modifiedBy = 9)))))
        assertEquals(0, detect(listOf(request(1, "approved", 4, tv = listOf(3))), listOf(request(1, "approved", 4, tv = listOf(3)))).size)
        assertEquals("die Staffel ist da, die Serie bleibt teilweise", listOf(Kind.AVAILABLE),
            kinds(detect(listOf(request(1, "approved", 4, tv = listOf(3))), listOf(request(1, "completed", 4, tv = listOf(3), ready = 1)))))
        assertEquals(listOf(Kind.PARTIALLY_AVAILABLE), kinds(detect(listOf(request(1, "approved", 4, tv = listOf(3, 4))), listOf(request(1, "approved", 4, tv = listOf(3, 4), ready = 1)))))
        assertEquals(listOf(Kind.AVAILABLE), kinds(detect(listOf(request(1, "approved", 4, tv = listOf(3, 4), ready = 1)), listOf(request(1, "completed", 4, tv = listOf(3, 4), ready = 2)))))
        assertEquals("neue Serie: vorher nichts da", listOf(Kind.PARTIALLY_AVAILABLE), kinds(detect(listOf(request(1, "approved", 3, tv = listOf(1))), listOf(request(1, "approved", 4, tv = listOf(1))))))
        assertEquals("noch nie gesehen, schon genehmigt, Serie teilweise da: genehmigt", listOf(Kind.APPROVED),
            kinds(detect(emptyList(), listOf(request(2, "approved", 4, created = then + 60_000, tv = listOf(2), modifiedBy = 9)))))
    }

    @Test fun selbstAusgeloestStill() {
        assertEquals(0, detect(listOf(request(1, "pending", 2)), listOf(request(1, "approved", 3)), quiet = setOf(1)).size)
        assertEquals(listOf(Kind.AVAILABLE), kinds(detect(listOf(request(1, "approved", 3)), listOf(request(1, "completed", 5)))))
    }

    @Test fun verschwundeneVergessen() {
        val before = Notifications.detect(null, listOf(request(1, "pending", 2), request(2, "approved", 3)), me).snapshot
        val after = Notifications.detect(before, listOf(request(2, "approved", 3)), me, lastSync = then)
        assertEquals(0, after.changes.size)
        assertEquals(setOf(2), after.snapshot.keys)
    }

    @Test fun texte() {
        fun note(kind: Kind, r: SeerrRequest, title: String) = Notifications.notificationOf(Notifications.Change(kind, r), title, date = now)
        val film = note(Kind.AVAILABLE, request(1, "completed", 5), "Interstellar")
        assertEquals("Dein angefragter Film ist jetzt verfügbar", Notifications.headline(film))
        assertEquals("„Interstellar“ wurde deiner Mediathek hinzugefügt und kann jetzt abgespielt werden.", Notifications.message(film))
        val serie = note(Kind.AVAILABLE, request(2, "completed", 5, tv = listOf(2, 3)), "Winter Signals")
        assertEquals("Deine angefragten Staffeln sind jetzt verfügbar", Notifications.headline(serie))
        assertEquals("Staffeln 2, 3 von „Winter Signals“ wurden deiner Mediathek hinzugefügt.", Notifications.message(serie))
        assertEquals("ab drei als Bereich", "Staffeln 1–3, 5 von „X“ wurden deiner Mediathek hinzugefügt.",
            Notifications.message(note(Kind.AVAILABLE, request(2, "completed", 5, tv = listOf(1, 2, 3, 5)), "X")))
        assertEquals("Deine angefragte Staffel ist jetzt verfügbar", Notifications.headline(note(Kind.AVAILABLE, request(2, "completed", 5, tv = listOf(4)), "X")))
        assertEquals("Staffel 4 von „X“ wurde deiner Mediathek hinzugefügt.", Notifications.message(note(Kind.AVAILABLE, request(2, "completed", 5, tv = listOf(4)), "X")))
        assertEquals("Erste Folgen sind verfügbar", Notifications.headline(note(Kind.PARTIALLY_AVAILABLE, request(2, "approved", 4, tv = listOf(1)), "Winter Signals")))
        val neu = note(Kind.NEW_REQUEST, request(4, "pending", 2, by = 9), "Dune")
        assertEquals("Neue Anfrage", Notifications.headline(neu))
        assertEquals("Anna hat „Dune“ angefragt.", Notifications.message(neu))
        assertEquals("in der Mitteilung des Systems nie der Name eines anderen", "„Dune“ wurde angefragt.", Notifications.systemMessage(neu))
        val genehmigt = note(Kind.APPROVED, request(1, "approved", 3), "Dune")
        assertFalse("„jetzt verfügbar“ nur bei wirklich Verfügbarem", Notifications.headline(genehmigt).contains("verfügbar") || Notifications.message(genehmigt).contains("verfügbar"))
        assertEquals("seerr-1-available", film.id)
        assertEquals(SeerrState.State.REQUESTED, Notifications.stateOf(neu))
        assertEquals("Your requested movie is now available", Notifications.headline(film, "en"))
        assertEquals("Seasons 2, 3 of “Winter Signals” were added to your library.", Notifications.message(serie, "en"))
        assertEquals("Anna requested “Dune”.", Notifications.message(neu, "en"))
    }

    @Test fun zeitInWorten() {
        fun ms(iso: String) = Instant.parse(iso).toEpochMilli()
        val now = ms("2027-02-05T08:00:00Z")
        val utc = java.util.TimeZone.getTimeZone("UTC")
        fun de(iso: String) = Notifications.relativeTime(ms(iso), now, utc, "de")
        fun en(iso: String) = Notifications.relativeTime(ms(iso), now, utc, "en")
        assertEquals("jetzt", de("2027-02-05T07:59:40Z"))
        assertEquals("vor 1 Minute", de("2027-02-05T07:59:00Z"))
        assertEquals("vor 3 Minuten", de("2027-02-05T07:57:00Z"))
        assertEquals("vor 2 Stunden", de("2027-02-05T06:00:00Z"))
        assertEquals("ueber Nacht zaehlt der Kalender, nicht die Stunden", "gestern", de("2027-02-04T23:00:00Z"))
        assertEquals("vorgestern", de("2027-02-03T09:00:00Z"))
        assertEquals("vor 4 Tagen", de("2027-02-01T09:00:00Z"))
        assertEquals("5. Januar 2027", de("2027-01-05T12:00:00Z"))
        assertEquals("now", en("2027-02-05T07:59:40Z"))
        assertEquals("1 minute ago", en("2027-02-05T07:59:00Z"))
        assertEquals("2 hours ago", en("2027-02-05T06:00:00Z"))
        assertEquals("yesterday", en("2027-02-04T23:00:00Z"))
        assertEquals("2 days ago", en("2027-02-03T09:00:00Z"))
    }

    // ---------- Ablage ----------

    private fun stored(id: Int, kind: Kind) = Notifications.notificationOf(Notifications.Change(kind, request(id, "completed", 5)), "Titel $id", date = now + id)

    @Test fun ablage() {
        val a = Notifications.Store()
        assertEquals(2, a.add(listOf(stored(1, Kind.AVAILABLE), stored(2, Kind.APPROVED))).size)
        assertEquals("derselbe Eintrag noch einmal", 0, a.add(listOf(stored(1, Kind.AVAILABLE))).size)
        assertEquals(2, a.unread)
        a.markRead("seerr-1-available")
        a.remove("seerr-2-approved")
        assertEquals("entfernt bleibt entfernt", 0, a.add(listOf(stored(2, Kind.APPROVED))).size)
        val again = Notifications.Store(a.serialize())
        assertEquals(listOf("seerr-1-available"), again.items.map { it.id })
        assertEquals(0, again.unread)
        assertEquals(0, again.add(listOf(stored(1, Kind.AVAILABLE))).size)
        again.add((0 until 150).map { stored(10 + it, Kind.AVAILABLE) })
        assertEquals(100, again.items.size)
        assertEquals("neueste zuerst", "seerr-159-available", again.items[0].id)
        again.removeAll()
        assertTrue(again.items.isEmpty() && again.unread == 0)
        assertEquals("keiner taucht wieder auf", 0, again.add(listOf(stored(159, Kind.AVAILABLE), stored(60, Kind.AVAILABLE))).size)
        assertEquals("Neues kommt weiter an", 1, again.add(listOf(stored(500, Kind.AVAILABLE))).size)
        assertEquals(listOf("seerr-500-available"), Notifications.Store(again.serialize()).items.map { it.id })
    }

    @Test fun ablageTolerant() {
        val good = Notifications.Store().apply { add(listOf(stored(1, Kind.AVAILABLE))) }.serialize()
        val text = good.replace("\"items\":[", "\"items\":[{\"id\":\"seerr-2-zukunft\",\"kind\":\"zukunft\",\"date\":1,\"read\":false,\"mediaType\":\"movie\",\"tmdbId\":2},")
            .replace("\"snapshot\":null", "\"snapshot\":{\"1\":{\"state\":\"available\",\"own\":true,\"media\":5}}")
            .replace(Regex("\"kinds\":\\[[^]]*]"), "\"kinds\":[\"available\",\"zukunft\"]")
        val s = Notifications.Store(text)
        assertEquals(listOf("seerr-1-available"), s.items.map { it.id })
        assertNull("Stand ohne Zeit des Abgleichs", s.snapshot)
        assertEquals(setOf(Kind.AVAILABLE), s.preferences.kinds)
        assertEquals(0, Notifications.Store("{kaputt").items.size)
        assertNull(Notifications.Store("{\"lastSync\":$then,\"snapshot\":{\"abc\":1}}").snapshot)
        assertEquals(then, Notifications.Store("{\"lastSync\":$then,\"snapshot\":{\"4\":{\"state\":\"\",\"own\":false}}}").lastSync)
    }

    @Test fun einstellungen() {
        var prefs = Notifications.Preferences()
        assertTrue("in der App an, Mitteilungen des Systems erst auf Wunsch", prefs.enabled && !prefs.system)
        assertTrue(Notifications.allows(prefs, Kind.AVAILABLE) && Notifications.allows(prefs, Kind.NEW_REQUEST))
        prefs = prefs.copy(kinds = prefs.kinds - Kind.APPROVED)
        assertTrue(!Notifications.allows(prefs, Kind.APPROVED) && Notifications.allows(prefs, Kind.DECLINED))
        prefs = prefs.copy(enabled = false)
        assertEquals(emptyList<Kind>(), Kind.entries.filter { Notifications.allows(prefs, it) })
    }

    @Test fun ausgeschaltetUndWiederAn() {
        val store = Notifications.Store()
        store.add(listOf(stored(1, Kind.AVAILABLE)))
        store.snapshot = mapOf(1 to Notifications.Seen("available", true, 5))
        store.lastSync = then
        assertTrue(store.unread == 1 && store.notice == 1)
        store.setPreferences(store.preferences.copy(enabled = false))
        assertTrue(store.notice == 0 && store.unread == 1 && store.items.size == 1)
        assertTrue("beim Ausschalten bleibt alles", store.snapshot != null && store.lastSync == then)
        store.setPreferences(store.preferences.copy(system = true))
        assertTrue(store.snapshot != null)
        store.setPreferences(store.preferences.copy(enabled = true))
        assertTrue("wieder an: wie beim ersten Verbinden", store.snapshot == null && store.lastSync == null && store.notice == 1 && store.preferences.system)
        store.snapshot = mapOf(1 to Notifications.Seen("available", true, 5))
        store.setPreferences(store.preferences.copy(kinds = store.preferences.kinds - Kind.APPROVED))
        assertTrue("eingeschaltet geaenderte Arten lassen den Stand stehen", store.snapshot != null)
    }

    // ---------- Abgleich ----------

    /** Gestellter Seerr: Nummer -> Stand der Anfrage und des Titels; Anfragen eines anderen Benutzers (9). Zaehlt die Abrufe. */
    private class FakeSeerr : NotificationCenter.Source {
        val requests = sortedMapOf<Int, Pair<Int, Int>>(compareByDescending { it })
        val foreign = HashSet<Int>()
        val calls = mutableListOf<String>()
        var failTitles = false
        var titleDelay = 0L
        var listDelay = 0L
        var foreignCreated = "2099-01-01T10:00:00.000Z"
        fun set(id: Int, req: Int, media: Int) { requests[id] = req to media }
        fun setForeign(id: Int) { requests[id] = 1 to 2; foreign += id }
        override suspend fun requests(userId: Int?, take: Int): List<SeerrRequest> {
            calls += if (userId != null) "request?requestedBy" else "request"
            val list = requests.map { (id, s) ->
                val other = id in foreign
                SeerrRequest(id, s.first, false, if (other) foreignCreated else "2026-11-01T10:00:00.000Z", "movie", 1000 + id, s.second, emptyList(), 0,
                    if (other) 9 else 7, if (other) "ben" else "anna", null, "", null, null)
            }.filter { userId == null || it.requesterId == userId }
            delay(listDelay)
            return list
        }
        override suspend fun media(mediaType: String, tmdbId: Int): SeerrResult? {
            calls += "movie"
            val fail = failTitles
            delay(titleDelay)
            if (fail) throw SeerrError("500", 500)
            return SeerrResult("movie", tmdbId, "Film $tmdbId", null, "", "/abcdefgh.jpg")
        }
    }

    private val user = 7 to 32L
    private val manager = 7 to 48L

    private inner class Setup(clock: (() -> Long)? = null, val io: NotificationIo = MemoryNotificationIo()) {
        val changes = mutableListOf<NotificationCenter.State>()
        val delivered = mutableListOf<List<String>>()
        val withdrawn = mutableListOf<List<String>?>()
        val profiles = mutableListOf<String>()
        val seerr = FakeSeerr()
        val center = NotificationCenter(io, clock ?: System::currentTimeMillis, { changes += it },
            { items, profile -> delivered += items.map { it.id }; profiles += profile },
            { list, profile -> withdrawn += list?.sorted(); profiles += profile })
        init { center.activate("server|anna", "https://melden.seerr.test") }
        suspend fun sync(who: Pair<Int, Long> = user, force: Boolean = false, own: List<SeerrRequest>? = null) =
            center.sync(seerr, who.first, who.second, force, own)
        fun ids() = center.state.value.items.map { it.id }
    }

    @Test fun ersterAbgleichStillDannGenauEinEintrag() = runTest {
        val s = Setup()
        s.seerr.set(1, 1, 2)
        s.sync(force = true)
        assertEquals(emptyList<String>(), s.ids())
        s.seerr.set(1, 5, 5)
        s.sync(force = true)
        assertEquals(listOf("seerr-1-available"), s.ids())
        assertEquals("Film 1001", s.center.state.value.items[0].title)
        assertEquals(1, s.center.state.value.unread)
        s.sync(force = true)
        assertEquals(1, s.center.state.value.items.size)
    }

    @Test fun mindestabstand() = runTest {
        val s = Setup()
        s.seerr.set(1, 1, 2)
        s.sync()
        val first = s.seerr.calls.size
        s.sync(); s.sync()
        assertEquals(first, s.seerr.calls.size)
        s.sync(force = true)
        assertTrue(s.seerr.calls.size > first)
    }

    @Test fun reiterAnfragenGibtDieEigenenMit() = runTest {
        val s = Setup()
        s.seerr.set(1, 1, 2)
        s.sync(manager)
        assertEquals("Verwalter: die eigenen und alle", listOf("request?requestedBy", "request"), s.seerr.calls)
        val own = s.seerr.requests(7, 50)
        val before = s.seerr.calls.size
        s.sync(manager, own = own); s.sync(manager, own = own)
        assertEquals(before, s.seerr.calls.size)
        s.sync(manager, force = true, own = own)
        assertEquals("ein Abruf der Liste aller", listOf("request"), s.seerr.calls.drop(before))
    }

    @Test fun selbstAusgeloestUndAbgewaehlteArten() = runTest {
        val s = Setup()
        s.seerr.set(1, 1, 2); s.seerr.set(2, 1, 2)
        s.sync(force = true)
        s.center.willChange(1)
        s.seerr.set(1, 2, 3)
        s.sync(force = true)
        assertEquals(emptyList<String>(), s.ids())
        s.center.setKind(Kind.DECLINED, false)
        s.seerr.set(2, 3, 1)
        s.sync(force = true)
        assertEquals(emptyList<String>(), s.ids())
        s.center.setKind(Kind.DECLINED, true)
        s.sync(force = true)
        assertEquals(emptyList<String>(), s.ids())
        s.seerr.set(1, 5, 5)
        s.sync(force = true)
        assertEquals(listOf("seerr-1-available"), s.ids())
    }

    @Test fun titelFehltNachrichtKommtSpaeter() = runTest {
        val s = Setup()
        s.seerr.set(1, 2, 3)
        s.sync(force = true)
        s.seerr.set(1, 5, 5)
        s.seerr.failTitles = true
        s.sync(force = true)
        assertEquals(emptyList<String>(), s.ids())
        s.seerr.failTitles = false
        s.sync(force = true)
        assertEquals(listOf("seerr-1-available"), s.ids())
    }

    @Test fun profilwechselUndVergessen() = runTest {
        val s = Setup()
        s.seerr.set(1, 2, 3)
        s.sync(force = true)
        s.seerr.set(1, 5, 5)
        s.sync(force = true)
        assertEquals(1, s.center.state.value.unread)
        s.center.activate("server|ben", "https://melden.seerr.test")
        assertTrue(s.center.state.value.items.isEmpty() && s.center.state.value.unread == 0)
        s.center.activate("server|anna", "https://anderer.seerr.test")
        assertEquals("anderer Seerr-Server: eigener, leerer Bestand", 0, s.center.state.value.items.size)
        s.center.activate(null, null)
        assertTrue(!s.center.active && s.center.state.value.items.isEmpty())
        s.center.activate("server|anna", "https://melden.seerr.test")
        assertEquals(listOf("seerr-1-available"), s.ids())
        assertTrue("Namen der Ablage ohne Adresse und Kennung", s.io.names().all { Regex("^[0-9a-f]{12}-(?:[0-9a-f]{12}|prefs)$").matches(it) })
        s.center.forget("server|anna")
        assertEquals("das aktive Profil vergessen: sofort leer", emptyList<String>(), s.ids())
        s.center.activate(null, null)
        s.center.activate("server|anna", "https://melden.seerr.test")
        assertEquals(emptyList<String>(), s.ids())
        assertEquals(0, s.io.names().size)
    }

    /** Zum Vergessen gehoeren die Titel, die schon geholt waren: ein anderes Seerr kann unter derselben Nummer etwas anderes fuehren. */
    @Test fun vergessenNimmtDieTitelMit() = runTest {
        val s = Setup()
        suspend fun becomesAvailable() {
            s.seerr.set(1, 2, 3)
            s.sync(force = true)
            s.seerr.set(1, 5, 5)
            s.sync(force = true)
            assertEquals(listOf("seerr-1-available"), s.ids())
        }
        becomesAvailable()
        s.center.forget("server|anna", "https://melden.seerr.test")
        assertEquals(emptyList<String>(), s.ids())
        becomesAvailable()
        assertEquals("noch einmal geholt", 2, s.seerr.calls.count { it == "movie" })
    }

    @Test fun neueKennungDesProfils() = runTest {
        val s = Setup()
        s.seerr.set(1, 2, 3)
        s.sync(force = true)
        s.seerr.set(1, 5, 5)
        s.sync(force = true)
        s.center.move("server|anna", "neu|anna")
        s.center.activate("neu|anna", "https://melden.seerr.test")
        assertEquals("nach dem Umzug derselbe Stand", listOf("seerr-1-available"), s.ids())
        s.center.activate(null, null)
        s.center.activate("neu|anna", "https://melden.seerr.test")
        assertEquals("auch aus der Ablage", listOf("seerr-1-available"), s.ids())
        // Ebenso, wenn Seerr des Profils eine neue Adresse bekommt; der Bestand an einem anderen Seerr geht das nichts an
        s.center.moveSeerr("neu|anna", "https://fremd.seerr.test", "https://neu.seerr.test")
        s.center.moveSeerr("neu|anna", "https://melden.seerr.test", "https://neu.seerr.test")
        assertEquals("https://neu.seerr.test", s.center.seerrUrl)
        s.center.activate("neu|anna", "https://melden.seerr.test")
        assertEquals("unter der alten ist nichts mehr", emptyList<String>(), s.ids())
        s.center.activate("neu|anna", "https://neu.seerr.test")
        assertEquals("aus der Ablage unter der neuen", listOf("seerr-1-available"), s.ids())
        s.center.moveSeerr("neu|anna", "https://neu.seerr.test", "https://melden.seerr.test")
        s.center.activate("neu|anna", "https://anderer.seerr.test")
        s.center.setPreferences(s.center.preferences.copy(system = true))
        s.center.forget("neu|anna", "https://melden.seerr.test")
        assertEquals("nur der Bestand am getrennten Seerr ist weg", 1, s.io.names().count { !it.endsWith("-prefs") })
        assertTrue("die Einstellungen des Profils zogen mit und bleiben", s.io.names().any { it.endsWith("-prefs") })
    }

    /** Apple 116.6 (`Build116Tests.preferencesSurviveReconnect`): die Einstellungen gehoeren dem Profil, nicht dem Bestand an einem Seerr. */
    @Test fun einstellungenJeProfil() = runTest {
        val s = Setup()
        s.center.setPreferences(s.center.preferences.copy(system = true, kinds = Kind.entries.toSet() - Kind.NEW_REQUEST))
        val chosen = s.center.preferences
        // Seerr getrennt (der Bestand an diesem Seerr geht) und wieder verbunden
        s.center.forget("server|anna", "https://melden.seerr.test")
        assertEquals("gleich nach dem Trennen", chosen, s.center.preferences)
        s.center.activate("server|anna", null)
        s.center.activate("server|anna", "https://melden.seerr.test")
        assertEquals("neu verbunden: dieselbe Wahl, Mitteilungen des Systems bleiben an", chosen, s.center.preferences)
        s.seerr.set(1, 1, 2)
        s.sync(force = true) // der erste Abgleich legt den Bestand an diesem Seerr an
        // Andere Adresse von Seerr: neuer Bestand, dieselbe Wahl
        s.center.activate("server|anna", "https://anderer.seerr.test")
        assertEquals(chosen, s.center.preferences)
        // Ein anderes Profil hat seine eigene (den Standard)
        s.center.activate("server|ben", "https://melden.seerr.test")
        assertEquals(false, s.center.preferences.system)
        // Ein Bestand, der schon besteht, behaelt seine eigene Wahl; ein neuer nimmt die zuletzt gewaehlte
        s.center.activate("server|anna", "https://anderer.seerr.test")
        s.center.setPreferences(s.center.preferences.copy(enabled = false))
        s.center.activate("server|anna", "https://melden.seerr.test")
        assertEquals("der gespeicherte Bestand dieses Seerr", true, s.center.preferences.enabled)
        s.center.activate("server|anna", "https://dritter.seerr.test")
        assertEquals("ein neuer Bestand nimmt die zuletzt gewaehlte", false, s.center.preferences.enabled)
        // Profil entfernt: auch seine Einstellungen
        s.center.forget("server|anna")
        s.center.activate(null, null)
        s.center.activate("server|anna", "https://melden.seerr.test")
        assertEquals("nach dem Entfernen wieder der Standard", Notifications.Preferences(), s.center.preferences)
        assertTrue(s.io.names().none { it.endsWith("-prefs") })
    }

    /** Apple 116.10 und 119.9: jede Minute, die Inhalte jede Viertelstunde (unter dem Player erst danach: LiveRefreshFlowTest). */
    @Test fun abgleichBeiOffenerApp() {
        assertEquals(60 * 1000L, Notifications.INTERVAL_MS)
        assertEquals(15 * 60 * 1000L, Notifications.INTERVAL_MS * Notifications.CONTENT_EVERY)
        // Bis 1.2.96 lud der dritte Takt nach
        assertEquals(listOf(15, 30), (0..44).filter { Notifications.contentDue(it) })
    }

    /** Apple 119.9: ohne ausdruecklichen Wunsch fruehestens 30 s nach dem letzten Abgleich; der Takt der offenen App (jede Minute) kommt durch. */
    @Test fun mindestabstandDreissigSekunden() = runTest {
        assertEquals(30 * 1000L, Notifications.MIN_GAP_MS)
        assertTrue(Notifications.MIN_GAP_MS < Notifications.INTERVAL_MS)
        var time = 1_800_000_000_000L
        val s = Setup(clock = { time })
        s.seerr.set(1, 1, 2)
        s.sync()
        val first = s.seerr.calls.size
        s.sync()
        time += 29_999
        s.sync()
        assertEquals("vor Ablauf der 30 s", first, s.seerr.calls.size)
        time += 1
        s.sync()
        val second = s.seerr.calls.size
        assertTrue("nach 30 s wieder", second > first)
        s.sync()
        assertEquals("der Abstand zaehlt ab dem letzten Abgleich", second, s.seerr.calls.size)
        s.sync(force = true)
        assertTrue("ausdruecklich gewuenscht: sofort", s.seerr.calls.size > second)
    }

    @Test fun alleEntfernen() = runTest {
        val s = Setup()
        for (id in 1..3) s.seerr.set(id, 2, 3)
        s.sync(force = true)
        for (id in 1..3) s.seerr.set(id, 5, 5)
        s.sync(force = true)
        assertEquals(3, s.center.state.value.items.size)
        s.center.removeAll()
        assertTrue(s.center.state.value.let { it.items.isEmpty() && it.unread == 0 && it.notice == 0 })
        s.sync(force = true)
        assertEquals(0, s.center.state.value.items.size)
        val before = s.changes.size
        s.center.removeAll()
        assertEquals("keine Meldung ohne Aenderung", before, s.changes.size)
    }

    @Test fun waehrendDesAbgleichsBleibtWasDerNutzerTut() = runTest {
        val s = Setup()
        for (id in 1..3) s.seerr.set(id, 2, 3)
        s.sync(force = true)
        s.seerr.set(1, 5, 5); s.seerr.set(2, 5, 5)
        s.sync(force = true)
        assertEquals(2, s.center.state.value.items.size)
        s.seerr.set(3, 5, 5)
        s.seerr.titleDelay = 200
        val running = async { s.sync(force = true) }
        delay(80)
        s.center.markRead("seerr-1-available")
        s.center.remove("seerr-2-available")
        s.center.setPreferences(s.center.preferences.copy(system = true))
        running.await()
        assertEquals(listOf("seerr-1-available", "seerr-3-available"), s.ids().sorted())
        assertTrue(s.center.state.value.items.first { it.id == "seerr-1-available" }.read)
        assertTrue(s.center.preferences.system)
        s.seerr.titleDelay = 0
        val again = NotificationCenter(s.io)
        again.activate("server|anna", "https://melden.seerr.test")
        assertEquals(listOf("seerr-1-available", "seerr-3-available"), again.state.value.items.map { it.id }.sorted())
        assertTrue(again.preferences.system)
        again.sync(s.seerr, 7, 32L, force = true)
        assertEquals("das Entfernte kommt nicht wieder", 2, again.state.value.items.size)
    }

    @Test fun nieZweiAbgleicheZugleich() = runTest {
        val s = Setup()
        s.seerr.set(1, 2, 3)
        s.sync(force = true)
        s.seerr.listDelay = 150
        val first = async { s.sync(force = true) }
        delay(40)
        s.seerr.listDelay = 0
        s.seerr.titleDelay = 60
        s.seerr.set(1, 5, 5)
        val second = async { s.sync(force = true) }
        val third = async { s.sync(force = true) }
        val fresh = listOf(first, second, third).awaitAll().map { list -> list.map { it.id } }
        assertEquals("genau einmal neu", listOf("seerr-1-available"), fresh.flatten())
        assertEquals(1, s.center.state.value.items.size)
        assertEquals(1, s.seerr.calls.count { it == "movie" })
    }

    @Test fun neueAnfrageOhneTitelKommtSpaeter() = runTest {
        val noon = Instant.parse("2026-11-19T12:00:00Z").toEpochMilli()
        var time = noon
        val s = Setup({ time })
        s.seerr.set(1, 2, 3)
        s.sync(manager, force = true)
        s.seerr.foreignCreated = "2026-11-19T12:10:00.000Z"
        s.seerr.setForeign(2)
        s.seerr.failTitles = true
        time = noon + 20 * 60_000
        s.sync(manager, force = true)
        assertEquals(emptyList<String>(), s.ids())
        s.seerr.failTitles = false
        time = noon + 30 * 60_000
        s.sync(manager, force = true)
        assertEquals(listOf("seerr-2-newRequest"), s.ids())
        time = noon + 40 * 60_000
        s.sync(manager, force = true)
        assertEquals(1, s.center.state.value.items.size)
    }

    @Test fun spielraumFuerAbweichendeUhren() = runTest {
        val noon = Instant.parse("2026-11-19T12:00:00Z").toEpochMilli()
        var time = noon
        val s = Setup({ time })
        s.seerr.set(1, 2, 3)
        s.sync(manager, force = true)
        s.seerr.foreignCreated = "2026-11-19T11:59:00.000Z"
        s.seerr.setForeign(2)
        time = noon + 5 * 60_000
        s.sync(manager, force = true)
        assertEquals(listOf("seerr-2-newRequest"), s.ids())
    }

    @Test fun profilwechselWaehrendEinesAbgleichs() = runTest {
        val s = Setup()
        s.seerr.set(1, 2, 3)
        s.sync(force = true)
        s.seerr.set(1, 5, 5)
        s.seerr.titleDelay = 150
        val old = async { s.sync(force = true) }
        delay(40)
        s.center.activate("server|ben", "https://melden.seerr.test")
        s.seerr.titleDelay = 0
        val before = s.seerr.calls.size
        s.sync()
        assertTrue("der erste Abgleich des neuen Profils findet statt", s.seerr.calls.size > before)
        old.await()
        assertEquals(emptyList<String>(), s.ids())
    }

    @Test fun ausgeschaltetKeinAbgleich() = runTest {
        val s = Setup()
        s.seerr.set(1, 2, 3); s.seerr.set(2, 2, 3)
        s.sync(force = true)
        s.seerr.set(1, 5, 5)
        s.sync(force = true)
        assertTrue(s.center.state.value.unread == 1 && s.center.state.value.notice == 1)
        s.center.setPreferences(s.center.preferences.copy(enabled = false))
        assertEquals(0, s.center.state.value.notice)
        assertTrue(s.ids() == listOf("seerr-1-available") && s.center.state.value.unread == 1)
        val before = s.seerr.calls.size
        s.seerr.set(2, 5, 5)
        s.sync(); s.sync(force = true); s.sync(force = true, own = emptyList())
        assertEquals(before, s.seerr.calls.size)
        assertEquals(1, s.center.state.value.items.size)
        s.center.markRead("seerr-1-available")
        assertTrue(s.center.state.value.unread == 0 && s.center.state.value.notice == 0)
    }

    @Test fun wiederEingeschaltetStill() = runTest {
        val s = Setup()
        val fresh = mutableListOf<String>()
        suspend fun sync(force: Boolean = false) { fresh += s.sync(force = force).map { it.id } }
        s.seerr.set(1, 1, 2); s.seerr.set(2, 2, 3)
        sync(true)
        s.center.setPreferences(s.center.preferences.copy(enabled = false))
        s.seerr.set(1, 3, 1); s.seerr.set(2, 5, 5)
        sync(true)
        s.center.setPreferences(s.center.preferences.copy(enabled = true))
        sync() // der Mindestabstand gilt nach dem Einschalten nicht
        assertTrue(s.ids().isEmpty() && fresh.isEmpty())
        s.seerr.set(3, 1, 2)
        sync(true)
        s.seerr.set(3, 2, 3)
        sync(true)
        assertEquals(listOf("seerr-3-approved"), s.ids())
        assertEquals(listOf("seerr-3-approved"), fresh)
        s.center.setPreferences(s.center.preferences.copy(enabled = false))
        val again = NotificationCenter(s.io)
        again.activate("server|anna", "https://melden.seerr.test")
        assertTrue("ausgeschaltet gemerkt, kein Punkt", !again.preferences.enabled && again.state.value.unread == 1 && again.state.value.notice == 0)
    }

    @Test fun ausUndEinWaehrendEinesAbgleichs() = runTest {
        val s = Setup()
        s.seerr.set(1, 2, 3)
        s.sync(force = true)
        s.seerr.set(1, 5, 5)
        s.seerr.titleDelay = 200
        val running = async { s.sync(force = true) }
        delay(80)
        s.center.setPreferences(s.center.preferences.copy(enabled = false))
        s.center.setPreferences(s.center.preferences.copy(enabled = true))
        running.await()
        s.seerr.titleDelay = 0
        assertTrue(s.ids().isEmpty() && s.center.state.value.notice == 0)
        s.seerr.set(1, 3, 1)
        s.sync(force = true)
        assertEquals(emptyList<String>(), s.ids())
    }

    @Test fun bekannteTitelOhneAbruf() = runTest {
        val s = Setup()
        s.seerr.set(1, 2, 3)
        s.sync(force = true)
        s.seerr.set(1, 5, 5)
        s.center.sync(s.seerr, 7, 32L, force = true, known = mapOf("movie-1001" to SeerrResult("movie", 1001, "Aus dem Reiter", null)))
        assertEquals("Aus dem Reiter", s.center.state.value.items.single().title)
        assertEquals(0, s.seerr.calls.count { it == "movie" })
    }

    @Test fun ablageInDateien() {
        val dir = kotlin.io.path.createTempDirectory("jc-notify").toFile()
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        val files = NotificationFiles(dir, pool)
        files.write("aaaaaaaaaaaa-bbbbbbbbbbbb", "{\"x\":1}")
        files.write("../boese", "nein")
        assertEquals("{\"x\":1}", files.read("aaaaaaaaaaaa-bbbbbbbbbbbb"))
        pool.submit {}.get()
        assertEquals("{\"x\":1}", java.io.File(dir, "aaaaaaaaaaaa-bbbbbbbbbbbb.json").readText())
        assertEquals(listOf("aaaaaaaaaaaa-bbbbbbbbbbbb"), NotificationFiles(dir, pool).names())
        files.remove("aaaaaaaaaaaa-bbbbbbbbbbbb")
        pool.submit {}.get()
        assertEquals(emptyList<String>(), NotificationFiles(dir, pool).names())
        // Die Einstellungen je Profil (seit 1.2.70): "<Profil>-prefs", gelesen auch nach einem Neustart
        files.write("aaaaaaaaaaaa-prefs", "{\"system\":true}")
        files.write("aaaaaaaaaaaa-prefs2", "nein")
        pool.submit {}.get()
        assertEquals(listOf("aaaaaaaaaaaa-prefs"), NotificationFiles(dir, pool).names())
        dir.deleteRecursively()
    }

    // ---------- Mitteilungen des Systems: Zustellen und Zuruecknehmen ----------

    @Test fun anDasSystemNurNeuesUndNurAufWunsch() = runTest {
        val s = Setup()
        s.seerr.set(1, 2, 3); s.seerr.set(2, 2, 3)
        s.sync(force = true)
        s.seerr.set(1, 5, 5)
        s.sync(force = true)
        assertEquals("in der App ja, als Mitteilung des Systems nicht", emptyList<List<String>>(), s.delivered)
        assertEquals(1, s.center.state.value.items.size)
        s.center.setPreferences(s.center.preferences.copy(system = true))
        s.seerr.set(2, 5, 5)
        s.sync(force = true); s.sync(force = true)
        assertEquals(listOf(listOf("seerr-2-available")), s.delivered)
        assertEquals("mit dem Profil, zu dem sie gehoert", listOf("server|anna"), s.profiles)
    }

    @Test fun gelesenOderEntferntZuruecknehmen() = runTest {
        val s = Setup()
        for (id in 1..3) s.seerr.set(id, 2, 3)
        s.sync(force = true)
        for (id in 1..3) s.seerr.set(id, 5, 5)
        s.sync(force = true)
        assertEquals(3, s.center.state.value.items.size)
        s.center.markRead("seerr-1-available")
        s.center.markRead("seerr-1-available", false)
        s.center.markRead("seerr-1-available", false)
        s.center.remove("seerr-2-available")
        s.center.markAllRead()
        s.center.markAllRead()
        assertEquals(listOf(listOf("seerr-1-available"), listOf("seerr-2-available"), listOf("seerr-1-available", "seerr-3-available")), s.withdrawn)
        assertEquals("wieder ungelesen holt keine zurueck", emptyList<List<String>>(), s.delivered)
    }

    @Test fun alleEntfernenNimmtZurueck() = runTest {
        val s = Setup()
        s.center.setPreferences(s.center.preferences.copy(system = true))
        for (id in 1..3) s.seerr.set(id, 2, 3)
        s.sync(force = true)
        for (id in 1..3) s.seerr.set(id, 5, 5)
        s.sync(force = true)
        assertEquals("eine Zustellung fuer den Abgleich", 1, s.delivered.size)
        assertEquals(listOf("seerr-1-available", "seerr-2-available", "seerr-3-available"), s.delivered[0].sorted())
        s.center.removeAll()
        assertEquals(listOf("seerr-1-available", "seerr-2-available", "seerr-3-available"), s.withdrawn.last())
        s.sync(force = true)
        assertEquals(0, s.center.state.value.items.size)
        assertEquals(1, s.delivered.size)
        val before = s.withdrawn.size
        s.center.removeAll()
        assertEquals(before, s.withdrawn.size)
    }

    @Test fun eineAenderungEinmalAnDasSystem() = runTest {
        val s = Setup()
        s.center.setPreferences(s.center.preferences.copy(system = true))
        s.seerr.set(1, 2, 3)
        s.sync(force = true)
        s.seerr.listDelay = 150
        val first = async { s.sync(force = true) }
        delay(40)
        s.seerr.listDelay = 0
        s.seerr.titleDelay = 60
        s.seerr.set(1, 5, 5)
        listOf(first, async { s.sync(force = true) }, async { s.sync(force = true) }).awaitAll()
        assertEquals(listOf(listOf("seerr-1-available")), s.delivered)
    }

    @Test fun ausgeschaltetAuchNichtsAnDasSystem() = runTest {
        val s = Setup()
        s.center.setPreferences(s.center.preferences.copy(system = true))
        s.seerr.set(1, 2, 3); s.seerr.set(2, 1, 2)
        s.sync(force = true)
        s.seerr.set(1, 5, 5)
        s.sync(force = true)
        assertEquals(listOf(listOf("seerr-1-available")), s.delivered)
        s.center.setPreferences(s.center.preferences.copy(enabled = false))
        s.seerr.set(2, 3, 1)
        s.sync(force = true)
        s.center.setPreferences(s.center.preferences.copy(enabled = true))
        s.sync()
        assertEquals("nichts aus der ausgeschalteten Zeit", listOf(listOf("seerr-1-available")), s.delivered)
        s.seerr.set(3, 1, 2)
        s.sync(force = true)
        s.seerr.set(3, 2, 3)
        s.sync(force = true)
        assertEquals(listOf(listOf("seerr-1-available"), listOf("seerr-3-approved")), s.delivered)
        s.center.setPreferences(s.center.preferences.copy(system = false))
        s.seerr.set(3, 5, 5)
        s.sync(force = true)
        assertEquals("Mitteilungen des Systems aus: nur in der App", 2, s.delivered.size)
        assertTrue(s.ids().contains("seerr-3-available"))
    }

    @Test fun profilEntferntNimmtAlleZurueck() {
        val s = Setup()
        s.center.forget("server|ben")
        s.center.forget("server|anna", "https://melden.seerr.test")
        assertEquals(listOf<List<String>?>(null, null), s.withdrawn)
        assertEquals(listOf("server|ben", "server|anna"), s.profiles)
    }

    @Test fun angebotNurEinmalUndNichtBeiVerweigerung() {
        assertTrue(Notifications.offers(switchedOn = false, offered = false, denied = false))
        assertFalse(Notifications.offers(switchedOn = true, offered = false, denied = false))
        assertFalse(Notifications.offers(switchedOn = false, offered = true, denied = false))
        assertFalse(Notifications.offers(switchedOn = false, offered = false, denied = true))
        val s = Setup()
        s.center.markOffered()
        assertTrue(NotificationCenter(s.io).apply { activate("server|anna", "https://melden.seerr.test") }.state.value.offered)
    }

    // ---------- Mitteilungen des Systems: Inhalt und Ziel ----------

    private val systemProfile = "https://jellyfin.example.net|4f1c2e9a8b7d4c6f"
    private fun systemNote(kind: Kind = Kind.AVAILABLE, seasons: List<Int> = emptyList()): Notifications.AppNotification {
        val r = SeerrRequest(12, 5, false, null, if (seasons.isNotEmpty()) "tv" else "movie", 1002, 5, seasons, 0, 7, "anna", null, "", null, null)
        return Notifications.notificationOf(Notifications.Change(kind, r), "The Silent Tide", "/abcdefgh.jpg", 1_800_000_000_000L)
    }
    private fun message(n: Notifications.AppNotification = systemNote(), profile: String = systemProfile, lang: String = "de") =
        Notifications.systemNotificationOf(n, profile, lang)

    @Test fun inhaltUndKennung() {
        val m = message()
        assertEquals(Notifications.systemId("seerr-12-available", systemProfile), m.id)
        assertTrue(m.id.endsWith(".seerr-12-available"))
        assertEquals(m.id, message().id)
        assertNotEquals(m.id, message(systemNote(), "https://jellyfin.example.net|anderer").id)
        assertFalse(m.id.contains("jellyfin.example.net"))
        assertEquals("Dein angefragter Film ist jetzt verfügbar", m.title)
        assertEquals("„The Silent Tide“ wurde deiner Mediathek hinzugefügt und kann jetzt abgespielt werden.", m.body)
        assertEquals("verborgene Inhalte: nur die Art der Nachricht", "Neuigkeit zu einer Anfrage", m.preview)
        val en = message(systemNote(), systemProfile, "en-US")
        assertEquals("Your requested movie is now available", en.title)
        assertEquals("News about a request", en.preview)
    }

    @Test fun zielKommtUnveraendertZurueck() {
        val t = Notifications.targetOf(message().target.toJson())!!
        assertEquals(listOf<Any?>("seerr-12-available", "movie", 1002, "The Silent Tide", "/abcdefgh.jpg", SeerrState.State.AVAILABLE),
            listOf(t.id, t.mediaType, t.tmdbId, t.title, t.posterPath, t.state))
        assertEquals(SeerrState.State.APPROVED, Notifications.targetOf(message(systemNote(Kind.APPROVED)).target.toJson())!!.state)
    }

    @Test fun keineAdresseKeineKennung() {
        val text = message().let { it.target.toJson() + it.id + it.title + it.body }
        assertFalse(text.contains("jellyfin.example.net"))
        assertFalse(text.contains("4f1c2e9a8b7d4c6f"))
        assertFalse(text.lowercase().contains("connect.sid"))
    }

    @Test fun antippenNurImEigenenProfil() {
        val t = Notifications.targetOf(message().target.toJson())
        assertTrue(Notifications.belongs(t, systemProfile))
        assertFalse(Notifications.belongs(t, "https://jellyfin.example.net|anderer"))
        assertFalse(Notifications.belongs(t, null))
        assertNull(Notifications.targetOf("{}"))
        assertNull(Notifications.targetOf("null"))
        assertNull(Notifications.targetOf("{\"id\":\"seerr-1-available\",\"mediaType\":\"person\",\"tmdbId\":1,\"title\":\"t\",\"profile\":\"abcdef12\"}"))
        assertNull(Notifications.targetOf("{\"id\":\"seerr-1-available\",\"mediaType\":\"movie\",\"tmdbId\":\"keine Zahl\",\"title\":\"t\",\"profile\":\"abcdef12\"}"))
        assertNull("fremde Kennung", Notifications.targetOf("{\"id\":\"x\",\"mediaType\":\"movie\",\"tmdbId\":1,\"title\":\"t\",\"profile\":\"abcdef12\"}"))
        assertNull("eine Adresse ist kein Kennwert", Notifications.targetOf("{\"id\":\"seerr-1-available\",\"mediaType\":\"movie\",\"tmdbId\":1,\"title\":\"t\",\"profile\":\"https://server\"}"))
    }

    @Test fun neueAnfrageOhneBenutzer() {
        val r = SeerrRequest(4, 1, false, null, "movie", 1004, 2, emptyList(), 0, 9, "Anna Beispiel", null, "", null, null)
        val n = Notifications.notificationOf(Notifications.Change(Kind.NEW_REQUEST, r), "Glass Orchard", null, 1_800_000_000_000L)
        assertEquals("Anna Beispiel hat „Glass Orchard“ angefragt.", Notifications.message(n, "de"))
        val m = message(n)
        assertEquals("Neue Anfrage", m.title)
        assertEquals("„Glass Orchard“ wurde angefragt.", m.body)
        assertFalse((m.target.toJson() + m.title + m.body).contains("Anna"))
    }

    @Test fun standReistMit() {
        for ((kind, requestable) in listOf(Kind.APPROVED to false, Kind.FAILED to false, Kind.PARTIALLY_AVAILABLE to false, Kind.AVAILABLE to false,
            Kind.NEW_REQUEST to false, Kind.DECLINED to true)) {
            val t = Notifications.targetOf(message(systemNote(kind)).target.toJson())!!
            assertEquals(kind.key, Notifications.stateOf(systemNote(kind)), t.state)
            assertEquals(kind.key, requestable, SeerrState.isRequestable(Notifications.knownTitle(t).status))
            assertEquals(kind.key, requestable, SeerrState.isRequestable(Notifications.knownTitle(systemNote(kind)).status))
        }
        assertEquals(SeerrState.Media.AVAILABLE, Notifications.knownTitle(systemNote()).status)
        assertEquals("The Silent Tide", Notifications.knownTitle(systemNote()).title)
    }

    // ---------- Hinweis "Neu verfügbar" (Apple 116.11, Build116Tests.availableAnnouncementTitles / availableHintShows; test/notifications.test.js) ----------

    private fun arrival(id: String, kind: Kind, tmdb: Int, read: Boolean = false, tv: Boolean = false, title: String = "Titel $tmdb") =
        Notifications.AppNotification(id, kind, then, read, if (tv) "tv" else "movie", tmdb, title, null, emptyList(), null)

    @Test fun neuVerfuegbarTitel() {
        assertTrue(Notifications.announcesArrival(Kind.AVAILABLE) && Notifications.announcesArrival(Kind.PARTIALLY_AVAILABLE))
        for (k in listOf(Kind.APPROVED, Kind.DECLINED, Kind.FAILED, Kind.NEW_REQUEST)) assertFalse(k.key, Notifications.announcesArrival(k))
        val items = listOf(
            arrival("seerr-5-available", Kind.AVAILABLE, 55, tv = true, title = "Code of the Wild"),
            arrival("seerr-4-available", Kind.AVAILABLE, 44, read = true),
            arrival("seerr-3-approved", Kind.APPROVED, 33),
            arrival("seerr-5-partiallyAvailable", Kind.PARTIALLY_AVAILABLE, 55, tv = true, title = "Code of the Wild"),
            arrival("seerr-2-available", Kind.AVAILABLE, 22),
            arrival("seerr-1-available", Kind.AVAILABLE, 11),
        )
        val pending = listOf("seerr-5-available", "seerr-4-available", "seerr-3-approved", "seerr-5-partiallyAvailable", "seerr-2-available")
        val titles = Notifications.arrivals(pending, items)
        assertEquals("gelesen, andere Art, nicht ausstehend und derselbe Titel fallen weg", listOf("seerr-5-available", "seerr-2-available"), titles.map { it.id })
        assertEquals("erledigt ist der Titel mit allen seinen Eintraegen", setOf("seerr-5-available", "seerr-5-partiallyAvailable"),
            Notifications.arrivalIds(titles[0], items))
        assertEquals(listOf("a", "b"), Notifications.pendingArrivals(listOf("a"), listOf(arrival("b", Kind.AVAILABLE, 1), arrival("c", Kind.APPROVED, 2), arrival("a", Kind.AVAILABLE, 3))))
        assertEquals(5, Notifications.ARRIVALS_SHOWN)
    }

    @Test fun neuVerfuegbarImAbgleich() = runTest {
        val s = Setup()
        for (id in 1..4) s.seerr.set(id, 1, 2)
        s.sync(force = true)
        fun arrived() = s.center.state.value.arrived.map { it.id }.sorted()
        assertEquals(emptyList<String>(), arrived())
        s.seerr.set(1, 5, 5)
        s.seerr.set(2, 5, 5)
        s.seerr.set(3, 3, 2) // abgelehnt: kein Hinweis
        s.sync(force = true)
        assertEquals(listOf("seerr-1-available", "seerr-2-available"), arrived())
        assertEquals("die Oberflaeche bekommt ihn mit jeder Aenderung", arrived(), s.changes.last().arrived.map { it.id }.sorted())
        s.center.arrivedHandled("seerr-2-available")
        assertEquals("nur dieser Titel", listOf("seerr-1-available"), arrived())
        assertFalse("der Eintrag bleibt ungelesen", s.center.state.value.items.first { it.id == "seerr-2-available" }.read)
        s.sync(force = true)
        assertEquals("ein weiterer Abgleich bringt den erledigten nicht zurueck", listOf("seerr-1-available"), arrived())
        s.center.markRead("seerr-1-available")
        assertEquals("gelesen: kein Hinweis mehr", emptyList<String>(), arrived())
        s.center.markRead("seerr-1-available", false)
        assertEquals("wieder ungelesen holt ihn nicht zurueck", emptyList<String>(), arrived())
        s.seerr.set(4, 5, 5)
        s.sync(force = true)
        assertEquals(listOf("seerr-4-available"), arrived())
        s.center.remove("seerr-4-available")
        assertEquals("entfernt: kein Hinweis mehr", emptyList<String>(), arrived())
        s.seerr.set(5, 1, 2)
        s.seerr.set(6, 1, 2)
        s.sync(force = true)
        s.seerr.set(5, 5, 5)
        s.seerr.set(6, 5, 5)
        s.sync(force = true)
        assertEquals(2, arrived().size)
        s.center.arrivedHandled()
        assertEquals("ohne Kennung: alle (Stapel geschlossen, \"Alle schließen\")", emptyList<String>(), arrived())
        assertEquals("die Eintraege bleiben ungelesen (1, 2, die Ablehnung 3, 5 und 6)", 5, s.center.state.value.unread)
    }

    @Test fun neuVerfuegbarAusProfilwechselNeustart() = runTest {
        val s = Setup()
        s.seerr.set(1, 1, 2)
        s.sync(force = true)
        s.seerr.set(1, 5, 5)
        s.sync(force = true)
        assertEquals(1, s.center.state.value.arrived.size)
        s.center.setPreferences(s.center.preferences.copy(enabled = false))
        assertTrue("aus: kein Hinweis", s.center.state.value.arrived.isEmpty())
        s.center.setPreferences(s.center.preferences.copy(enabled = true))
        assertEquals("wieder an: der ausstehende steht wieder da (wie Apple: nur verborgen)", 1, s.center.state.value.arrived.size)
        s.center.activate("server|ben", "https://melden.seerr.test")
        assertTrue("anderes Profil: nichts vom vorigen", s.center.state.value.arrived.isEmpty())
        s.center.activate("server|anna", "https://melden.seerr.test")
        assertTrue("zurueck: der Hinweis gehoerte dem Augenblick", s.center.state.value.arrived.isEmpty())
        assertEquals("der Eintrag ist noch da", 1, s.center.state.value.unread)
        // Neustart der App: derselbe Bestand, aber nichts steht mehr aus
        val again = NotificationCenter(s.io)
        again.activate("server|anna", "https://melden.seerr.test")
        assertEquals(1, again.state.value.unread)
        assertTrue(again.state.value.arrived.isEmpty())
        s.center.forget("server|anna", "https://melden.seerr.test")
        assertTrue(s.center.state.value.arrived.isEmpty())
    }

    @Test fun hinweisStapelLage() {
        // Zugeklappt: oberste Karte oben, die Kanten je 8 tiefer (Unterkanten), kleiner von unten; die Knoepfe hinter der obersten
        val closed = HintStack.layout(listOf(72f, 72f, 90f, 72f, 72f), 48f, 0f)
        assertEquals(listOf(0f, 8f, -2f, 16f, 16f), closed.cards.map { it.y })
        assertEquals(listOf(1f, 0.94f, 0.88f, 0.88f, 0.88f), closed.cards.map { Math.round(it.scale * 100) / 100f })
        assertEquals("so hoch wie die oberste und zwei Kanten", 72f + 16f, closed.height)
        assertEquals(24f, closed.buttonY)
        // Aufgeklappt: untereinander mit 8, darunter die Knoepfe
        val open = HintStack.layout(listOf(72f, 72f, 90f, 72f, 72f), 48f, 1f)
        assertEquals(listOf(0f, 80f, 160f, 258f, 338f), open.cards.map { it.y })
        assertTrue(open.cards.all { it.scale == 1f })
        assertEquals(418f, open.buttonY)
        assertEquals(418f + 48f, open.height)
        // Dazwischen stufenlos (eine Bewegung, umkehrbar)
        val half = HintStack.layout(listOf(72f, 72f), 48f, 0.5f)
        assertEquals(44f, half.cards[1].y)
        assertEquals(0.97f, half.cards[1].scale, 1e-4f)
        // Ein Titel: keine Knoepfe, keine Kanten
        val one = HintStack.layout(listOf(70f), null, 0f)
        assertEquals(70f, one.height)
        assertTrue(HintStack.layout(emptyList(), null, 1f).cards.isEmpty())
        // Zugeschnitten: von einer Kante nur der Streifen unter der Karte davor, aufgeklappt nichts
        assertEquals(0f, HintStack.clipTop(0, 72f, 0f))
        assertEquals(72f - 8f / 0.94f, HintStack.clipTop(1, 72f, 0f), 1e-3f)
        assertEquals(72f - 8f / 0.88f, HintStack.clipTop(2, 72f, 0f), 1e-3f)
        assertEquals(0f, HintStack.clipTop(1, 72f, 1f))
    }
}

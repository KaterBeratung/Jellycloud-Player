package dev.jellycloud.player.app

import dev.jellycloud.player.app.CastState.AskKind
import dev.jellycloud.player.app.CastState.ErrorCode
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Bitrate
import dev.jellycloud.player.core.CastRules
import dev.jellycloud.player.core.CastServer
import dev.jellycloud.player.core.Handoff
import dev.jellycloud.player.core.Media
import dev.jellycloud.player.core.MediaSource
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.core.PlaybackPlanner
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.core.TrackWish
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

private val KITCHEN = CastDevice("tv", "Küche", "Chromecast")
private val BEDROOM = CastDevice("tv2", "Schlafzimmer", "Netflix")
private const val SAFE = "https://jf.example"
private const val HOUR = 3_600_000L

/**
 * Ablauf der Uebertragung (`CastHub`, Plan-Chromecast.md Abschnitte 3 bis 7) mit nachgebautem Fernseher, Google Cast und Server (`FakeTv.kt`), in virtueller
 * Zeit mit den echten Fristen: Verbinden, Laden, Warteschlange, Befehle, Uebernahme aus dem Player und zurueck, Verbindungsabbruch, Wiederanschluss und
 * Abmelden. Dazu die Augenblicke, in denen zwei Dinge zugleich geschehen. Vorbild: test/google-cast-flow.test.js.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CastHubTest {
    private val language = Locale.getDefault()
    private val apps = mutableListOf<App>()

    @Before fun deutsch() = Locale.setDefault(Locale.GERMANY)

    @After fun ohneToken() {
        Locale.setDefault(language)
        for (app in apps) {
            assertFalse("kein Token im Protokoll", app.log.any { "geheim" in it || "Videos" in it })
            assertFalse("kein Token in der Ablage", "geheim" in app.kept.orEmpty())
        }
    }

    /** Alles, was die Tests nebeneinander laufen lassen, sofort und auf einem Faden wie der Hauptthread. */
    private val TestScope.main get() = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
    /** Die Uhr beginnt nicht bei 0: eine Stunde vor dem Start gibt es auch. */
    private val TestScope.clock: () -> Long get() = { 100 * HOUR + testScheduler.currentTime }
    private fun TestScope.tv() = Tv(main, clock) { shelf[it] }

    /** Was der Server hat; Fernseher und App fragen beide ihn. */
    private var shelf: Map<String, BaseItem> = ITEMS
    /** Neben jedem Titel kommt eine Untertiteldatei dazu: der Server zaehlt die Spuren ab jetzt anders, ein Fernseher erst, wenn er neu laedt. */
    private fun addFiles() { shelf = shelf.mapValues { it.value.withFileBeside() } }
    private fun change(id: String, change: (MediaSource) -> MediaSource) {
        shelf = shelf + (id to shelf.getValue(id).let { it.copy(mediaSources = it.mediaSources!!.map(change)) })
    }

    /**
     * Die App mit zwei Fernsehern. at: unter welchen Adressen welcher Server antwortet; kept: was sie sich zuletzt gemerkt hat; resumes: diese Verbindung nimmt
     * die Bibliothek von selbst wieder auf, sobald sie offen ist.
     */
    private inner class App(
        private val test: TestScope, val tv: Tv = test.tv(), val tv2: Tv = test.tv(), override var server: TvServer? = TvServer(tv), override var prefs: AppPrefs = AppPrefs(),
        url: String = HOME, other: String? = null, private val at: Map<String, String> = mapOf(HOME to "S1"), var kept: String? = null, private val limit: Bitrate.Network? = null,
        override val isHere: Boolean = true, private val resumes: CastDevice? = null, private val opens: Boolean = true,
    ) : CastHome {
        override val account = StoredAccount(url, "Zuhause", "nutzer", "Nutzer", "", deviceId = "handy", serverId = "s1", alternateUrl = other)
        private val scope = CoroutineScope(test.main.coroutineContext + Job(test.backgroundScope.coroutineContext[Job]))
        val library = TvLibrary(test.main, mapOf(KITCHEN to tv, BEDROOM to tv2))
        val online = MutableStateFlow(true)
        val log = mutableListOf<String>()
        /** Wie oft Google Cast geoeffnet wurde. */
        var opened = 0
        val here = mutableListOf<PlayRequest>()
        var isExpired = false

        override suspend fun open(): CastDevices? {
            opened++
            return library.takeIf { opens }?.also { resumes?.let(it::back) }
        }
        override suspend fun network() = limit
        override suspend fun resolve(host: String) = emptyList<String>()
        override suspend fun probe(url: String) = at[url]?.let { CastRules.Found(it) }
        override suspend fun isExpired(server: CastServer, e: Exception) = isExpired
        override fun playHere(request: PlayRequest) { here += request }
        override fun log(text: String) { log += text }

        val hub = CastHub(scope, this, CastMemory({ kept }) { kept = it }, online, now = test.clock)
        val state get() = hub.state.value
        val states = mutableListOf<CastState>()
        /** Was die App von der letzten Uebertragung des ersten Kontos noch weiss. */
        val remembered get() = CastMemory({ kept }) {}.last("nutzer")

        init {
            apps += this
            scope.launch { hub.state.collect { states += it } }
            hub.accountChanged(server)
        }

        fun <T : Any> until(what: String, ms: Long = 5_000, value: () -> T?): T {
            val end = test.testScheduler.currentTime + ms
            while (true) {
                test.runCurrent()
                value()?.let { return it }
                if (test.testScheduler.currentTime >= end) throw AssertionError("Zeit um: $what (${state.phase}, ${state.session?.nowPlaying?.id}, Fehler ${state.error?.code}, Protokoll $log)")
                test.advanceTimeBy(5)
            }
        }
        fun await(what: String, ms: Long = 5_000, ok: () -> Boolean) { until(what, ms) { true.takeIf { ok() } } }
        fun phase(phase: CastPhase, ms: Long = 5_000) { await("Phase $phase", ms) { state.phase == phase } }
        fun asks(kind: AskKind) = until("Frage $kind", 30_000) { state.ask?.takeIf { it.kind == kind } }
        fun fails(code: ErrorCode, ms: Long = 30_000) = until("Fehler $code", ms) { state.error?.takeIf { it.code == code } }
        fun runs(id: String) { await("$id laeuft") { state.phase == CastPhase.PLAYING && itemId == id } }
        fun settled(what: String) { await(what) { state.tracks?.busy == false } }

        /** Waehlt ein Geraet der Liste. */
        fun pick(device: CastDevice = KITCHEN) {
            if (state.devices.isEmpty()) {
                hub.search(true)
                test.runCurrent()
                hub.search(false)
            }
            hub.connect(device.id)
        }
        fun connect(device: CastDevice = KITCHEN) {
            pick(device)
            phase(CastPhase.READY)
        }
        fun play(request: PlayRequest) {
            hub.play(request)
            runs(request.item.id)
        }
        /** Schickt den Titel; geladen ist er noch nicht. */
        fun send(request: PlayRequest) {
            val n = tv.plays.size
            hub.play(request)
            await("geschickt") { tv.plays.size > n }
        }

        val itemId get() = state.session?.nowPlaying?.id
        /** Die Karte: welche Nummern sie anbietet und wo der Haken steht. */
        val card get() = state.tracks!!.let { listOf(it.audio.map(CastState.Track::index), it.subtitles.map(CastState.Track::index), it.audioIndex, it.subtitleIndex) }
        val seconds get() = Math.round(state.session!!.positionTicks.toDouble() / SEC)
        val launches get() = tv.asked.filter { it == "LAUNCH" || it == "STOP" }

        /** Die App ist zu; was sie noch schickte, ist hinaus. */
        fun close() {
            library.drop()
            scope.cancel()
        }
    }

    private fun request(id: String, audio: Int? = null, subtitles: Int? = null, source: String? = null, partsOf: String? = null, fromStart: Boolean = false) =
        PlayRequest(ITEMS[id]?.copy(mediaSources = null) ?: BaseItem(id, "Weg", "Movie"), TrackWish.Choice(source, audio, subtitles), fromStart = fromStart, partsOf = partsOf)

    /** Jemand anderes laesst dort etwas laufen. */
    private fun Tv.foreign() {
        start()
        load("e3", 60 * SEC)
    }

    // ---------- Google Cast oeffnen, Suche ----------

    @Test fun ohneGoogleCastNichts() = runTest {
        val app = App(this, isHere = false)
        assertFalse(app.state.available)
        app.hub.connect("tv")
        app.hub.stop()
        app.hub.setVolume(0.5)
        runCurrent()
        assertEquals(CastPhase.OFF, app.state.phase)
        assertFalse(app.hub.takes(request("film")))
    }

    /** Ab dem Oeffnen sammelt Googles Bibliothek eigene Nutzungsdaten: deshalb erst, wenn jemand sie braucht. */
    @Test fun googleCastOeffnetSichErstMitDerListe() = runTest {
        val app = App(this)
        assertTrue("das Symbol ist trotzdem da", app.state.available)
        advanceTimeBy(60_000)
        assertEquals("nicht beim Start", 0, app.opened)
        app.hub.search(true)
        runCurrent()
        app.hub.search(false)
        app.hub.search(true)
        runCurrent()
        assertEquals("einmal", 1, app.opened)
        app.connect()
        app.play(request("film"))
        val kept = app.kept
        app.close()

        assertEquals("die eigene Uebertragung laeuft vielleicht noch", 1, App(this, tv = app.tv, kept = kept).also { runCurrent() }.opened)
        advanceTimeBy(13 * HOUR)
        assertEquals("nach 13 Stunden nicht mehr", 0, App(this, tv = app.tv, kept = kept).also { runCurrent() }.opened)
    }

    @Test fun googleCastLaesstSichNichtOeffnen() = runTest {
        val app = App(this, opens = false)
        app.hub.search(true)
        runCurrent()
        assertEquals(listOf(true, null, CastPhase.OFF), listOf(app.state.nothingFound, app.state.error, app.state.phase))
        assertEquals(listOf("Suche ohne Geraet: die Bibliothek laesst sich nicht oeffnen"), app.log)
        app.hub.search(true) // "Erneut suchen"
        runCurrent()
        assertEquals(2, app.opened)
    }

    @Test fun suchtNurBeiOffenerListe() = runTest {
        val app = App(this)
        app.hub.search(true)
        runCurrent()
        assertEquals(listOf(true), app.library.searches)
        app.library.devices.value = emptyList()
        advanceTimeBy(4_900)
        assertFalse(app.state.nothingFound)
        advanceTimeBy(200)
        assertTrue("nach 5 s ohne Fund", app.state.nothingFound)
        assertEquals("und warum, steht im Protokoll", listOf("Suche ohne Geraet: nachgebaut"), app.log)
        app.hub.search(true)
        assertFalse(app.state.nothingFound)
        advanceTimeBy(6_000)
        assertFalse("Geraete sind da", app.state.nothingFound)
        app.online.value = false
        runCurrent()
        assertTrue(app.state.noNetwork)
        app.hub.search(false)
        assertFalse(app.state.searching)
        assertEquals(listOf(true, true, false), app.library.searches)
        assertEquals("welchen Empfaenger das Konto verlangt", CastRules.RECEIVER, app.library.receiver)
    }

    @Test fun geraeteBehaltenIhrenPlatz() = runTest {
        val app = App(this)
        app.hub.search(true)
        runCurrent()
        val attic = CastDevice("attic", "Dachboden")
        app.library.devices.value = listOf(KITCHEN)
        runCurrent()
        app.library.devices.value = listOf(attic, BEDROOM, KITCHEN.copy(detail = "YouTube"))
        runCurrent()
        assertEquals(listOf("tv", "attic", "tv2"), app.state.devices.map { it.id })
        assertEquals("neue Angaben zum selben Geraet", "YouTube", app.state.devices.first().detail)
        app.library.devices.value = listOf(attic, BEDROOM)
        runCurrent()
        assertEquals(listOf("attic", "tv2"), app.state.devices.map { it.id })
    }

    // ---------- Verbinden ----------

    @Test fun verbinden() = runTest {
        val app = App(this)
        assertFalse(app.hub.takes(request("film")))
        app.pick()
        assertEquals(listOf(CastPhase.CONNECTING, KITCHEN, null, false), listOf(app.state.phase, app.state.device, app.state.session, app.state.connected))
        app.phase(CastPhase.READY)
        assertEquals(listOf("LAUNCH"), app.tv.asked)
        assertEquals("wer ein Geraet gewaehlt hat, will dort schauen", listOf(true, false), listOf(app.hub.takes(request("film")), app.hub.takes(request("film").copy(here = true))))
        assertEquals(CastVolume(0.5, muted = false, fixed = false, step = 0.05), app.state.volume)
        assertTrue("verbinden allein schickt dem Empfaenger noch kein Token", app.tv.got.isEmpty())

        App(this, tv = app.tv).connect()
        assertEquals("laeuft schon", listOf("LAUNCH"), app.tv.asked)
    }

    @Test fun verbindenScheitert() = runTest {
        val app = App(this)
        app.tv.isOff = true
        app.pick()
        assertEquals(listOf("Küche", null), app.fails(ErrorCode.UNREACHABLE).let { listOf(it.device, it.title) })
        assertEquals(CastPhase.OFF, app.state.phase)
        app.tv.isOff = false
        for ((why, code) in listOf(CastEnd.LAUNCH to ErrorCode.LAUNCH, CastEnd.REFUSED to ErrorCode.REFUSED)) {
            app.tv.refuses = why
            app.pick()
            assertNull("ein neuer Versuch raeumt den alten Fehler weg", app.state.error)
            app.fails(code)
        }
    }

    @Test fun abbrechenUndEinAnderesGeraet() = runTest {
        val app = App(this)
        app.library.gate = CompletableDeferred()
        app.pick()
        app.pick() // ein zweiter Tipp
        app.hub.disconnect()
        assertEquals(listOf(CastPhase.OFF, null), listOf(app.state.phase, app.state.error))
        app.pick()
        app.pick(BEDROOM)
        app.library.gate!!.complete(Unit)
        app.phase(CastPhase.READY)
        advanceTimeBy(1_000)
        assertEquals("der ueberholte Versuch aendert nichts mehr", listOf(BEDROOM, null, 0), listOf(app.state.device, app.state.error, app.tv.libraries.size))
    }

    // ---------- Abspielen ----------

    @Test fun film() = runTest {
        val app = App(this, prefs = AppPrefs(maxBitrateMbps = 8))
        app.connect()
        app.hub.play(request("film", audio = 2, subtitles = 4))
        app.phase(CastPhase.LOADING)
        app.runs("film")
        assertEquals(listOf(listOf("film", 600.0, "film-4k", 2, 4)), app.tv.plays)
        val m = app.tv.got.single()
        assertEquals(listOf(HOME, "geheim", "nutzer", "handy", "S1", "12.4.0", "Kueche", "8000000"),
            listOf("serverAddress", "accessToken", "userId", "deviceId", "serverId", "serverVersion", "receiverName", "maxBitrate").map { (m[it] as JsonPrimitive).content })
        val s = app.state
        assertEquals(listOf(true, true, false, "Iron Meridian", "Küche", 600L), listOf(s.mine, s.canSeek, s.hasNext, s.session?.nowPlaying?.name, s.session?.deviceName, app.seconds))
        assertEquals(CastState.Tracks(s.tracks!!.audio, s.tracks!!.subtitles, 2, 4), s.tracks)
        assertEquals(listOf(listOf(1, 2), listOf(3, 4, 5)), listOf(s.tracks!!.audio.map { it.index }, s.tracks!!.subtitles.map { it.index }))
        app.tv.finish()
        app.phase(CastPhase.READY)
        assertNull(app.state.session?.nowPlaying)
        assertEquals("das Ende meldet die App: vom Empfaenger nimmt es der Server nicht", listOf(listOf("film", 5400L, "Chromecast", "Kueche")), app.server!!.stops)
        app.play(request("film", fromStart = true))
        assertEquals("von vorn", 0.0, app.tv.plays[1][1])
        assertFalse("Stop" in app.tv.commands)
    }

    @Test fun datenrate() = runTest {
        fun sent(mbps: Int = 0, limit: Bitrate.Network? = null): String? {
            val app = App(this, prefs = AppPrefs(maxBitrateMbps = mbps), limit = limit)
            app.connect()
            app.play(request("film"))
            return app.tv.sent("maxBitrate").single()
        }
        assertEquals("immer eine Zahl", "120000000", sent())
        assertEquals("von unterwegs die Grenze des Servers", "11000000", sent(limit = Bitrate.Network(home = false, limitBps = 11_000_000)))
        assertEquals("4000000", sent(mbps = 4, limit = Bitrate.Network(home = false, limitBps = 11_000_000)))
    }

    /** Der Empfaenger laedt einen Titel, zu dem er nichts sagt, vielleicht irgendwann doch noch: er beginnt neu, ohne dass die App "getrennt" zeigt. */
    @Test fun haengenderTitelVerdraengtDenNaechstenNicht() = runTest {
        val app = App(this)
        app.connect()
        app.tv.loadMs = 100 * HOUR
        app.send(request("film"))
        app.tv.loadMs = 5
        app.play(request("other"))
        assertEquals(listOf("LAUNCH", "STOP", "LAUNCH"), app.launches)
        assertEquals(listOf("film", "other,part2,part3"), app.tv.plays.map { it[0] })
        assertNull(app.state.error)
        assertFalse(app.states.dropWhile { it.phase == CastPhase.OFF }.any { it.phase == CastPhase.OFF || it.phase == CastPhase.LOST || it.volume == null && it.connected })
        app.hub.toggle()
        assertEquals("der neue Empfaenger gehoert zur Verbindung", "Pause", app.tv.commands.last())
    }

    @Test fun zweiTippsUndEinAndererTitel() = runTest {
        val app = App(this)
        app.connect()
        app.tv.loadMs = 200
        app.hub.play(request("film"))
        app.hub.play(request("film"))
        app.await("geschickt") { app.tv.plays.isNotEmpty() }
        app.play(request("other"))
        advanceTimeBy(30_000)
        assertEquals("der erste Versuch ist vergessen", listOf(listOf("film", "other,part2,part3"), CastPhase.PLAYING, "other", null),
            listOf(app.tv.plays.map { it[0] }, app.state.phase, app.itemId, app.state.error))
    }

    @Test fun filmAusMehrerenDateien() = runTest {
        val app = App(this, prefs = AppPrefs(autoPlayNext = false))
        app.connect()
        app.play(request("part2", partsOf = "other"))
        assertEquals("die Teile danach gehen immer mit", "part2,part3", app.tv.plays[0][0])
        app.tv.finish()
        app.runs("part3")
        assertFalse(app.state.hasNext)
    }

    @Test fun abspielenWartetAufDieVerbindung() = runTest {
        val app = App(this)
        app.pick()
        app.play(request("film"))
        assertEquals(1, app.tv.plays.size)
    }

    @Test fun derEigeneServerNenntDenTitelNicht() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        app.hub.play(request("unbekannt"))
        assertEquals("Weg", app.fails(ErrorCode.LOAD).title)
        assertEquals("dort laeuft weiter, was lief", listOf(CastPhase.PLAYING, "film", 1), listOf(app.state.phase, app.itemId, app.tv.plays.size))
        app.hub.dismissError()
        app.isExpired = true
        app.hub.play(request("unbekannt"))
        advanceTimeBy(1_000)
        assertNull("eine abgelaufene Anmeldung sagt die App selbst", app.state.error)
    }

    // ---------- Adressen und Fehler ----------

    @Test fun naechsteAdresse() = runTest {
        val app = App(this, other = SAFE, at = mapOf(HOME to "S1", SAFE to "S1"))
        app.tv.reaches = { it == SAFE }
        app.connect()
        app.hub.play(request("film"))
        app.phase(CastPhase.PLAYING, 30_000)
        assertEquals("auf dem Server nichts gehoert", listOf(HOME, SAFE), app.tv.sent("serverAddress"))
        app.play(request("other"))
        app.hub.toggle()
        assertEquals("sie gilt auch beim naechsten Mal", listOf(SAFE, SAFE), app.tv.sent("serverAddress").drop(2))
    }

    @Test fun derFernseherErreichtDenServerNirgends() = runTest {
        val app = App(this)
        app.tv.reaches = { false }
        app.connect()
        app.hub.play(request("film", audio = 2))
        assertEquals(listOf("Küche", "Iron Meridian"), app.fails(ErrorCode.SERVER).let { listOf(it.device, it.title) })
        assertEquals(CastPhase.READY, app.state.phase)
        app.tv.reaches = { true }
        app.hub.retry()
        app.runs("film")
        assertEquals(listOf(listOf("film", 600.0, "film-4k", 2, -1), null), listOf(app.tv.plays.last(), app.state.error))

        app.tv.reaches = { false }
        app.hub.play(request("e1"))
        app.fails(ErrorCode.SERVER)
        assertEquals("der Titel davor ist auch weg", listOf(CastPhase.READY, null), listOf(app.state.phase, app.itemId))
        app.hub.failedHere()
        val here = app.here.single()
        assertEquals(listOf("e1", 0L, "e1-1", true), listOf(here.item.id, here.startTicks, here.choice.mediaSourceId, here.here))
    }

    @Test fun gemeldetUndDochNicht() = runTest {
        val app = App(this)
        app.connect()
        app.tv.loadMs = 14_000
        app.hub.play(request("film"))
        app.phase(CastPhase.PLAYING, 20_000)
        app.tv.loadMs = 100 * HOUR
        val since = testScheduler.currentTime
        app.hub.play(request("other"))
        app.fails(ErrorCode.MEDIA, 120_000)
        app.tv.loading?.cancel()
        assertTrue("er hat sich beim Server gemeldet: dann wartet die App laenger", testScheduler.currentTime - since >= 60_000)
        assertEquals("dieselbe Adresse nicht noch einmal", 2, app.tv.plays.size)
        assertEquals(CastPhase.READY, app.state.phase)
        app.tv.load("other")
        app.runs("other")
        assertEquals("doch noch: dann laeuft er eben, und der Fehler ist hinfaellig", listOf(true, null), listOf(app.state.mine, app.state.error))
    }

    @Test fun derServerLehntAb() = runTest {
        val app = App(this, other = SAFE, at = mapOf(HOME to "S1", SAFE to "S1"))
        app.connect()
        for (type in listOf("connectionerror", "playbackerror")) {
            val since = testScheduler.currentTime
            app.tv.reaches = { main.launch { delay(2); app.tv.say(type) }; false }
            app.hub.play(request("other"))
            assertEquals("Paper Moons", app.fails(ErrorCode.MEDIA).title)
            assertTrue("ohne die Frist abzuwarten", testScheduler.currentTime - since < 1_000)
            app.tv.reaches = { true }
            app.hub.retry()
            app.runs("other")
        }
        assertEquals("er hat geantwortet: kein Neustart, keine andere Adresse", listOf(4, listOf("LAUNCH")), listOf(app.tv.plays.size, app.launches))
    }

    @Test fun unverschluesseltNurNachZustimmung() = runTest {
        val tv = tv()
        tv.reaches = { it == HOME }
        val app = App(this, tv, server = TvServer(tv, SAFE), url = SAFE, at = mapOf(HOME to "S1", SAFE to "S1"))
        app.connect()
        app.hub.play(request("film"))
        app.asks(AskKind.PLAIN)
        assertEquals(listOf(SAFE), tv.sent("serverAddress"))
        app.hub.answer(false)
        app.fails(ErrorCode.SERVER)
        app.hub.retry()
        app.asks(AskKind.PLAIN)
        app.hub.play(request("other"))
        assertNull("die Frage gehoerte zum Titel davor", app.state.ask)
        app.asks(AskKind.PLAIN)
        app.hub.answer(true)
        app.runs("other")
        assertEquals(HOME, tv.sent("serverAddress").last())
        app.states.clear()
        app.play(request("film"))
        assertFalse("einmal je Server", app.states.any { it.ask != null })
    }

    @Test fun zuletztHttpJetztHttps() = runTest {
        val tv = tv()
        val at = mapOf(HOME to "S1", SAFE to "S1")
        val app = App(this, tv, at = at)
        app.connect()
        app.play(request("film"))
        app.close()
        tv.quit()
        val later = App(this, tv, server = TvServer(tv, SAFE), url = SAFE, other = HOME, at = at, kept = app.kept)
        later.connect()
        later.play(request("other"))
        assertEquals("erst https, ohne zu fragen", listOf(SAFE, false), listOf(tv.sent("serverAddress").last(), later.states.any { it.ask != null }))
        later.hub.stop()
        tv.reaches = { false }
        later.connect()
        later.hub.play(request("film"))
        later.asks(AskKind.PLAIN)
        later.hub.answer(false)
        later.fails(ErrorCode.SERVER)
        assertEquals("die zweite unverschluesselte fragt nicht noch einmal", listOf(SAFE, null), listOf(tv.sent("serverAddress").last(), later.state.ask))
    }

    @Test fun beendenWaehrendDesLadens() = runTest {
        val app = App(this)
        app.connect()
        app.tv.loadMs = 100 * HOUR
        app.send(request("film"))
        app.hub.stop()
        assertEquals("die Anzeige ist gleich weg", CastPhase.OFF, app.state.phase)
        app.await("der Empfaenger ist aus") { app.tv.sessionId == null }
        advanceTimeBy(60_000)
        assertEquals(listOf(CastPhase.OFF, null, listOf("PlayNow", "Stop")), listOf(app.state.phase, app.state.error, app.tv.commands))
    }

    @Test fun verbindungWegWaehrendDesLadens() = runTest {
        val app = App(this)
        app.connect()
        app.tv.loadMs = 500
        app.send(request("film"))
        app.library.cut()
        app.phase(CastPhase.LOST)
        advanceTimeBy(3_000)
        app.library.back(KITCHEN)
        app.runs("film")
        assertEquals("nicht zweimal gestartet", listOf(1, null), listOf(app.tv.plays.size, app.state.error))
    }

    /** Ein zweiter Tipp auf den Titel, der schon laedt: er bleibt der eine, wartet aber ab jetzt nicht laenger als ein neuer. */
    @Test fun nochEinTippOhneVerbindung() = runTest {
        val app = App(this)
        app.connect()
        app.tv.loadMs = 100 * HOUR
        app.send(request("film"))
        app.library.cut()
        advanceTimeBy(60_000)
        assertEquals("wie lange es die Bibliothek versucht, ist ihre Sache", listOf(CastPhase.LOST, null), listOf(app.state.phase, app.state.error))
        app.hub.play(request("film"))
        assertEquals("Iron Meridian", app.fails(ErrorCode.UNREACHABLE, 10_500).title)

        for ((taps, plays) in listOf(listOf("film") to listOf("film"), listOf("e1", "film") to listOf("film"), listOf("e1") to listOf("film", "e1,e2,e3"))) {
            val again = App(this)
            again.connect()
            again.tv.loadMs = 500
            again.send(request("film"))
            again.library.cut()
            taps.forEach { again.hub.play(request(it)) }
            advanceTimeBy(3_000)
            again.library.back(KITCHEN)
            again.runs(taps.last())
            advanceTimeBy(20_000)
            assertEquals("$taps: der letzte gilt, und die Frist ist vorbei", listOf(plays, CastPhase.PLAYING, taps.last(), null),
                listOf(again.tv.plays.map { it[0] }, again.state.phase, again.itemId, again.state.error))
        }
    }

    /** Der Empfaenger hatte ihn schon, und ohne Verbindung hat ihn dort jemand beendet: von selbst beginnt er nicht noch einmal. */
    @Test fun ohneVerbindungDortBeendet() = runTest {
        for (isKnown in listOf(true, false)) {
            val app = App(this)
            app.connect()
            app.tv.loadMs = 100 * HOUR
            app.send(request("film"))
            if (isKnown) app.tv.begin("film")
            app.library.cut()
            if (!isKnown) app.tv.begin("film")
            app.tv.report("PLAYING")
            app.tv.end()
            app.library.back(KITCHEN)
            assertEquals("Iron Meridian", app.fails(ErrorCode.LOST).title)
            advanceTimeBy(20_000)
            assertEquals(listOf(CastPhase.READY, 1), listOf(app.state.phase, app.tv.plays.size))
            app.tv.loadMs = 5
            app.hub.retry()
            app.runs("film")
        }
    }

    // ---------- Folgen ----------

    @Test fun serieLaeuftVonSelbstWeiter() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        assertEquals(listOf("e1,e2,e3", true), listOf(app.tv.plays[0][0], app.state.hasNext))
        app.tv.finish(2_000)
        runCurrent()
        assertEquals("dazwischen steht schon die naechste da", listOf(CastPhase.LOADING, "e2", 0L), listOf(app.state.phase, app.itemId, app.seconds))
        app.runs("e2")
        app.tv.finish()
        app.runs("e3")
        app.settled("ihre Spuren")
        assertEquals("ueberall Deutsch, auch wo es an anderer Stelle steht: nichts neu geladen", listOf(false, 1), listOf(app.state.hasNext, app.tv.plays.size))
        app.tv.finish()
        app.phase(CastPhase.READY)
    }

    @Test fun naechsteFolgeMitAnderenSpuren() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.tv.finish()
        app.await("neu gestartet") { app.tv.plays.size == 2 }
        assertEquals("Englisch steht dort an erster Stelle", listOf("e2,e3", 0.0, "e2-1", 1, 3), app.tv.plays[1])
        app.runs("e2")
        assertEquals(1, app.state.tracks?.audioIndex)
        assertEquals("jeder Eintrag einmal", listOf("e1", "e2"), app.server!!.reads)
    }

    /** Der Server setzt gerade aus, wenn die naechste Folge beginnt: ihre Spuren und die gewaehlte Sprache kommen nach. */
    @Test fun naechsteFolgeWaehrendEinesAussetzers() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.server!!.drops = 2
        app.tv.finish()
        app.runs("e2")
        advanceTimeBy(4_000)
        assertEquals(listOf(null, 1), listOf(app.state.tracks, app.tv.plays.size))
        app.await("neu gestartet", 15_000) { app.tv.plays.size == 2 }
        assertEquals(listOf("e2,e3", "e2-1", 1, 3), app.tv.plays[1].let { listOf(it[0], it[2], it[3], it[4]) })
        app.runs("e2")
        assertEquals(listOf(1, null), listOf(app.state.tracks?.audioIndex, app.state.error))
    }

    /** Dabei ist auch die Verbindung zum Fernseher weg: danach gilt, was er inzwischen zeigt, nicht die Stelle von vorher. */
    @Test fun naechsteFolgeWaehrendDieVerbindungWegIst() = runTest {
        fun away(meanwhile: Tv.() -> Unit) = App(this).also { app ->
            app.connect()
            app.play(request("e1", audio = 2, subtitles = 3))
            app.server!!.drops = 1
            app.tv.finish()
            app.runs("e2")
            app.library.cut()
            advanceTimeBy(4_000) // der Server antwortet wieder
            assertEquals(listOf(CastPhase.LOST, 1), listOf(app.state.phase, app.tv.plays.size))
            app.tv.meanwhile()
            advanceTimeBy(100)
            app.library.back(KITCHEN)
            app.await("neu gestartet") { app.tv.plays.size == 2 }
        }
        val paused = away { report("PAUSED", at = 300) }
        assertEquals(listOf("e2,e3", 300.0, "e2-1", 1, 3), paused.tv.plays[1])
        paused.phase(CastPhase.PAUSED)
        val further = away { finish(0) }
        assertEquals("schon bei Folge 3", listOf("e3", 0.1, "e3-1", 2, 3), further.tv.plays[1])
        further.runs("e3")
        assertEquals(listOf(2, null), listOf(further.tv.plays.size, further.state.error))
    }

    /** Endet die Folge, waehrend der Server aussetzt, und beginnt jemand sie neu, gilt die neue Wahl; was fuer die alte noch wartete, greift nicht mehr ein. */
    @Test fun neuBegonnenWaehrendEinesAussetzers() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.server!!.drops = 1
        app.tv.finish()
        app.runs("e2")
        app.tv.end()
        app.phase(CastPhase.READY)
        app.play(request("e2", audio = 2, subtitles = -1))
        advanceTimeBy(10_000)
        app.settled("ihre Spuren")
        assertEquals(listOf(2, 2, -1), listOf(app.tv.plays.size, app.state.tracks?.audioIndex, app.state.tracks?.subtitleIndex))
    }

    /** "Naechste Folge" misslingt, weil der Server gerade aussetzt: die laufende bekommt ihre Spuren und die gewaehlte Sprache danach trotzdem. */
    @Test fun weiterWaehrendEinesAussetzers() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.server!!.drops = 2
        app.tv.finish()
        app.runs("e2")
        app.hub.next()
        app.fails(ErrorCode.LOAD)
        app.runs("e2")
        app.await("neu gestartet", 15_000) { app.tv.plays.size == 2 }
        assertEquals(listOf("e2,e3", "e2-1", 1, 3), app.tv.plays[1].let { listOf(it[0], it[2], it[3], it[4]) })
        app.runs("e2")
        assertEquals(1, app.state.tracks?.audioIndex)
    }

    /** Die naechste Folge waere zu laden, kommt beim Fernseher aber nicht an: die laufende laeuft ungestoert weiter, und ihre Spuren sind gleich da. */
    @Test fun weiterKommtNichtAn() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.server!!.drops = 1
        app.tv.loses = 1
        app.tv.finish()
        app.runs("e2")
        app.hub.next()
        app.fails(ErrorCode.SERVER)
        app.settled("ihre Spuren")
        advanceTimeBy(30_000)
        app.runs("e2")
        assertEquals("so, wie das Geraet sie spielt", listOf(2, 3), listOf(app.state.tracks?.audioIndex, app.state.tracks?.subtitleIndex))
        assertEquals("fuer die gewaehlte Sprache beginnt der Empfaenger nicht von selbst neu", listOf(2, listOf("LAUNCH")), listOf(app.tv.plays.size, app.launches))
        app.tv.finish()
        app.runs("e3")
    }

    @Test fun naechsteFolgeNurMitAndererTextspur() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e2", audio = 2, subtitles = 3))
        app.tv.text = 4 // so hiesse seine Spur hier nicht
        app.tv.finish()
        app.runs("e3")
        app.settled("ihre Spuren")
        assertEquals("das Geraet schaltet sie um, ohne neu zu laden", listOf(1, 3, 1, 3), listOf(app.tv.plays.size, app.tv.text, app.state.tracks?.audioIndex, app.state.tracks?.subtitleIndex))
        assertEquals("TRACKS [3]", app.tv.asked.last())
    }

    @Test fun ohneNaechsteFolgeAutomatisch() = runTest {
        val app = App(this, prefs = AppPrefs(autoPlayNext = false))
        app.connect()
        app.play(request("e1", audio = 2))
        assertEquals(listOf("e1", true), listOf(app.tv.plays[0][0], app.state.hasNext))
        app.hub.next()
        app.phase(CastPhase.LOADING)
        app.hub.next() // ein zweiter Tipp
        app.runs("e2")
        assertEquals(listOf(listOf("e2", 1)), app.tv.plays.drop(1).map { listOf(it[0], it[3]) })
        app.tv.finish()
        app.phase(CastPhase.READY)
    }

    @Test fun zwischenZweiFolgenKommtNichtsMehr() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        app.tv.finish(null)
        advanceTimeBy(10_000)
        assertEquals(CastPhase.LOADING, app.state.phase)
        app.phase(CastPhase.READY, 15_000)
        app.play(request("e1"))
        app.tv.report("IDLE", "CANCELLED") // am Fernseher
        app.phase(CastPhase.READY)
        assertNull(app.state.error)
    }

    @Test fun dieNaechsteFolgeLaesstSichNichtAbspielen() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        app.tv.finish(null)
        app.tv.say("playbackerror")
        assertEquals(CastRules.titleOf(EPISODES[1]), app.fails(ErrorCode.MEDIA).title)
        assertEquals(CastPhase.READY, app.state.phase)
        app.hub.retry()
        app.runs("e2")
        assertEquals(listOf("e2,e3", 0.0), app.tv.plays[1].take(2))
    }

    @Test fun folgenwechselWaehrendEinesBefehls() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        app.tv.isDeaf = true
        app.hub.seekTo(1_700 * SEC)
        app.hub.toggle()
        app.hub.setSubtitles(4)
        assertEquals(listOf(CastPhase.PAUSED, 1_700L, 4, true), listOf(app.state.phase, app.seconds, app.state.tracks?.subtitleIndex, app.state.tracks?.busy))
        app.tv.load("e3")
        app.await("Folge 3") { app.state.tracks != null && app.itemId == "e3" }
        val own = listOf(CastPhase.PLAYING, 0L, -1, false)
        assertEquals("sie beginnt mit ihrem eigenen Stand", own, listOf(app.state.phase, app.seconds, app.state.tracks?.subtitleIndex, app.state.tracks?.busy))
        advanceTimeBy(6_000)
        assertEquals(-1, app.state.tracks?.subtitleIndex)
    }

    // ---------- Befehle ----------

    @Test fun befehle() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        app.hub.toggle()
        assertEquals(CastPhase.PAUSED, app.state.phase)
        assertEquals(listOf("PlayNow", "Pause"), app.tv.commands)
        app.hub.skip(-30)
        assertEquals("die Anzeige springt sofort", 570L, app.seconds)
        assertEquals(listOf<Double?>(570.0), app.tv.seeks.map { it?.let(Math::rint) })

        app.tv.isDeaf = true
        app.hub.toggle()
        app.hub.seekTo(9_999 * SEC)
        assertEquals("nie hinter das Ende", listOf(CastPhase.PLAYING, 5_400L), listOf(app.state.phase, app.seconds))
        advanceTimeBy(3_100)
        assertEquals("nicht bestaetigt: es gilt wieder der Stand des Geraets", listOf(CastPhase.PAUSED, 570L), listOf(app.state.phase, app.seconds))
    }

    @Test fun beimZiehenGehtNurDerLetzteWertHinaus() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        for (to in listOf(100, 200, 300, 400)) app.hub.seekTo(to * SEC)
        for (level in listOf(0.6, 0.7, 0.9)) app.hub.setVolume(level)
        assertEquals(listOf<Any>(400L, 0.9), listOf(app.seconds, app.state.volume!!.level))
        advanceTimeBy(2_000)
        assertEquals(listOf<Double?>(100.0, 400.0), app.tv.seeks)
        assertEquals(listOf(2, 0.9, 0.9), listOf(app.tv.asked.count { it == "VOLUME" }, app.tv.volume.level, app.state.volume!!.level))
    }

    @Test fun ton() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        app.tv.report("PAUSED", at = 321.5)
        app.hub.setAudio(2)
        app.hub.setAudio(1) // bis er da ist, zaehlt kein zweiter Wechsel
        app.hub.setSubtitles(4)
        assertEquals(listOf(CastPhase.LOADING, 2, true, 3_215_000_000), listOf(app.state.phase, app.state.tracks?.audioIndex, app.state.tracks?.busy, app.state.session?.positionTicks))
        app.phase(CastPhase.PAUSED)
        assertEquals("er laedt an seiner Stelle neu und bleibt in der Pause", listOf(listOf("PlayNow", "PlayNow", "Pause"), listOf("e1,e2,e3", 321.5, "e1-1", 2, -1), "PAUSED"),
            listOf(app.tv.commands, app.tv.plays[1], app.tv.state))
        assertEquals(listOf(2, false), listOf(app.state.tracks?.audioIndex, app.state.tracks?.busy))
        advanceTimeBy(5_000)
        assertEquals("das Ende des alten Ladens ist keins", listOf(CastPhase.PAUSED, 0), listOf(app.state.phase, app.server!!.stops.size))
    }

    @Test fun untertitel() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        fun pick(index: Int): List<Any?> {
            val n = app.tv.got.size
            app.hub.setSubtitles(index)
            app.settled("Untertitel $index")
            return listOf(app.state.tracks?.subtitleIndex, app.tv.text, app.tv.commands.drop(n).joinToString())
        }
        assertEquals(listOf(4, 4, "SetSubtitleStreamIndex"), pick(4))
        assertEquals(listOf(3, 3, "SetSubtitleStreamIndex"), pick(3))
        assertEquals("die Textspur blieb nach dem Laden an: die App schaltet sie ab", listOf(5, null, "PlayNow"), pick(5))
        assertEquals("TRACKS []", app.tv.asked.last())
        assertEquals(listOf(-1, null, "PlayNow"), pick(-1))
        assertEquals(listOf(4, 4, "SetSubtitleStreamIndex"), pick(4))
        assertEquals(listOf(-1, null, "SetSubtitleStreamIndex"), pick(-1))

        app.tv.show(3) // jemand stellt sie am Fernseher um
        app.await("von dort") { app.state.tracks?.subtitleIndex == 3 }
        app.tv.isDeaf = true
        app.hub.setSubtitles(4)
        assertEquals(listOf(4, true), listOf(app.state.tracks?.subtitleIndex, app.state.tracks?.busy))
        app.settled("nicht bestaetigt")
        assertEquals("es gilt, was das Geraet zeigt", 3, app.state.tracks?.subtitleIndex)
        app.hub.setSubtitles(77)
        assertEquals("eine Spur, die es nicht gibt", false, app.state.tracks?.busy)
    }

    @Test fun neuerTitelOhneUntertitel() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film", subtitles = 4))
        app.play(request("other", subtitles = -1))
        app.await("die Textspur des alten verschwindet") { app.tv.text == null && app.state.tracks?.busy == false }
        assertEquals(-1, app.state.tracks?.subtitleIndex)
    }

    @Test fun dieWahlGehtZurNaechstenFolgeMit() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        app.hub.setAudio(2)
        app.settled("Ton")
        app.hub.setSubtitles(3)
        app.settled("Untertitel")
        app.tv.finish()
        app.await("Folge 2") { app.tv.plays.size == 3 }
        assertEquals(listOf(1, 3), app.tv.plays[2].drop(3))
    }

    // ---------- Am Server kommt eine Untertiteldatei dazu ----------

    /** Gewaehlt auf der Detailseite oder gelaufen im Player: auf dem Fernseher laeuft dieselbe Spur, auch wenn sie dort inzwischen anders heisst. */
    @Test fun neueDateiVorDemLaden() = runTest {
        val film = ITEMS.getValue("film")
        val streams = film.mediaSources!![0].streams
        val requests = listOf(
            PlayRequest(film, TrackWish.Choice("film-4k", 2, 4, streams = streams)),
            PlayRequest(film, TrackWish.Choice("film-4k", streams = streams), startTicks = 0, playing = Media.StreamChoice(2, 4)),
        )
        addFiles()
        for (request in requests) {
            val app = App(this)
            app.connect()
            app.play(request)
            assertEquals(listOf("film-4k", 3, 5), app.tv.plays.single().drop(2))
            assertEquals(listOf("eng", "eng"), app.tv.heard)
            assertEquals(listOf(listOf(2, 3), listOf(0, 4, 5, 6), 3, 5), app.card)
        }
    }

    /** Der Player durfte nicht umwandeln lassen und bot nur an, was in der Datei steckt. Auf dem Fernseher steht wie immer alles zur Wahl. */
    @Test fun neueDateiUndEinePlayerOhneUmwandeln() = runTest {
        change("film") { s -> s.copy(mediaStreams = listOf(MediaStream(0, "Audio", "ac3", language = "spa", isExternal = true)) + s.streams.map { it.copy(index = it.index + 1) }) }
        val film = shelf.getValue("film")
        val request = PlayRequest(film.copy(mediaSources = film.mediaSources!!.map(TrackWish::playable)), TrackWish.Choice("film-4k", streams = film.mediaSources!![0].streams),
            startTicks = 0, playing = Media.StreamChoice(3, 5))
        addFiles()
        val app = App(this)
        app.connect()
        app.play(request)
        assertEquals(listOf(listOf("film-4k", 4, 6), listOf("eng", "eng")), listOf(app.tv.plays.single().drop(2), app.tv.heard))
        assertEquals(listOf(1, 3, 4), app.card[0])
    }

    /** Vor dem Neuladen liest die App den Eintrag frisch: sonst liefe unter "Englisch" Deutsch, und die Karte sagte es nicht. */
    @Test fun neueDateiVorDemSpurwechsel() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        addFiles()
        app.hub.setAudio(2)
        app.settled("Ton")
        assertEquals(listOf(listOf("e1-1", 3, -1), listOf("eng", null)), listOf(app.tv.plays[1].drop(2), app.tv.heard))
        assertEquals("die Karte zaehlt jetzt auch so", listOf(listOf(2, 3), listOf(0, 4, 5, 6), 3, -1), app.card)

        addFiles()
        app.hub.setSubtitles(6) // die im Bild
        app.settled("Untertitel im Bild")
        assertEquals("auch der Ton zieht mit", listOf(listOf("e1-1", 4, 7), listOf("eng", "eng")), listOf(app.tv.plays[2].drop(2), app.tv.heard))
        app.hub.setSubtitles(5)
        app.settled("Textspur")
        assertEquals(listOf("eng", "ger"), app.tv.heard)
        app.tv.finish()
        app.await("Folge 2") { app.tv.plays.size == 5 }
        app.runs("e2")
        assertEquals("die naechste Folge bekommt dieselben beschrieben", listOf("eng", "ger"), app.tv.heard)
    }

    /** Was der Server inzwischen als seine Vorgabe nennt, hat ihm der Empfaenger gemeldet: gewaehlt bleibt gewaehlt. */
    @Test fun nachDemSpurwechselGiltDieVorgabeVonDavor() = runTest {
        change("e1") { s -> s.copy(mediaStreams = s.streams.map { if (it.index == 1) it.copy(language = "fre") else it }, defaultAudioStreamIndex = 1) }
        change("e2") { it.copy(defaultAudioStreamIndex = 2) }
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        assertEquals(listOf("fre", null), app.tv.heard)
        app.hub.setAudio(2)
        app.settled("Ton")
        change("e1") { it.copy(defaultAudioStreamIndex = 2) }
        for (index in listOf(5, -1)) {
            app.hub.setSubtitles(index)
            app.settled("Untertitel im Bild und wieder aus")
        }
        app.tv.finish()
        app.await("Folge 2") { app.tv.plays.size == 5 }
        app.runs("e2")
        assertEquals("nicht deren Vorgabe Deutsch", "eng", app.tv.heard[0])
    }

    /** Der Fernseher begann die naechste Folge in einer anderen Fassung als gewollt, und dabei blieb es: eine Wahl danach meint deren Spuren. */
    @Test fun spurwechselInEinerAnderenFassungAlsGewollt() = runTest {
        val streams = ITEMS.mapValues { it.value.mediaSources!![0].streams }
        for ((id, hd) in listOf("e1" to streams.getValue("e1"), "e2" to streams.getValue("e2"))) {
            shelf = shelf + (id to ITEMS.getValue(id).copy(mediaSources = listOf(MediaSource("$id-1", "4K", mediaStreams = streams.getValue("e1")), MediaSource("$id-hd", "HD", mediaStreams = hd))))
        }
        val app = App(this)
        app.connect()
        app.play(request("e1", source = "e1-hd"))
        app.server!!.drops = 1
        app.tv.loses = 1
        app.tv.finish()
        app.runs("e2")
        app.hub.next()
        app.fails(ErrorCode.SERVER)
        app.settled("ihre Spuren")
        assertEquals("die Spuren von \"4K\"", listOf(listOf(1, 2), listOf(3, 4, 5), 1, -1), app.card)
        app.hub.setAudio(2)
        app.await("neu geladen", 20_000) { app.state.tracks?.busy == false }
        assertEquals(listOf(listOf("e2-1", 2, -1), listOf("eng", null)), listOf(app.tv.plays.last().drop(2), app.tv.heard))
    }

    /** Antwortet der Server nicht oder nicht gleich, laedt der Fernseher mit dem Stand, den die App hat. */
    @Test fun spurwechselOhneAntwortDesServers() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        app.server!!.silent += "e1"
        app.hub.setAudio(2)
        app.settled("Ton")
        app.server!!.gate = CompletableDeferred()
        app.hub.setSubtitles(5)
        advanceTimeBy(2_900)
        assertEquals(2, app.tv.plays.size)
        app.settled("Untertitel im Bild")
        assertEquals(listOf(listOf(2, -1), listOf(2, 5)), app.tv.plays.drop(1).map { it.drop(3) })
        assertEquals(listOf(CastPhase.PLAYING, null), listOf(app.state.phase, app.state.error))
    }

    /** Waehlt eine andere Tonspur; den Eintrag dazu nennt der eigene Server erst nach 2 s, und then geschieht kurz davor. */
    private fun TestScope.pickSlowly(app: App, index: Int = 2, then: () -> Unit = {}) {
        val answer = CompletableDeferred<Unit>()
        app.server!!.gate = answer
        app.hub.setAudio(index)
        advanceTimeBy(1_980)
        then()
        advanceTimeBy(20)
        answer.complete(Unit)
    }

    /** Solange der eigene Server antwortet, laeuft der Titel dort weiter: neu geladen geht er weiter, wo er inzwischen ist. */
    @Test fun spurwechselSpringtNichtZurueck() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        /** Bei welcher Sekunde er neu geladen wird. */
        fun at(index: Int): Any? {
            val n = app.tv.plays.size
            pickSlowly(app, index)
            app.await("neu geladen") { app.tv.plays.size == n + 1 && app.state.tracks?.busy == false }
            return app.tv.plays.last()[1]
        }
        assertEquals(602.0, at(2))
        app.tv.isDeaf = true
        app.hub.seekTo(1_700 * SEC)
        assertEquals("auch nach einem Sprung, den das Geraet noch nicht bestaetigt hat", 1_702.0, at(1))
        app.tv.report("PAUSED", at = 900)
        assertEquals("angehalten bleibt er stehen", 900.0, at(2))
    }

    /** Endet der Titel dort, bevor der eigene Server antwortet, laedt er nicht noch einmal: es gilt, was dort laeuft, und die Wahl geht an die naechste Folge. */
    @Test fun spurwechselWaehrendDerTitelEndet() = runTest {
        fun change(then: Tv.() -> Unit): App {
            val app = App(this, tv = tv())
            app.connect()
            app.play(request("e1"))
            pickSlowly(app) { app.tv.then() }
            return app
        }
        for (ms in listOf(5L, 60L)) { // die naechste laeuft schon, oder sie kommt erst noch
            val app = change { finish(ms) }
            app.await("Folge 2") { app.tv.plays.size == 2 && app.state.tracks?.busy == false }
            app.runs("e2")
            assertEquals("Englisch steht dort an erster Stelle", listOf(listOf("e1,e2,e3", "e2,e3"), listOf("eng", null), listOf(1, -1)),
                listOf(app.tv.plays.map { it[0] }, app.tv.heard, app.card.drop(2)))
        }
        val ended = change { end() }
        ended.phase(CastPhase.READY)
        val taken = change { load("e2", token = "fremd") } // jemand anderes, sogar mit der naechsten Folge
        taken.phase(CastPhase.PLAYING)
        advanceTimeBy(5_000)
        for (app in listOf(ended, taken)) assertEquals(listOf(1, app === ended, null), listOf(app.tv.plays.size, app.state.mine, app.state.error))
    }

    /** "Hier fortsetzen" und ein anderes Geraet. */
    @Test fun neueDateiVorDemUmzug() = runTest {
        val apps = List(2) { App(this) }
        for (app in apps) {
            app.connect()
            app.play(request("film", audio = 2, subtitles = 4, source = "film-hd"))
        }
        addFiles()
        val (here, there) = apps
        here.hub.here()
        val r = here.here.single()
        val read = PlaybackPlanner.running(r.choice, r.playing).inside(shelf.getValue("film").mediaSources!![1]) // so liest sie der Player
        assertEquals(listOf(3, 5), listOf(read.audioIndex, read.subtitleIndex))
        there.pick(BEDROOM)
        there.await("umgezogen") { there.tv2.plays.isNotEmpty() }
        there.runs("film")
        assertEquals(listOf(listOf("film-hd", 3, 5), listOf("eng", "eng")), listOf(there.tv2.plays.single().drop(2), there.tv2.heard))
    }

    /** Die laufende Fassung gibt es am Server nicht mehr: in der anderen gilt deren eigene Vorgabe, nicht eine, die nach den Spuren der alten gezaehlt ist. */
    @Test fun umzugWennDieLaufendeFassungWegIst() = runTest {
        val turned = mapOf(1 to "eng", 2 to "ger")
        change("film") { s -> if (s.id == "film-hd") s else s.copy(mediaStreams = s.streams.map { it.copy(language = turned[it.index] ?: it.language) }, defaultAudioStreamIndex = 1) }
        val app = App(this)
        app.connect()
        app.play(request("film", audio = 2, source = "film-hd"))
        assertEquals(listOf("eng", null), app.tv.heard)
        shelf = shelf + ("film" to shelf.getValue("film").let { it.copy(mediaSources = it.mediaSources!!.take(1)) })
        app.pick(BEDROOM)
        app.await("umgezogen") { app.tv2.plays.isNotEmpty() }
        app.runs("film")
        assertEquals(listOf(listOf("film-4k", 1, -1), listOf("eng", null)), listOf(app.tv2.plays.single().drop(2), app.tv2.heard))
    }

    /** Die App beginnt neu, das Geraet zaehlt noch nach der Liste, die es beim Laden bekam: bis es neu laedt, gilt die auch in der Karte. */
    @Test fun neueDateiVorDemNeustart() = runTest {
        change("e1") { s -> s.copy(mediaStreams = s.streams.map { if (it.isSubtitle) it.copy(deliveryUrl = "/Videos/e1?ApiKey=geheim") else it }) } // `ohneToken`
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.close()
        addFiles()

        val again = App(this, tv = app.tv, kept = app.kept, resumes = KITCHEN)
        again.runs("e1")
        again.settled("die Spuren")
        assertEquals(listOf(listOf(1, 2), listOf(3, 4, 5), 2, 3), again.card)
        again.hub.setSubtitles(4)
        again.settled("Untertitel")
        assertEquals("die Textspur, die in der Karte steht, ohne neu zu laden", listOf(listOf("eng", "eng"), 1, 4), listOf(app.tv.heard, app.tv.plays.size, again.state.tracks?.subtitleIndex))
        again.hub.setAudio(1)
        again.settled("Ton")
        assertEquals(listOf(listOf("e1-1", 2, 5), listOf("ger", "eng")), listOf(app.tv.plays[1].drop(2), app.tv.heard))
        assertEquals("ab jetzt zaehlen beide neu", listOf(listOf(2, 3), listOf(0, 4, 5, 6), 2, 5), again.card)
    }

    /** Mit der naechsten Folge geht mit, was lief, auch wenn der Server bei ihrem Beginn noch nicht antwortet. */
    @Test fun neueDateiVorDemNeustartUndDerNaechstenFolge() = runTest {
        for (drops in listOf(0, 3)) {
            shelf = ITEMS
            val app = App(this)
            app.connect()
            app.play(request("e1", audio = 2, subtitles = 3))
            app.close()
            addFiles()

            val again = App(this, tv = app.tv, kept = app.kept, server = TvServer(app.tv).also { it.drops = drops }, resumes = KITCHEN)
            again.runs("e1")
            if (drops == 0) again.settled("die Spuren")
            app.tv.finish()
            again.await("Folge 2, $drops", 60_000) { app.tv.plays.size == 2 }
            again.runs("e2")
            assertEquals("$drops", listOf(listOf("e2-1", 2, 4), listOf("eng", "ger")), listOf(app.tv.plays[1].drop(2), app.tv.heard))
        }
    }

    /** Auch eine Folge, die von selbst begann, wird mit ihrer Liste gemerkt. */
    @Test fun neueDateiNachDerNaechstenFolge() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        app.tv.finish()
        app.runs("e2")
        app.settled("ihre Spuren")
        app.close()
        addFiles()

        val again = App(this, tv = app.tv, kept = app.kept, resumes = KITCHEN)
        again.runs("e2")
        again.settled("die Spuren")
        assertEquals(listOf(1, listOf(1, 2), 2), listOf(app.tv.plays.size) + again.card.let { listOf(it[0], it[2]) })
    }

    /** Begann die Folge erst, als die App zu war, oder stammt die Ablage aus der Zeit davor, gilt die Liste des Servers. */
    @Test fun neustartOhneGemerkteSpurliste() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.close()
        CastMemory({ app.kept }) { app.kept = it }.run { note(last("nutzer")!!.copy(itemId = null, source = null)) }
        val older = App(this, tv = app.tv, kept = app.kept, resumes = KITCHEN)
        older.runs("e1")
        older.settled("die Spuren")
        assertEquals(listOf(listOf(1, 2), listOf(3, 4, 5), 2, 3), older.card)
        older.close()

        app.tv.finish()
        advanceTimeBy(100)
        val later = App(this, tv = app.tv, kept = app.kept, resumes = KITCHEN)
        later.runs("e2")
        later.settled("die Spuren")
        assertEquals(listOf(listOf(1, 2), listOf(3), 2, 3), later.card)
    }

    /** Eine Datei, die der Server erst zum Abspielen las (.strm): beim Laden gab es keine Liste, also gilt auch hier die des Servers. */
    @Test fun neustartNachEinerErstDabeiGelesenenDatei() = runTest {
        change("e1") { it.copy(mediaStreams = emptyList()) }
        val app = App(this)
        app.connect()
        app.send(request("e1"))
        shelf = ITEMS
        app.runs("e1")
        assertEquals("Ton und Untertitel waehlt der Server", listOf("e1-1", null, null), app.tv.plays.single().drop(2))
        app.close()

        val again = App(this, tv = app.tv, kept = app.kept, resumes = KITCHEN)
        again.runs("e1")
        again.settled("die Spuren")
        assertEquals(listOf(listOf(1, 2), listOf(3, 4, 5), 1, -1), again.card)
    }

    // ---------- Lautstaerke ----------

    @Test fun lautstaerkeGiltSofortUndSpringtNicht() = runTest {
        val app = App(this)
        app.connect()
        app.hub.setVolume(0.6)
        assertEquals(0.6, app.state.volume!!.level, 0.0)
        // Eine Meldung von unterwegs: der Regler bleibt, wo der Finger ihn hat, danach gilt das Geraet
        app.library.volume.value = app.tv.volume.copy(level = 0.45)
        runCurrent()
        assertEquals(0.6, app.state.volume!!.level, 0.0)
        app.library.volume.value = app.tv.volume.copy(level = 0.58)
        advanceTimeBy(1_100)
        assertEquals(0.58, app.state.volume!!.level, 0.0)

        app.hub.setMuted(true)
        assertTrue(app.state.volume!!.muted)
        app.hub.setVolume(0.5)
        assertTrue("leiser bleibt stumm", app.state.volume!!.muted)
        app.hub.setVolume(0.7)
        assertFalse("lauter hebt es auf", app.state.volume!!.muted)
        advanceTimeBy(1_100)
        assertEquals(CastVolume(0.7, muted = false, fixed = false, step = 0.05), app.tv.volume)

        app.library.volume.value = app.tv.volume.copy(fixed = true)
        val n = app.tv.asked.size
        app.hub.setVolume(0.1)
        advanceTimeBy(1_100)
        assertEquals("nur mit der Fernbedienung regelbar", listOf<Any>(0.7, n), listOf(app.state.volume!!.level, app.tv.asked.size))
    }

    @Test fun lautstaerketasten() = runTest {
        val app = App(this)
        assertFalse("nicht verbunden: sie gelten hier", app.hub.volumeKey(up = true, pressed = true))
        app.tv.volume = app.tv.volume.copy(level = 0.98)
        app.connect()
        assertTrue(app.hub.volumeKey(up = true, pressed = true))
        assertTrue("auch das Loslassen, sonst zeigte das System seinen Regler", app.hub.volumeKey(up = true, pressed = false))
        advanceTimeBy(200)
        assertEquals(1.0, app.tv.volume.level, 0.0)
        assertTrue(app.hub.volumeKey(up = false, pressed = true))
        advanceTimeBy(1_100)
        assertEquals(0.95, app.tv.volume.level, 1e-9)
        app.library.volume.value = app.tv.volume.copy(fixed = true)
        assertFalse(app.hub.volumeKey(up = true, pressed = true))
        app.library.volume.value = app.tv.volume
        app.library.cut()
        runCurrent()
        assertFalse("die Verbindung ist weg", app.hub.volumeKey(up = true, pressed = true))
    }

    // ---------- Uebernahme und zurueck ----------

    @Test fun ausDemPlayer() = runTest {
        val app = App(this)
        var handed = 0
        val request = PlayRequest(ITEMS.getValue("film"), TrackWish.Choice("film-hd"), startTicks = 1234 * SEC)
        val handover = { handed++; assertEquals("erst verbinden", 1, app.tv.libraries.size); request }
        app.hub.search(true)
        app.tv.isOff = true
        app.hub.takeOver("tv", "Iron Meridian", handover)
        assertNull("er laeuft im Player weiter und ist nicht verloren", app.fails(ErrorCode.UNREACHABLE).title)
        assertEquals("scheitert es, wird nichts uebergeben", 0, handed)
        app.tv.isOff = false
        app.hub.takeOver("tv", "Iron Meridian", handover)
        app.runs("film")
        assertEquals(listOf(1, listOf(listOf("film", 1234.0, "film-hd", 1, -1))), listOf(handed, app.tv.plays))
        app.hub.takeOver("tv", "Paper Moons") { PlayRequest(ITEMS.getValue("other"), startTicks = 0) }
        app.runs("other")
        app.hub.takeOver("tv", "Serie") { null } // hier laeuft inzwischen nichts mehr
        advanceTimeBy(1_000)
        assertEquals(listOf("other", 2), listOf(app.itemId, app.tv.plays.size))
    }

    /** Der Player ist zu, bevor das Geraet bereit ist: dort fragt nichts mehr nach ihm, und nichts, was auf ihn wartete, loest die Verbindung. */
    @Test fun derPlayerSchliesstVorDerUebernahme() = runTest {
        var handed = 0
        val app = App(this)
        app.tv.foreign()
        app.hub.search(true)
        app.hub.takeOver("tv", "Iron Meridian") { handed++; null }
        assertEquals(CastPhase.CONNECTING, app.state.phase)
        app.hub.dropTakeOver()
        app.phase(CastPhase.PLAYING)
        advanceTimeBy(20_000)
        assertEquals(listOf(0, true, false), listOf(handed, app.states.all { it.ask == null }, app.state.mine))

        app.hub.takeOver("tv", "Iron Meridian") { handed++; null }
        app.asks(AskKind.REPLACE)
        app.hub.dropTakeOver() // waehrend der Frage
        runCurrent()
        assertEquals(listOf(null, 0, CastPhase.PLAYING), listOf(app.state.ask, handed, app.state.phase))

        val own = App(this)
        own.connect()
        own.play(request("film"))
        own.library.cut()
        own.phase(CastPhase.LOST)
        own.hub.takeOver("tv", "Paper Moons") { handed++; null }
        own.hub.dropTakeOver()
        advanceTimeBy(30_000)
        assertEquals("die eigene Uebertragung wartet weiter auf die Bibliothek", listOf(CastPhase.LOST, null, 0), listOf(own.state.phase, own.state.error, handed))
        own.library.back(KITCHEN)
        own.runs("film")

        own.hub.play(request("other"))
        own.runs("other")
        own.hub.dropTakeOver()
        assertEquals("ohne Player gibt es nichts zu verwerfen", CastPhase.PLAYING, own.state.phase)
    }

    @Test fun hierFortsetzen() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film", audio = 2, source = "film-hd"))
        app.tv.report("PAUSED", at = 900)
        app.hub.here()
        assertEquals("dort ist gleich Schluss", CastPhase.OFF, app.state.phase)
        val r = app.here.single()
        assertEquals(listOf("film", "film-hd", 2, 900 * SEC, true, false), listOf(r.item.id, r.choice.mediaSourceId, r.playing?.audioIndex, r.startTicks, r.here, app.hub.takes(r)))
        app.await("der Empfaenger ist aus") { app.tv.sessionId == null }
        assertEquals("Stop", app.tv.commands.last())
    }

    @Test fun beendenUndGleichNeuVerbinden() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        app.hub.stop()
        assertEquals(CastPhase.OFF, app.state.phase)
        app.connect()
        assertEquals("erst anhalten, dann den Empfaenger beenden; die neue Verbindung wartet darauf", listOf(listOf("PlayNow", "Stop"), listOf("LAUNCH", "STOP", "LAUNCH")),
            listOf(app.tv.commands, app.launches))
        assertTrue("der Empfaenger hat das Ende gemeldet", app.server!!.stops.isEmpty())
        assertNull("wer selbst beendet, braucht keine Meldung", app.state.error)
        assertFalse(app.tv.isOff)
    }

    @Test fun beendenUndDieVerbindungReisst() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        app.hub.stop()
        app.library.cut()
        advanceTimeBy(6_000)
        assertEquals(listOf(CastPhase.OFF, null), listOf(app.state.phase, app.state.error))
        app.pick()
        app.await("wieder verbunden") { app.state.connected }
    }

    /** Der Server hat das Ende nicht vom Empfaenger: krumme Stelle, beendet mitten im Titel, auch in der Mitteilung des Systems (USER). */
    @Test fun dasEndeMeldetDieApp() = runTest {
        val app = App(this)
        app.tv.rest = 0.25
        val ends = listOf<Pair<Int, () -> Unit>>(
            700 to { app.hub.stop() },
            800 to { app.tv.end() },
            900 to { app.tv.quit() },
            1000 to { app.tv.quit(CastEnd.USER) },
        )
        for ((at, end) in ends) {
            if (!app.state.connected) app.connect()
            app.play(request("film"))
            app.tv.report("PAUSED", at = at)
            end()
            app.await("$at gemeldet", 10_000) { app.server!!.stops.size > ends.indexOfFirst { it.first == at } }
            app.await("$at zu Ende") { app.itemId == null }
        }
        assertEquals(ends.map { (at) -> listOf("film", at.toLong(), "Chromecast", "Kueche") }, app.server!!.stops)
    }

    /** Die Bibliothek haelt eine Verbindung: das alte Geraet endet zuerst, dann geht es auf dem neuen an derselben Stelle weiter. */
    @Test fun einAnderesGeraet() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film", audio = 2))
        app.tv.report(at = 700)
        app.tv2.isOff = true
        app.pick(BEDROOM)
        assertEquals(listOf(CastPhase.CONNECTING, "Schlafzimmer"), listOf(app.state.phase, app.state.device?.name))
        val e = app.fails(ErrorCode.UNREACHABLE)
        assertEquals("scheitert es, sagt es die App und kennt den Titel", listOf("Schlafzimmer", "Iron Meridian", CastPhase.OFF), listOf(e.device, e.title, app.state.phase))
        assertEquals(listOf(listOf("PlayNow", "Stop"), null), listOf(app.tv.commands, app.tv.sessionId))
        app.tv2.isOff = false
        app.hub.retry()
        app.runs("film")
        assertEquals(BEDROOM, app.state.device)
        assertEquals(listOf("film", 700.0, "film-4k", 2, -1), app.tv2.plays.single())
        app.hub.dismissError()

        app.tv.foreign()
        app.pick()
        assertEquals("Iron Meridian", app.asks(AskKind.REPLACE).next)
        app.hub.answer(false)
        advanceTimeBy(1_000)
        assertEquals("was dort laeuft, bleibt", listOf("e3", false, 2), listOf(app.itemId, app.state.mine, app.tv.got.size))
    }

    // ---------- Fremde Uebertragung ----------

    @Test fun fremdeUebertragung() = runTest {
        val app = App(this)
        app.tv.foreign()
        app.pick()
        app.phase(CastPhase.PLAYING)
        app.await("mit dem Eintrag des Servers") { app.state.session?.nowPlaying?.seriesName == "Harbor Lights" }
        assertEquals(listOf(false, null, false, true), listOf(app.state.mine, app.state.tracks, app.state.hasNext, app.state.canSeek))
        app.hub.toggle()
        app.hub.seekTo(300 * SEC)
        app.hub.setAudio(2)
        app.hub.next()
        runCurrent()
        assertEquals("nur ueber den Medienstand", listOf(listOf("PAUSE", "SEEK 300000"), "PAUSED"), listOf(app.tv.asked, app.tv.state))
        app.hub.disconnect()
        advanceTimeBy(1_000)
        assertEquals("kein Wort an den Empfaenger, er laeuft weiter", listOf(CastPhase.OFF, 0, true), listOf(app.state.phase, app.tv.got.size, app.tv.sessionId != null))
        assertNull(app.state.error)
    }

    @Test fun fragtVorDemErsetzen() = runTest {
        val app = App(this)
        app.tv.foreign()
        app.pick()
        app.phase(CastPhase.PLAYING)
        app.hub.play(request("film"))
        val ask = app.asks(AskKind.REPLACE)
        assertEquals(listOf(CastRules.titleOf(EPISODES[2]), "Iron Meridian"), listOf(ask.title, ask.next))
        app.hub.answer(false)
        advanceTimeBy(100)
        assertEquals(listOf(0, CastPhase.PLAYING, false), listOf(app.tv.got.size, app.state.phase, app.state.mine))
        app.hub.play(request("film"))
        app.asks(AskKind.REPLACE)
        app.hub.play(request("other"))
        app.await("die Frage gilt dem neuen") { app.state.ask?.next == "Paper Moons" }
        app.hub.answer(true)
        app.await("ersetzt") { app.state.mine && app.itemId == "other" && app.state.phase == CastPhase.PLAYING }
        assertEquals(1, app.tv.plays.size)

        val second = App(this)
        second.tv.foreign()
        second.hub.search(true)
        var handed = 0
        second.hub.takeOver("tv", "Iron Meridian") { handed++; null }
        assertEquals("Iron Meridian", second.asks(AskKind.REPLACE).next)
        second.hub.answer(false)
        advanceTimeBy(1_000)
        assertEquals("der Player laeuft weiter", 0, handed)
    }

    /** Die Verbindung reisst, waehrend die Frage offen ist: der Player schliesst erst, wenn sie wieder steht, und lange wartet niemand. */
    @Test fun dieVerbindungReisstMitOffenerFrage() = runTest {
        for (isBack in listOf(true, false)) for (isPlayer in listOf(true, false)) {
            val app = App(this)
            app.tv.foreign()
            app.pick()
            app.phase(CastPhase.PLAYING)
            var handed = 0
            if (isPlayer) app.hub.takeOver("tv", "Iron Meridian") { handed++; request("film") } else app.hub.play(request("film"))
            app.asks(AskKind.REPLACE)
            app.library.cut()
            app.phase(CastPhase.LOST)
            app.hub.answer(true)
            advanceTimeBy(9_000)
            assertEquals(listOf(CastPhase.LOST, 0, null), listOf(app.state.phase, handed, app.state.error))
            if (isBack) {
                app.library.back(KITCHEN)
                app.await("ersetzt") { app.state.mine && app.itemId == "film" && app.state.phase == CastPhase.PLAYING }
                advanceTimeBy(20_000)
                assertEquals("ohne noch einmal zu fragen", listOf(1, null, null), listOf(app.tv.plays.size, app.state.ask, app.state.error))
            } else {
                assertEquals("im Player laeuft er weiter", if (isPlayer) null else "Iron Meridian", app.fails(ErrorCode.UNREACHABLE, 2_000).title)
                assertEquals(listOf(CastPhase.OFF, 0, 0), listOf(app.state.phase, handed, app.tv.got.size))
            }
        }
    }

    /** Die Verbindung endet, waehrend die Frage offen ist: ohne Antwort beginnt nichts, auch nicht ueber einen neuen Empfaenger. */
    @Test fun dieVerbindungEndetMitOffenerFrage() = runTest {
        val app = App(this)
        app.tv.foreign()
        app.pick()
        app.phase(CastPhase.PLAYING)
        app.hub.play(request("film"))
        app.asks(AskKind.REPLACE)
        app.tv.quit(CastEnd.LOST)
        assertEquals("Iron Meridian", app.fails(ErrorCode.LOST).title)
        advanceTimeBy(20_000)
        assertEquals(listOf(CastPhase.OFF, null, emptyList<String>(), 0), listOf(app.state.phase, app.state.ask, app.launches, app.tv.got.size))

        val tv = tv()
        tv.reaches = { it == HOME }
        val plain = App(this, tv, server = TvServer(tv, SAFE), url = SAFE, at = mapOf(HOME to "S1", SAFE to "S1"))
        plain.connect()
        plain.hub.play(request("film"))
        plain.asks(AskKind.PLAIN)
        tv.quit(CastEnd.LOST)
        assertEquals("Iron Meridian", plain.fails(ErrorCode.LOST).title)
        advanceTimeBy(20_000)
        assertEquals(listOf(CastPhase.OFF, null, listOf("LAUNCH"), 1), listOf(plain.state.phase, plain.state.ask, plain.launches, tv.plays.size))
    }

    @Test fun jemandAnderesStartetEtwas() = runTest {
        for ((mine, theirs, isEnded) in listOf(Triple("film", "e2", false), Triple("e1", "e3", false), Triple("e1", "e3", true), Triple("film", "film", false))) {
            val app = App(this)
            app.connect()
            app.play(request(mine, audio = 2))
            if (isEnded) {
                app.tv.queue = emptyList()
                app.tv.end()
                app.phase(CastPhase.READY)
            }
            app.tv.load(theirs, 60 * SEC, token = "fremd")
            assertEquals("$mine, dann $theirs: es ist seine Uebertragung", listOf(false, CastPhase.PLAYING, null), listOf(app.state.mine, app.state.phase, app.state.tracks))
            app.hub.toggle()
            app.hub.stop()
            advanceTimeBy(1_000)
            assertEquals("nichts geht mit dem eigenen Konto hinaus", listOf(listOf("PlayNow"), "PAUSED", true), listOf(app.tv.commands, app.tv.state, app.tv.sessionId != null))
            app.close()

            val again = App(this, tv = app.tv, kept = app.kept)
            again.pick()
            again.phase(CastPhase.PAUSED)
            assertFalse("auch nach einem neuen Start der App", again.state.mine)
        }
    }

    @Test fun jemandAnderesStartetWaehrendDesLadens() = runTest {
        val app = App(this)
        app.connect()
        app.tv.loadMs = 100 * HOUR
        app.send(request("film", subtitles = -1))
        app.tv.loading?.cancel()
        app.tv.load("part2", sub = 4, token = "fremd")
        assertEquals(listOf(false, CastPhase.PLAYING, "Paper Moons 2"), listOf(app.state.mine, app.state.phase, app.state.session?.nowPlaying?.name))
        advanceTimeBy(80_000)
        assertEquals("und seine Untertitel bleiben", listOf(false, null, 4, 1), listOf(app.state.mine, app.state.error, app.tv.text, app.tv.plays.size))
    }

    /** Eine andere App dort: die Uebertragung ist zu Ende, und die eigene draengt sich nie von selbst wieder vor. */
    @Test fun eineAndereAppDort() = runTest {
        val app = App(this)
        app.connect()
        app.tv.quit()
        advanceTimeBy(1_000)
        assertEquals("dort lief nichts: nichts zu melden", listOf(CastPhase.OFF, null), listOf(app.state.phase, app.state.error))
        app.connect()
        app.play(request("film"))
        app.tv.quit()
        assertNull("es war schon gestartet", app.fails(ErrorCode.TAKEN).title)
        advanceTimeBy(60_000)
        assertEquals(listOf(CastPhase.OFF, 1, null), listOf(app.state.phase, app.tv.plays.size, app.remembered))
    }

    // ---------- Verbindung weg, Wiederanschluss, Ende ----------

    @Test fun verbindungWegUndZurueck() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        app.library.cut()
        app.phase(CastPhase.LOST)
        assertEquals(listOf("Küche", "film"), listOf(app.state.device?.name, app.itemId))
        advanceTimeBy(20_000)
        app.library.back(KITCHEN)
        app.runs("film")
        assertEquals("die Stelle des Geraets", 620L, app.seconds)
        app.hub.toggle()
        assertEquals(listOf("PlayNow", "Pause"), app.tv.commands)

        app.library.cut()
        app.phase(CastPhase.LOST)
        app.tv.quit()
        app.library.ended(CastEnd.TAKEN)
        runCurrent()
        assertEquals("dort war inzwischen Schluss", listOf(CastPhase.OFF, null), listOf(app.state.phase, app.state.error))

        app.connect()
        app.play(request("film"))
        app.library.cut()
        advanceTimeBy(60_000)
        app.library.ended(CastEnd.LOST)
        assertEquals(CastPhase.OFF, app.fails(ErrorCode.LOST).let { app.state.phase })
        assertNull("er laeuft dort noch", app.state.error?.title)
    }

    @Test fun neuerStartDerApp() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.close()
        assertEquals("kein Stop", listOf(listOf("PlayNow"), true), listOf(app.tv.commands, app.tv.sessionId != null))

        val again = App(this, tv = app.tv, kept = app.kept, resumes = KITCHEN)
        again.runs("e1")
        again.await("der Eintrag") { again.state.tracks != null && again.state.hasNext }
        assertEquals("ohne Suche, mit Titel, Spuren und Folgen", listOf(true, 2, 3, 0, false),
            listOf(again.state.mine, again.state.tracks?.audioIndex, again.state.tracks?.subtitleIndex, again.library.searches.size, again.states.any { it.phase == CastPhase.CONNECTING }))
        again.hub.toggle()
        assertEquals(listOf("Pause", "geheim", HOME), listOf(app.tv.commands.last(), app.tv.sent("accessToken").last(), app.tv.sent("serverAddress").last()))
        app.tv.finish()
        again.await("die naechste Folge") { app.tv.plays.size == 2 }
        assertEquals("mit denselben Spuren", listOf("e2,e3", 0.0, "e2-1", 1, 3), app.tv.plays[1])
    }

    @Test fun neuerStartSpurenErstMitDenFolgen() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.close()

        val episodes = CompletableDeferred<Unit>()
        val again = App(this, tv = app.tv, kept = app.kept, server = TvServer(app.tv).also { it.episodes = episodes }, resumes = KITCHEN)
        again.runs("e1")
        advanceTimeBy(1_000)
        assertNull("wer jetzt schon waehlte, bekaeme die Folgen nicht mehr", again.state.tracks)
        episodes.complete(Unit)
        again.settled("ihre Spuren")
        assertEquals(listOf(2, 3, true, 1), listOf(again.state.tracks?.audioIndex, again.state.tracks?.subtitleIndex, again.state.hasNext, app.tv.plays.size))
    }

    /** Endet der Titel, waehrend die App einen anderen noch holt, zaehlt die Stelle, an der er war. */
    @Test fun neuerStartUndEndeWaehrendEinAndererKommt() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        app.close()

        val again = App(this, tv = app.tv, kept = app.kept, resumes = KITCHEN)
        again.runs("e1")
        again.settled("die Spuren")
        app.tv.report("PAUSED", at = 900)
        app.tv.rest = 0.25
        val server = again.server!!
        server.gate = CompletableDeferred()
        again.hub.play(request("film"))
        runCurrent()
        app.tv.end()
        server.isGone = true
        server.gate!!.complete(Unit)
        again.fails(ErrorCode.LOAD)
        again.await("das Ende gemeldet") { server.stops.isNotEmpty() }
        assertEquals(listOf("e1", 900L), server.stops.single().take(2))
    }

    /** Kommt ein anderer Titel dort nicht an, bleiben die Untertitel des laufenden stehen. */
    @Test fun neuerStartUndEinAndererKommtNichtAn() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.close()

        val server = TvServer(app.tv).apply { drops = 1 }
        val again = App(this, tv = app.tv, kept = app.kept, server = server, resumes = KITCHEN)
        again.runs("e1")
        app.tv.loses = 1
        again.hub.play(request("film"))
        runCurrent()
        server.drops = 5
        again.fails(ErrorCode.SERVER)
        runCurrent()
        assertEquals(listOf(null, 3, 2), listOf(again.state.tracks, app.tv.text, app.tv.plays.size))
        server.drops = 0
        again.await("die Spuren", 120_000) { again.state.tracks?.busy == false }
        assertEquals(listOf(2, 3, 3), listOf(again.state.tracks?.audioIndex, again.state.tracks?.subtitleIndex, app.tv.text))
    }

    /** Der Server antwortet noch nicht, und jemand schaltet am Fernseher die Untertitel aus: bei der naechsten Folge bleiben sie es. */
    @Test fun neuerStartUndUntertitelAmFernseherAus() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.close()

        val again = App(this, tv = app.tv, kept = app.kept, server = TvServer(app.tv).apply { drops = 2 }, resumes = KITCHEN)
        again.runs("e1")
        app.tv.show(-1)
        app.tv.finish()
        again.await("neu gestartet", 60_000) { app.tv.plays.size == 2 }
        assertEquals(listOf("e2-1", 1, -1), app.tv.plays[1].drop(2))
    }

    /** Den Titel davor nennt der Server nie: die Folgen danach bekommen trotzdem ihre Spuren. */
    @Test fun neuerStartUndDerTitelDavorKommtNie() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        app.close()

        val again = App(this, tv = app.tv, kept = app.kept, server = TvServer(app.tv).apply { silent += "e1" }, resumes = KITCHEN)
        again.runs("e1")
        app.tv.finish()
        again.runs("e2")
        again.await("Spuren und Folgen") { again.state.tracks != null && again.state.hasNext }
    }

    /** Die Adresse von gestern antwortet nicht: unter der anderen kommen die Spuren nach. */
    @Test fun neuerStartUnterDerAnderenAdresse() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.close()

        val again = App(this, tv = app.tv, kept = app.kept, server = TvServer(app.tv).apply { silent += "e1" }, resumes = KITCHEN)
        again.runs("e1")
        advanceTimeBy(1_000)
        again.server = TvServer(app.tv, SAFE)
        again.hub.accountChanged(again.server)
        again.await("Spuren und Folgen", 60_000) { again.state.tracks != null && again.state.hasNext }
        assertEquals(listOf(2, 3, 1), listOf(again.state.tracks?.audioIndex, again.state.tracks?.subtitleIndex, app.tv.plays.size))
    }

    /** Beim Start antwortet der Server noch nicht: die Uebertragung bleibt die eigene, auch ueber einen Folgenwechsel. */
    @Test fun neuerStartWaehrendEinesAussetzers() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1", audio = 2, subtitles = 3))
        app.close()

        val episodes = CompletableDeferred<Unit>()
        val server = TvServer(app.tv).apply { drops = 3; this.episodes = episodes }
        val again = App(this, tv = app.tv, kept = app.kept, server = server, resumes = KITCHEN)
        again.runs("e1")
        app.tv.finish()
        again.runs("e2")
        assertEquals(listOf(true, false, "Folge 2"), listOf(again.state.mine, again.remembered == null, again.state.session?.nowPlaying?.name))
        advanceTimeBy(60_000)
        assertNull("solange die Folgen fehlen, ist nichts zu waehlen: das gaelte gleich nicht mehr", again.state.tracks)
        episodes.complete(Unit)
        again.await("die Spuren kommen nach") { again.state.tracks != null }
        again.runs("e2")
        assertEquals("mit den Spuren, die das Geraet zur Folge davor genannt hat", listOf(listOf("e2-1", 1, 3)), app.tv.plays.drop(1).map { it.drop(2) })
        assertEquals("und was danach folgt", listOf(true, true), listOf(again.state.mine, again.state.hasNext))
        again.hub.next()
        again.runs("e3")
        assertEquals(listOf(false, listOf("e3-1", 2, 3)), listOf(again.state.hasNext, app.tv.plays.last().drop(2)))
    }

    @Test fun wiederanschlussNurAnDieEigene() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        app.close()
        fun again(kept: String? = app.kept, server: TvServer = TvServer(app.tv)) = App(this, tv = app.tv, kept = kept, server = server, resumes = KITCHEN).also { advanceTimeBy(1_000) }
        fun App.outcome() = listOf(opened, states.any { it.phase != CastPhase.OFF || it.error != null }, tv.libraries.size, remembered != null)

        assertEquals("ein anderes Konto", listOf(0, false, 0, true), again(server = TvServer(app.tv, userId = "zweites")).outcome())
        assertEquals("unlesbare Ablage", listOf(0, false, 0, false), again(kept = "{kaputt").outcome())
        assertEquals("nie gemerkt", listOf(0, false, 0, false), again(kept = null).outcome())
        for (theirs in listOf("other", "film")) {
            app.tv.load(theirs, token = "fremd")
            assertEquals("dieselbe Sitzung, aber dort laeuft $theirs von jemand anderem: still wieder getrennt, und das Eigene ist vorbei", listOf(1, false, 0, false), again().outcome())
        }
        app.tv.quit()
        app.tv.start()
        app.tv.load("film", token = "fremd")
        assertEquals("eine andere Sitzung: still wieder getrennt", listOf(1, false, 0, true), again().outcome())
        assertEquals("kein Wort an den Empfaenger", 1, app.tv.got.size)
    }

    @Test fun dieAppSchliesstWaehrendDesLadens() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("other"))
        app.tv.loadMs = 500
        app.send(request("film"))
        app.close()
        advanceTimeBy(1_000)
        val again = App(this, tv = app.tv, kept = app.kept, resumes = KITCHEN)
        again.runs("film")
        assertTrue("er gehoert ihr trotzdem", again.state.mine)
    }

    @Test fun profilwechselTrenntNur() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        val mine = app.server
        app.server = TvServer(app.tv, userId = "zweites", token = "geheim2")
        app.hub.accountChanged(app.server)
        assertEquals(CastPhase.OFF, app.state.phase)
        advanceTimeBy(1_000)
        assertEquals(listOf(listOf("PlayNow"), 0, "PLAYING"), listOf(app.tv.commands, app.tv.libraries.size, app.tv.state))
        app.server = mine
        app.hub.accountChanged(mine)
        app.pick()
        app.runs("film")
        assertTrue("zurueck im Profil ist sie wieder die eigene", app.state.mine)
        // Dasselbe Konto unter einer anderen Adresse: nichts aendert sich
        app.server = TvServer(app.tv, SAFE)
        app.hub.accountChanged(app.server)
        app.hub.toggle()
        assertEquals("der Empfaenger bleibt an seiner Adresse", listOf(CastPhase.PAUSED, HOME), listOf(app.state.phase, app.tv.sent("serverAddress").last()))
    }

    /** Gemerkt ist je Konto die letzte: ein anderes Profil und eine andere Sitzung aendern daran nichts. */
    @Test fun gemerktJeKontoUndSitzung() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        val mine = app.server
        app.server = TvServer(app.tv2, userId = "zweites", token = "geheim2")
        app.hub.accountChanged(app.server)
        app.connect(BEDROOM)
        app.play(request("other"))
        app.hub.stop()
        app.server = mine
        app.hub.accountChanged(mine)
        app.pick()
        app.runs("film")
        assertTrue("das zweite Profil hat inzwischen anderswo uebertragen", app.state.mine)

        app.hub.disconnect()
        app.connect(BEDROOM)
        app.hub.stop()
        app.pick()
        app.runs("film")
        assertTrue("ein anderes Geraet war nur verbunden", app.state.mine)

        // Beginnt der Empfaenger neu, gibt es die Sitzung davor nicht mehr
        app.tv.loadMs = 100 * HOUR
        app.send(request("other"))
        app.hub.play(request("film"))
        app.await("beginnt neu") { app.log.last() == "Empfaenger beginnt neu" }
        assertNull(app.remembered)
    }

    @Test fun abmelden() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        app.hub.accountLeaving(TvServer(app.tv, userId = "zweites", token = "anderes")).join()
        assertEquals("das Profil eines anderen", CastPhase.PLAYING, app.state.phase)
        val since = testScheduler.currentTime
        val leaving = app.hub.accountLeaving(app.server!!)
        assertEquals(CastPhase.OFF, app.state.phase)
        app.hub.accountChanged(null)
        leaving.join()
        assertTrue("${testScheduler.currentTime - since} ms", testScheduler.currentTime - since <= 2_500)
        assertEquals("sie endet, solange das Token gilt", listOf(listOf("PlayNow", "Stop"), null, null), listOf(app.tv.commands, app.tv.sessionId, app.remembered))

        app.hub.accountChanged(app.server)
        app.connect()
        app.server!!.gate = CompletableDeferred()
        app.hub.play(request("other"))
        app.phase(CastPhase.LOADING)
        val again = app.hub.accountLeaving(app.server!!)
        app.hub.accountChanged(null)
        again.join()
        app.server!!.gate!!.complete(Unit)
        advanceTimeBy(5_000)
        assertEquals("nach dem Abmelden startet nichts mehr", listOf(CastPhase.OFF, 1), listOf(app.state.phase, app.tv.plays.size))
    }

    /** Antwortet der Fernseher nicht mehr, wartet das Abmelden trotzdem nicht laenger. */
    @Test fun abmeldenMitStummemFernseher() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        app.tv.isDeaf = true
        val since = testScheduler.currentTime
        app.hub.accountLeaving(app.server!!).join()
        assertTrue(testScheduler.currentTime - since <= 2_500)
        advanceTimeBy(100)
        assertNull("beendet wird er doch", app.tv.sessionId)
    }

    @Test fun trennenSolangeDieVerbindungWegIst() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("film"))
        app.library.cut()
        app.phase(CastPhase.LOST)
        app.hub.stop()
        assertEquals(CastPhase.OFF, app.state.phase)
        advanceTimeBy(1_000)
        assertEquals("dort laeuft es weiter", listOf(true, listOf("PlayNow")), listOf(app.tv.sessionId != null, app.tv.commands))
        app.pick()
        app.runs("film")
        assertTrue("von Hand ist der Film noch der eigene", app.state.mine)
        app.hub.stop()
        app.await("beendet") { app.tv.sessionId == null }
        assertEquals(listOf("PlayNow", "Stop"), app.tv.commands)
    }

    // ---------- Der naechste Titel ist noch unterwegs ----------

    @Test fun beendenWaehrendDerNaechsteGeholtWird() = runTest {
        val app = App(this)
        app.connect()
        app.tv.rest = 0.25
        app.play(request("film"))
        app.tv.report("PAUSED", at = 700)
        app.server!!.gate = CompletableDeferred()
        app.hub.play(request("other"))
        app.phase(CastPhase.LOADING)
        app.hub.stop()
        app.await("gemeldet") { app.server!!.stops.isNotEmpty() }
        assertEquals("der laufende haelt an, und sein Ende kommt an", listOf(listOf("PlayNow", "Stop"), listOf(listOf("film", 700L, "Chromecast", "Kueche"))),
            listOf(app.tv.commands, app.server!!.stops))

        // War er da schon zu Ende und gemeldet, meldet ihn die App nicht noch einmal
        app.server!!.gate = null
        app.server!!.stops.clear()
        app.connect()
        app.play(request("film"))
        app.tv.finish()
        app.phase(CastPhase.READY)
        app.server!!.gate = CompletableDeferred()
        app.hub.play(request("other"))
        app.phase(CastPhase.LOADING)
        app.hub.stop()
        advanceTimeBy(5_000)
        assertEquals(listOf(null, listOf(listOf("film", 5400L, "Chromecast", "Kueche"))), listOf(app.tv.sessionId, app.server!!.stops))
    }

    @Test fun beimLadenStehtNieDerTitelDavorDa() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        app.server!!.gate = CompletableDeferred()
        app.hub.next()
        assertEquals(listOf(CastPhase.LOADING, "e2", false), listOf(app.state.phase, app.itemId, app.state.canSeek))
        app.server!!.gate!!.complete(Unit)
        app.runs("e2")
        app.server!!.gate = CompletableDeferred()
        app.hub.play(request("film"))
        assertEquals(listOf(CastPhase.LOADING, "film"), listOf(app.state.phase, app.itemId))
        app.server!!.gate!!.complete(Unit)
        app.runs("film")
        assertTrue("die Karte klappt mit jedem Start einmal auf", CastHub.cardWanted.value)
    }

    @Test fun derEigeneServerAntwortetNicht() = runTest {
        val app = App(this)
        app.connect()
        app.play(request("e1"))
        app.server!!.isGone = true
        app.hub.next()
        assertEquals(CastRules.titleOf(EPISODES[1]), app.fails(ErrorCode.LOAD).title)
        assertEquals("dort laeuft es weiter", listOf(CastPhase.PLAYING, "e1", 1), listOf(app.state.phase, app.itemId, app.tv.plays.size))
        app.server!!.isGone = false
        app.hub.retry()
        app.runs("e2")
        assertNull(app.state.error)

        val second = App(this)
        second.tv.foreign()
        second.pick()
        second.phase(CastPhase.PLAYING)
        second.server!!.isGone = true
        second.hub.play(request("film"))
        second.asks(AskKind.REPLACE)
        second.hub.answer(true)
        second.fails(ErrorCode.LOAD)
        assertEquals("noch laeuft dort das Fremde", listOf(false, "e3", 0), listOf(second.state.mine, second.itemId, second.tv.got.size))
        second.server!!.isGone = false
        second.hub.retry()
        assertEquals("Iron Meridian", second.asks(AskKind.REPLACE).next)
        second.hub.answer(true)
        second.await("ersetzt") { second.state.mine && second.state.phase == CastPhase.PLAYING }
        assertEquals(600.0, second.tv.plays[0][1])
    }

    // ---------- Der Empfaenger ist inzwischen weg ----------

    @Test fun dieVerbindungEndetVorDemTitel() = runTest {
        // Waehrend der Titel geholt wird: sie verbindet sich neu und spielt
        val app = App(this)
        app.connect()
        app.server!!.gate = CompletableDeferred()
        app.hub.play(request("film"))
        app.tv.quit(CastEnd.LOST)
        assertEquals(CastPhase.CONNECTING, app.state.phase)
        app.server!!.gate!!.complete(Unit)
        app.runs("film")
        assertEquals(listOf(listOf(listOf("film", 600.0)), null), listOf(app.tv.plays.map { it.take(2) }, app.state.error))

        // Laeuft dort inzwischen etwas anderes, verdraengt sie es nicht: "Erneut versuchen" kennt den Titel
        app.server!!.gate = CompletableDeferred()
        app.hub.play(request("other"))
        app.tv.quit(CastEnd.TAKEN)
        assertEquals("Paper Moons", app.fails(ErrorCode.TAKEN).title)
        app.server!!.gate = null
        app.hub.retry()
        app.runs("other")
    }

    /** "Abspielen", solange die Verbindung weg ist: er wartet auf die Bibliothek, aber nicht minutenlang. Selbst neu verbinden verdraengte, was dort inzwischen laeuft. */
    @Test fun abspielenOhneVerbindung() = runTest {
        for (isPlaying in listOf(false, true)) {
            fun lost() = App(this).also { app ->
                app.connect()
                if (isPlaying) app.play(request("other"))
                app.library.cut()
                app.phase(CastPhase.LOST)
            }
            val back = lost()
            back.hub.play(request("film"))
            assertEquals("lief dort nichts, beginnt die Verbindung von vorn", if (isPlaying) CastPhase.LOST else CastPhase.CONNECTING, back.state.phase)
            advanceTimeBy(9_000)
            back.library.back(KITCHEN)
            back.runs("film")
            advanceTimeBy(20_000)
            assertEquals("derselbe Empfaenger, und die Frist ist vorbei", listOf(listOf("LAUNCH"), CastPhase.PLAYING, null), listOf(back.launches, back.state.phase, back.state.error))

            val late = lost()
            late.tv.isOff = true
            late.hub.play(request("film"))
            advanceTimeBy(5_000)
            late.hub.play(request("film")) // ein zweiter Tipp verlaengert sie nicht
            assertNull(late.state.error)
            assertEquals("Iron Meridian", late.fails(ErrorCode.UNREACHABLE, 5_500).title)
            assertEquals(CastPhase.OFF, late.state.phase)

            for (why in listOf(CastEnd.TAKEN, CastEnd.LOST)) {
                val taken = lost()
                taken.tv.quit() // dort laeuft inzwischen eine andere App
                taken.hub.play(request("film"))
                advanceTimeBy(2_000)
                taken.library.ended(why)
                assertEquals("Iron Meridian", taken.fails(if (why == CastEnd.TAKEN) ErrorCode.TAKEN else ErrorCode.LOST).title)
                advanceTimeBy(20_000)
                assertEquals("sie bleibt", listOf(listOf("LAUNCH"), CastPhase.OFF), listOf(taken.launches, taken.state.phase))
                taken.hub.retry()
                taken.runs("film")
            }
        }
    }

    @Test fun derEmpfaengerEndetAnEinemTitel() = runTest {
        val app = App(this)
        app.connect()
        app.tv.loadMs = 100 * HOUR
        app.send(request("film"))
        app.tv.begin("film")
        app.tv.quit(CastEnd.LOST)
        app.fails(ErrorCode.LOST)
        advanceTimeBy(1_000)
        assertEquals("er hatte ihn schon: nicht noch einmal", listOf(CastPhase.OFF, 1, 0), listOf(app.state.phase, app.tv.plays.size, app.server!!.stops.size))

        app.connect()
        app.send(request("film"))
        app.tv.quit(CastEnd.LOST)
        app.await("noch einmal") { app.tv.plays.size == 3 }
        app.tv.quit(CastEnd.LOST)
        app.fails(ErrorCode.LOST)
        advanceTimeBy(60_000)
        assertEquals("dann nicht mehr", listOf(CastPhase.OFF, 3), listOf(app.state.phase, app.tv.plays.size))
    }

    @Test fun derFehlerUeberdauertDieVerbindung() = runTest {
        val app = App(this)
        app.connect()
        for ((isHere, end) in listOf(false to CastEnd.TAKEN, false to CastEnd.LOST, true to CastEnd.TAKEN)) {
            app.tv.reaches = { false }
            app.hub.play(request("film", audio = 2))
            val seq = app.fails(ErrorCode.SERVER).seq
            app.tv.quit(end)
            assertEquals("$end", listOf(CastPhase.OFF, seq), listOf(app.state.phase, app.state.error?.seq))
            app.tv.reaches = { true }
            if (isHere) {
                app.hub.failedHere()
                app.hub.failedHere()
                assertEquals(listOf(listOf("film", 600 * SEC, true)), app.here.map { listOf(it.item.id, it.startTicks, it.here) })
            } else {
                app.hub.retry()
                app.runs("film")
                assertEquals(listOf("film", 600.0, "film-4k", 2), app.tv.plays.last().take(4))
            }
            assertNull(app.state.error)
        }
        app.connect()
        app.tv.reaches = { false }
        app.hub.play(request("film"))
        app.fails(ErrorCode.SERVER)
        app.server = TvServer(app.tv, userId = "zweites", token = "geheim2")
        app.hub.accountChanged(app.server)
        app.hub.failedHere()
        assertEquals("ein anderes Konto hat damit nichts zu tun", listOf(null, 1), listOf(app.state.error, app.here.size))
    }

    @Test fun verbindungReisstBeimNeubeginn() = runTest {
        for (isBefore in listOf(true, false)) {
            val app = App(this)
            app.connect()
            app.tv.loadMs = 100 * HOUR
            app.send(request("film"))
            app.tv.loadMs = 5
            app.hub.play(request("other"))
            if (!isBefore) app.await("beginnt neu") { app.log.last() == "Empfaenger beginnt neu" }
            app.library.cut()
            advanceTimeBy(2_000)
            if (app.library.link.value is CastLink.Lost) app.library.back(KITCHEN)
            app.await("der zweite Titel", 20_000) { app.state.phase == CastPhase.PLAYING && app.itemId == "other" }
            assertNull(app.state.error)
            assertFalse(app.states.dropWhile { it.phase == CastPhase.OFF }.any { it.phase == CastPhase.OFF })
        }
    }

    // ---------- "Läuft gerade" ----------

    @Test fun dieEigeneSitzungBeimServer() = runTest {
        val app = App(this)
        fun session(id: String = "film", user: String? = "nutzer", client: String? = "Chromecast", device: String? = null) =
            Handoff.Session("s1", user, device, null, "Kueche", client, true, Handoff.NowPlaying(id, "Movie", "", null, null, null, 1, null), 0, false, null)
        assertFalse(app.hub.shows(session()))
        app.connect()
        assertFalse(app.hub.shows(session()))
        app.play(request("film"))
        assertTrue(app.hub.shows(session()))
        assertTrue("dieses Geraet, was der Server auch gerade nennt", app.hub.shows(session("e1", device = CastRules.serverDeviceId("Kueche"))))
        assertEquals("ein anderer Titel, ein anderes Konto, ein anderes Programm", listOf(false, false, false),
            listOf(session("other"), session(user = "zweites"), session(client = "Jellycloud iOS")).map(app.hub::shows))
    }
}

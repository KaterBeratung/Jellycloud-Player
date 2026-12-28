package dev.jellycloud.player

import android.net.ConnectivityManager
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.ServerAddresses
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ShellModel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Faellt der Server oder Seerr aus, merkt es die App an einer Stelle: sie wechselt nach fuenf Sekunden zur zweiten Adresse, wenn es eine gibt, fragt sonst alle
 * zehn Sekunden still nach und ist danach von selbst wieder da, ohne Tippen und ohne Sprung. Beide stehen hier hinter einer eigenen Adresse (`Door`): sie faellt
 * aus, schweigt oder antwortet wie ein anderer, und sie weiss, was gefragt wurde. Fristen und Takt laufen ueber die Uhr von Robolectric, die Anfragen in
 * echter Zeit.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
class OutageFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient.Builder().followRedirects(false).build()
    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock/__debug/$path").post("".toRequestBody()).build()).execute().close()
    private val doors = mutableListOf<Door>()

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("reset?all=1&seerr=1")
    }
    @After fun aufraeumen() {
        doors.forEach { it.close() }
        if (mock.isNotEmpty()) { debug("fault?clear=1"); debug("logo?png=0"); debug("reset?seerr=1") }
    }

    /** SERVER: der Testserver. DROPPED: die Verbindung bricht ab. GATEWAY: ein Zwischenrechner meldet 502. BROKEN: 500. STRANGER: ein anderer Jellyfin. */
    private enum class Answer { SERVER, DROPPED, GATEWAY, BROKEN, STRANGER }

    /** Eine Adresse, hinter der der Testserver steht. */
    private inner class Door : AutoCloseable {
        private val server = MockWebServer()
        private val running = AtomicInteger()
        @Volatile var answer = Answer.SERVER
        /** Nur diese Pfade trifft `answer`, alle anderen beantwortet der Testserver. */
        @Volatile var only = ""
        /** So viele Anfragen trifft `answer`, danach antwortet der Testserver wieder. */
        val left = AtomicInteger(Int.MAX_VALUE)
        /** So viele Millisekunden dauert eine Antwort. */
        @Volatile var delay: (String) -> Long = { 0 }
        /** Solange er zu ist, bekommt auf einen Pfad mit `silent` niemand eine Antwort; danach alle, die warten. */
        @Volatile private var silence = CountDownLatch(0)
        @Volatile private var silent = ""
        val asked = CopyOnWriteArrayList<RecordedRequest>()
        val address get() = "http://127.0.0.1:${server.port}"
        /** Alles beantwortet, was nicht schweigen soll? */
        val isIdle get() = running.get() == 0

        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    asked += request
                    if (silent in request.path.orEmpty()) silence.await()
                    running.incrementAndGet()
                    try {
                        Thread.sleep(delay(request.path.orEmpty()))
                        return answered(request)
                    } finally { running.decrementAndGet() }
                }
            }
            server.start()
            doors += this
        }

        private fun answered(r: RecordedRequest): MockResponse = when (if (only in r.path.orEmpty() && left.getAndDecrement() > 0) answer else Answer.SERVER) {
            Answer.SERVER -> r.forward(mock, http)
            Answer.DROPPED -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
            Answer.GATEWAY -> MockResponse().setResponseCode(502)
            Answer.BROKEN -> MockResponse().setResponseCode(500)
            Answer.STRANGER -> MockResponse().setHeader("Content-Type", "application/json").apply {
                if (r.path == PUBLIC) setBody("""{"Id":"fremd","ServerName":"Fremd","Version":"10.11.0","ProductName":"Jellyfin Server"}""") else setResponseCode(401)
            }
        }

        fun mute(path: String = "") { silent = path; silence = CountDownLatch(1) }
        fun speak() = silence.countDown()
        /** Wer schon wartet, bekommt seine Antwort, der naechste wartet wieder: dauernd langsam. */
        fun answerWaiting() { val now = silence; silence = CountDownLatch(1); now.countDown() }
        /** Nur die naechste Anfrage nach `path` scheitert. */
        fun failOnce(path: String) { only = path; left.set(1); answer = Answer.GATEWAY }
        fun count(path: String) = asked.count { it.requestUrl?.encodedPath == path }
        override fun close() { speak(); server.shutdown() }
    }

    private fun model() = ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun shows(matcher: SemanticsMatcher) = screen.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun has(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun texts() = screen.onAllNodes(hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
    private val again = hasText("Erneut versuchen") and hasClickAction()
    private fun click(matcher: SemanticsMatcher) { screen.onNode(matcher).performClick(); settle() }
    private fun used() = model().client.value?.baseUrl
    private fun seerrStatus() = model().seerr.connection.value.status

    /** Wartet, bis alle Antworten da sind und die App damit fertig ist; ihre Uhr steht dabei. Im Hintergrund zeichnet niemand: die Oberflaeche kaeme nie zur Ruhe. */
    private fun settle() {
        var calm = 0
        val end = System.currentTimeMillis() + 30_000
        while (calm < 6) {
            if (System.currentTimeMillis() > end) throw AssertionError("Die App kommt nicht zur Ruhe; zuletzt gefragt: ${doors.map { d -> d.asked.takeLast(12).map { it.path } }}")
            if (screen.activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) screen.waitForIdle()
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(8)
            calm = if (doors.all { it.isIdle }) calm + 1 else 0
        }
    }

    /**
     * Laesst Zeit vergehen, Sekunde fuer Sekunde: was dabei gefragt wird, bekommt gleich seine Antwort. `polling`: auch fuer die Oberflaeche, deren Uhr eine
     * eigene ist; nach ihr laeuft, was eine Seite selbst wiederholt, wie die Abfrage der anderen Geraete.
     */
    private fun pass(seconds: Int, polling: Boolean = false) {
        val from = SystemClock.uptimeMillis()
        for (s in 1..seconds) {
            // Jedes Bild, das `settle` zeichnen laesst, stellt die Uhr schon ein wenig vor
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(from + s * 1_000 - SystemClock.uptimeMillis()))
            if (polling) screen.mainClock.advanceTimeBy(1_000)
            settle()
        }
    }
    private val period = (ServerAddresses.RETRY_MS / 1000).toInt()
    private val deadline = (ServerAddresses.CHECK_MS / 1000).toInt()

    private fun signIn(address: String, alternate: String? = null): StoredAccount {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(address, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN && model().seerr.profileId != null }
        if (alternate != null) onMain { model().setAlternateAddress(model().account.value!!, alternate) }
        screen.waitForText("Weiterschauen")
        settle()
        return model().account.value!!
    }
    private fun film(): BaseItem = runBlocking {
        model().client.value!!.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "limit" to "1")).items.single()
    }
    private fun nav() = ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value)
    private fun open(page: Page) = screen.runOnUiThread { nav().push(page) }
    /** Wie "Ziehen zum Aktualisieren": die offenen Seiten laden, und daran merkt die App, dass niemand antwortet. */
    private fun reload() { screen.runOnUiThread { model().refreshAll() }; settle() }
    private fun check() = screen.runOnUiThread { model().checkAddress() }

    // ---------- Jellyfin mit einer Adresse ----------

    /**
     * Antwortet ein Zwischenrechner statt des Servers (502), fragt die App alle zehn Sekunden einmal nach, so viele Seiten auch scheitern und obwohl die Abfrage
     * der anderen Geraete alle fuenf Sekunden laeuft. Ist er wieder da, laden die offenen Seiten einmal nach und bleiben dabei stehen. Bis 1.2.138 blieb es beim
     * Fehler, bis man tippte, in die App zurueckkehrte oder das Netz wechselte.
     */
    @Test fun derServerFaelltAusUndKommtWieder() {
        val door = Door()
        signIn(door.address)
        assertEquals("die Anmeldung fragt einmal nach dem Benutzer", 1, door.count(ME))
        pass(3 * period)
        assertEquals("Antwortet alles, fragt niemand nach", 1, door.count(ME))

        door.answer = Answer.GATEWAY
        reload()
        assertEquals("gleich einmal, so viele Reihen auch scheiterten", 2, door.count(ME))
        assertTrue("was dasteht, bleibt stehen", has("Weiterschauen"))
        val sessions = door.count("/Sessions")
        pass(period - 1)
        assertEquals("noch nicht", 2, door.count(ME))
        pass(1)
        assertEquals("nach zehn Sekunden", 3, door.count(ME))
        pass(2 * period, polling = true)
        assertEquals("und wieder", 5, door.count(ME))
        assertTrue("die Abfrage der anderen Geraete lief derweil", door.count("/Sessions") - sessions >= 3)

        val refresh = model().refresh.value
        val epoch = model().accountEpoch.value
        door.answer = Answer.SERVER
        pass(period)
        assertEquals("einmal nachgeladen, ohne die Seiten neu aufzubauen", refresh + 1 to epoch, model().refresh.value to model().accountEpoch.value)
        assertTrue(has("Weiterschauen"))
        val asked = door.count(ME)
        pass(6 * period)
        assertEquals("danach ist Ruhe", asked to refresh + 1, door.count(ME) to model().refresh.value)
    }

    /** Die Abfrage der anderen Geraete, alle fuenf Sekunden, stoesst selbst keine Pruefung an: sonst fragte die App doppelt so oft nach wie in ihrem Takt. */
    @Test fun regelmaessigeAbfragenStossenNichtsAn() {
        val door = Door()
        signIn(door.address)
        door.only = "/Sessions"
        door.answer = Answer.GATEWAY
        val asked = door.count(ME)
        val sessions = door.count("/Sessions")
        pass(2 * period, polling = true)
        assertTrue(door.count("/Sessions") - sessions >= 3)
        assertEquals(asked, door.count(ME))
    }

    /** Eine Seite, die im Ausfall aufging, laedt nach der Rueckkehr von selbst, hier die Mediathek samt der Liste ihrer Bibliotheken. */
    @Test fun dieSeiteLaedtVonSelbst() {
        val door = Door()
        signIn(door.address)
        door.answer = Answer.DROPPED
        screen.onNode(hasContentDescription("Filme") and hasClickAction()).performClick()
        screen.waitForText("Dein Server antwortet nicht")
        settle()
        door.answer = Answer.SERVER
        pass(period)
        screen.waitForText(" Titel")
        assertFalse(has("Erneut versuchen"))
    }

    /** Auch die Bibliotheken unter "Startseite anpassen" und der Weg von einem Titel bei Seerr in die Mediathek kommen nach. */
    @Test fun nebenangabenKommenNach() {
        val server = Door()
        val seerr = Door()
        signIn(server.address)
        connectSeerr(seerr.address)
        val latest = runBlocking { model().client.value!!.getViews() }.first { it.collectionType == "tvshows" }.name!!
        val toLibrary = hasTestTag("seerrLibrary")
        for ((page, late) in listOf(Page.HomeRowsEditor to hasText("Neu in $latest"), Page.SeerrTitle("tv", 5502) to toLibrary)) {
            server.answer = Answer.DROPPED
            open(page)
            settle()
            assertFalse("$page", shows(late))
            server.answer = Answer.SERVER
            pass(period)
            screen.waitUntil(20_000) { shows(late) }
        }

        // Faellt er noch einmal aus, bleibt der gefundene Weg stehen
        server.answer = Answer.DROPPED
        reload()
        assertTrue(shows(toLibrary))
    }

    /** Ebenso, was eine Seite nur nebenbei fragt: wie der Server die Verbindung einstuft, ob Quick Connect an ist und "Empfohlen" von Seerr. */
    @Test fun nebenfragenKommenNach() {
        val server = Door()
        val seerr = Door()
        signIn(server.address)
        connectSeerr(seerr.address)
        val film = runBlocking { model().client.value!!.search("Paper Moons") }.first { it.isMovie }
        for ((page, door, path) in listOf(
            Triple(Page.SettingsAdmin, server, "/System/Endpoint"),
            Triple(Page.QuickConnectAuthorize, server, "/QuickConnect/Enabled"),
            Triple(Page.Detail(film.id, film.name), seerr, "/api/v1/movie/4242/recommendations"),
        )) {
            door.answer = Answer.GATEWAY
            open(page)
            settle()
            val before = door.count(path)
            assertTrue("$page", before > 0)
            door.answer = Answer.SERVER
            pass(period)
            assertEquals("$page", before + 1, door.count(path))
        }
    }

    /** Ein Bild, das im Ausfall scheiterte, fragt mit dem naechsten Nachladen der Seiten noch einmal; eines, das der Server hat und das sich nicht lesen laesst, nicht. */
    @Test fun bilderFragenNochEinmal() {
        val door = Door()
        door.only = "/Images/"
        door.answer = Answer.GATEWAY
        signIn(door.address)
        fun images() = door.asked.mapNotNull { it.path }.filter { "/Images/" in it }.toSet()
        val failed = images()
        assertEquals("Karten, Logo und Profilbild", emptyList<String>(), listOf("Backdrop", "Logo", "Primary").filter { kind -> failed.none { "/Images/$kind" in it } })
        door.answer = Answer.SERVER
        door.asked.clear()
        reload()
        assertEquals("nicht noch einmal gefragt", emptySet<String>(), failed - images())
        door.asked.clear()
        reload()
        assertEquals(emptySet<String>(), images().intersect(failed))
    }

    /** Solange ein gescheitertes Bild noch einmal fragt, bleibt sein Name stehen: keine Karte wird leer, und der Kopf eines Titels rueckt nicht. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun derNameBleibtBisDasBildDaIst() {
        debug("logo?png=1")
        val door = Door()
        door.only = "/Images/"
        door.answer = Answer.GATEWAY
        signIn(door.address)
        val film = runBlocking { model().client.value!!.search("Aurora Protocol") }.first { it.isMovie }
        click(hasContentDescription("Filme") and hasClickAction())
        screen.waitForText(" Titel")
        for (page in listOf(null, Page.Detail(film.id, film.name))) {
            page?.let(::open)
            settle()
            pass(1)
            val before = texts()
            assertTrue("$page", film.name!! in before)
            door.asked.clear()
            door.mute("/Images/")
            reload()
            assertTrue("$page: die Bilder fragen noch einmal", door.asked.any { "/Images/" in it.path.orEmpty() })
            assertEquals("$page", before, texts())
            door.speak()
            settle()
        }
        val name = hasText(film.name!!) and isHeading()
        val logo = hasContentDescription(film.name!!) and isHeading()
        assertEquals("der Name ist die Ueberschrift, kein leerer Rahmen", true to false, shows(name) to shows(logo))
        door.answer = Answer.SERVER
        reload()
        screen.waitUntil(20_000) { shows(logo) && !shows(name) }
    }

    /** "Erneut versuchen" sieht auch mit nur einer Adresse zuerst nach dem Server; ist er wieder da, laedt die Seite einmal. */
    @Test fun erneutVersuchenLaedtEinmal() {
        val door = Door()
        signIn(door.address)
        val film = film()
        door.answer = Answer.GATEWAY
        open(Page.Detail(film.id, film.name))
        screen.waitUntil(20_000) { shows(again) }
        settle()
        val refresh = model().refresh.value
        val checks = door.count(ME)

        // Noch fort: die Seite sagt es weiter
        screen.onNode(again).performClick()
        screen.waitUntil(20_000) { settle(); door.count(ME) > checks }
        settle()
        assertTrue(shows(again))
        assertEquals(checks + 1 to refresh, door.count(ME) to model().refresh.value)

        door.answer = Answer.SERVER
        screen.onNode(again).performClick()
        screen.waitForText("Besetzung")
        val loaded = { door.count("/Items/${film.id}/Similar") } // danach fragt die Seite, sobald ihr Titel da ist
        settle()
        assertEquals("einmal geladen", 1 to refresh + 1, loaded() to model().refresh.value)
        pass(2 * period)
        assertEquals(1 to refresh + 1, loaded() to model().refresh.value)
    }

    /**
     * Nur einzelne Listen scheitern (503), waehrend der Server die Anmeldung bestaetigt: einmal laedt die App von selbst nach, dann erst wieder, wenn sie
     * zwischendurch etwas geladen hat. Sonst loeste jedes Nachladen das naechste aus.
     */
    @Test fun gescheiterteListenOhneSchleife() {
        val door = Door()
        signIn(door.address)
        val refresh = model().refresh.value
        debug("fault?lists=503")
        reload()
        pass(6 * period)
        assertEquals("einmal von Hand, einmal von selbst", refresh + 2, model().refresh.value)
        assertTrue("und niemand fragt immer wieder nach dem Benutzer: ${door.count(ME)}", door.count(ME) <= 3)
        debug("fault?clear=1")
        reload()
        assertEquals(refresh + 3, model().refresh.value)
        debug("fault?lists=503")
        reload()
        assertEquals("die naechste Folge von Fehlern", refresh + 5, model().refresh.value)
    }

    /**
     * Ebenso, wenn der Server die Anmeldung immer erst nach der Frist bestaetigt: jede spaete Antwort beendet einen Ausfall, und die Seiten lueden sonst alle
     * sechs Sekunden neu, ohne Ende.
     */
    @Test fun gescheiterteListenBeiLangsamemServer() {
        val door = Door()
        signIn(door.address)
        val refresh = model().refresh.value
        val asked = door.count(ME)
        debug("fault?lists=503")
        door.mute(ME)
        reload()
        repeat(6) {
            pass(deadline + 1)
            door.answerWaiting()
            settle()
        }
        assertEquals("einmal von Hand, einmal von selbst", refresh + 2 to asked + 2, model().refresh.value to door.count(ME))
    }

    /** Und wenn die Listen nacheinander scheitern: jede loeste sonst ihr eigenes Nachladen aller Seiten aus. */
    @Test fun gescheiterteListenNacheinander() {
        val door = Door()
        signIn(door.address)
        val list = Regex("/(UserItems/Resume|Shows/NextUp|Items|Items/Latest)\\?.*")
        val order = mutableListOf<String>()
        door.delay = { path -> if (!list.matches(path)) 0 else synchronized(order) { if (path !in order) order += path; order.indexOf(path) * 250L } }
        val refresh = model().refresh.value
        debug("fault?lists=503")
        reload()
        pass(period)
        assertTrue("mehrere Listen: $order", order.size > 2)
        assertEquals("einmal von Hand, einmal von selbst", refresh + 2, model().refresh.value)
    }

    /** Im Hintergrund, unter dem Player und abgemeldet ruht der Takt; Rueckkehr und Ende der Wiedergabe sehen sofort nach. */
    @Test fun derTaktRuht() {
        val door = Door()
        signIn(door.address)
        val film = film()
        door.answer = Answer.GATEWAY
        reload()
        var asked = door.count(ME)
        fun rests(what: String) {
            pass(3 * period)
            assertEquals(what, asked, door.count(ME))
        }
        screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rests("im Hintergrund")
        screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        settle()
        assertEquals("die Rueckkehr", ++asked, door.count(ME))

        screen.runOnUiThread { PlaybackHost.start(screen.activity, model(), PlayRequest(film)) }
        try {
            assertTrue(PlaybackHost.isActive)
            rests("unter dem Player")
        } finally {
            screen.runOnUiThread { PlaybackHost.finished(0L, 0L, false, null, null) }
        }
        settle()
        assertEquals("nach der Wiedergabe", ++asked, door.count(ME))
        pass(period)
        assertEquals("und der Takt geht weiter", ++asked, door.count(ME))

        screen.runOnUiThread { model().signOut() }
        settle()
        asked = door.count(ME)
        rests("abgemeldet")
    }

    /**
     * Im fremden WLAN antwortet unter der Adresse ein anderer Jellyfin. Er bekommt das Token einmal zu sehen, bevor die App es weiss; im Takt fragt sie nur noch,
     * wer da ist. Zurueck zu Hause geht es von selbst weiter.
     */
    @Test fun einFremderServerBekommtImTaktKeinToken() {
        val door = Door()
        val account = signIn(door.address)
        door.answer = Answer.STRANGER
        reload()
        door.asked.clear()
        pass(3 * period)
        val checks = door.asked.filter { it.requestUrl?.encodedPath in setOf(ME, PUBLIC) }.map { it.requestUrl?.encodedPath to (account.token in "${it.headers.toMultimap()}") }
        assertEquals("nur die Kennung, ohne Token", List(3) { PUBLIC to false }, checks)
        assertEquals(AppModel.Phase.SIGNED_IN, model().phase.value)

        val refresh = model().refresh.value
        door.answer = Answer.SERVER
        pass(period)
        assertEquals(refresh + 1, model().refresh.value)
    }

    // ---------- Zwei Adressen, spaete Antworten ----------

    /** Beide Adressen sind fort: der Takt fragt beide und nimmt, was zuerst wiederkommt, die zweite wie die erste. */
    @Test fun beideAdressenFort() {
        val home = Door()
        val away = Door()
        signIn(home.address, away.address)
        home.answer = Answer.DROPPED
        away.answer = Answer.DROPPED
        reload()
        assertEquals(home.address, used())
        val epoch = model().accountEpoch.value
        away.answer = Answer.SERVER
        pass(period)
        assertEquals("die zweite", away.address to epoch + 1, used() to model().accountEpoch.value)
        screen.waitForText("Weiterschauen")

        // Auch unterwegs faellt sie aus: niemand tippt, die App geht gleich zurueck
        settle()
        home.answer = Answer.SERVER
        away.answer = Answer.DROPPED
        reload()
        assertEquals("die erste", home.address to epoch + 2, used() to model().accountEpoch.value)
        screen.waitForText("Weiterschauen")

        settle()
        home.answer = Answer.DROPPED
        reload()
        val refresh = model().refresh.value
        home.answer = Answer.SERVER
        pass(period)
        assertEquals("unter derselben Adresse bleiben die Seiten stehen", listOf(home.address, epoch + 2, refresh + 1),
            listOf(used(), model().accountEpoch.value, model().refresh.value))
    }

    /** Die erste Adresse schweigt; nach fuenf Sekunden laeuft die App ueber die zweite. */
    private fun muted(home: Door, away: Door) {
        home.mute()
        check()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ServerAddresses.CHECK_MS - 500))
        settle()
        assertEquals("die Frist laeuft noch", home.address, used())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        settle()
        assertEquals(away.address, used())
    }

    /**
     * Der Server wacht erst auf: nach fuenf Sekunden geht es ueber die zweite Adresse weiter, und seine spaete Antwort fuehrt still zurueck. Bis 1.2.138 brach
     * die Frist die Frage ab, und die App blieb unterwegs, bis man sie verliess.
     */
    @Test fun dieSpaeteAntwortFuehrtZurueck() {
        val home = Door()
        val away = Door()
        signIn(home.address, away.address)
        val epoch = model().accountEpoch.value
        val asked = home.count(ME)
        muted(home, away)
        pass(3)
        home.speak()
        settle()
        assertEquals("still, ohne neuen Aufbau", home.address to epoch + 1, used() to model().accountEpoch.value)
        assertEquals("ihre Antwort genuegt", asked + 1, home.count(ME))
    }

    /**
     * Antwortet die erste Adresse jedes Mal zu spaet, fuehrt sie nur einmal zurueck; danach bleibt es bei der zweiten und den offenen Seiten, bis sie es wieder
     * in der Frist tut. Sonst ginge es mit jedem Anlass hin und her, und jedes Mal stuende man wieder am Anfang.
     */
    @Test fun eineDauerndLangsameErsteAdresse() {
        val home = Door()
        val away = Door()
        signIn(home.address, away.address)
        home.mute(ME)
        fun occasion() {
            check()
            settle()
            pass(deadline + 1)
            home.answerWaiting()
            settle()
        }
        occasion()
        assertEquals("das erste Mal", home.address, used())
        occasion()
        assertEquals("das zweite Mal", away.address, used())
        val epoch = model().accountEpoch.value
        open(Page.SettingsInfo)
        repeat(3) { occasion() }
        assertEquals(listOf(away.address, epoch, Page.SettingsInfo), listOf(used(), model().accountEpoch.value, nav().top.page))

        home.speak()
        check()
        settle()
        assertEquals("wieder in der Frist", listOf(home.address, epoch, Page.SettingsInfo), listOf(used(), model().accountEpoch.value, nav().top.page))
        muted(home, away)
        home.speak()
        settle()
        assertEquals("und danach zaehlt auch eine spaete Antwort wieder", home.address, used())
    }

    /**
     * Wechselt das Netz waehrend einer Pruefung, gilt deren Ergebnis noch dem alten; nach ihr fragt die App im neuen. Sonst bliebe sie zu Hause ueber die zweite
     * Adresse verbunden, bis man sie verliess.
     */
    @Test fun dasNetzWechseltWaehrendDerPruefung() {
        val home = Door()
        val away = Door()
        signIn(home.address, away.address)
        home.answer = Answer.GATEWAY
        check()
        settle()
        assertEquals(away.address, used())
        home.left.set(1)
        home.mute()
        check()
        settle()
        val connectivity = screen.activity.getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork!!
        shadowOf(connectivity).setActiveNetworkInfo(null)
        screen.runOnUiThread { shadowOf(connectivity).networkCallbacks.forEach { it.onLost(network) } }
        settle()
        home.speak()
        settle()
        assertEquals(home.address, used())
    }

    /** Waehrend der Wiedergabe wechselt nichts, auch nicht durch eine spaete Antwort; danach schon. */
    @Test fun dieSpaeteAntwortWartetAufDasEndeDerWiedergabe() {
        val home = Door()
        val away = Door()
        signIn(home.address, away.address)
        val film = film()
        muted(home, away)
        screen.runOnUiThread { PlaybackHost.start(screen.activity, model(), PlayRequest(film)) }
        try {
            home.speak()
            settle()
            assertEquals(away.address, used())
        } finally {
            screen.runOnUiThread { PlaybackHost.finished(0L, 0L, false, null, null) }
        }
        settle()
        assertEquals(home.address, used())
    }

    /**
     * Kommt sie erst fuer ein anderes Profil oder nach der Abmeldung, zaehlt sie nicht mehr. Auch das andere Profil laeuft ueber seine zweite Adresse: nur dann
     * koennte die fremde Antwort seine Verbindung verlegen.
     */
    @Test fun dieSpaeteAntwortGiltNurIhremProfil() {
        val home = Door()
        val away = Door()
        val account = signIn(home.address, away.address)
        val other = account.copy(url = Door().apply { answer = Answer.GATEWAY }.address, alternateUrl = mock, deviceId = "geraet-2")
        onMain {
            model().accounts.add(other)
            model().accounts.activate(account.id)
        }
        muted(home, away)
        screen.runOnUiThread { model().switchAccount(other) }
        settle()
        val before = listOf(mock, model().accountEpoch.value, model().refresh.value)
        home.speak()
        settle()
        assertEquals(before, listOf(used(), model().accountEpoch.value, model().refresh.value))

        screen.runOnUiThread { model().signOut() } // das verbliebene Profil ist wieder das aktive
        settle()
        muted(home, away)
        screen.runOnUiThread { model().signOut() }
        settle()
        home.speak()
        settle()
        assertEquals(AppModel.Phase.SIGNED_OUT to null, model().phase.value to used())
    }

    /** Die zweite Adresse gilt nach der Frist als stumm, bei Jellyfin wie bei Seerr: ihre Antwort danach zaehlt nicht, erst der naechste Takt findet sie. */
    @Test fun nurDieErsteAdresseDarfSpaetAntworten() {
        val homes = List(2) { Door() }
        val aways = List(2) { Door() }
        signIn(homes[0].address, aways[0].address)
        connectSeerr(homes[1].address, aways[1].address)
        val both = { listOf(used(), model().seerr.client.value?.baseUrl) }
        homes.forEach { it.answer = Answer.GATEWAY }
        aways.forEach { it.mute() }
        check()
        screen.runOnUiThread { model().seerr.recheck() }
        settle()
        pass(deadline)
        aways.forEach { it.speak() }
        settle()
        assertEquals(homes.map { it.address }, both())
        pass(period)
        assertEquals(aways.map { it.address }, both())
    }

    /** Mit nur einer Adresse ebenso: die spaete Antwort beendet den Ausfall, statt dass erst der naechste Takt ihn findet. */
    @Test fun dieSpaeteAntwortBeendetDenAusfall() {
        val door = Door()
        signIn(door.address)
        door.mute()
        check()
        settle()
        pass(deadline)
        val refresh = model().refresh.value
        pass(2)
        assertEquals("sie steht noch aus", refresh, model().refresh.value)
        door.speak()
        settle()
        assertEquals(refresh + 1, model().refresh.value)
        val asked = door.count(ME)
        pass(2 * period)
        assertEquals("der Takt ruht wieder", asked, door.count(ME))
    }

    /** Auch dann, wenn vorher eine Seite im Ausfall scheiterte, die schon wieder zu ist: ihren Titel fragt niemand noch einmal. */
    @Test fun eineVerlasseneSeiteHaeltDieSpaeteAntwortNichtAuf() {
        val door = Door()
        signIn(door.address)
        val film = film()
        door.answer = Answer.GATEWAY
        open(Page.Detail(film.id, film.name))
        screen.waitUntil(20_000) { shows(again) }
        screen.runOnUiThread { nav().pop() }
        settle()
        val refresh = model().refresh.value
        door.answer = Answer.SERVER
        pass(period)
        assertEquals("der Ausfall ist vorbei", refresh + 1, model().refresh.value)
        door.mute()
        check()
        settle()
        pass(deadline)
        door.speak()
        settle()
        assertEquals(refresh + 2, model().refresh.value)
    }

    /** Scheitert die spaete Frage, sagt das nichts Neues: kein Nachladen und keine Pruefung ausser der Reihe. */
    @Test fun dieSpaeteFrageScheitert() {
        val door = Door()
        signIn(door.address)
        door.mute()
        check()
        settle()
        pass(deadline)
        val refresh = model().refresh.value
        val asked = door.count(ME)
        door.answer = Answer.GATEWAY
        door.speak()
        settle()
        assertEquals(asked to refresh, door.count(ME) to model().refresh.value)
        pass(period - 1)
        assertEquals("erst im Takt", asked, door.count(ME))
        pass(1)
        assertEquals(asked + 1, door.count(ME))
    }

    /** Schweigt der Server lange, laeuft trotzdem nie mehr als eine Pruefung: die naechste beginnt zehn Sekunden nach dem Ende der vorigen. */
    @Test fun pruefungenUeberlappenNicht() {
        val door = Door()
        signIn(door.address)
        door.mute()
        val asked = door.count(ME)
        check()
        settle()
        check() // ein weiterer Anlass waehrend der Pruefung
        settle()
        assertEquals(asked + 1, door.count(ME))
        pass(deadline + period - 1)
        assertEquals("fuenf Sekunden Frist, zehn Sekunden Pause", asked + 1, door.count(ME))
        pass(1)
        assertEquals(asked + 2, door.count(ME))
        pass(deadline + period)
        assertEquals(asked + 3, door.count(ME))
    }

    // ---------- Seerr ----------

    private fun connectSeerr(address: String, alternate: String? = null) {
        onMain {
            model().seerr.connect(address, "demo", "demo")
            if (alternate != null) model().seerr.setAlternate(alternate)
        }
        settle()
        assertEquals(SeerrHub.Status.CONNECTED, seerrStatus())
        model().notifications.markOffered()
    }

    /** Dasselbe fuer Seerr: die Seite, die daran scheitert, stoesst die Pruefung an, der Takt fragt nur Seerr, und nach der Rueckkehr laedt die Seite. */
    @Test fun seerrFaelltAusUndKommtWieder() {
        val server = Door()
        val seerr = Door()
        signIn(server.address)
        connectSeerr(seerr.address)
        pass(period)
        val idle = seerr.count(STATUS)
        pass(2 * period)
        assertEquals("Antwortet alles, fragt niemand nach", idle, seerr.count(STATUS))

        seerr.answer = Answer.GATEWAY
        open(Page.SeerrTitle("movie", 603))
        settle()
        assertEquals(SeerrHub.Status.UNREACHABLE, seerrStatus())
        assertEquals("gleich einmal", idle + 1, seerr.count(STATUS))
        val asked = server.count(ME)
        pass(3 * period)
        assertEquals("im Takt, und Jellyfin antwortet ja", listOf(idle + 4, asked), listOf(seerr.count(STATUS), server.count(ME)))
        assertFalse(has("Mock Matrix Resurrection"))

        val tick = model().seerr.requestsTick.value
        seerr.answer = Answer.SERVER
        pass(period)
        screen.waitForText("Mock Matrix Resurrection")
        assertEquals("einmal nachgeladen", tick + 1, model().seerr.requestsTick.value)
        val done = seerr.count(STATUS)
        pass(2 * period)
        assertEquals(done, seerr.count(STATUS))
    }

    /**
     * Eine einzige Anfrage scheitert, und bei der Pruefung antwortet Seerr schon wieder: die Seite laedt genau einmal nach. "Entdecken" ebenso, mit seiner ersten
     * Seite wie mit einer weiteren; bis man "Erneut versuchen" antippte, stand dort sonst der Fehler.
     */
    @Test fun einKurzerAussetzerVonSeerr() {
        debug("discover?extra=60")
        signIn(mock)
        val seerr = Door()
        connectSeerr(seerr.address)
        val tick = model().seerr.requestsTick.value
        seerr.failOnce("/movie/603?")
        open(Page.SeerrTitle("movie", 603))
        settle()
        assertTrue(has("Mock Matrix Resurrection"))
        assertEquals(tick + 1, model().seerr.requestsTick.value)

        for ((tab, page) in listOf("Filme" to "/discover/movies?page=1", "Serien" to "/discover/tv?page=2")) {
            click(hasContentDescription(tab) and hasClickAction())
            screen.waitForText(" Titel")
            click(hasContentDescription("Bibliothek wechseln") and hasClickAction())
            seerr.asked.clear()
            seerr.failOnce(page)
            click(hasText("Entdecken") and hasClickAction())
            assertEquals("$tab: ${seerr.asked.map { it.path }}", 2, seerr.asked.count { page in it.path.orEmpty() })
            assertTrue(tab, shows(hasTestTag("discoverGrid")))
            assertFalse(tab, shows(again))
        }
    }

    /**
     * Haengt die Anfrage einer Seite noch, wenn die Seiten nachladen, fragt auch sie neu, wie jede andere: eine Meldung und "Entdecken" mit seiner ersten Seite
     * wie mit einer weiteren. Sonst wartete sie bis zur Frist, und danach stand der Fehler da, bis man "Erneut versuchen" antippte.
     */
    @Test fun eineHaengendeAnfrageBeginntNeu() {
        debug("permissions?set=${1072 + 1048576}") // Recht "Probleme verwalten" dazu
        debug("discover?extra=60")
        signIn(mock)
        val seerr = Door()
        connectSeerr(seerr.address)
        runBlocking { model().seerr.client.value!!.reportIssue("movie", 4242, 1, "Das Bild ruckelt", "-") }
        fun hangs(path: String, content: SemanticsMatcher, open: () -> Unit) {
            fun asked() = seerr.asked.count { path in it.path.orEmpty() }
            seerr.asked.clear() // dieselbe Liste fragt auch die Startseite
            seerr.mute(path)
            open()
            settle()
            assertEquals("$path: sie haengt", 1, asked())

            // Etwas anderes scheitert, und bei der Pruefung antwortet Seerr
            val tick = model().seerr.requestsTick.value
            seerr.failOnce("/search?")
            runBlocking { runCatching { model().seerr.client.value!!.search(path) } }
            settle()
            assertEquals("$path: noch einmal gefragt", 2 to tick + 1, asked() to model().seerr.requestsTick.value)
            seerr.speak()
            settle()
            assertEquals(path, true to false, shows(content) to shows(again))
            assertEquals("$path: und nur einmal", 2 to tick + 1, asked() to model().seerr.requestsTick.value)
        }
        hangs("/api/v1/issue/1", hasText("Das Bild ruckelt", substring = true)) { open(Page.SeerrIssue(1)) }
        for ((tab, path) in listOf("Filme" to "/discover/movies?page=1", "Serien" to "/discover/tv?page=2")) {
            click(hasContentDescription(tab) and hasClickAction())
            screen.waitForText(" Titel")
            click(hasContentDescription("Bibliothek wechseln") and hasClickAction())
            hangs(path, hasTestTag("discoverGrid")) { click(hasText("Entdecken") and hasClickAction()) }
        }
    }

    /** Ein langsames Seerr, dessen Liste dauernd scheitert: wie bei Jellyfin laedt sie einmal nach, dann ist Ruhe, und der Stand springt nicht mehr hin und her. */
    @Test fun gescheiterteListeBeiLangsamemSeerr() {
        signIn(mock)
        val seerr = Door()
        connectSeerr(seerr.address)
        seerr.only = "/api/v1/request"
        seerr.answer = Answer.GATEWAY
        seerr.mute(STATUS)
        click(hasContentDescription("Anfragen") and hasClickAction())
        fun round() {
            pass(deadline + 1)
            seerr.answerWaiting()
            settle()
        }
        repeat(3) { round() }
        val before = seerr.count(STATUS) to model().seerr.requestsTick.value
        repeat(4) { round() }
        assertEquals(before, seerr.count(STATUS) to model().seerr.requestsTick.value)
        assertEquals(SeerrHub.Status.CONNECTED, seerrStatus())
        seerr.speak()
        checkSeerr(model(), quiet = true)
        settle()
        assertEquals("der Ausfall ist erledigt, auch die naechste Pruefung laedt nichts nach", before.second, model().seerr.requestsTick.value)
    }

    /** Beide waren fort: "Erneut versuchen" auf einer Seite, die Seerr zeigt, sieht nach beiden und wartet dabei nicht auf einen stummen Jellyfin. */
    @Test fun erneutVersuchenSiehtAuchNachSeerr() {
        val server = Door()
        val seerr = Door()
        signIn(server.address)
        connectSeerr(seerr.address)
        fun outage() {
            server.answer = Answer.GATEWAY
            seerr.answer = Answer.GATEWAY
            reload()
            checkSeerr(model(), quiet = true)
            settle()
        }
        outage()
        click(hasContentDescription("Anfragen") and hasClickAction())
        server.mute()
        seerr.answer = Answer.SERVER
        click(again)
        assertEquals(SeerrHub.Status.CONNECTED to false, seerrStatus() to shows(again))

        server.answer = Answer.SERVER
        server.speak()
        settle()
        outage()
        open(Page.SeerrTitle("movie", 603))
        settle()
        server.answer = Answer.SERVER
        seerr.answer = Answer.SERVER
        click(again)
        assertEquals(SeerrHub.Status.CONNECTED, seerrStatus())
        assertTrue(has("Mock Matrix Resurrection"))
    }

    /** "Empfohlen" und "Ähnliche Titel" einer geladenen Seite bleiben, wenn nur sie beim stillen Nachladen nicht kommen. */
    @Test fun empfohlenBleibtStehen() {
        signIn(mock)
        val seerr = Door()
        connectSeerr(seerr.address)
        open(Page.SeerrTitle("movie", 603))
        screen.waitForText("Mock Matrix Resurrection")
        settle()
        val list = hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        for ((row, path) in listOf("Empfohlen" to "/recommendations", "Ähnliche Titel" to "/similar")) {
            screen.onNode(list).performScrollToNode(hasText(row))
            seerr.only = path
            seerr.answer = Answer.GATEWAY
            reload()
            assertTrue(row, shows(hasText(row)))
            seerr.answer = Answer.SERVER
        }
    }

    /** Auch ein Fehler 500 von Seerr ist ein Ausfall; eine abgelehnte Anmeldung nicht, danach fragt niemand immer wieder. */
    @Test fun fehlerVonSeerrUndAbgelehnteAnmeldung() {
        signIn(mock)
        val seerr = Door()
        connectSeerr(seerr.address)
        seerr.answer = Answer.BROKEN
        checkSeerr(model(), quiet = true)
        assertEquals(SeerrHub.Status.UNREACHABLE, seerrStatus())
        seerr.answer = Answer.SERVER
        pass(period)
        assertEquals(SeerrHub.Status.CONNECTED, seerrStatus())

        debug("mode?set=expired")
        checkSeerr(model(), quiet = true)
        assertEquals(SeerrHub.Status.UNAUTHORIZED, seerrStatus())
        val asked = seerr.count(STATUS)
        pass(3 * period)
        assertEquals(asked, seerr.count(STATUS))
    }

    /** Wacht Seerr nur langsam auf, fuehrt seine spaete Antwort ebenso zurueck, mit zweiter Adresse und ohne. */
    @Test fun dieSpaeteAntwortVonSeerr() {
        signIn(mock)
        val home = Door()
        val away = Door()
        connectSeerr(home.address, away.address)
        fun mute() {
            home.mute()
            screen.runOnUiThread { model().seerr.recheck() }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ServerAddresses.CHECK_MS))
            settle()
        }
        mute()
        assertEquals(away.address to SeerrHub.Status.CONNECTED, model().seerr.client.value?.baseUrl to seerrStatus())
        home.speak()
        settle()
        assertEquals(home.address to SeerrHub.Status.CONNECTED, model().seerr.client.value?.baseUrl to seerrStatus())

        onMain { model().seerr.setAlternate("") }
        settle()
        mute()
        assertEquals(SeerrHub.Status.UNREACHABLE, seerrStatus())
        home.speak()
        settle()
        assertEquals(SeerrHub.Status.CONNECTED, seerrStatus())
    }

    /** Ist die erste Adresse von Seerr dauernd langsam, bleibt es wie bei Jellyfin nach dem zweiten Mal bei der zweiten. */
    @Test fun einDauerndLangsamesSeerr() {
        signIn(mock)
        val home = Door()
        val away = Door()
        connectSeerr(home.address, away.address)
        home.mute(STATUS)
        val used = List(4) {
            screen.runOnUiThread { model().seerr.recheck() }
            settle()
            pass(deadline + 1)
            home.answerWaiting()
            settle()
            model().seerr.client.value?.baseUrl
        }
        assertEquals(listOf(home, away, away, away).map { it.address }, used)
    }

    /** Kommt die spaete Antwort erst fuer ein anderes Profil, zaehlt sie nicht mehr, auch wenn es ueber seine zweite Adresse laeuft. */
    @Test fun dieSpaeteAntwortVonSeerrGiltNurIhremProfil() {
        signIn(mock)
        val home = Door()
        val away = Door()
        connectSeerr(home.address, away.address)
        val account = model().account.value!!
        val other = account.copy(url = Door().address, deviceId = "geraet-2",
            seerr = account.seerr!!.copy(url = Door().apply { answer = Answer.GATEWAY }.address, alternateUrl = mock))
        onMain {
            model().accounts.add(other)
            model().accounts.activate(account.id)
        }
        settle()
        home.mute()
        screen.runOnUiThread { model().seerr.recheck() }
        settle()
        pass(deadline)
        assertEquals(away.address, model().seerr.client.value?.baseUrl)
        screen.runOnUiThread { model().switchAccount(other) }
        settle()
        assertEquals(mock to SeerrHub.Status.CONNECTED, model().seerr.client.value?.baseUrl to seerrStatus())
        home.speak()
        settle()
        assertEquals(mock to SeerrHub.Status.CONNECTED, model().seerr.client.value?.baseUrl to seerrStatus())
    }

    /** Eine geladene Liste der Anfragen bleibt bei einem Aussetzer von Seerr stehen; die Seite ohne Verbindung zeigt nur, wer nichts zu zeigen hat. */
    @Test fun dieAnfragenBleibenStehen() {
        debug("requests?count=1&open=1")
        signIn(mock)
        val seerr = Door()
        connectSeerr(seerr.address)
        screen.onNode(hasContentDescription("Anfragen") and hasClickAction()).performClick()
        val request = hasText("Anfrage 90001", substring = true) and hasClickAction()
        screen.waitUntil(20_000) { shows(request) }
        seerr.answer = Answer.DROPPED
        checkSeerr(model(), quiet = true)
        settle()
        assertEquals(SeerrHub.Status.UNREACHABLE, seerrStatus())
        assertTrue("die Liste bleibt", shows(request))
        pass(period)
        assertTrue(shows(request))
        seerr.answer = Answer.SERVER
        pass(period)
        assertEquals(SeerrHub.Status.CONNECTED, seerrStatus())
        assertTrue(shows(request))
    }

    /** Ebenso eine leere: dass nichts offen ist, weiss die Seite ja. */
    @Test fun keineOffenenAnfragenBleibtStehen() {
        debug("requests?count=0&open=1")
        signIn(mock)
        val seerr = Door()
        connectSeerr(seerr.address)
        click(hasContentDescription("Anfragen") and hasClickAction())
        screen.waitForText("Keine offenen Anfragen")
        seerr.answer = Answer.DROPPED
        reload()
        assertEquals(SeerrHub.Status.UNREACHABLE, seerrStatus())
        assertTrue(has("Keine offenen Anfragen"))
    }

    /**
     * Die Seite einer Meldung, im Ausfall geoeffnet, laedt danach von selbst. Steht sie schon da, bleibt sie, wie sie ist, samt der angefangenen Antwort.
     */
    @Test fun dieMeldungLaedtVonSelbst() {
        debug("permissions?set=${1072 + 1048576}") // Recht "Probleme verwalten" dazu
        signIn(mock)
        val seerr = Door()
        connectSeerr(seerr.address)
        runBlocking { model().seerr.client.value!!.reportIssue("movie", 4242, 1, "Das Bild ruckelt", "-") }
        seerr.answer = Answer.DROPPED
        open(Page.SeerrIssue(1))
        settle()
        assertEquals(SeerrHub.Status.UNREACHABLE, seerrStatus())
        assertFalse(has("Das Bild ruckelt"))
        seerr.answer = Answer.SERVER
        pass(period)
        screen.waitForText("Das Bild ruckelt")

        val field = hasSetTextAction()
        screen.onNode(field).performTextInput("Neue Datei liegt da")
        settle()
        val loads = seerr.count("/api/v1/issue/1")
        seerr.answer = Answer.DROPPED
        checkSeerr(model(), quiet = true)
        seerr.answer = Answer.SERVER
        pass(period)
        assertEquals(SeerrHub.Status.CONNECTED, seerrStatus())
        assertTrue("die angefangene Antwort", shows(field and hasText("Neue Datei liegt da")))
        assertEquals("nicht neu geladen", loads, seerr.count("/api/v1/issue/1"))
    }

    /** Die Einstellungen von Seerr fragen einmal beim Oeffnen, nicht alle 20 Sekunden (bis 1.2.138). */
    @Test fun dieEinstellungenFragenEinmal() {
        signIn(mock)
        val seerr = Door()
        connectSeerr(seerr.address)
        pass(1)
        val before = seerr.count(STATUS)
        open(Page.SeerrSettings)
        settle()
        assertEquals(before + 1, seerr.count(STATUS))
        pass(6 * period, polling = true)
        assertEquals(before + 1, seerr.count(STATUS))
    }

    private companion object {
        const val ME = "/Users/Me"
        const val PUBLIC = "/System/Info/Public"
        const val STATUS = "/api/v1/status"
    }
}

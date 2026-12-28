package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.HomeRowSetup
import dev.jellycloud.player.core.HomeRows
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.MyRequests
import dev.jellycloud.player.core.Notifications
import dev.jellycloud.player.core.Rankings
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrOwner
import dev.jellycloud.player.ui.home.HomeStore
import dev.jellycloud.player.ui.home.NumeralGlows
import dev.jellycloud.player.ui.home.NumeralLayouts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.io.File
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

/** Startseite mit Seerr (K12): Top 10 aus der eigenen Mediathek in der Reihenfolge der Trends, Filme im Trend; ohne Seerr fehlen sie. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1600dp-port-night-xxhdpi")
class HomeSeerrTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        OkHttpClient().newCall(Request.Builder().url("$mock/__debug/reset?seerr=1").post("".toRequestBody()).build()).execute().close()
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 30_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun gone(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty()

    @Test fun topZehnUndTrend() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Weiterschauen")
        // Ohne Seerr keine Seerr-Reihen, kein Hinweis
        assert(gone("Top 10 Filme") && gone("Filme im Trend"))
        val measuredBefore = NumeralLayouts.measured
        val glowsBefore = NumeralGlows.rendered
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        waitText("Top 10 Filme")
        waitText("Im Trend diese Woche")
        screen.mainClock.advanceTimeBy(1500)
        screen.waitForIdle()
        screen.onAllNodes(hasScrollAction() and androidx.compose.ui.test.hasScrollToIndexAction())[0].performScrollToNode(hasText("Top 10 Filme"))
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-top10.png")

        // Beide Top-10-Reihen im Bild
        screen.onAllNodes(hasScrollAction() and androidx.compose.ui.test.hasScrollToIndexAction())[0]
            .performScrollToNode(hasContentDescription("Platz 2: Harbor Lights", substring = true))
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-top10-reihen.png")

        // Die Ziffern werden je Rang einmal gemessen und von beiden Reihen geteilt (Apple 112.1): Platz 1 und 2 der Serien messen nicht noch einmal
        val ranks = screen.onAllNodes(hasContentDescription("Platz ", substring = true)).fetchSemanticsNodes()
            .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()?.substringAfter("Platz ")?.substringBefore(":") }
        assertTrue("Karten $ranks", ranks.size > ranks.toSet().size)
        assertTrue("gemessen ${NumeralLayouts.measured - measuredBefore} fuer $ranks", NumeralLayouts.measured - measuredBefore <= ranks.toSet().size)
        // Der Schein ist je Rang und Farbe ein fertiges, weichgezeichnetes Bild (W3, 1.2.58): gezeichnet, und hoechstens einmal je Rang und Reihe
        // (die Bilder bleiben fuer die Sitzung: eine fruehere Pruefung im selben Prozess kann sie schon gezeichnet haben)
        val glows = NumeralGlows.rendered - glowsBefore
        assertTrue("Scheine $glows fuer $ranks", NumeralGlows.rendered > 0 && glows <= 2 * ranks.toSet().size)
        // Plakate so gross wie in den uebrigen Reihen (Handy 118 dp) und im Seitenverhaeltnis 2:3: bis 1.2.57 liess die Zeile dem Plakat nur die Breite ohne
        // die Ueberlappung mit der Ziffer, es war schmaler und wirkte zu hoch (W3)
        // Gemessen an Platz 1 der Serien: die Reihe steht hier ganz im Bild (die der Filme ist oben schon halb hinausgerollt, ihre Grenzen waeren beschnitten)
        val poster = screen.onNode(hasContentDescription("Platz 1: Starfall Station", substring = true)).fetchSemanticsNode().boundsInRoot
        val wanted = with(screen.density) { 118.dp.toPx() }
        assertTrue("Plakat ${poster.width} x ${poster.height}, erwartet $wanted breit", kotlin.math.abs(poster.width - wanted) <= 2f && kotlin.math.abs(poster.height / poster.width - 1.5f) < 0.02f)

        // Druecken: nur das Plakat mit seinem Schatten federt ein, Ziffer und Titel bleiben stehen (Apple 109.6); abgebrochen, damit nichts aufgeht
        val first = screen.onAllNodes(hasContentDescription("Platz 1:", substring = true))[0]
        first.performTouchInput { down(center) }
        screen.mainClock.advanceTimeBy(250)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-top10-druck.png")
        first.performTouchInput { cancel() }
        screen.mainClock.advanceTimeBy(600)
        screen.waitForIdle()
        screen.onAllNodes(hasScrollAction() and androidx.compose.ui.test.hasScrollToIndexAction())[0].performScrollToNode(hasText("Filme im Trend"))
        waitText("Filme im Trend")
    }

    /**
     * Top 10 aus der Ablage (U4, Apple 145.22): nach einem Neustart stehen die zuletzt geladenen Reihen schon beim ersten Aufbau der Startseite da,
     * an ihrem Platz und ohne Anfrage an Seerr; sie bleiben, solange Seerr noch prueft oder gerade nicht antwortet, und gelten 30 Minuten wie jede
     * gemerkte Rangfolge. Bis 1.2.100 kamen sie nach jedem Start erst mit der Antwort von Seerr und schoben sich dann vor "Neu in …".
     */
    @Test fun topZehnAusDerAblage() = runBlocking {
        val c0 = JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "top10-test")
        val auth = c0.authenticateByName("demo", "demo")
        val c = c0.withSession(auth.accessToken, auth.user.id)
        // Zaehlt die Abfragen der Rangfolge (Trends je Art und Zeitraum; "Filme im Trend" fragt ohne Art)
        val trendPages = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            if (url.encodedPath.endsWith("/discover/trending") && url.queryParameter("mediaType") != null) trendPages.incrementAndGet()
            chain.proceed(chain.request())
        }.build()
        val seerr = SeerrClient(mock, SeerrClient.loginWithJellyfin(mock, "demo", "demo"), http = http)
        val file = File(temp.root, "ablage/top10.json")
        val prefs = { AppPrefs() }
        val owner = SeerrOwner("p", seerr.origin, null, 1)
        fun start() = HomeStore(Rankings.Store(Rankings.FileSlot(file)))
        fun ranked(s: HomeStore) = s.rows.filter { it.id in HomeRows.RANKING_ROWS }

        val first = start()
        first.load(c, prefs, "p") { owner }
        assertTrue("noch nichts gemerkt", ranked(first).isEmpty())
        first.loadSeerr(seerr, c, prefs, "p") { owner }
        val shown = ranked(first)
        assertEquals(listOf(HomeRows.TOP_MOVIES, HomeRows.TOP_SERIES), shown.map { it.id })
        assertTrue(trendPages.get() >= 2)
        val saved = file.readText()
        assertTrue("weder Adresse noch Konto in der Ablage", mock.substringAfter("://") !in saved && auth.user.id !in saved)

        // Neustart der App: neue Startseite, neuer Speicher, dieselbe Datei
        val asked = trendPages.get()
        val again = start()
        again.load(c, prefs, "p") { owner }
        assertEquals("dieselben Eintraege, vollstaendig", shown.map { it.items }, ranked(again).map { it.items })
        assertEquals("mit Quelle und Zeitraum", shown.map { it.caption }, ranked(again).map { it.caption })
        val ids = again.rows.map { it.id }
        assertEquals("an ihrem Platz", first.rows.map { it.id }.filter { it in ids }, ids)
        assertTrue("vor \"Neu in …\"", ids.indexOf(HomeRows.TOP_SERIES) < ids.indexOfFirst { it.startsWith("latest:") })
        assertEquals("ohne Anfrage an Seerr", asked, trendPages.get())
        val content = ranked(again).map { it.content }

        // Seerr prueft noch oder antwortet gerade nicht: die Reihen von vorhin bleiben, andere Seerr-Reihen gibt es noch nicht
        again.loadSeerr(null, c, prefs, "p") { owner }
        assertEquals(shown.map { it.entryIds }, ranked(again).map { it.entryIds })
        assertTrue(again.rows.none { it.style == HomeStore.Style.SEERR })

        // Seerr antwortet: die Rangfolge der Ablage gilt noch (30 Minuten), nur die Eintraege kommen frisch; dieselben Titel behalten ihren Stand
        // (die Karten bleiben stehen, Apple 115.5)
        again.loadSeerr(seerr, c, prefs, "p") { owner }
        assertEquals(shown.map { it.entryIds }, ranked(again).map { it.entryIds })
        assertEquals(asked, trendPages.get())
        assertEquals(content, ranked(again).map { it.content })
        assertTrue(again.rows.any { it.style == HomeStore.Style.SEERR })

        // Ohne Seerr oder ohne gueltige Sitzung kommt nichts aus der Ablage; ein anderer Zeitraum hat seinen eigenen Schluessel
        val without = start()
        without.load(c, prefs, "p") { null }
        assertTrue(ranked(without).isEmpty())
        val day = start()
        day.load(c, { AppPrefs(rankingWindow = "day") }, "p") { owner }
        assertTrue(ranked(day).isEmpty())
        // Seerr getrennt oder Sitzung abgelaufen: die Reihen gehen
        again.loadSeerr(null, c, prefs, "p") { null }
        assertTrue(ranked(again).isEmpty())
        // Waehrend des Ladens hat sich dort ein anderes Konto angemeldet: was fuer das vorige schon gelesen war, steht nicht da
        var reads = 0
        val late = start()
        late.load(c, prefs, "p") { if (reads++ == 0) owner else owner.copy(user = 2, account = 2) }
        assertTrue("${ranked(late)}", reads > 1 && ranked(late).isEmpty())
    }

    private suspend fun client(): JellyfinClient {
        val c0 = JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "home-seerr-test")
        val auth = c0.authenticateByName("demo", "demo")
        return c0.withSession(auth.accessToken, auth.user.id)
    }
    private suspend fun seerr() = SeerrClient(mock, SeerrClient.loginWithJellyfin(mock, "demo", "demo"))
    /** `demo` bei Seerr fuer die Startseite des Profils "p". */
    private val demo get() = SeerrOwner("p", mock, 1, 1)

    /**
     * Rueckkehr auf die Startseite: sie ordnet ihre Reihen neu, ohne Anfrage (`arrange`). Die Stelle einer eben beendeten Wiedergabe und "Gesehen" stehen
     * dann trotzdem in jeder Reihe schon da, auch in den Top 10. Bis 1.2.127 kam bis zur naechsten Antwort des Servers der alte Stand zurueck.
     */
    @Test fun neuerStandUeberstehtDasOrdnen() = runBlocking {
        val c = client()
        val store = HomeStore()
        store.load(c, { AppPrefs() }, "p")
        store.loadSeerr(seerr(), c, { AppPrefs() }, "p") { demo }
        fun items(row: String) = store.rows.first { it.id == row }.items
        val continued = items(HomeRows.CONTINUE).map { it.id }
        val movie = items(HomeRows.TOP_MOVIES).first { it.id !in continued }
        fun inTop() = items(HomeRows.TOP_MOVIES).first { it.id == movie.id }

        store.applyLocalStop(movie, 600.0)
        for (step in listOf("gleich", "nach dem Ordnen")) {
            assertEquals("$step: vorn in Weiterschauen", listOf(movie.id) + continued, items(HomeRows.CONTINUE).map { it.id })
            assertEquals("$step: die neue Stelle", listOf(600.0, 600.0), listOf(items(HomeRows.CONTINUE).first(), inTop()).map { it.resumeSeconds })
            store.arrange(AppPrefs(), "p")
        }

        c.setPlayed(movie.id, true)
        try {
            store.refreshItem(c, movie.id)
            for (step in listOf("gleich", "nach dem Ordnen")) {
                assertEquals("$step: gesehen", true, inTop().userData?.played)
                assertEquals("$step: nicht mehr in Weiterschauen", continued, items(HomeRows.CONTINUE).map { it.id })
                store.arrange(AppPrefs(), "p")
            }
        } finally {
            c.setPlayed(movie.id, false)
        }
    }

    /**
     * "Startseite anpassen", waehrend noch geladen wird: am Ende gilt die neue Anordnung. Bis 1.2.127 ordnete das Laden nach den Einstellungen von seinem
     * Beginn, und die eben ausgeblendete Reihe stand wieder da.
     */
    @Test fun angepasstWaehrendDesLadens() = runBlocking {
        val c = client()
        val seerr = seerr()
        val store = HomeStore()
        var prefs = AppPrefs()
        suspend fun hideDuring(what: String, load: suspend () -> Unit) {
            prefs = AppPrefs()
            val running = launch { load() }
            // Bis zur ersten Anfrage; ihre Antwort kommt erst nach dem Umstellen an die Reihe (ein Faden)
            yield()
            prefs = AppPrefs(homeRowsByProfile = mapOf("p" to HomeRowSetup(hidden = listOf(HomeRows.CONTINUE))))
            running.join()
            val rows = store.rows.map { it.id }
            assertTrue("$what: $rows", rows.isNotEmpty() && HomeRows.CONTINUE !in rows)
        }
        hideDuring("Startseite") { store.load(c, { prefs }, "p") }
        hideDuring("Seerr-Reihen") { store.loadSeerr(seerr, c, { prefs }, "p") { demo } }
    }

    /**
     * Eine Anfrage wird erfuellt, waehrend die App offen ist: ihre Karte ("Verfügbar") oeffnet den Titel in der Mediathek, auf der Startseite wie im Reiter
     * Anfragen. Bis 1.2.127 ging seine Seite bei Seerr auf: der gemerkte Titel kannte nur den Stand von vorher.
     */
    @Test fun erfuellteAnfrageOeffnetDieMediathek() {
        fun debug(path: String) = OkHttpClient().newCall(Request.Builder().url("$mock/__debug/$path").post("".toRequestBody()).build()).execute().use { it.body?.string().orEmpty() }
        val id = Regex("\"requests\":(\\d+)").find(debug("requests?count=1&open=1"))!!.groupValues[1].toInt()
        val tmdb = 90_000 + id
        debug("media?tmdb=$tmdb&status=2&title=Nordlicht&year=2024")
        debug("provider?title=Aurora+Protocol&tmdb=$tmdb")
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }

        fun tab(name: String) = screen.onNode(hasContentDescription(name) and hasClickAction()).performClick()
        val card = hasText("Nordlicht") and hasClickAction()
        val ready = card and (hasText("Verfügbar", substring = true) or hasContentDescription("Verfügbar", substring = true))
        fun waitFor(what: androidx.compose.ui.test.SemanticsMatcher) = screen.waitUntil(20_000) { screen.onAllNodes(what).fetchSemanticsNodes().isNotEmpty() }
        /** Tippt auf die Karte: es geht die Detailseite der Mediathek auf (dort laesst sich der Titel abspielen, bei Seerr nicht). Zurueck. */
        fun opensLibrary() {
            screen.onNode(ready).performClick()
            screen.waitUntil(20_000) { screen.onAllNodes(card).fetchSemanticsNodes().isEmpty() }
            waitFor(hasText("Aurora Protocol", substring = true))
            waitFor(hasText("Fortsetzen", substring = true) or hasContentDescription("Fortsetzen", substring = true) or hasText("Abspielen"))
            screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        }

        try {
            // Beide Seiten kennen den Titel schon, solange er fehlt
            waitText("Weiterschauen")
            tab("Anfragen")
            waitFor(card)
            tab("Start")
            waitText("Weiterschauen")
            screen.waitUntil(20_000) {
                runCatching { screen.onAllNodes(hasScrollAction() and androidx.compose.ui.test.hasScrollToIndexAction())[0].performScrollToNode(hasTestTag("homeRow-${HomeRows.MY_REQUESTS}")) }.isSuccess
            }
            waitFor(card)
            assertTrue("noch nicht da", screen.onAllNodes(ready).fetchSemanticsNodes().isEmpty())

            debug("request?id=$id&status=5")
            debug("media?tmdb=$tmdb&status=5")
            screen.runOnUiThread { model().refreshAll() }
            waitFor(ready)
            opensLibrary()

            tab("Anfragen")
            waitText("Abgeschlossen")
            screen.onNode(hasText("Abgeschlossen") and hasClickAction()).performClick()
            waitFor(ready)
            opensLibrary()
        } finally {
            debug("reset?seerr=1")
        }
    }

    /**
     * Die gemerkten Top 10 in der App (U4): antwortet Seerr gerade nicht, bleiben die Reihen stehen (bis 1.2.100 fielen sie weg); die Datei nennt
     * weder Adresse noch Konto; Seerr trennen und Abmelden leeren sie, ebenso die Ablage von "Meine Anfragen". Bildaufnahme start-top10-ausfall.png.
     */
    @Test fun topZehnBleibenBeiAusfallUndGehenMitDemAbmelden() {
        debug("requests?count=1&open=1")
        val file = File(temp.root, "top10.json")
        fun seerrMode(set: String) = OkHttpClient().newCall(Request.Builder().url("$mock/__debug/mode?set=$set").post("".toRequestBody()).build()).execute().close()
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Weiterschauen")
        assertTrue(files.none { it.exists() })
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        screen.waitUntil(20_000) { reachable(HomeRows.TOP_MOVIES) }
        waitInLoop(10_000) { files.all { it.isFile } }
        val saved = file.readText()
        assertTrue(saved.take(300), "\"Id\"" in saved && mock.substringAfter("://") !in saved && model().account.value!!.userId !in saved)
        screen.waitUntil(20_000) { reachable(HomeRows.TRENDING) }

        // Neustart der App, waehrend Seerr nicht antwortet: ein neues Modell liest Profile und Ablage. Schon in dem Augenblick, in dem die Verbindung
        // des Profils steht, kennt es das Seerr des Profils (sonst kaeme die Startseite zu frueh), und der erste Aufbau der Startseite hat die Top 10
        seerrMode("down")
        val owner = androidx.lifecycle.ViewModelStore()
        val again = androidx.lifecycle.ViewModelProvider(owner, androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.getInstance(screen.activity.application))[AppModel::class.java]
        try {
            var atClient: SeerrOwner? = null
            val seen = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate).launch {
                again.client.first { it != null }
                atClient = again.seerr.owner
            }
            // Die Bedingung fragt weder Fenster noch Bildschirm: die Hauptschleife laeuft hier nur, wenn sie eigens angestossen wird
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); seen.isCompleted }
            assertTrue("Seerr des Profils bekannt, sobald die Verbindung steht", atClient != null)
            val home = HomeStore(again.rankings, again.myRequests)
            onMain { home.load(again.client.value!!, { again.prefs.value }, again.account.value!!.id) { atClient } }
            assertEquals(HomeRows.RANKING_ROWS, home.rows.filter { it.id in HomeRows.RANKING_ROWS }.map { it.id })
            assertTrue(home.rows.first { it.id == HomeRows.TOP_MOVIES }.items.isNotEmpty())
            assertEquals("Meine Anfragen ebenso", listOf("Anfrage 90001"), home.myTitles())
        } finally {
            owner.clear()
        }

        // Seerr antwortet nicht mehr: seine Reihen bleiben stehen wie unter Windows (bis 1.2.128 nur die Top 10)
        checkSeerr(model())
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.UNREACHABLE }
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
        assertTrue("Top 10 Filme und Serien bleiben", reachable(HomeRows.TOP_SERIES) && reachable(HomeRows.TOP_MOVIES))
        assertTrue("Filme im Trend und Entdecken auch", reachable(HomeRows.TRENDING) && reachable(HomeRows.DISCOVER_MIXED))
        assertTrue(file.isFile)
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-top10-ausfall.png")

        // Seerr ist wieder da: alle Reihen
        seerrMode("ok")
        checkSeerr(model())
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        screen.waitUntil(20_000) { reachable(HomeRows.TRENDING) }
        assertTrue(reachable(HomeRows.TOP_MOVIES))

        // Seerr getrennt: Reihen und Datei gehen
        screen.runOnUiThread { model().seerr.disconnect() }
        screen.waitUntil(20_000) { files.none { it.exists() } && !reachable(HomeRows.TOP_MOVIES) && !reachable(HomeRows.TRENDING) && !reachable(HomeRows.MY_REQUESTS) }

        // Wieder verbunden wird wieder gemerkt; Abmelden leert die Ablage, und nichts kommt nach
        onMain { model().seerr.connect(mock, "demo", "demo") }
        waitInLoop(20_000) { files.all { it.isFile } }
        screen.runOnUiThread { model().signOut() }
        waitInLoop(20_000) { model().phase.value == AppModel.Phase.SIGNED_OUT }
        waitInLoop(10_000) { files.none { it.exists() } }
        Thread.sleep(1500)
        screen.waitForIdle()
        assertTrue("nach dem Abmelden bleibt nichts liegen", files.none { it.exists() })
    }

    /** Wartet auf etwas, das weder Fenster noch Bildschirm fragt (eine Datei): die Hauptschleife, in der die Seiten laden, laeuft dabei nur angestossen. */
    private fun waitInLoop(ms: Long, done: () -> Boolean) = screen.waitUntil(ms) { shadowOf(Looper.getMainLooper()).idle(); done() }

    /** Titel der Karten einer Reihe der Startseite, von links (nur die gebauten; Karten sind hoeher als breit, der Reihentitel nicht). */
    private fun rowTitles(row: String): List<String> =
        screen.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("homeRow-$row"))).fetchSemanticsNodes()
            .filter { it.boundsInRoot.height > it.boundsInRoot.width }.sortedBy { it.boundsInRoot.left }
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }

    /** "Entdecken" (Apple 116.14): beliebte Filme und Serien im Wechsel, beginnend mit einem Film, aus denselben Listen wie deren Reihen. */
    @Test fun entdeckenGemischt() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Weiterschauen")
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        waitText("Top 10 Filme")
        val list = screen.onAllNodes(hasScrollAction() and androidx.compose.ui.test.hasScrollToIndexAction())[0]
        fun show(row: String): List<String> {
            list.performScrollToNode(hasTestTag("homeRow-$row"))
            screen.mainClock.advanceTimeBy(800)
            screen.waitForIdle()
            return rowTitles(row)
        }
        val movies = show("seerrPopularMovies")
        val series = show("seerrPopularSeries")
        val mixed = show("seerrDiscover")
        assertTrue("Filme $movies, Serien $series, gemischt $mixed", movies.size >= 2 && series.isNotEmpty() && mixed.size >= 3)
        assertEquals(listOf(movies[0], series[0], movies[1]), mixed.take(3))
        waitText("Entdecken")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-entdecken.png")
        // Keine eigene Abfrage: je Laden so oft "/discover/movies" wie die kommenden Filme (die gemischte Reihe liest die beliebten mit)
        val log = OkHttpClient().newCall(Request.Builder().url("$mock/__debug/discover").post("".toRequestBody()).build()).execute().use { it.body?.string().orEmpty() }
        val popular = Regex("\"path\":\"/discover/movies\",\"page\":1").findAll(log).count()
        val upcoming = Regex("\"path\":\"/discover/movies/upcoming\",\"page\":1").findAll(log).count()
        assertTrue(log, popular >= 1 && popular == upcoming)
    }

    private fun debug(path: String) = OkHttpClient().newCall(Request.Builder().url("$mock/__debug/$path").post("".toRequestBody()).build()).execute().close()

    /**
     * Jede Seerr-Reihe steht da, sobald ihre Antwort da ist: haengt "Meine Anfragen" (Seerr wartet dabei auf Radarr und Sonarr), sind die uebrigen schon zu
     * sehen. "Entdecken" wartet auf beide beliebten Listen und kommt einmal. Bis 1.2.128 hielt die langsamste Antwort alle auf.
     */
    @Test fun jedeReiheKommtFuerSich() = runBlocking {
        debug("requests?count=2&open=1")
        val c = client()
        val seerr = seerr()
        val store = HomeStore()
        store.load(c, { AppPrefs() }, "p")
        fun rows() = store.rows.map { it.id }
        try {
            suspend fun until(what: String, ok: () -> Boolean) {
                runCatching { withTimeout(15_000) { while (!ok()) delay(20) } }.onFailure { throw AssertionError("$what: ${rows()}", it) }
            }
            debug("delay?requests=hold")
            val first = launch { store.loadSeerr(seerr, c, { AppPrefs() }, "p") { demo } }
            until("ohne die Anfragen") { rows().containsAll(listOf(HomeRows.TRENDING, HomeRows.DISCOVER_MIXED, HomeRows.TOP_MOVIES)) }
            assertFalse(HomeRows.MY_REQUESTS in rows())
            debug("delay?requests=0")
            first.join()
            assertTrue(HomeRows.MY_REQUESTS in rows())
            assertEquals("nur einmal aufgetreten", 0, store.rows.first { it.id == HomeRows.DISCOVER_MIXED }.content)

            // Von den beiden beliebten Listen fehlt noch eine: "Entdecken" ist noch nicht da, statt halb
            val again = HomeStore()
            again.load(c, { AppPrefs() }, "p")
            debug("delay?seerr=/discover/tv")
            val second = launch { again.loadSeerr(seerr, c, { AppPrefs() }, "p") { demo } }
            until("Trend vor Entdecken") { again.rows.any { it.id == HomeRows.TRENDING } }
            delay(500)
            assertTrue(again.rows.none { it.id == HomeRows.DISCOVER_MIXED })
            debug("delay?seerr=0")
            second.join()
            val mixed = again.rows.first { it.id == HomeRows.DISCOVER_MIXED }
            assertEquals(listOf(0, true, true), listOf(mixed.content, mixed.seerr.any { it.isMovie }, mixed.seerr.any { !it.isMovie }))
        } finally {
            debug("delay?requests=0&seerr=0")
            debug("reset?seerr=1")
        }
    }

    /** Wartet, waehrend nebenher geladen wird (ein Faden). */
    private suspend fun until(what: String, ok: () -> Boolean) {
        runCatching { withTimeout(15_000) { while (!ok()) delay(20) } }.onFailure { throw AssertionError(what, it) }
    }
    private fun HomeStore.fromSeerr() = rows.map { it.id }.filter { it in HomeRows.SEERR_ROWS }.toSet()
    private fun HomeStore.mine() = rows.firstOrNull { it.id == HomeRows.MY_REQUESTS }
    private fun HomeStore.myTitles() = mine()?.requests?.map { it.second?.title }

    /**
     * Was von Seerr dasteht, gehoert zum Konto dort: antwortet es nur gerade nicht oder zieht es um, bleibt es stehen; ein anderes Konto oder ein anderes
     * Profil sieht nichts davon, auch nicht bis zur ersten Antwort, und bekommt auch keine Antwort, die noch dem vorigen galt.
     */
    @Test fun reihenGehoerenIhremKonto() = runBlocking {
        debug("requests?count=2&open=1")
        try {
            val c = client()
            val seerr = seerr()
            val prefs = { AppPrefs() }
            val owner = demo
            suspend fun filled() = HomeStore().also {
                it.load(c, prefs, "p") { owner }
                it.loadSeerr(seerr, c, prefs, "p") { owner }
            }
            val store = filled()
            val all = store.fromSeerr()
            assertTrue("$all", all.containsAll(listOf(HomeRows.TRENDING, HomeRows.DISCOVER_MIXED, HomeRows.MY_REQUESTS, HomeRows.TOP_MOVIES)))
            store.loadSeerr(null, c, prefs, "p") { owner }
            assertEquals("antwortet gerade nicht", all, store.fromSeerr())
            val moved = owner.copy(profile = "neu", address = "https://neu.example")
            store.forSeerr(moved, AppPrefs(), "p")
            assertEquals("umgezogen, die Seite kennt das Profil noch unter der alten Kennung", all, store.fromSeerr())
            store.forSeerr(moved, AppPrefs(), "neu")
            assertEquals("umgezogen", all, store.fromSeerr())

            val other = owner.copy(user = 2, account = 2)
            store.forSeerr(other.copy(profile = "neu"), AppPrefs(), "neu")
            assertEquals("anderes Konto", emptySet<String>(), store.fromSeerr())
            for ((what, next) in listOf("anderes Profil" to other.copy(profile = "q"), "abgemeldet" to null)) {
                val page = filled()
                page.loadSeerr(null, c, prefs, next?.profile ?: "p") { next }
                assertEquals(what, emptySet<String>(), page.fromSeerr())
            }
            // Neu verbunden mit einem anderen Konto, seine Antworten stehen noch aus
            val again = filled()
            val loading = launch(start = CoroutineStart.UNDISPATCHED) { again.loadSeerr(seerr, c, prefs, "p") { other } }
            assertEquals("vor der ersten Antwort", emptySet<String>(), again.fromSeerr())
            loading.cancelAndJoin()

            // Das Konto wechselt, waehrend die Antwort fuer das vorige noch aussteht: sie steht nicht da und wird nicht gemerkt, fuer keines der beiden
            val memory = MyRequests()
            val late = HomeStore(remembered = memory)
            var now = owner
            late.load(c, prefs, "p") { now }
            debug("delay?requests=hold")
            val running = launch { late.loadSeerr(seerr, c, prefs, "p") { now } }
            until("die uebrigen Reihen") { late.fromSeerr().containsAll(all - HomeRows.MY_REQUESTS) }
            now = other
            debug("delay?requests=0")
            running.join()
            assertEquals("die Antwort fuer das vorige Konto", emptySet<String>(), late.fromSeerr())
            assertEquals(listOf(null, null), listOf(memory.of(owner), memory.of(other)))
        } finally {
            debug("delay?requests=0")
            debug("reset?seerr=1")
        }
    }

    /**
     * "Meine Anfragen" aus der Ablage (Apple 151.14): nach einem Neustart steht die Reihe mit dem ersten Aufbau der Startseite an ihrem Platz, ohne Anfrage an
     * Seerr, und wird an Ort und Stelle ersetzt, wenn es antwortet. Bis 1.2.136 kam sie nach jedem Start erst mit der Antwort und schob sich dazwischen.
     */
    @Test fun meineAnfragenAusDerAblage() = runBlocking {
        debug("requests?count=2&open=1")
        val c = client()
        val prefs = { AppPrefs() }
        val owner = demo
        val file = File(temp.root, "ablage/requests.json")
        // Zaehlt die Fragen an Seerr und laesst auf Wunsch die Angaben der Titel scheitern
        val asked = AtomicInteger()
        val broken = AtomicBoolean()
        val cookie = SeerrClient.loginWithJellyfin(mock, "demo", "demo")
        val seerr = SeerrClient(mock, cookie, http = OkHttpClient.Builder().addInterceptor { chain ->
            asked.incrementAndGet()
            val answer = chain.proceed(chain.request())
            if (broken.get() && "/movie/" in chain.request().url.encodedPath) answer.newBuilder().code(500).build() else answer
        }.build())
        // Wie nach einem Neustart: neue Startseite, neuer Speicher, dieselbe Datei
        suspend fun start(by: SeerrOwner? = owner) = MyRequests(Rankings.FileSlot(file), CoroutineScope(Dispatchers.Unconfined)).let { memory ->
            memory.load()
            HomeStore(remembered = memory).also { it.load(c, prefs, "p") { by } }
        }
        try {
            val first = start()
            assertNull("noch nichts gemerkt", first.mine())
            first.loadSeerr(seerr, c, prefs, "p") { owner }
            assertEquals(listOf("Anfrage 90002", "Anfrage 90001"), first.myTitles())
            val saved = file.readText()
            for (word in listOf(mock.substringAfter("://"), cookie, "Demo", c.userId!!)) assertFalse("$word steht nicht in der Ablage: $saved", word in saved)

            val before = asked.get()
            val again = start()
            assertEquals("ohne Anfrage an Seerr", before, asked.get())
            assertEquals("dieselben Karten", first.mine()!!.entryIds to first.myTitles(), again.mine()?.entryIds to again.myTitles())
            val ids = again.rows.map { it.id }
            assertEquals("an ihrem Platz", first.rows.map { it.id }.filter { it in ids }, ids)
            again.loadSeerr(null, c, prefs, "p") { owner }
            assertEquals("Seerr prueft noch oder antwortet nicht", first.myTitles(), again.myTitles())
            again.forSeerr(null, AppPrefs(), "p")
            assertNull("Anmeldung abgelaufen", again.mine())
            again.forSeerr(owner, AppPrefs(), "p")
            assertEquals("und dasselbe Konto wieder angemeldet", first.myTitles(), again.myTitles())

            // Dieselben Anfragen: die Karten bleiben stehen, ihre Titel kommen frisch
            debug("media?tmdb=90002&status=2&title=Nordlicht&year=2024")
            val content = again.mine()!!.content
            again.loadSeerr(seerr, c, prefs, "p") { owner }
            assertEquals(content to listOf("Nordlicht", "Anfrage 90001"), again.mine()!!.content to again.myTitles())

            // Kommen die Titel gerade nicht, bleiben die gemerkten stehen
            broken.set(true)
            val offline = start()
            offline.loadSeerr(seerr, c, prefs, "p") { owner }
            assertEquals(listOf("Nordlicht", "Anfrage 90001"), offline.myTitles())
            // Eine Anfrage mehr, ihr Titel fehlt noch: ab der ersten Antwort zaehlt, was Seerr nennt, nicht mehr, was gemerkt ist
            debug("requests?count=1&open=1")
            offline.loadSeerr(seerr, c, prefs, "p") { owner }
            offline.forSeerr(owner, AppPrefs(), "p")
            assertEquals(listOf(null, "Nordlicht", "Anfrage 90001"), offline.myTitles())
            assertEquals("unvollstaendig wird nichts gemerkt", listOf("Nordlicht", "Anfrage 90001"), start().myTitles())
            broken.set(false)

            // Mit ihrem Titel ein neuer Stand der Reihe, und der naechste Start hat ihn auch
            offline.loadSeerr(seerr, c, prefs, "p") { owner }
            val three = listOf("Anfrage 90003", "Nordlicht", "Anfrage 90001")
            assertEquals(content + 1 to three, offline.mine()!!.content to offline.myTitles())
            assertEquals(three, start().myTitles())

            for ((what, by) in listOf("andere Nummer" to owner.copy(user = 2), "andere Adresse" to owner.copy(address = "https://neu.example"),
                "Nummer noch nicht bekannt" to owner.copy(user = null), "ohne gueltige Sitzung" to null)) assertNull(what, start(by).mine())
            // Bestaetigt Seerr die Nummer erst nach dem Start (angemeldet mit einer aelteren Version), steht die Reihe in dem Augenblick da
            val later = start(owner.copy(user = null))
            later.forSeerr(owner, AppPrefs(), "p")
            assertEquals(three, later.myTitles())

            // Keine Anfragen mehr: die Reihe geht, auch fuer den naechsten Start
            debug("reset?seerr=1")
            later.loadSeerr(seerr, c, prefs, "p") { owner }
            assertEquals(listOf(null, null), listOf(later.mine(), start().mine()))
        } finally {
            debug("reset?seerr=1")
        }
    }

    // ---------- Gemerktes in der App ----------

    /** Rollt zur Reihe; falsch, wenn es sie nicht gibt. */
    private fun reachable(row: String) =
        runCatching { screen.onAllNodes(hasScrollAction() and androidx.compose.ui.test.hasScrollToIndexAction())[0].performScrollToNode(hasTestTag("homeRow-$row")) }.isSuccess
    /** Wartet, bis "Meine Anfragen" genau diese Titel zeigt, von links. */
    private fun requests(vararg shown: String) {
        val card = hasText("Anfrage 9", substring = true) and hasClickAction() and hasAnyAncestor(hasTestTag("homeRow-${HomeRows.MY_REQUESTS}"))
        fun titles() = screen.onAllNodes(card).fetchSemanticsNodes().sortedBy { it.boundsInRoot.left }
            .map { n -> n.config[SemanticsProperties.Text].first { it.text.startsWith("Anfrage 9") }.text }
        runCatching { screen.waitUntil(20_000) { reachable(HomeRows.MY_REQUESTS) && titles() == shown.toList() } }
            .onFailure { throw AssertionError("${shown.toList()} statt ${titles()}", it) }
    }
    private val files get() = listOf("requests.json", "top10.json").map { File(temp.root, it) }
    private fun status() = model().seerr.connection.value.status

    private fun signInWithSeerr() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { status() == SeerrHub.Status.CONNECTED }
        waitText("Weiterschauen")
    }

    /**
     * Neustart, waehrend Seerr nicht antwortet: "Meine Anfragen" steht da wie die Top 10. Meldet es sich wieder, kommt der Rest von selbst, und die Reihe zeigt,
     * was inzwischen dazukam.
     */
    @Test fun neustartWaehrendSeerrNichtAntwortet() {
        debug("requests?count=2&open=1")
        signInWithSeerr()
        requests("Anfrage 90002", "Anfrage 90001")
        waitInLoop(20_000) { files.all { it.isFile } }

        debug("mode?set=down")
        screen.runOnUiThread { screen.activity.viewModelStore.clear() }
        screen.activityRule.scenario.recreate()
        screen.waitUntil(20_000) { status() == SeerrHub.Status.UNREACHABLE }
        waitText("Weiterschauen")
        requests("Anfrage 90002", "Anfrage 90001")
        assertTrue("die Top 10 auch, der Rest noch nicht", reachable(HomeRows.TOP_MOVIES) && !reachable(HomeRows.TRENDING))
        reachable(HomeRows.MY_REQUESTS)
        screen.mainClock.advanceTimeBy(900)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-anfragen-ausfall.png")

        debug("requests?count=1&open=1")
        debug("mode?set=ok")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Notifications.INTERVAL_MS + 1_000))
        screen.waitUntil(20_000) { status() == SeerrHub.Status.CONNECTED }
        requests("Anfrage 90003", "Anfrage 90002", "Anfrage 90001")
        screen.waitUntil(20_000) { reachable(HomeRows.TRENDING) }
    }

    /**
     * Unter derselben Adresse ist jetzt ein anderes Konto (Seerr neu aufgesetzt: derselbe Jellyfin-Benutzer unter einer anderen Nummer): im selben Schritt geht
     * alles, was vom bisherigen gemerkt ist, ob es die Pruefung findet oder eine neue Anmeldung. Bis 1.2.136 blieben die Top 10 des vorigen Kontos.
     */
    @Test fun anderesKontoBekommtNichtsVomVorigen() {
        debug("requests?count=2&open=1")
        signInWithSeerr()
        assertEquals(1, model().account.value?.seerr?.seerrUserId)
        requests("Anfrage 90002", "Anfrage 90001")
        waitInLoop(20_000) { files.all { it.isFile } }
        fun remembered(user: Int) = model().myRequests.of(SeerrOwner(model().account.value!!.id, mock, user, 0))

        debug("identity?user=7")
        checkSeerr(model())
        assertEquals(SeerrHub.Status.UNAUTHORIZED to null, status() to remembered(1))
        screen.waitForIdle()
        assertEquals("nichts mehr davon auf der Seite", emptyList<String>(), HomeRows.SEERR_ROWS.filter(::reachable))
        waitInLoop(20_000) { files.none { it.exists() } }

        debug("requests?count=1&open=1&by=7")
        onMain { model().seerr.connect(mock, "demo", "demo") }
        assertEquals(7, model().account.value?.seerr?.seerrUserId)
        requests("Anfrage 90003")
        waitInLoop(20_000) { files.all { it.isFile } }

        // Und wieder zurueck, diesmal findet es die Anmeldung selbst; die Antwort des neuen Kontos steht noch aus
        debug("identity")
        debug("delay?requests=hold")
        onMain { model().seerr.connect(mock, "demo", "demo") }
        assertEquals(1 to null, model().account.value?.seerr?.seerrUserId to remembered(7))
        screen.waitForIdle()
        assertFalse("bis zur Antwort nichts vom vorigen", reachable(HomeRows.MY_REQUESTS))
        debug("delay?requests=0")
        requests("Anfrage 90002", "Anfrage 90001")
    }

    /**
     * Eine Anmeldung bei Seerr mit einem anderen Konto endet erst, wenn schon ein anderes Profil aktiv ist: dessen gemerkte Top 10 bleiben, auch wenn seine
     * eigene Anmeldung dort abgelaufen ist. Liegen noch die des vorigen Profils da, gehen sie.
     */
    @Test fun spaeteAnmeldungLaesstDemAktivenProfilSeineTopZehn() {
        signInWithSeerr()
        val top = files.last()
        fun text() = runCatching { top.readText() }.getOrNull() // null auch, waehrend sie eben ersetzt wird
        waitInLoop(20_000) { text() != null }
        val saved = text()
        val first = model().accounts.find(model().account.value!!.id)!!
        val second = first.copy(userId = "ffeeddccbbaa99887766554433221100", userName = "Alex")
        onMain {
            model().accounts.add(second)
            model().accounts.activate(first.id)
        }
        /** Meldet das erste Profil als `user` an, wechselt zum zweiten und laesst die Anmeldung danach zu Ende gehen. */
        fun lateLogin(user: String, onSecond: () -> Unit) {
            debug("delay?writes=hold")
            try {
                val login = onMain { MainScope().launch { model().seerr.connect(mock, user, "demo") } }
                screen.runOnUiThread { model().switchAccount(second) }
                waitInLoop(20_000) { model().account.value?.id == second.id }
                onSecond()
                assertFalse("die Anmeldung laeuft noch", login.isCompleted)
                debug("delay?writes=0")
                waitInLoop(20_000) { login.isCompleted }
            } finally {
                debug("delay?writes=0")
            }
            assertEquals("angemeldet ist das erste Profil, aktiv das zweite", user to second.id, model().accounts.find(first.id)?.seerr?.userName to model().account.value?.id)
        }

        var own: String? = null
        lateLogin("demo2") {
            waitInLoop(20_000) { status() == SeerrHub.Status.CONNECTED && text() !in listOf(null, saved) }
            own = text()
            debug("mode?set=expired")
            checkSeerr(model())
            assertEquals(SeerrHub.Status.UNAUTHORIZED, status())
        }
        Thread.sleep(500)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("die Top 10 des aktiven Profils liegen noch da", text() == own)

        // Das zweite Profil ohne Seerr: in der Ablage liegen noch die Top 10 des ersten
        screen.runOnUiThread { model().switchAccount(first) }
        waitInLoop(20_000) { status() == SeerrHub.Status.CONNECTED && text() !in listOf(null, own) }
        onMain { model().accounts.setSeerr(second.id, null) }
        lateLogin("demo") {
            waitInLoop(5_000) { status() == SeerrHub.Status.NONE }
            assertTrue(top.isFile)
        }
        waitInLoop(10_000) { !top.exists() }
    }

    /** Anmeldung bei Seerr abgelaufen: es wird nichts gezeigt, die Ablage bleibt. Meldet sich dasselbe Konto wieder an, steht die Reihe sofort da. */
    @Test fun abgelaufeneAnmeldungBehaeltDieAblage() {
        debug("requests?count=2&open=1")
        signInWithSeerr()
        requests("Anfrage 90002", "Anfrage 90001")
        waitInLoop(20_000) { files.all { it.isFile } }

        debug("mode?set=expired")
        checkSeerr(model())
        assertEquals(SeerrHub.Status.UNAUTHORIZED, status())
        screen.waitForIdle()
        assertFalse(reachable(HomeRows.MY_REQUESTS))
        assertTrue("die Ablage bleibt", files.all { it.isFile })

        debug("delay?requests=hold")
        try {
            onMain { model().seerr.connect(mock, "demo", "demo") }
            requests("Anfrage 90002", "Anfrage 90001")
        } finally {
            debug("delay?requests=0")
        }
    }
}

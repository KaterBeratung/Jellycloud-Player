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
import dev.jellycloud.player.core.Rankings
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.ui.home.HomeStore
import dev.jellycloud.player.ui.home.NumeralGlows
import dev.jellycloud.player.ui.home.NumeralLayouts
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        fun start() = HomeStore(Rankings.Store(Rankings.FileSlot(file)))
        fun ranked(s: HomeStore) = s.rows.filter { it.id in HomeRows.RANKING_ROWS }

        val first = start()
        first.load(c, prefs, "p", seerr.origin)
        assertTrue("noch nichts gemerkt", ranked(first).isEmpty())
        first.loadSeerr(seerr, c, null, prefs, "p")
        val shown = ranked(first)
        assertEquals(listOf(HomeRows.TOP_MOVIES, HomeRows.TOP_SERIES), shown.map { it.id })
        assertTrue(trendPages.get() >= 2)
        val saved = file.readText()
        assertTrue("weder Adresse noch Konto in der Ablage", mock.substringAfter("://") !in saved && auth.user.id !in saved)

        // Neustart der App: neue Startseite, neuer Speicher, dieselbe Datei
        val asked = trendPages.get()
        val again = start()
        again.load(c, prefs, "p", seerr.origin)
        assertEquals("dieselben Eintraege, vollstaendig", shown.map { it.items }, ranked(again).map { it.items })
        assertEquals("mit Quelle und Zeitraum", shown.map { it.caption }, ranked(again).map { it.caption })
        val ids = again.rows.map { it.id }
        assertEquals("an ihrem Platz", first.rows.map { it.id }.filter { it in ids }, ids)
        assertTrue("vor \"Neu in …\"", ids.indexOf(HomeRows.TOP_SERIES) < ids.indexOfFirst { it.startsWith("latest:") })
        assertEquals("ohne Anfrage an Seerr", asked, trendPages.get())
        val content = ranked(again).map { it.content }

        // Seerr prueft noch oder antwortet gerade nicht: die Reihen von vorhin bleiben, andere Seerr-Reihen gibt es noch nicht
        again.loadSeerr(null, c, null, prefs, "p", keep = seerr.origin)
        assertEquals(shown.map { it.entryIds }, ranked(again).map { it.entryIds })
        assertTrue(again.rows.none { it.style == HomeStore.Style.SEERR })

        // Seerr antwortet: die Rangfolge der Ablage gilt noch (30 Minuten), nur die Eintraege kommen frisch; dieselben Titel behalten ihren Stand
        // (die Karten bleiben stehen, Apple 115.5)
        again.loadSeerr(seerr, c, null, prefs, "p")
        assertEquals(shown.map { it.entryIds }, ranked(again).map { it.entryIds })
        assertEquals(asked, trendPages.get())
        assertEquals(content, ranked(again).map { it.content })
        assertTrue(again.rows.any { it.style == HomeStore.Style.SEERR })

        // Ohne Seerr oder ohne gueltige Sitzung kommt nichts aus der Ablage; ein anderer Zeitraum hat seinen eigenen Schluessel
        val without = start()
        without.load(c, prefs, "p", null)
        assertTrue(ranked(without).isEmpty())
        val day = start()
        day.load(c, { AppPrefs(rankingWindow = "day") }, "p", seerr.origin)
        assertTrue(ranked(day).isEmpty())
        // Seerr getrennt oder Sitzung abgelaufen: die Reihen gehen
        again.loadSeerr(null, c, null, prefs, "p")
        assertTrue(ranked(again).isEmpty())
    }

    private suspend fun client(): JellyfinClient {
        val c0 = JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "home-seerr-test")
        val auth = c0.authenticateByName("demo", "demo")
        return c0.withSession(auth.accessToken, auth.user.id)
    }
    private suspend fun seerr() = SeerrClient(mock, SeerrClient.loginWithJellyfin(mock, "demo", "demo"))

    /**
     * Rueckkehr auf die Startseite: sie ordnet ihre Reihen neu, ohne Anfrage (`arrange`). Die Stelle einer eben beendeten Wiedergabe und "Gesehen" stehen
     * dann trotzdem in jeder Reihe schon da, auch in den Top 10. Bis 1.2.127 kam bis zur naechsten Antwort des Servers der alte Stand zurueck.
     */
    @Test fun neuerStandUeberstehtDasOrdnen() = runBlocking {
        val c = client()
        val store = HomeStore()
        store.load(c, { AppPrefs() }, "p")
        store.loadSeerr(seerr(), c, null, { AppPrefs() }, "p")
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
        hideDuring("Seerr-Reihen") { store.loadSeerr(seerr, c, null, { prefs }, "p") }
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
     * weder Adresse noch Konto; Seerr trennen und Abmelden leeren sie. Bildaufnahme start-top10-ausfall.png.
     */
    @Test fun topZehnBleibenBeiAusfallUndGehenMitDemAbmelden() {
        val file = File(temp.root, "top10.json")
        fun seerrMode(set: String) = OkHttpClient().newCall(Request.Builder().url("$mock/__debug/mode?set=$set").post("".toRequestBody()).build()).execute().close()
        fun list() = screen.onAllNodes(hasScrollAction() and androidx.compose.ui.test.hasScrollToIndexAction())[0]
        fun reachable(row: String) = runCatching { list().performScrollToNode(hasTestTag("homeRow-$row")) }.isSuccess
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Weiterschauen")
        assertFalse(file.exists())
        onMain { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        waitText("Top 10 Filme")
        waitInLoop(10_000) { file.isFile }
        val saved = file.readText()
        assertTrue(saved.take(300), "\"Id\"" in saved && mock.substringAfter("://") !in saved && model().account.value!!.userId !in saved)
        screen.waitUntil(20_000) { reachable(HomeRows.TRENDING) }

        // Neustart der App, waehrend Seerr nicht antwortet: ein neues Modell liest Profile und Ablage. Schon in dem Augenblick, in dem die Verbindung
        // des Profils steht, kennt es das Seerr des Profils (sonst kaeme die Startseite zu frueh), und der erste Aufbau der Startseite hat die Top 10
        seerrMode("down")
        val owner = androidx.lifecycle.ViewModelStore()
        val again = androidx.lifecycle.ViewModelProvider(owner, androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.getInstance(screen.activity.application))[AppModel::class.java]
        try {
            var atClient: String? = null
            val seen = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate).launch {
                again.client.first { it != null }
                atClient = again.seerr.rememberedAddress
            }
            // Die Bedingung fragt weder Fenster noch Bildschirm: die Hauptschleife laeuft hier nur, wenn sie eigens angestossen wird
            screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); seen.isCompleted }
            assertTrue("Seerr des Profils bekannt, sobald die Verbindung steht", atClient != null)
            val home = HomeStore(again.rankings)
            onMain { home.load(again.client.value!!, { again.prefs.value }, again.account.value!!.id, atClient) }
            assertEquals(HomeRows.RANKING_ROWS, home.rows.filter { it.id in HomeRows.RANKING_ROWS }.map { it.id })
            assertTrue(home.rows.first { it.id == HomeRows.TOP_MOVIES }.items.isNotEmpty())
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
        screen.waitUntil(20_000) { !file.exists() && !reachable(HomeRows.TOP_MOVIES) && !reachable(HomeRows.TRENDING) }

        // Wieder verbunden wird wieder gemerkt; Abmelden leert die Ablage, und nichts kommt nach
        onMain { model().seerr.connect(mock, "demo", "demo") }
        waitInLoop(20_000) { file.isFile }
        screen.runOnUiThread { model().signOut() }
        waitInLoop(20_000) { model().phase.value == AppModel.Phase.SIGNED_OUT }
        waitInLoop(10_000) { !file.exists() }
        Thread.sleep(1500)
        screen.waitForIdle()
        assertFalse("nach dem Abmelden bleibt nichts liegen", file.exists())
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
        val user = seerr.me().id
        val store = HomeStore()
        store.load(c, { AppPrefs() }, "p")
        fun rows() = store.rows.map { it.id }
        try {
            suspend fun until(what: String, ok: () -> Boolean) {
                runCatching { withTimeout(15_000) { while (!ok()) delay(20) } }.onFailure { throw AssertionError("$what: ${rows()}", it) }
            }
            debug("delay?requests=hold")
            val first = launch { store.loadSeerr(seerr, c, user, { AppPrefs() }, "p") }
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
            val second = launch { again.loadSeerr(seerr, c, user, { AppPrefs() }, "p") }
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

    /**
     * Was von Seerr dasteht, gehoert zu Profil, Adresse und Konto dort: antwortet es nur gerade nicht, bleibt es stehen; ein anderes Konto, eine andere Adresse
     * oder ein anderes Profil sieht nichts davon, auch nicht bis zur ersten Antwort.
     */
    @Test fun reihenGehoerenIhremKonto() = runBlocking {
        debug("requests?count=2&open=1")
        try {
            val c = client()
            val seerr = seerr()
            val user = seerr.me().id
            val prefs = { AppPrefs() }
            suspend fun filled() = HomeStore().also {
                it.load(c, prefs, "p")
                it.loadSeerr(seerr, c, user, prefs, "p")
            }
            fun HomeStore.fromSeerr() = rows.map { it.id }.filter { it in HomeRows.SEERR_ROWS }.toSet()
            val store = filled()
            val all = store.fromSeerr()
            assertTrue("$all", all.containsAll(listOf(HomeRows.TRENDING, HomeRows.DISCOVER_MIXED, HomeRows.MY_REQUESTS, HomeRows.TOP_MOVIES)))
            store.loadSeerr(null, c, user, prefs, "p", keep = seerr.origin)
            assertEquals("antwortet gerade nicht", all, store.fromSeerr())
            store.loadSeerr(null, c, null, prefs, "p", keep = seerr.origin)
            assertEquals("Konto noch nicht bekannt", all, store.fromSeerr())
            store.loadSeerr(null, c, user + 1, prefs, "p", keep = seerr.origin)
            assertEquals("anderes Konto", emptySet<String>(), store.fromSeerr())
            val moved = filled()
            moved.loadSeerr(null, c, user, prefs, "p", keep = "https://anderes.example")
            assertEquals("andere Adresse", emptySet<String>(), moved.fromSeerr())
            val switched = filled()
            switched.loadSeerr(null, c, null, prefs, "q", keep = seerr.origin)
            assertEquals("anderes Profil", emptySet<String>(), switched.fromSeerr())
            // Neu verbunden mit einem anderen Konto, seine Antworten stehen noch aus
            val again = filled()
            val loading = launch(start = CoroutineStart.UNDISPATCHED) { again.loadSeerr(seerr, c, user + 1, prefs, "p") }
            assertEquals("vor der ersten Antwort", emptySet<String>(), again.fromSeerr())
            loading.cancelAndJoin()
        } finally {
            debug("reset?seerr=1")
        }
    }
}

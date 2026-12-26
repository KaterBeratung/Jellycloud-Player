package dev.jellycloud.player

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Hinweis "Neu verfügbar" unter der Kopfzeile der Startseite (Apple 116.11, Plan-Apple-B118 R8) gegen den Seerr-Nachbau des Testservers: ein Titel als
 * Karte mit Logo; das X schliesst, der Eintrag bleibt ungelesen und der Hinweis kommt nicht wieder; mehrere als Stapel mit "· +N" und Kanten, ein Tipp
 * klappt auf (je Titel eine Karte, darunter "Weniger anzeigen" und "Alle schließen"); eine Karte oeffnet ihren Titel in der Mediathek und ist gelesen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1000dp-port-night-xxhdpi")
class AvailableHintTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()

    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().use { it.body?.string().orEmpty() }

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset?seerr=1&all=1")
        debug("/__debug/requests?count=5&open=5") // Anfragen 1-5: Filme 90001-90005 von demo, wartend
        // 90001 ist "Aurora Protocol" der Mediathek (mit Logo), 90002 "Paper Moons" (Poster), 90003 liegt nicht in der Mediathek
        debug("/__debug/provider?title=Aurora%20Protocol&tmdb=90001")
        debug("/__debug/provider?title=Paper%20Moons&tmdb=90002")
        debug("/__debug/logo?png=1") // Coil dekodiert die SVG-Logos des Testservers nicht
        debug("/__debug/media?tmdb=90001&title=Aurora%20Protocol&poster=/mockposter0001.jpg")
        debug("/__debug/media?tmdb=90002&title=Paper%20Moons")
        debug("/__debug/media?tmdb=90003&title=Sternenstaub")
        debug("/__debug/media?tmdb=90004&title=Nachtfalter")
    }

    /** Was der Test am Testserver gestellt hat, nimmt er wieder mit: das PNG-Logo blieb sonst an, bis irgendein spaeterer Test alles zuruecksetzt. */
    @After fun aufraeumen() {
        if (mock.isNotEmpty()) debug("/__debug/reset?seerr=1&all=1")
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    /**
     * Wartet auf `ok` und arbeitet dabei die Schlange des Hauptthreads ab (Robolectric: der Faden des Tests): die Antworten des Netzes (Abgleich,
     * Suche in der Mediathek, Bilder) setzen dort fort; `waitUntil` allein liesse sie liegen.
     */
    private fun until(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            main.idle()
            screen.waitForIdle()
            if (ok()) return
            if (System.currentTimeMillis() > end) {
                screen.onRoot().captureRoboImage("build/outputs/roborazzi/neu-verfuegbar-fehler.png")
                val hint = screen.onAllNodes(hasTestTag("availableHint")).fetchSemanticsNodes().map { it.boundsInRoot }
                val open = screen.onAllNodes(hasTestTag("availableHintOpen"), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
                throw AssertionError("$what: nach $ms ms nicht erreicht (neu ${arrived()}, Bilder ${artTags()}, Hinweis $hint, Karten $open)")
            }
            Thread.sleep(20)
        }
    }
    private val main get() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
    private fun artTags() = listOf("availableArtLogo", "availableArtThumb", "availableArtPoster").associateWith { tag ->
        screen.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot.width.toInt() }
    }.filterValues { it.isNotEmpty() }
    private fun waitText(text: String, ms: Long = 20_000) = until("Text \"$text\"", ms) { !gone(text) }
    private fun gone(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty()
    private fun settle(ms: Long = 1200) {
        main.idle()
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
        main.idle()
    }
    private fun shot(name: String) {
        settle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
    /** Seerr meldet die Anfrage als geliefert; danach ein ausdruecklicher Abgleich. */
    private fun deliver(vararg ids: Int) {
        for (id in ids) {
            debug("/__debug/request?id=$id&status=5")
            debug("/__debug/media?tmdb=${90000 + id}&status=5")
        }
        sync()
    }
    /**
     * Als Aufgabe auf dem Hauptthread, wie die App selbst abgleicht: ein blockierendes Warten haelt den Hauptthread an, waehrend ein Abgleich der App
     * (nach dem Verbinden) die Sperre haelt und zum Weiterlaufen genau diesen Faden braucht.
     */
    private fun sync() {
        var job: kotlinx.coroutines.Job? = null
        screen.runOnUiThread { job = model().viewModelScope.launch { model().syncNotifications(force = true) } }
        until("Abgleich") { job?.isCompleted == true }
        settle()
    }
    private fun tab(name: String) = screen.onNode(hasContentDescription(name) and hasClickAction()).performClick()
    private fun cards() = screen.onAllNodes(hasTestTag("availableHintOpen") and hasClickAction()).fetchSemanticsNodes()
    private fun arrived() = model().notifications.state.value.arrived.map { it.tmdbId }.sorted()
    private fun read(tmdb: Int) = model().notifications.state.value.items.filter { it.tmdbId == tmdb }.all { it.read }

    @Test fun neuVerfuegbarVonDerKarteZumStapel() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Weiterschauen")
        onMain { model().seerr.connect(mock, "demo", "demo") }
        until("Seerr verbunden") { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED && model().notifications.state.value.active }
        sync() // erster Abgleich: still
        assertTrue(gone("Neu verfügbar"))

        // Beim ersten Nachsehen findet sich der Titel nicht in der Mediathek (so sieht auch ein Aussetzer des Servers aus): die Karte zeigt das Poster von
        // Seerr. Wer auf die Startseite zurueckkommt, bekommt das Logo: gefragt wird noch einmal
        debug("/__debug/provider?title=Aurora%20Protocol&tmdb=99901")
        deliver(1)
        waitText("Neu verfügbar")
        waitText("Aurora Protocol")
        until("ohne Treffer das Poster") { artTags().keys == setOf("availableArtPoster") }
        debug("/__debug/provider?title=Aurora%20Protocol&tmdb=90001")
        tab("Suche")
        until("auf der Suche") { gone("Neu verfügbar") }
        tab("Start")
        waitText("Neu verfügbar")

        // Ein Titel: eine Karte unter der Kopfzeile mit Funkeln, "Neu verfügbar", dem Titel und dem Logo der Mediathek (Handy: hoechstens 84 x 36)
        // Das Logo nimmt erst geladen seine Breite ein (so breit wie eingepasst, die Hoehe der Zeile steht fest)
        until("Logo geladen") { artTags()["availableArtLogo"]?.singleOrNull()?.let { it > 0 } == true }
        settle()
        val logo = screen.onAllNodes(hasTestTag("availableArtLogo"), useUnmergedTree = true).fetchSemanticsNodes().single().boundsInRoot
        val px = { v: Float -> with(screen.density) { v.dp.toPx() } }
        assertTrue("Logo ${logo.width} x ${logo.height}", logo.width <= px(84f) + 1f && logo.height <= px(36f) + 1f && logo.width > 0f)
        val header = screen.onNode(hasText("Start") and androidx.compose.ui.test.isHeading()).fetchSemanticsNode().boundsInRoot
        val card = screen.onNode(hasTestTag("availableHint")).fetchSemanticsNode().boundsInRoot
        assertTrue("unter der Kopfzeile: Karte ab ${card.top}, Titel endet ${header.bottom}", card.top > header.bottom && card.top - header.bottom < px(40f))
        assertTrue("so breit wie die Seite mit Rand", abs(card.left - px(16f)) <= 2f && abs(screen.onRoot().fetchSemanticsNode().boundsInRoot.right - card.right - px(16f)) <= 2f)
        val close = screen.onNode(hasContentDescription("Hinweis schließen") and hasClickAction())
        val x = close.fetchSemanticsNode().boundsInRoot
        assertTrue("X mit 48 dp Trefferflaeche, mittig zur Karte", abs(x.width - px(48f)) <= 2f && abs(x.center.y - (card.top + card.height / 2)) <= px(2f))
        assertEquals(1, cards().size)
        shot("neu-verfuegbar-ein-titel")

        // X: weg; der Eintrag bleibt ungelesen unter Mitteilungen; ein weiterer Abgleich bringt den Hinweis nicht zurueck
        close.performClick()
        settle()
        assertTrue(gone("Neu verfügbar"))
        assertFalse(read(90001))
        sync()
        assertTrue(gone("Neu verfügbar"))

        // Drei Titel: ein Stapel; oben "Neu verfügbar" und der neueste mit "· +2", sein X schliesst alle; nur die oberste Karte ist bedienbar
        deliver(2, 3, 4)
        waitText("· +2")
        assertEquals(listOf(90002, 90003, 90004), arrived())
        assertEquals(1, cards().size)
        assertTrue(screen.onAllNodes(hasContentDescription("Alle schließen") and hasClickAction()).fetchSemanticsNodes().size == 1)
        assertTrue("Knoepfe erst aufgeklappt", gone("Weniger anzeigen"))
        shot("neu-verfuegbar-stapel")

        // Ein Tipp klappt auf: je Titel eine Karte untereinander (8 dp Abstand), darunter "Weniger anzeigen" und "Alle schließen"
        screen.onAllNodes(hasTestTag("availableHintOpen") and hasClickAction())[0].performClick()
        settle()
        waitText("Weniger anzeigen")
        assertEquals(3, cards().size)
        assertEquals(3, screen.onAllNodesWithText("Film · neu verfügbar").fetchSemanticsNodes().size)
        val tops = cards().map { it.boundsInRoot }.sortedBy { it.top }
        for (i in 1 until tops.size) assertTrue("Abstand ${tops[i].top - tops[i - 1].bottom}", abs(tops[i].top - tops[i - 1].bottom - px(8f)) <= 2f)
        assertTrue(screen.onAllNodes(hasText("Alle schließen") and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
        shot("neu-verfuegbar-aufgeklappt")

        // "Weniger anzeigen" klappt zu
        screen.onNode(hasText("Weniger anzeigen") and hasClickAction()).performClick()
        settle()
        assertEquals(1, cards().size)
        assertTrue(gone("Weniger anzeigen"))

        // Aufgeklappt oeffnet eine Karte ihren Titel in der Mediathek; ihr Eintrag ist gelesen, der Hinweis fuer sie erledigt
        screen.onAllNodes(hasTestTag("availableHintOpen") and hasClickAction())[0].performClick()
        settle()
        screen.onNode(hasTestTag("availableHintOpen") and hasClickAction() and hasText("Paper Moons", substring = true)).performClick()
        waitText("Romance") // die Detailseite der Mediathek
        until("Paper Moons gelesen", 5_000) { read(90002) }
        assertEquals(listOf(90003, 90004), arrived())
        screen.onNode(hasContentDescription("Zurück") and hasClickAction()).performClick()
        settle()
        // Zurueck: zwei Titel (zugeklappt "· +1", oder noch aufgeklappt, wenn die Startseite stehen blieb), ohne den geoeffneten
        until("zurueck auf der Startseite") { !gone("· +1") || !gone("Weniger anzeigen") }
        assertTrue(gone("Paper Moons"))

        // "Alle schließen" unter dem aufgeklappten Stapel nimmt den Hinweis ganz weg; die Eintraege bleiben ungelesen
        if (gone("Weniger anzeigen")) {
            screen.onAllNodes(hasTestTag("availableHintOpen") and hasClickAction())[0].performClick()
            settle()
        }
        screen.onNode(hasText("Alle schließen") and hasClickAction()).performClick()
        settle()
        assertTrue(gone("Neu verfügbar") && gone("Sternenstaub"))
        assertTrue(arrived().isEmpty())
        assertFalse(read(90003) || read(90004))
    }
}

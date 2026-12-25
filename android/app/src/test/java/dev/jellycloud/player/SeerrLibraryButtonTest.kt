package dev.jellycloud.player

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

/**
 * Seite eines Seerr-Titels, der in der Mediathek liegt (Apple 121.6, Plan-Apple-B132 S2), gegen den Testserver: "Code of the Wild" ist bei Seerr
 * teilweise verfuegbar (Staffel 1 da, Staffel 2 offen) und steht in der Mediathek. Aus der Suche ("Nicht in der Bibliothek") geoeffnet: Hauptknopf
 * "Zur Serie" statt "Abspielen", daneben "Weitere Staffeln" in einer Reihe; im Menue "…" "Weitere Staffeln anfragen", kein "Zur Serie". Nach der
 * Anfrage geht "Weitere Staffeln", "Zur Serie" bleibt und oeffnet die Detailseite. Fernseher: "Zurueck", "Zur Serie" (weiss, mit dem Fokus),
 * "Weitere Staffeln anfragen"; kein "Abspielen"; zurueck aus der Mediathek liegt der Fokus wieder auf "Zur Serie". Bilder seerr-zur-serie(-tv).png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class SeerrLibraryButtonTest {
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
        debug("/__debug/reset?seerr=1")
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private val main get() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
    /** Wartet auf `ok` und arbeitet dabei die Schlange des Hauptthreads ab (die Antworten des Netzes setzen dort fort). */
    private fun until(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            // Die Uhren laufen mit: Wartezeiten in Effekten (die Suche wartet kurz aufs Tippen) und auf dem Hauptfaden werden sonst nie faellig
            main.idleFor(java.time.Duration.ofMillis(20))
            screen.mainClock.advanceTimeBy(20)
            screen.waitForIdle()
            if (ok()) return
            if (System.currentTimeMillis() > end) {
                screen.onRoot().captureRoboImage("build/outputs/roborazzi/seerr-zur-serie-fehler-${what.filter { it.isLetterOrDigit() }}.png")
                val texts = screen.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes()
                    .flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
                throw AssertionError("$what: nach $ms ms nicht erreicht (Texte $texts)")
            }
            Thread.sleep(20)
        }
    }
    private fun seen(text: String) = screen.onAllNodes(hasText(text, substring = true) or hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun settle(ms: Long = 900) {
        main.idle()
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
        main.idle()
    }
    private val inMenu = hasAnyAncestor(isPopup())
    private fun menu(): List<String> = screen.onAllNodes(inMenu and hasClickAction()).fetchSemanticsNodes()
        .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }
    private val moreSeasons = hasText("Weitere Staffeln") and hasClickAction() and !inMenu
    private fun hasMoreSeasons() = screen.onAllNodes(moreSeasons).fetchSemanticsNodes().isNotEmpty()

    private fun signInWithSeerr() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        onMain { model().seerr.connect(mock, "demo", "demo") }
        until("Seerr verbunden") { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        settle()
        if (seen("Nicht jetzt")) { screen.onNode(hasText("Nicht jetzt") and hasClickAction()).performClick(); settle() }
    }
    /**
     * Aus der Suche: die teilweise vorhandene Serie steht auch unter "Nicht in der Bibliothek" (Apple 115.5), als Karte mit ihrem Stand; sie oeffnet ihre
     * Seite bei Seerr. Die Folgen der Serie stehen davor im Raster: dorthin rollen.
     */
    private fun openFromSearch() {
        screen.onNode(hasSetTextAction()).performTextInput("wild")
        val partly = hasText("Teilweise verfügbar", substring = true) or hasContentDescription("Teilweise verfügbar", substring = true)
        val seerrCard = hasText("Code of the Wild") and hasClickAction() and partly
        until("Treffer") { screen.onAllNodes(hasText("Code of the Wild") and hasClickAction() and !hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        settle()
        screen.onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(seerrCard)
        until("Seerr-Treffer") { screen.onAllNodes(seerrCard).fetchSemanticsNodes().isNotEmpty() }
        settle()
        screen.onNode(seerrCard).performClick()
    }

    @Test fun zurSerieUndWeitereStaffeln() {
        signInWithSeerr()
        screen.onNode(hasContentDescription("Suche") and hasClickAction()).performClick()
        settle()
        openFromSearch()
        until("Zur Serie") { screen.onAllNodes(hasTestTag("seerrLibrary")).fetchSemanticsNodes().isNotEmpty() }
        settle()

        val library = screen.onNode(hasTestTag("seerrLibrary")).fetchSemanticsNode()
        assertEquals("Zur Serie", library.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull())
        assertTrue("Weitere Staffeln neben Zur Serie", hasMoreSeasons())
        val more = screen.onNode(moreSeasons).fetchSemanticsNode()
        assertEquals("in einer Reihe: ${library.boundsInRoot} / ${more.boundsInRoot}", library.boundsInRoot.center.y, more.boundsInRoot.center.y, 1f)
        assertTrue("Zur Serie vorn", library.boundsInRoot.right <= more.boundsInRoot.left)
        assertFalse("kein Abspielen auf der Seerr-Seite", seen("Abspielen"))
        assertTrue("Stand bleibt als Tag", seen("Teilweise verfügbar"))
        settle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/seerr-zur-serie.png")

        // "…": weitere Staffeln anfragen, kein "Zur Serie" mehr (steht als Knopf da)
        screen.onNode(hasContentDescription("Mehr") and hasClickAction()).performClick()
        until("Menue") { menu().isNotEmpty() }
        val entries = menu()
        assertTrue("Menue $entries", "Weitere Staffeln anfragen" in entries && "Zur Serie" !in entries)
        val request = SemanticsMatcher("Weitere Staffeln anfragen") { n -> n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == "Weitere Staffeln anfragen" } and inMenu and hasClickAction()
        screen.onNode(request).performClick()
        until("Auswahl aus dem Menue") { seen("1 Staffel anfragen") }
        screen.onNode(hasText("Abbrechen") and hasClickAction()).performClick()
        until("Auswahl zu") { !seen("1 Staffel anfragen") }
        settle()

        // In der Mediathek fuehrt derselbe Eintrag im Menue der Serie hierher zurueck (seit 1.2.128, wie unter Windows)
        screen.onNode(hasTestTag("seerrLibrary")).performClick()
        until("Detailseite der Mediathek") { seen("Abspielen") || seen("Fortsetzen") }
        settle()
        screen.onNode(hasContentDescription("Mehr") and hasClickAction()).performClick()
        until("Eintrag im Menue der Serie") { "Weitere Staffeln anfragen" in menu() }
        screen.onNode(request).performClick()
        until("wieder bei Seerr") { hasMoreSeasons() }
        settle()

        // "Weitere Staffeln": dieselbe Auswahl; nach der Anfrage von Staffel 2 geht der Knopf, "Zur Serie" bleibt
        screen.onNode(moreSeasons).performClick()
        until("Auswahl") { seen("1 Staffel anfragen") }
        screen.onNode(hasText("1 Staffel anfragen") and hasClickAction()).performClick()
        until("Weitere Staffeln geht") { !hasMoreSeasons() && !seen("1 Staffel anfragen") }
        assertTrue("Zur Serie bleibt", screen.onAllNodes(hasTestTag("seerrLibrary")).fetchSemanticsNodes().isNotEmpty())
        assertTrue("Staffel 2 angefragt: ${debug("/__debug/state").let { Regex("\"seasons\":\\[[0-9,]*]").findAll(it).map { m -> m.value }.toList() }}",
            debug("/__debug/state").contains("\"seasons\":[2]"))

        // "Zur Serie" oeffnet die Detailseite der Mediathek (abgespielt wird dort)
        screen.onNode(hasTestTag("seerrLibrary")).performClick()
        until("Detailseite") { seen("Abspielen") || seen("Fortsetzen") }
        settle(2000)
        screen.onNode(hasContentDescription("Mehr") and hasClickAction()).performClick()
        until("Menue der Serie") { menu().isNotEmpty() }
        assertFalse("alle Staffeln angefragt: ${menu()}", "Weitere Staffeln anfragen" in menu())
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    private fun key(k: Key) {
        screen.onRoot().performKeyInput { pressKey(k) }
        settle(300)
    }
    private fun focusedLabel(): String = screen.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.config?.let { c ->
        (c.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + c.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString(" ")
    }.orEmpty()

    @Test @Config(qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun fernseherZurSerieMitDemFokus() {
        signInWithSeerr()
        until("Startseite") { seen("Neu in") }
        settle(1200)
        // Nach rechts bis zur Suche (der letzte Reiter, wie Apple TV)
        repeat(4) { key(Key.DirectionRight) }
        assertTrue("Fokus auf Suche: '${focusedLabel()}'", focusedLabel().startsWith("Suche"))
        settle(600)
        openFromSearch()
        until("Fokus auf Zur Serie") { focusedLabel().contains("Zur Serie") }
        settle()
        val head = screen.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("tvSeerrHead"))).fetchSemanticsNodes().map { n ->
            (n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString(" ")
        }.filter { it.isNotBlank() && !it.startsWith("Staffel") }
        assertTrue("Knoepfe im Bildkopf: $head", head.take(3) == listOf("Zurück", "Zur Serie", "Weitere Staffeln anfragen"))
        assertFalse("kein Abspielen: $head", head.any { "Abspielen" in it })
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/seerr-zur-serie-tv.png")
        key(Key.DirectionRight)
        assertTrue("Daneben die Anfrage: '${focusedLabel()}'", focusedLabel().contains("Weitere Staffeln anfragen"))
        key(Key.DirectionLeft)
        key(Key.DirectionLeft)
        assertEquals("Zurück", focusedLabel())
        key(Key.DirectionRight)
        assertTrue("Wieder auf Zur Serie: '${focusedLabel()}'", focusedLabel().contains("Zur Serie"))
        // Auswaehlen oeffnet die Detailseite; zurueck liegt der Fokus wieder auf "Zur Serie"
        key(Key.DirectionCenter)
        until("Detailseite") { screen.onAllNodes(hasTestTag("tvSeerrHead")).fetchSemanticsNodes().isEmpty() && (seen("Abspielen") || seen("Fortsetzen")) }
        settle()
        androidx.test.espresso.Espresso.pressBack()
        until("Zurueck auf Zur Serie") { focusedLabel().contains("Zur Serie") }
    }

    /** Waehrend der Anfrage behaelt der Knopf den Fokus; mit ihr geht er, und der Fokus liegt auf "Zurück" statt nirgends (seit 1.2.128). */
    @Test @Config(qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun nachDerAnfrageLiegtDerFokusAufZurueck() {
        signInWithSeerr()
        until("Startseite") { seen("Neu in") }
        settle(1200)
        repeat(4) { key(Key.DirectionRight) }
        settle(600)
        screen.onNode(hasSetTextAction()).performTextInput("Dialog Anfrage")
        val card = hasText("Dialog Anfrage Film") and hasClickAction() and !hasSetTextAction()
        until("Treffer") { screen.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
        settle()
        screen.onNode(card).performClick()
        until("Fokus auf der Anfrage") { focusedLabel().contains("Film anfragen") }
        settle()
        key(Key.DirectionCenter)
        until("Fokus auf Zurueck") { focusedLabel() == "Zurück" }
        assertFalse("der Knopf ist mit der Anfrage gegangen", screen.onAllNodes(hasText("Film anfragen") and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
    }
}

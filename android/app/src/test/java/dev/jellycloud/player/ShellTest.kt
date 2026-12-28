package dev.jellycloud.player

import androidx.activity.BackEventCompat
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import kotlinx.coroutines.test.StandardTestDispatcher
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
 * Rahmen (K4) gegen den Testserver: Reiter, Profilmenue, Einstellungen als Seite, Zurueck mit der Geste des Systems (Vorschau, Abbrechen,
 * Ausfuehren), Seitenleiste auf breiten Fenstern. Bildaufnahmen rahmen-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class ShellTest {
    private val temp = TemporaryFolder()
    // Wie am Geraet geht es nach einem Abbruch erst im naechsten Durchgang weiter, nicht gleich an Ort und Stelle (abgebrochene Zurueck-Geste)
    @OptIn(ExperimentalTestApi::class)
    private val screen = createAndroidComposeRule<MainActivity>(StandardTestDispatcher())
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty()

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun shot(name: String) {
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Start")
    }

    /**
     * Profilmenue, waehrend die Startseite noch laedt: es bleibt offen, wenn ihr Inhalt kommt (vorher baute der Wechsel vom Lade- in den
     * fertigen Zustand die Kopfzeile neu auf und schloss das Menue; in der vollen Reihe liess das Tests wackeln, die gleich nach der Anmeldung
     * auf das Profil tippen).
     */
    @Test fun profilmenueBleibtOffenWennDieStartseiteFertigLaedt() {
        debug("delay?lists=hold")
        try {
            signIn()
            screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction()).performClick()
            waitText("Profil hinzufügen")
            // Zeichen fuer "geladen": das Banner (Neues mit Hintergrundbild gibt es mit jeder Mediathek des Testservers), anders als
            // "Weiterschauen", das andere Tests der Reihe leeren koennen; "Neu in ..." steht seit 1.2.46 nicht mehr im Banner
            assertTrue("Startseite laedt noch", screen.onAllNodesWithTag("heroSlide").fetchSemanticsNodes().isEmpty())
        } finally {
            debug("delay?lists=0")
        }
        screen.waitUntil(20_000) { screen.onAllNodesWithTag("heroSlide").fetchSemanticsNodes().isNotEmpty() }
        screen.mainClock.advanceTimeBy(600)
        screen.waitForIdle()
        assertTrue("Profilmenue nach dem Laden noch offen", screen.onAllNodesWithText("Profil hinzufügen").fetchSemanticsNodes().isNotEmpty())
        // Und es bedient sich weiter
        screen.onNode(hasText("Einstellungen") and hasClickAction()).performClick()
        waitText("Erscheinungsbild")
    }

    /**
     * Ein Tipp auf das Profil, waehrend die Startseite fertig laedt (der Finger liegt noch, als der Inhalt kommt), oeffnet das Menue. Bis 1.2.53 baute
     * die Seite ihre Kopfzeile dabei an anderer Stelle neu auf: das Loslassen traf einen neuen Knopf, der das Druecken nie gesehen hatte, und der Tipp
     * ging verloren (in der vollen Reihe liess das SettingsFlowTest und SecondAddressFlowTest wackeln, die gleich nach der Anmeldung tippen).
     */
    @Test fun tippAufsProfilUeberstehtDasFertigeLaden() {
        debug("delay?lists=hold")
        try {
            signIn()
            shot("start-laedt")
            screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction()).performTouchInput { down(center) }
            assertTrue("Startseite laedt noch", screen.onAllNodesWithTag("heroSlide").fetchSemanticsNodes().isEmpty())
        } finally {
            debug("delay?lists=0")
        }
        screen.waitUntil(20_000) { screen.onAllNodesWithTag("heroSlide").fetchSemanticsNodes().isNotEmpty() }
        screen.onRoot().performTouchInput { up() }
        screen.mainClock.advanceTimeBy(600)
        screen.waitForIdle()
        assertTrue("Profilmenue nach dem Tipp offen", screen.onAllNodesWithText("Profil hinzufügen").fetchSemanticsNodes().isNotEmpty())
    }

    private fun debug(query: String) = OkHttpClient().newCall(
        Request.Builder().url("${mock.trimEnd('/')}/__debug/$query").post("".toRequestBody()).build()).execute().close()

    @Test fun reiterProfilmenueEinstellungenUndZurueck() {
        signIn()
        Thread.sleep(1500)
        shot("rahmen-start")
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText("Filme")
        shot("rahmen-filme")
        screen.onNode(hasContentDescription("Profil", substring = true)).performClick()
        waitText("Profil hinzufügen")
        shot("rahmen-profilmenue")
        screen.onNode(hasText("Einstellungen")).performClick()
        waitText("Erscheinungsbild")
        screen.mainClock.advanceTimeBy(600)
        shot("rahmen-einstellungen")
        // Zurueck-Geste: Vorschau, abbrechen (die Seite bleibt), dann ausfuehren (zurueck zu Filme)
        val dispatcher = screen.activity.onBackPressedDispatcher
        val rest = x(inSettings)
        screen.runOnUiThread { // ohne Rand: die lange gedrueckte Zurueck-Taste (Android 16)
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_NONE))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(0f, 0f, 0.5f, BackEventCompat.EDGE_NONE))
        }
        screen.mainClock.advanceTimeBy(100)
        assertTrue("die Vorschau rueckt die Seite nach rechts", x(inSettings) > rest + 1f)
        shot("rahmen-zurueck-vorschau")
        screen.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        screen.mainClock.advanceTimeBy(100)
        assertEquals("abgebrochen steht sie wieder an ihrem Platz", rest, x(inSettings), 0.1f)
        // ...und nimmt weiter Tipps an (bis 1.2.143 war danach jede Seite samt Kopfzeile gesperrt)
        screen.onNode(inSettings).performClick()
        screen.waitUntil(5_000) { screen.onAllNodes(inAppearance).fetchSemanticsNodes().isNotEmpty() }
        screen.mainClock.advanceTimeBy(600)
        screen.runOnUiThread { dispatcher.onBackPressed() }
        screen.waitUntil(5_000) { screen.onAllNodes(inAppearance).fetchSemanticsNodes().isEmpty() }
        screen.runOnUiThread {
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 400f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(200f, 400f, 0.7f, BackEventCompat.EDGE_LEFT))
            dispatcher.onBackPressed()
        }
        screen.waitUntil(5_000) { screen.onAllNodesWithText("Quick Connect").fetchSemanticsNodes().isEmpty() }
        // Zurueck auf der ersten Seite eines Reiters fuehrt zum Start
        screen.runOnUiThread { dispatcher.onBackPressed() }
        waitText("Start")
    }

    /** Stellen auf der Seite "Einstellungen" und auf ihrer Unterseite "Erscheinungsbild". */
    private val inSettings = hasText("Erscheinungsbild") and hasClickAction()
    private val inAppearance = hasContentDescription("Violett") and hasClickAction()
    private fun openSettings() {
        screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction()).performClick()
        waitText("Profil hinzufügen")
        screen.onNode(hasText("Einstellungen") and hasClickAction()).performClick()
        waitText("Erscheinungsbild")
        screen.mainClock.advanceTimeBy(1_000)
        screen.waitForIdle()
    }
    private fun frames(n: Int) = repeat(n) { screen.mainClock.advanceTimeByFrame() }
    private fun x(what: SemanticsMatcher) = screen.onNode(what).fetchSemanticsNode().positionInRoot.x

    /**
     * Nur eine eben geoeffnete Seite faehrt herein. Eine laengst offene Unterseite steht nach einem Wechsel des Reiters sofort und nimmt gleich etwas an
     * (bis 1.2.127 schob sie sich noch einmal von rechts herein und war so lange gesperrt).
     */
    @Test fun offeneSeiteStehtNachDemReiterwechsel() {
        fun tab(name: String) = screen.onNode(hasContentDescription(name) and hasClickAction()).performClick()
        signIn()
        openSettings()
        val width = screen.onRoot().fetchSemanticsNode().boundsInRoot.width
        val rest = x(inSettings)
        screen.mainClock.autoAdvance = false
        tab("Filme")
        frames(30)
        tab("Start")
        frames(3)
        assertEquals("zurueck im Reiter", rest, x(inSettings), 1f)

        screen.onNode(inSettings).performClick()
        frames(3)
        assertTrue("die neue Seite faehrt herein: ${x(inAppearance)} von $width", x(inAppearance) > width / 2)
        screen.mainClock.advanceTimeBy(1_000)
        assertTrue("und steht: ${x(inAppearance)}", x(inAppearance) < width / 2)
    }

    /** Ebenso, wenn das Fenster neu entsteht (Drehen, andere Groesse). */
    @Test fun offeneSeiteStehtNachDemDrehen() {
        signIn()
        openSettings()
        val rest = x(inSettings)
        screen.mainClock.autoAdvance = false
        screen.activityRule.scenario.recreate()
        frames(3)
        assertEquals(rest, x(inSettings), 1f)
    }

    /** Ebenso nach der Zurueck-Geste: die Seite darunter rueckt nur an ihren Platz (bis 1.2.127 sprang sie am Ende ein Stueck nach rechts und glitt zurueck). */
    @Test fun offeneSeiteStehtNachDerZurueckGeste() {
        signIn()
        openSettings()
        val rest = x(inSettings)
        screen.onNode(inSettings).performClick()
        screen.mainClock.advanceTimeBy(1_000)
        screen.waitForIdle()
        screen.mainClock.autoAdvance = false
        val dispatcher = screen.activity.onBackPressedDispatcher
        screen.runOnUiThread {
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 400f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(300f, 400f, 1f, BackEventCompat.EDGE_LEFT))
            dispatcher.onBackPressed()
        }
        val way = List(40) { frames(1); x(inSettings) }
        assertTrue("nur von links an ihren Platz ($rest): $way", way.first() < rest - 1f && way.all { it <= rest + 1f })
        assertEquals("und steht", rest, way.last(), 1f)
    }

    /**
     * Zurueck, waehrend die Seite noch hereinfaehrt: sie geht von dort, wo sie steht, wieder nach rechts hinaus (bis 1.2.127 sprang sie erst an ihren Platz
     * und fuhr dann hinaus). Ebenso mit der Geste, gleich von welchem Rand.
     */
    @Test fun zurueckWaehrendDesOeffnens() {
        signIn()
        openSettings()
        val width = screen.onRoot().fetchSemanticsNode().boundsInRoot.width
        val restBelow = x(inSettings)
        val dispatcher = screen.activity.onBackPressedDispatcher
        screen.onNode(inSettings).performClick()
        screen.mainClock.advanceTimeBy(1_000)
        screen.waitForIdle()
        val rest = x(inAppearance)
        val height = screen.onNode(inAppearance).fetchSemanticsNode().boundsInRoot.height
        screen.runOnUiThread { dispatcher.onBackPressed() }
        screen.mainClock.advanceTimeBy(1_000)
        screen.waitForIdle()

        screen.mainClock.autoAdvance = false
        for (edge in listOf(null, BackEventCompat.EDGE_LEFT, BackEventCompat.EDGE_RIGHT)) {
            screen.onNode(inSettings).performClick()
            frames(4)
            assertTrue("sie faehrt noch herein: ${x(inAppearance)}, ihr Platz $rest", x(inAppearance) > rest + width / 5)
            screen.runOnUiThread {
                if (edge != null) {
                    dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 400f, 0f, edge))
                    dispatcher.dispatchOnBackProgressed(BackEventCompat(300f, 400f, 0.6f, edge))
                }
                dispatcher.onBackPressed()
            }
            val way = generateSequence { frames(1); screen.onAllNodes(inAppearance).fetchSemanticsNodes().firstOrNull() }.take(60)
                .map { it.positionInRoot.x to it.boundsInRoot.height }.toList()
            val said = "Rand $edge, ihr Platz $rest: $way"
            assertTrue("von dort hinaus, nicht erst an ihren Platz. $said", way.size in 1..59 && way.all { it.first > rest + width / 10 } && way.last().first > width)
            assertTrue("in einem Zug nach rechts. $said", way.zipWithNext().all { (a, b) -> b.first >= a.first - 1f })
            assertTrue("in voller Groesse. $said", way.all { it.second == 0f || it.second > height - 1f }) // 0: ganz aus dem Bild
            assertEquals("darunter steht die vorige", restBelow, x(inSettings), 1f)
        }
    }

    /** Zweimal schnell Zurueck: solange die Seite noch geht, bleibt auch das zweite in der App (bis 1.2.126 ging es ans System und verliess sie). */
    @Test fun doppeltesZurueckBleibtInDerApp() {
        signIn()
        openSettings()
        val dispatcher = screen.activity.onBackPressedDispatcher
        screen.mainClock.autoAdvance = false
        screen.runOnUiThread { dispatcher.onBackPressed() }
        frames(3)
        assertTrue("die Seite geht noch", screen.onAllNodes(inSettings).fetchSemanticsNodes().isNotEmpty())
        assertTrue("das zweite Zurueck gehoert der App", dispatcher.hasEnabledCallbacks())
        screen.runOnUiThread { dispatcher.onBackPressed() }
        screen.mainClock.advanceTimeBy(1_000)
        assertTrue("wieder auf Start", screen.onAllNodes(inSettings).fetchSemanticsNodes().isEmpty())
        assertFalse("dort geht Zurueck ans System", dispatcher.hasEnabledCallbacks())
    }

    /** Tablet quer: dieselbe schwebende Leiste unten (hoechstens 520 dp breit, mittig), die Seiten reichen bis an den Rand. */
    @Test @Config(qualifiers = "de-rDE-w1280dp-h800dp-land-night-xhdpi")
    fun tabletMitLeisteUnten() {
        signIn()
        Thread.sleep(1500)
        shot("rahmen-tablet")
        val bar = screen.onNode(androidx.compose.ui.test.hasTestTag("tabBar")).fetchSemanticsNode().boundsInRoot
        val width = screen.onRoot().fetchSemanticsNode().boundsInRoot.width
        with(screen.density) {
            org.junit.Assert.assertEquals("Leiste hoechstens 520 dp", 520f, bar.width.toDp().value, 1f)
            org.junit.Assert.assertEquals("mittig", (width - bar.right), bar.left, 2f)
        }
        // Im niedrigen Fenster laesst das Banner Platz fuer die erste Reihe (Apple 147.8/147.24): ihr Titel steht ueber der Leiste. Bis 1.2.101
        // war das Banner hier mindestens 704 dp hoch, der Titel lag hinter der Leiste
        waitText("Weiterschauen")
        val firstRow = screen.onAllNodesWithText("Weiterschauen").fetchSemanticsNodes().first { it.layoutInfo.isPlaced }.boundsInRoot
        assertTrue("der Titel der ersten Reihe steht im Bild (${firstRow.top} bis ${firstRow.bottom})", firstRow.height > 0f)
        assertTrue("der Titel der ersten Reihe steht ueber der Leiste (${firstRow.bottom}, Leiste ab ${bar.top})", firstRow.bottom <= bar.top)
        // Mediathek auf dem Tablet: Raster ueber die ganze Breite
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        Thread.sleep(800)
        shot("rahmen-tablet-filme")
    }

    /** Die Leiste steht links, rechts und unten gleich weit vom Rand; die Auswahl darin hat ringsum denselben Abstand. */
    @Test fun leisteSymmetrisch() {
        signIn()
        val root = screen.onRoot().fetchSemanticsNode().boundsInRoot
        val bar = screen.onNode(androidx.compose.ui.test.hasTestTag("tabBar")).fetchSemanticsNode().boundsInRoot
        with(screen.density) {
            val left = bar.left.toDp().value
            val right = (root.right - bar.right).toDp().value
            val bottom = (root.bottom - bar.bottom).toDp().value
            org.junit.Assert.assertEquals("links = rechts", left, right, 0.6f)
            org.junit.Assert.assertEquals("unten = seitlich", left, bottom, 0.6f)
        }
        val start = screen.onNode(hasContentDescription("Start")).fetchSemanticsNode().boundsInRoot
        with(screen.density) {
            org.junit.Assert.assertEquals("Auswahl oben = unten", (start.top - bar.top).toDp().value, (bar.bottom - start.bottom).toDp().value, 0.6f)
            org.junit.Assert.assertEquals("Auswahl seitlich = oben", (start.left - bar.left).toDp().value, (start.top - bar.top).toDp().value, 0.6f)
        }
    }
}

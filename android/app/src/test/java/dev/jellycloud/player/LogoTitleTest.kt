package dev.jellycloud.player

import android.graphics.BitmapFactory
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import coil3.SingletonImageLoader
import dev.jellycloud.player.app.AppModel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
 * Titel als Logo (`LogoTitle`, Vorlage LogoTitle.swift der Apple-App) gegen den Testserver, am Film "Aurora Protocol" (der einzige mit Logo):
 * scheitert das Logo (die SVG-Bilder des Testservers dekodiert Android nicht), steht der Name als Ueberschrift da (vorher: leere Luecke im
 * Kopfbereich des Fernsehers, grauer Kasten mit Filmsymbol auf dem Handy). Laedt es noch, bleibt sein Platz leer; ist es da, steht es statt
 * des Textes und traegt den Namen fuer die Bedienungshilfen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1400dp-port-night-xxhdpi")
class LogoTitleTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty()

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        // Der Bildlader von Coil gehoert dem Prozess: Speicher und Platte ueberdauern die Tests. Zeigte ein Test davor die Startseite mit dem
        // PNG-Logo (AvailableHintTest), liegt es auf der Platte und kaeme hier, ohne den Server zu fragen, waehrend der Test "laedt noch" prueft
        // (ganze Suite zu 1.2.107). Diese Klasse beginnt deshalb ohne gemerkte Bilder
        SingletonImageLoader.get(screen.activity).run { memoryCache?.clear(); diskCache?.clear() }
    }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun debug(query: String) = OkHttpClient().newCall(
        Request.Builder().url("${mock.trimEnd('/')}/__debug/$query").post("".toRequestBody()).build()).execute().close()

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
    }

    private fun openAurora() {
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        screen.onNode(hasText("Aurora Protocol") and hasClickAction()).performClick()
    }

    private val titleText = hasText("Aurora Protocol") and isHeading()
    private val logo = hasContentDescription("Aurora Protocol") and isHeading()
    private fun exists(m: SemanticsMatcher) = screen.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /**
     * Weisse Bildpunkte im Rahmen des Logos (das PNG des Testservers ist ein weisser Balken; Hintergrund und Filmsymbol sind dunkel bzw. blass).
     * Ueber eine Bildaufnahme der ganzen Seite (Roborazzi, `name`.png): captureToImage des Knotens wartet hier vergeblich auf ein neues Bild.
     */
    private fun logoDrawn(name: String): Boolean {
        val bounds = screen.onNode(logo, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val path = "build/outputs/roborazzi/$name.png"
        screen.onRoot().captureRoboImage(path)
        val bitmap = BitmapFactory.decodeFile(path)
        var bright = 0
        for (y in bounds.top.toInt().coerceAtLeast(0) until bounds.bottom.toInt().coerceAtMost(bitmap.height) step 2)
            for (x in bounds.left.toInt().coerceAtLeast(0) until bounds.right.toInt().coerceAtMost(bitmap.width) step 2) {
                val p = bitmap.getPixel(x, y)
                if ((p shr 16 and 0xff) > 235 && (p shr 8 and 0xff) > 235 && (p and 0xff) > 235) bright++
            }
        return bright > 50
    }

    @Test fun ohneLogoStehtDerNameAlsUeberschrift() {
        signIn()
        openAurora()
        // Das Logo scheitert (SVG): der Name kommt als Ueberschrift, kein leerer Rahmen
        screen.waitUntil(20_000) { exists(titleText) }
        assertFalse("kein Logo-Rahmen mehr", exists(logo))
    }

    @Test fun logoLaedtUndErsetztDenNamen() {
        debug("logo?png=1")
        // Der Testserver haelt alle Bilder fest, bis der Test sie freigibt: "laedt noch" haengt so nicht an der Zeit. Das Banner der Startseite fordert
        // dasselbe Logo schon bei der Anmeldung an; mit einer festen Verzoegerung laege es nach ihrem Ablauf auf der Platte und kaeme hier sofort
        debug("delay?images=hold")
        try {
            signIn()
            openAurora()
            // Solange das Logo laedt: sein Rahmen ist leer, der Name steht nicht als Text da (er kaeme sonst kurz und wiche dem Logo)
            screen.waitUntil(10_000) { exists(logo) }
            screen.waitForIdle()
            assertFalse("Name als Text, waehrend das Logo laedt", exists(titleText))
            assertFalse("Rahmen zeigt schon etwas, waehrend das Logo laedt", logoDrawn("logo-laedt"))
            // Noch eine Aufnahme nach einer Weile: Coil blendet ein Bild erst ab dem ersten Zeichnen ein (320 ms in echter Zeit). Eines, das nicht
            // vom Server kommt (von der Platte), war in der ersten Aufnahme deshalb noch unsichtbar und staende erst jetzt da
            Thread.sleep(600)
            screen.mainClock.advanceTimeBy(600)
            screen.waitForIdle()
            assertTrue("Rahmen des Logos steht, waehrend es laedt", exists(logo))
            assertFalse("Rahmen zeigt nach einer Weile etwas, waehrend das Logo laedt", logoDrawn("logo-laedt"))
        } finally {
            debug("delay?images=0")
        }
        // Das Logo kommt und bleibt; der Name steht nur als Beschreibung fuer die Bedienungshilfen daran
        try {
            // Bildaufnahmen gehoeren nicht in waitUntil: selbst warten
            var drawn = false
            for (i in 0 until 40) {
                Thread.sleep(500)
                screen.mainClock.advanceTimeBy(500)
                screen.waitForIdle()
                if (exists(logo) && logoDrawn("logo-geladen")) { drawn = true; break }
            }
            assertTrue("Logo gezeichnet", drawn)
            assertFalse("Name als Text neben dem Logo", exists(titleText))
        } finally {
            debug("logo?png=0")
        }
    }

    /**
     * Fernseher: der Bildkopf der Startseite zeigt beim Start die erste Folie ("Aurora Protocol"), ohne Logo mit ihrem Namen; bis 1.2.74 der
     * Kopfbereich, in dem anfangs eine Luecke stand.
     */
    @Test @Config(qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun fernseherKopfbereichMitNamen() {
        signIn()
        waitText("Neu in")
        screen.waitUntil(20_000) { exists(titleText and hasAnyAncestor(hasTestTag("tvHero"))) }
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-start-name.png")
    }
}

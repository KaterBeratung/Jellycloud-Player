package dev.jellycloud.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import kotlin.math.max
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
 * Oberer Rand der Seiten auf dem Handy, gemessen an Bildaufnahmen mit einer Statusleiste von 24 dp (Robolectric hat keine).
 * - Das Bild einer Detailseite reicht bis an den Rand (Apple `TopLightVeil`); die Farbe der Seite liegt dort erst, wenn der Titelblock oben ankommt
 *   (`TopScrollVeil`). Bis 1.2.127 lag sie immer dort, als fast schwarzer Streifen hinter der Uhr.
 * - Was unter eine feste Kopfzeile rollt, laeuft dort weich aus, statt an einer unsichtbaren Linie zu enden.
 * Bilder rand-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
class TopEdgeTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty()

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun dp(value: Int) = (value * screen.density.density).toInt()
    private fun settle(ms: Long = 1000) {
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    private fun scrollBy(px: Float) {
        screen.onAllNodes(hasScrollToIndexAction())[0].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px) }
        settle()
    }
    private fun shot(name: String): Bitmap {
        val path = "build/outputs/roborazzi/$name.png"
        screen.onRoot().captureRoboImage(path)
        return BitmapFactory.decodeFile(path)
    }

    /** Helligkeit eines Bildpunkts (der hellste Kanal). */
    private fun Bitmap.light(x: Int, y: Int): Int = getPixel(x, y).let { p -> max(max(p shr 16 and 0xff, p shr 8 and 0xff), p and 0xff) }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.runOnUiThread {
            val bars = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, dp(24), 0, 0)).build()
            ViewCompat.dispatchApplyWindowInsets(screen.activity.window.decorView, bars)
        }
        screen.onNode(hasContentDescription("Filme") and hasClickAction()).performClick()
        screen.waitForText(" Titel")
        Thread.sleep(600)
        settle()
    }

    @Test fun bildDerDetailseiteBisAnDenRand() {
        signIn()
        screen.onNode(hasText("Brightwater") and hasClickAction()).performClick()
        screen.waitForText("Ähnliche Titel")
        settle()
        val rest = shot("rand-detail")
        val x = rest.width / 2
        // Ganz oben nur die leichte Abdunklung fuer die Uhr, kein Streifen in der Farbe der Seite
        val top = rest.light(x, 2)
        val below = rest.light(x, dp(80))
        assertTrue("das Bild reicht bis an den Rand (oben $top, darunter $below)", below > 20 && top * 2 > below)

        // Der Titel ist oben angekommen: hinter der Uhr liegt die Farbe der Seite, der Zurueck-Knopf steht darueber
        val title = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        val head: SemanticsNode = screen.onAllNodes(title and hasText("Brightwater"), useUnmergedTree = true).fetchSemanticsNodes().first()
        scrollBy(head.positionInRoot.y - dp(8))
        val scrolled = shot("rand-detail-gerollt")
        val row = (0 until scrolled.width step 7).maxOf { scrolled.light(it, 2) }
        assertTrue("hinter der Uhr nur die Farbe der Seite ($row)", row < 8)
        val back = screen.onNode(hasContentDescription("Zurück") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val arrow = (back.left.toInt() until back.right.toInt()).maxOf { px -> (back.top.toInt() until back.bottom.toInt()).maxOf { py -> scrolled.light(px, py) } }
        assertTrue("der Pfeil bleibt klar ($arrow)", arrow > 240)
    }

    @Test fun rasterLaeuftUnterDerKopfzeileAus() {
        signIn()
        // Ohne Ambient Glow: er ist hinter den Karten so hell wie sie, gemessen wird nur ihre Deckkraft
        onMain { model().settings.update { it.copy(glowIntensity = 0) } }
        settle()
        val grid = screen.onNode(hasTestTag("libraryGrid")).fetchSemanticsNode().boundsInRoot
        val edge = grid.top.toInt()
        // In Ruhe steht die erste Reihe voll da (sie beginnt 8 dp unter der Kante)
        val x = dp(60)
        val rest = shot("rand-mediathek")
        assertTrue("in Ruhe voll zu sehen (${rest.light(x, edge + dp(10))}, ${rest.light(x, edge + dp(30))})",
            rest.light(x, edge + dp(10)) * 10 > rest.light(x, edge + dp(30)) * 8)
        // Gerollt: an der Kante nichts mehr, dazwischen halb, 16 dp darunter ganz
        scrollBy(dp(60).toFloat())
        val scrolled = shot("rand-mediathek-gerollt")
        val full = scrolled.light(x, edge + dp(20))
        val half = scrolled.light(x, edge + dp(8))
        val none = scrolled.light(x, edge + 1)
        assertTrue("die Karten laufen aus ($none, $half, $full)", full > 20 && none * 5 < full && half * 4 > full && half * 10 < full * 9)
    }
}

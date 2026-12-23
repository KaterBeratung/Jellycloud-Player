package dev.jellycloud.player

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.HomeRows
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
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
 * Kopfzeile der Startseite auf dem Handy (Plan-Apple-B147 U5) gegen den Testserver.
 * - Apple 145.13: das Banner bleibt beim Rollen hinter der Kopfzeile sichtbar, die Flaeche der Seite kommt erst, wenn sein Block mit Titel und
 *   Knoepfen sie erreicht. Bis 1.2.101 deckte sie das Banner schon nach 8 dp.
 * - Apple 140.8: die oberste Reihe unter der Kopfzeile bleibt stehen, wenn darueber Reihen dazukommen. Bis 1.2.101 hielt die Liste die Reihe fest,
 *   die schon hinter der Kopfzeile lag, und die Top 10 schoben alles Sichtbare nach unten.
 * Bilder start-kopfzeile-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class HomeHeaderTest {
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
    private fun settle(ms: Long = 700) {
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    private fun dp(value: Int) = value * screen.density.density
    private fun list() = screen.onAllNodes(hasScrollToIndexAction())[0]
    private fun scrollBy(px: Float) {
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px) }
        settle()
    }
    private fun SemanticsNode.top() = positionInRoot.y
    private fun SemanticsNode.bottom() = positionInRoot.y + size.height

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.waitUntil(20_000) { screen.onAllNodes(hasTestTag("heroSlide")).fetchSemanticsNodes().isNotEmpty() }
        screen.waitForText("Weiterschauen")
        settle(1200)
    }

    private fun surface() = screen.onAllNodes(hasTestTag("homeBarSurface")).fetchSemanticsNodes()

    /** Titel der Folie, die gerade im Bild steht (Nachbarfolien sind mit aufgebaut). */
    private fun slideTitle(): SemanticsNode {
        val middle = screen.onRoot().fetchSemanticsNode().size.width / 2f
        return screen.onAllNodes(hasAnyAncestor(hasTestTag("heroSlide")) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading), useUnmergedTree = true)
            .fetchSemanticsNodes().minBy { abs(it.positionInRoot.x + it.size.width / 2f - middle) }
    }

    @Test fun bannerBleibtHinterDerKopfzeile() {
        signIn()
        assertTrue("in Ruhe keine Flaeche ueber dem Banner", surface().isEmpty())
        // 200 dp gerollt: das Banner fuellt noch fast das ganze Bild und bleibt hinter "Start" und dem Profil sichtbar
        scrollBy(dp(200))
        assertTrue("nach 200 dp noch keine Flaeche", surface().isEmpty())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-kopfzeile-banner.png")

        // Der Titel der Folie steht an der Unterkante der Kopfzeile: die Flaeche liegt dahinter, er laeuft nicht durch "Start"
        val head = screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].fetchSemanticsNode().bottom()
        scrollBy(slideTitle().top() - head + 4f)
        assertTrue("Flaeche, sobald der Titel die Kopfzeile erreicht", surface().isNotEmpty())
        val veil = surface().first().bottom()
        assertTrue("die Flaeche reicht unter die Kopfzeile ($veil, Kopfzeile $head)", veil > head)
        settle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-kopfzeile-flaeche.png")

        // Die Schwelle: knapp bevor der Block des Banners den Auslauf der Flaeche erreicht, ist sie noch weg; knapp danach ist sie da
        scrollBy(slideTitle().top() - (veil + 20f))
        assertTrue("20 px vor der Flaeche noch keine (Titel ${slideTitle().top()}, Flaeche bis $veil)", surface().isEmpty())
        scrollBy(40f)
        assertTrue("20 px dahinter ist sie da (Titel ${slideTitle().top()}, Flaeche bis $veil)", surface().isNotEmpty())
    }

    @Test fun obersteReiheBleibtBeimNachladen() {
        signIn()
        val latest = SemanticsMatcher("Reihe \"Neu in …\"") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("homeRow-latest:") == true }
        list().performScrollToNode(latest)
        settle()
        val row = screen.onAllNodes(latest).fetchSemanticsNodes().minBy { it.top() }
        val tag = row.config[SemanticsProperties.TestTag]
        fun top() = screen.onNode(hasTestTag(tag)).fetchSemanticsNode().top()
        // Der Titel der ersten Reihe "Neu in …" beginnt 40 dp unter dem oberen Rand (die Reihe selbst 18 dp darueber): die Reihe davor liegt ganz
        // hinter der Kopfzeile, ist aber noch die erste im Bild der Liste (ihr Anker)
        scrollBy(top() - dp(40))
        val head = screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].fetchSemanticsNode().bottom()
        val before = top()
        assertEquals(dp(40), before, 1.5f)
        assertTrue("die Reihe davor endet hinter der Kopfzeile ($before, Kopfzeile bis $head)", before < head && before > dp(18))
        assertTrue(screen.onAllNodes(hasTestTag("homeRow-" + HomeRows.TOP_SERIES)).fetchSemanticsNodes().isEmpty())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-anker-vorher.png")

        // Seerr kommt dazu: die Top 10 schieben sich zwischen die verdeckte Reihe und "Neu in …"
        runBlocking { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        screen.waitUntil(20_000) { screen.onAllNodes(hasTestTag("homeRow-" + HomeRows.TOP_SERIES)).fetchSemanticsNodes().isNotEmpty() }
        settle(1200)
        assertEquals("\"Neu in …\" bleibt, wo es stand", before, top(), 1.5f)
        val above = screen.onNode(hasTestTag("homeRow-" + HomeRows.TOP_SERIES)).fetchSemanticsNode().bottom()
        assertTrue("die Top 10 liegen darueber, hinter der Kopfzeile ($above, Reihe ab $before)", above <= before && above < head)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-anker-nachher.png")
    }
}

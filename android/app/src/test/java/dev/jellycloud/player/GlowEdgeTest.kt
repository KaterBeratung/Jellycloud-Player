package dev.jellycloud.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Ambient Glow vom obersten und untersten Rand (Wunsch des Nutzers vom 3.12.2026: "der soll von ganz oben kommen und ganz unten", Fernseher und
 * Handy). Vorher deckte die Flaeche unter der oberen Leiste (Statusleiste, Leiste des Fernsehers) den Schein am Rand mit der Seitenfarbe ab; auf dem
 * Fernseher stand er dadurch wie ein Band unter der Leiste, und auf seiner Startseite reichte der untere nur 160 dp hoch. Jetzt traegt die Flaeche den
 * Schein der Seite selbst (`GlowVeil`). Gemessen an Bildaufnahmen: Farbabstand eines Bildpunkts zur Seitenfarbe (Bildpunkt am linken Rand auf halber
 * Hoehe, wo keiner der beiden Scheine hinreicht). Bilder glow-*.png.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1400dp-port-night-xxhdpi")
class GlowEdgeTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty()

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun settle(ms: Long = 900) {
        Thread.sleep(ms)
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        // Startseite geladen: das Banner steht (seit 1.2.46 ohne "Neu in ..."), auf dem Fernseher der Bildkopf
        screen.waitUntil(20_000) { screen.onAllNodes(hasTestTag("heroSlide") or hasTestTag("tvHero")).fetchSemanticsNodes().isNotEmpty() }
        settle(1200)
    }

    private fun shot(name: String): Bitmap {
        val path = "build/outputs/roborazzi/$name.png"
        screen.onRoot().captureRoboImage(path)
        return BitmapFactory.decodeFile(path)
    }

    /** Farbabstand (Summe der drei Kanaele) eines Bildpunkts zur Seitenfarbe, abgelesen in `page` (dieselbe Seite ohne Banner auf halber Hoehe). */
    private fun Bitmap.lit(x: Int, y: Int, page: Bitmap = this): Int {
        val p = getPixel(x, y)
        val bg = page.getPixel(2, page.height / 2)
        return abs((p shr 16 and 0xff) - (bg shr 16 and 0xff)) + abs((p shr 8 and 0xff) - (bg shr 8 and 0xff)) + abs((p and 0xff) - (bg and 0xff))
    }

    /** Farbstich eines Bildpunkts (Abstand seiner Kanaele): der Schein ist farbig, das Banner im Test grau. */
    private fun Bitmap.tint(x: Int, y: Int): Int {
        val p = getPixel(x, y)
        val (r, g, b) = Triple(p shr 16 and 0xff, p shr 8 and 0xff, p and 0xff)
        return max(max(r, g), b) - min(min(r, g), b)
    }

    /** Der untere Schein steht so hoch wie auf der Seite `other`: gleiche Farben am linken Rand (dort liegt nichts ueber ihm) von der Reiterleiste bis zur Mitte. */
    private fun Bitmap.assertGlowsLike(other: Bitmap) {
        val dp = screen.density.density
        for (up in 130..500 step 30) {
            val y = height - (up * dp).toInt()
            val (a, b) = getPixel(4, y) to other.getPixel(4, y)
            val off = listOf(16, 8, 0).maxOf { abs((a shr it and 0xff) - (b shr it and 0xff)) }
            assertTrue("$up dp ueber dem unteren Rand: ${Integer.toHexString(a)} statt ${Integer.toHexString(b)}", off <= 3)
        }
        assertTrue("dort scheint er ueberhaupt", other.tint(4, height - (130 * dp).toInt()) > 20)
    }

    @Test fun handyEinstellungenVonGanzOben() {
        signIn()
        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        waitText("Einstellungen")
        screen.onNode(hasText("Einstellungen") and hasClickAction()).performClick()
        waitText("Erscheinungsbild")
        settle()
        val image = shot("glow-einstellungen")
        val top = image.lit(image.width / 2, 2)
        assertTrue("Schein in der obersten Zeile ($top)", top > 60)
    }

    /** Normale Hoehe eines Handys: auf 1400 dp ist die Startseite zu kurz, um das Banner ganz hinauszuscrollen. */
    @Test @Config(qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
    fun handyStartseiteObenErstOhneBanner() {
        signIn()
        // Solange das Banner bis an den oberen Rand reicht, steht dort nur sein Bild (Schein des Banners und Ambient Glow nie uebereinander)
        val rest = shot("glow-start-banner")
        // Das Banner ist hinausgescrollt: der Schein kommt von ganz oben
        screen.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(3)
        settle()
        val scrolled = shot("glow-start-gescrollt")
        val atRest = rest.tint(rest.width / 2, 2)
        assertTrue("kein Glow ueber dem Banner ($atRest)", atRest < 12)
        val top = scrolled.lit(scrolled.width / 2, 2)
        assertTrue("Schein in der obersten Zeile ohne Banner ($top)", top > 60)

        // Nach einem Wechsel des Reiters ebenso: bis 1.2.127 blieb die Flaeche oben ohne ihn stehen, als schwarzer Streifen
        screen.onNode(hasContentDescription("Filme") and hasClickAction()).performClick()
        waitText(" Titel")
        settle()
        // Von unten steht der Schein auf der gerollten Startseite so hoch wie auf Filme (bis 1.2.140 nur so weit wie unter dem Banner)
        scrolled.assertGlowsLike(shot("glow-filme"))
        screen.onNode(hasContentDescription("Start") and hasClickAction()).performClick()
        settle()
        screen.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(3)
        settle()
        val back = shot("glow-start-nach-reiterwechsel")
        val again = back.lit(back.width / 2, 2, page = scrolled)
        assertTrue("Schein in der obersten Zeile nach dem Reiterwechsel ($again)", again > 60)
    }

    /** Ohne Banner steht der untere Schein ebenso hoch wie auf Filme (bis 1.2.140 hoeher: bis zur groessten Reichweite statt 58 % der Hoehe). */
    @Test @Config(qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
    fun startseiteOhneBannerWieFilme() {
        signIn()
        kotlinx.coroutines.runBlocking { model().settings.update { it.copy(homeHero = false) } }
        screen.waitUntil(10_000) { screen.onAllNodes(hasTestTag("heroSlide")).fetchSemanticsNodes().isEmpty() }
        settle()
        val home = shot("glow-start-ohne-banner")
        screen.onNode(hasContentDescription("Filme") and hasClickAction()).performClick()
        waitText(" Titel")
        settle()
        home.assertGlowsLike(shot("glow-filme"))
    }

    /**
     * Beim Rollen wandert die Unterkante des Banners durch das Bild: ueber ihr endet es in der Farbe der Seite, unter ihr steht dieselbe (Apple: der obere
     * Schein kommt erst, wenn das Banner hinaus ist). Bis 1.2.127 lag er schon unter dem Banner, und eine waagerechte Kante rollte mit. Der untere
     * Schein beginnt an ihr und steigt mit ihr auf, in Ruhe wie unterwegs.
     */
    @Test @Config(qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
    fun keineKanteUnterDemBanner() {
        signIn()
        fun edge() = screen.onAllNodes(hasTestTag("heroSlide")).fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
        val dp = screen.density.density
        // In Ruhe, unterwegs, zuletzt knapp unter der Kopfzeile: dort ist der obere Schein kraeftig
        for (at in listOf(null, 560, 420, 200)) {
            if (at != null) screen.onAllNodes(hasScrollToIndexAction())[0].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, edge() - at * dp) }
            settle()
            val image = shot("glow-start-unterkante-${at ?: "ruhe"}")
            val y = edge().roundToInt()
            assertTrue("die Unterkante steht im Bild ($at: $y)", y in 300..(image.height - 300))
            for (x in listOf(4, image.width / 4, image.width / 2, image.width - 8)) {
                val step = image.tint(x, y + 4) - image.tint(x, y - 4)
                assertTrue("$at: keine Kante bei $x (${image.tint(x, y - 4)} ueber ihr, ${image.tint(x, y + 4)} darunter)", abs(step) < 6)
            }
            // Auf halbem Weg zwischen ihr und dem unteren Rand scheint er schon: er reicht bis zu ihr hinauf
            if (at == 560 || at == 420) image.tint(4, (y + image.height) / 2).let { assertTrue("$at: der Schein reicht bis zur Unterkante ($it)", it > 8) }
        }
    }

    /**
     * Fernseher: Startseite (keine Flaeche unter der Leiste, unten so weit wie oben), dann Filme (Flaeche mit dem Schein der Seite). Seit 1.2.75 deckt
     * das Bild des Bildkopfs den Schein bis auf seinen unteren Rand (dort laeuft es aus); mit dem Fokus in den Reihen weicht es ihm.
     */
    @Test @Config(qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
    fun fernseherVonGanzObenUndUnten() {
        signIn()
        val hero = shot("glow-tv-bildkopf")
        // Aus der Leiste in den Bildkopf, von dort in die Reihen
        repeat(2) {
            screen.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
            settle(600)
        }
        settle()
        val home = shot("glow-tv-start")
        val heroLow = hero.lit(4, hero.height - 3, page = home)
        assertTrue("Bildkopf: Schein am unteren Rand, unter dem auslaufenden Bild ($heroLow)", heroLow > 30)
        val dp = home.width / 960f
        val homeTop = home.lit(home.width / 2, 2)
        assertTrue("Startseite: Schein in der obersten Zeile ($homeTop)", homeTop > 60)
        // 120 dp ueber dem unteren Rand, am linken Rand neben den Reihen: mit 160 dp Reichweite kam dort nichts mehr an
        val homeLow = home.lit(4, home.height - (120 * dp).toInt())
        assertTrue("Startseite: Schein von unten reicht hoch genug ($homeLow)", homeLow > 15)

        // Zurueck in die Leiste (aus der ersten Reihe in den Bildkopf, aus ihm in die Leiste), dann der Reiter Filme
        repeat(2) {
            screen.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
            settle(600)
        }
        screen.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        settle(600)
        waitText(" Titel")
        settle()
        val movies = shot("glow-tv-filme")
        val top = movies.lit(movies.width / 2, 2)
        val belowBar = movies.lit(movies.width / 2, (90 * dp).toInt())
        assertTrue("Filme: Schein in der obersten Zeile ($top)", top > 60)
        assertTrue("Filme: oben heller als unter der Leiste, kein Band ($top, $belowBar)", top >= belowBar)
        val bottom = movies.lit(4, movies.height - 3)
        assertTrue("Filme: Schein in der untersten Zeile ($bottom)", bottom > 30)
    }
}

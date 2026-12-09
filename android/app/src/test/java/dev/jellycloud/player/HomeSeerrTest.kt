package dev.jellycloud.player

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
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.ui.home.NumeralGlows
import dev.jellycloud.player.ui.home.NumeralLayouts
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
        runBlocking { model().seerr.connect(mock, "demo", "demo") }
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
        runBlocking { model().seerr.connect(mock, "demo", "demo") }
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
}

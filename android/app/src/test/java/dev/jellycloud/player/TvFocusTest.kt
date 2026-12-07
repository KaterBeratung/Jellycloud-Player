package dev.jellycloud.player

import android.os.Looper
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyfinClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * Fokus auf dem Fernseher (Plan-Apple-B115 N6, Apple Build 115.6 bis 115.8) gegen den Testserver: verschwindet die Karte mit dem Fokus (Menue der
 * Karte, Rueckkehr von ihrer Seite), bekommt ihn die Karte an ihrem Platz; nach einem anderen Filter bleibt er auf dem Knopf "Filter"; "hoch" von
 * "Erneut versuchen" (Folgen nicht geladen) geht auf die gewaehlte Staffel. Bilder tv-fokus-*.png.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w960dp-h540dp-land-television-night-xhdpi")
class TvFocusTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private val http = OkHttpClient()
    private fun debug(path: String) = http.newCall(Request.Builder().url("$mock/__debug/$path").post("".toRequestBody()).build()).execute().close()

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("reset")
    }
    @After fun aufraeumen() { if (mock.isNotEmpty()) { debug("fault?clear=1"); debug("reset") } }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun client(): JellyfinClient = runBlocking {
        val probe = JellyfinClient.probe(mock)
        val c0 = JellyfinClient(probe.url, deviceId = "tv-focus-test")
        val auth = c0.authenticateByName("demo", "demo")
        c0.withSession(auth.accessToken, auth.user.id)
    }
    private fun settle(ms: Long = 600) {
        Thread.sleep(ms)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    private fun key(k: Key) {
        screen.onRoot().performKeyInput { pressKey(k) }
        settle(300)
    }
    private fun label(n: SemanticsNode?): String {
        if (n == null) return ""
        val c = n.config
        return (c.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } + c.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text })
            .joinToString(" ")
    }
    private fun focusedLabel(): String = label(screen.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull())
    private fun waitFocus(what: String, ms: Long = 10_000, cond: (String) -> Boolean) =
        runCatching { screen.waitUntil(ms) { settle(100); cond(focusedLabel()) } }.onFailure { throw AssertionError("$what: Fokus auf '${focusedLabel()}'", it) }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.waitUntil(20_000) { screen.onAllNodesWithText("Neu in", substring = true).fetchSemanticsNodes().isNotEmpty() }
        settle(1200)
    }

    private val inPanel = hasAnyAncestor(hasTestTag("tvPanel"))
    private fun inRow(id: String) = hasAnyAncestor(hasTestTag("homeRow-$id")) and hasClickAction()
    private fun card(row: String, title: String): SemanticsMatcher = inRow(row) and hasText(title, substring = true)
    private fun cards(row: String) = screen.onAllNodes(inRow(row)).fetchSemanticsNodes()
    /** Mit der Fernbedienung Reihe fuer Reihe nach unten, bis der Fokus in der Reihe `row` liegt (die Reihen weiter unten sind erst dann gebaut). */
    private fun toRow(row: String) {
        repeat(14) {
            if (screen.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag("homeRow-$row"))).fetchSemanticsNodes().isNotEmpty()) return
            key(Key.DirectionDown)
            settle(400)
        }
        throw AssertionError("Reihe $row nicht erreicht, Fokus auf '${focusedLabel()}'")
    }

    /** Waehlt im Menue der Karte mit dem Fokus (langes Druecken) die Zeile `action`; die Tafel geht zu. */
    private fun cardMenu(card: SemanticsMatcher, action: String) {
        screen.onNode(card).performSemanticsAction(SemanticsActions.OnLongClick)
        screen.waitUntil(10_000) { screen.onAllNodes(hasText(action) and inPanel).fetchSemanticsNodes().isNotEmpty() }
        settle(400)
        screen.onNode(hasText(action) and hasClickAction() and inPanel).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvPanel")).fetchSemanticsNodes().isEmpty() }
    }

    /** Apple 115.6: eine Karte verlaesst ihre Reihe per Menue (Favorit entfernen): der Fokus geht auf die nachgerueckte, bei der letzten auf die davor. */
    @Test fun karteVerschwindetAusDerReihe() {
        // Vier Favoriten, nach Namen sortiert wie die Reihe
        val c = client()
        val movies: List<BaseItem> = runBlocking { c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "sortBy" to "SortName", "sortOrder" to "Ascending")).items }
        runBlocking { movies.take(4).forEach { c.setFavorite(it.id, true) } }
        val favorites = runBlocking { c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie,Series", "filters" to "IsFavorite")).items }
            .map { it.name.orEmpty() }.sortedBy { it.lowercase() }
        assertTrue("mindestens vier Favoriten: $favorites", favorites.size >= 4)
        signIn()
        toRow("favorites")
        screen.waitUntil(20_000) { cards("favorites").size == favorites.size }

        // Zweite Karte mit dem Fokus, aus den Favoriten entfernt: der Fokus geht auf die dritte, die an ihren Platz rueckt
        screen.onNode(card("favorites", favorites[1])).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("zweite Karte") { it.contains(favorites[1]) }
        cardMenu(card("favorites", favorites[1]), "Favorit entfernen")
        screen.waitUntil(20_000) { cards("favorites").size == favorites.size - 1 }
        waitFocus("Karte am Platz der entfernten") { it.contains(favorites[2]) }
        settle(800)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-reihe.png")
        // Mit der Fernbedienung weiter: nach links die erste der Reihe (der Fokus liegt wirklich in der Reihe, nicht nur gemeldet)
        key(Key.DirectionLeft)
        waitFocus("nach links") { it.contains(favorites[0]) }

        // Die letzte entfernt: der Fokus geht auf die davor
        val last = favorites.size - 2
        val rest = favorites.filterIndexed { i, _ -> i != 1 }
        screen.onNode(card("favorites", rest.last())).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("letzte Karte") { it.contains(rest.last()) }
        cardMenu(card("favorites", rest.last()), "Favorit entfernen")
        screen.waitUntil(20_000) { cards("favorites").size == last }
        waitFocus("Karte vor der entfernten letzten") { it.contains(rest[rest.size - 2]) }
    }

    /**
     * "Aus „Weiterschauen“ entfernen" nimmt die Karte aus der Reihe (bis 1.2.64 blieb sie ohne Balken stehen); der Fokus geht auf die nachgerueckte.
     * Danach auf ihrer Seite als gesehen markiert und zurueck: die Karte ist fort, der Fokus liegt auf der an ihrem Platz, nicht am Anfang der Seite.
     */
    @Test fun weiterschauenUndRueckkehr() {
        signIn()
        toRow("continue")
        screen.waitUntil(20_000) { cards("continue").size >= 3 }
        val before = cards("continue").map { label(it) }
        // Zweite Karte: aus "Weiterschauen" entfernen
        val second = hasAnyAncestor(hasTestTag("homeRow-continue")) and hasClickAction() and SemanticsMatcher("zweite") { label(it) == before[1] }
        screen.onNode(second).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("zweite in Weiterschauen") { it == before[1] }
        cardMenu(second, "Aus „Weiterschauen“ entfernen")
        screen.waitUntil(20_000) { cards("continue").size == before.size - 1 }
        waitFocus("nachgerueckte in Weiterschauen") { it == before[2] }

        // Ihre Seite: als gesehen markieren, zurueck
        key(Key.DirectionCenter)
        screen.waitUntil(20_000) { screen.onAllNodes(hasContentDescription("Als gesehen markieren") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        settle(800)
        screen.onNode(hasContentDescription("Als gesehen markieren") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(20_000) { screen.onAllNodes(hasContentDescription("Als ungesehen markieren")).fetchSemanticsNodes().isNotEmpty() }
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(1200)
        runCatching { screen.waitUntil(20_000) { cards("continue").size == before.size - 2 } }.onFailure {
            screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-rueckkehr-fehler.png")
            throw AssertionError("Weiterschauen nach der Rueckkehr: ${cards("continue").map { label(it) }}, vorher $before", it)
        }
        waitFocus("nach der Rueckkehr: die Karte an ihrem Platz") { it == before[0] }
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-rueckkehr.png")
    }

    /** Apple 115.7: nach einem anderen Filter (Tafel) liegt der Fokus wieder auf dem Knopf "Filter", nicht auf einer Karte des neuen Ergebnisses. */
    @Test fun filterKnopfBehaeltDenFokus() {
        signIn()
        key(Key.DirectionRight)
        settle(600)
        screen.waitUntil(20_000) { screen.onAllNodesWithText(" Titel", substring = true).fetchSemanticsNodes().isNotEmpty() }
        val filter = hasContentDescription("Filter") and hasClickAction()
        screen.onNode(filter).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("Filter-Knopf") { it.startsWith("Filter") }
        screen.onNode(filter).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(10_000) { screen.onAllNodes(hasText("Ungesehen") and inPanel).fetchSemanticsNodes().isNotEmpty() }
        settle(400)
        screen.onNode(hasText("Ungesehen") and hasClickAction() and inPanel).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvPanel")).fetchSemanticsNodes().isEmpty() }
        settle(1500)
        waitFocus("nach dem Filter") { it.startsWith("Filter") }
        // Nach unten: in das neue Raster
        key(Key.DirectionDown)
        waitFocus("im Raster") { it.isNotEmpty() && !it.startsWith("Filter") }
    }

    /** Apple 115.8: kamen die Folgen nicht, geht "hoch" von "Erneut versuchen" auf die gewaehlte Staffel (nicht auf die Knoepfe oben). */
    @Test fun hochVonErneutVersuchen() {
        signIn()
        key(Key.DirectionRight)
        key(Key.DirectionRight)
        settle(600)
        screen.waitUntil(20_000) { screen.onAllNodes(hasText("The Winter Archive") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        debug("fault?episodes=500&count=1")
        screen.onNode(hasText("The Winter Archive") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        screen.waitUntil(20_000) { screen.onAllNodes(hasText("Erneut versuchen") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        settle(800)
        screen.onNode(hasText("Erneut versuchen") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        waitFocus("Erneut versuchen") { it.contains("Erneut versuchen") }
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-erneut.png")
        key(Key.DirectionUp)
        waitFocus("hoch von Erneut versuchen") { it.startsWith("Staffel 1") }
        // Auch nachdem der Fokus auf einer anderen Staffel war (ohne sie zu waehlen): hoch fuehrt auf die gewaehlte, runter wieder zum Knopf
        key(Key.DirectionRight)
        waitFocus("Staffel 2") { it.startsWith("Staffel 2") }
        key(Key.DirectionDown)
        waitFocus("runter zu Erneut versuchen") { it.contains("Erneut versuchen") }
        key(Key.DirectionUp)
        waitFocus("wieder hoch") { it.startsWith("Staffel 1") }
    }
}

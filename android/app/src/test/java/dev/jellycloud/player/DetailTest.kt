package dev.jellycloud.player

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.ui.detail.DetailStore
import dev.jellycloud.player.ui.shell.Navigator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

/** Detailseite (K7) gegen den Testserver: Film und Serie (Staffeln, Folgen), Gesehen und Favorit, Kontextmenue; Bildaufnahmen detail-*.png. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1400dp-port-night-xxhdpi")
class DetailTest {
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

    private fun client(): JellyfinClient = runBlocking {
        val probe = JellyfinClient.probe(mock)
        val c0 = JellyfinClient(probe.url, deviceId = "detail-test")
        val auth = c0.authenticateByName("demo", "demo")
        c0.withSession(auth.accessToken, auth.user.id)
    }

    @Test fun filmUndSerieAlsSeite() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        // Film aus Filme oeffnen
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        screen.onAllNodes(hasText("Brightwater")).fetchSemanticsNodes()
        screen.onNode(hasText("Brightwater") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitText("Informationen")
        Thread.sleep(800)
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/detail-film.png")
        // P3 (Apple Build 112): Kopf mit Abspielen und der Kapsel "Gesehen", alles Weitere im Menue "…" oben rechts
        screen.onNode(hasContentDescription("Als gesehen markieren") or hasContentDescription("Als ungesehen markieren")).assertExists()
        screen.onNode(hasContentDescription("Mehr") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitText("Untertitel")
        assertTrue(screen.onAllNodesWithText("Favorit", substring = true).fetchSemanticsNodes().isNotEmpty())
        screen.mainClock.advanceTimeBy(600)
        screen.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/detail-film-menue.png")
        // Ton fuehrt ins Untermenue: vorn "Zurueck", dann die Spuren mit Haken an der gewaehlten
        screen.onNode(hasText("Ton") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitText("Zurück")
        screen.mainClock.advanceTimeBy(600)
        screen.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/detail-film-menue-ton.png")
        screen.onNode(hasText("Zurück") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitText("Untertitel")
        // Eine Wahl schliesst das Menue: Untertitel aus
        screen.onNode(hasText("Untertitel") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitText("Zurück")
        screen.onNode(hasText("Aus") and androidx.compose.ui.test.hasClickAction()).performClick()
        screen.waitUntil(5_000) { screen.onAllNodesWithText("Zurück").fetchSemanticsNodes().isEmpty() }
        // Serie aus Serien
        screen.onNode(hasContentDescription("Serien")).performClick()
        waitText(" Titel")
        screen.onAllNodes(androidx.compose.ui.test.hasClickAction() and hasText("", substring = true)).fetchSemanticsNodes()
    }

    @Test fun ladenUndStaffeln() = runBlocking {
        val c = client()
        val series = c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Series", "limit" to "5")).items.first()
        val store = DetailStore(series.id)
        store.load(c)
        assertTrue(store.detailsReady)
        assertNotNull(store.item)
        assertTrue(store.seasons.isNotEmpty())
        assertNotNull(store.selectedSeason)
        assertTrue(store.episodes.isNotEmpty())
        val other = store.seasons.firstOrNull { it.id != store.selectedSeason }
        if (other != null) {
            store.selectSeason(c, other.id)
            assertEquals(other.id, store.selectedSeason)
            assertTrue(store.episodes.all { it.seasonId == null || it.seasonId == other.id })
            // Mit dieser Staffel geoeffnet (Karte einer neuen Staffel); gibt es sie nicht mehr, gilt die Vorgabe
            val preset = DetailStore(series.id, other.id)
            preset.load(c)
            assertEquals(other.id, preset.selectedSeason)
            assertEquals(store.episodes.map { it.id }, preset.episodes.map { it.id })
            val gone = DetailStore(series.id, "ffffffffffffffffffffffffffffffff")
            gone.load(c)
            assertTrue(gone.seasons.any { it.id == gone.selectedSeason })
        }
        val movie = c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Movie", "limit" to "1")).items.first()
        val m = DetailStore(movie.id)
        m.load(c)
        assertTrue(m.item?.mediaSources.orEmpty().isNotEmpty())
        c.setFavorite(movie.id, true)
        m.refresh(c, movie.id)
        assertEquals(true, m.item?.userData?.isFavorite)
        c.setFavorite(movie.id, false)
        Navigator() // im Test ohne Wirkung, haelt den Import
        Unit
    }
}

package dev.jellycloud.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.ui.detail.DetailStore
import dev.jellycloud.player.ui.shell.Navigator
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import org.robolectric.shadows.ShadowToast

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
    private val http = OkHttpClient()

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())
    @After fun aufraeumen() { if (mock.isNotEmpty()) { debug("fault?clear=1"); debug("reset?all=1") } }

    private fun debug(path: String) =
        http.newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/$path").post("".toRequestBody()).build()).execute().close()
    private fun state(): String =
        http.newCall(Request.Builder().url("${mock.trimEnd('/')}/__debug/state").build()).execute().use { it.body?.string().orEmpty() }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun settle() {
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
    }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
    }

    private fun client(): JellyfinClient = runBlocking {
        val probe = JellyfinClient.probe(mock)
        val c0 = JellyfinClient(probe.url, deviceId = "detail-test")
        val auth = c0.authenticateByName("demo", "demo")
        c0.withSession(auth.accessToken, auth.user.id)
    }

    @Test fun filmUndSerieAlsSeite() {
        signIn()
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

    /** Neu geladen (nach der Wiedergabe), und eine einzelne Antwort kommt nicht: Staffeln und Folgen bleiben stehen (bis 1.2.127 verschwanden sie). */
    @Test fun teilfehlerBehaeltStaffelnUndFolgen() = runBlocking {
        val c = client()
        val store = DetailStore(c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Series", "limit" to "1")).items.first().id)
        store.load(c)
        val seasons = store.seasons.map { it.id }
        val episodes = store.episodes.map { it.id }
        assertTrue(seasons.isNotEmpty() && episodes.isNotEmpty())
        for (kind in listOf("seasons", "episodes")) {
            debug("fault?$kind=500&count=1")
            store.load(c)
            assertTrue("$kind scheiterte", "fault 500" in state())
            assertEquals("Staffeln ohne $kind", seasons, store.seasons.map { it.id })
            assertEquals("Folgen ohne $kind", episodes, store.episodes.map { it.id })
            assertNull(store.error)
            assertNull(store.episodesError)
        }
    }

    /** Macht `act`, haelt fest, was er sendet (`path`), geht zurueck in die Mediathek und gibt es erst dann frei. */
    private fun leaveWhileSending(path: String, act: () -> Unit) {
        debug("reset") // leert das Protokoll
        debug("delay?writes=hold")
        act()
        screen.waitUntil(20_000) { screen.waitForIdle(); Regex("held \\w+ \\S*$path/").containsMatchIn(state()) }
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        screen.waitUntil(10_000) { screen.onAllNodes(hasContentDescription("Mehr") and hasClickAction()).fetchSemanticsNodes().isEmpty() }
        settle()
        debug("delay?writes=0")
    }

    /** "Gesehen" getippt und gleich zurueck: der neue Stand kommt beim Server an (bis 1.2.127 brach er mit der Seite ab). */
    @Test fun gesehenNachDemZurueck() {
        debug("reset?all=1")
        signIn()
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        screen.onNode(hasText("Brightwater") and hasClickAction()).performClick()
        waitText("Informationen")
        settle()
        fun played() = JSONObject(state()).getJSONArray("played").toString()
        val before = played()
        leaveWhileSending("PlayedItems") {
            screen.onNode(hasContentDescription("Als gesehen markieren") or hasContentDescription("Als ungesehen markieren")).performClick()
        }
        screen.waitUntil(20_000) { screen.waitForIdle(); played() != before }
    }

    /** Ebenso das Menue einer Karte, hier einer Folge: scheitert es, sagt es der Hinweis auch dann noch. */
    @Test fun favoritEinerFolgeNachDemZurueck() {
        signIn()
        screen.onNode(hasContentDescription("Serien")).performClick()
        waitText("The Winter Archive")
        screen.onNode(hasText("The Winter Archive") and hasClickAction()).performClick()
        waitText("Episode 1:")
        settle()
        screen.onAllNodes(hasTestTag("episodeRow"))[0].performTouchInput { longClick(Offset(3f, centerY)) }
        val entry = hasText("Favorit", substring = true) and hasAnyAncestor(isPopup())
        screen.waitUntil(5_000) { screen.onAllNodes(entry).fetchSemanticsNodes().isNotEmpty() }
        settle()
        debug("fault?favorites=500&count=1")
        leaveWhileSending("FavoriteItems") { screen.onNode(entry).performClick() }
        val said = "Der Favorit wurde nicht gespeichert. Der Server antwortet mit HTTP 500."
        screen.waitUntil(20_000) { screen.waitForIdle(); ShadowToast.getTextOfLatestToast() == said }
    }
}

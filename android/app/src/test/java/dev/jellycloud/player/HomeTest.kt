package dev.jellycloud.player

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.HomeRowSetup
import dev.jellycloud.player.core.HomeRows
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.ui.home.HomeStore
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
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

/**
 * Startseite (K5) gegen den Testserver: Reihen in der Standardfolge, Banner, Anordnung je Profil ohne Neuladen, ein geaenderter Eintrag wird
 * einzeln ersetzt. Der Testserver liefert Bilder als SVG: die Karten zeigen den Platzhalter mit Namen. Bildaufnahmen start-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-port-night-xxhdpi")
class HomeTest {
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

    @Test fun startseite() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Weiterschauen")
        Thread.sleep(1500)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start.png")
        // Weiterschauen ausblenden: die Reihe geht ohne Neuladen weg
        val profile = model().account.value!!.id
        runBlocking { model().settings.update { it.copy(homeRowsByProfile = mapOf(profile to HomeRowSetup(hidden = listOf(HomeRows.CONTINUE)))) } }
        screen.waitUntil(10_000) { screen.onAllNodesWithText("Weiterschauen").fetchSemanticsNodes().isEmpty() }
        // Editor "Startseite anpassen" ueber Profilmenue und Einstellungen
        screen.onNode(androidx.compose.ui.test.hasContentDescription("Profil", substring = true)).performClick()
        waitText("Einstellungen")
        screen.onNode(androidx.compose.ui.test.hasText("Einstellungen")).performClick()
        waitText("Banner, Reihen und Top 10")
        screen.onNode(androidx.compose.ui.test.hasText("Startseite") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitText("Folien im Banner")
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-anpassen.png")
    }


    @Test fun ladenOrdnenUndEinzelnErsetzen() = runBlocking {
        val probe = JellyfinClient.probe(mock)
        val c0 = JellyfinClient(probe.url, deviceId = "home-test")
        val auth = c0.authenticateByName("demo", "demo")
        val c = c0.withSession(auth.accessToken, auth.user.id)
        val store = HomeStore()
        store.load(c, AppPrefs(), "p")
        assertTrue(store.hasLoaded)
        val ids = store.rows.map { it.id }
        assertEquals("Weiterschauen und Als Naechstes oben", HomeRows.CONTINUE, ids.first())
        assertTrue(ids.any { it.startsWith("latest:") })
        assertTrue("Banner mit Neuem", store.slides.isNotEmpty())
        assertTrue(store.slides.size <= 6)
        // Anordnung nach dem Profil, ohne Anfrage
        store.arrange(AppPrefs(homeRowsByProfile = mapOf("p" to HomeRowSetup(order = listOf(ids.last(), HomeRows.CONTINUE)))), "p")
        assertEquals(ids.last(), store.rows.first().id)
        store.arrange(AppPrefs(homeHero = false), "p")
        assertTrue(store.slides.isEmpty())
        // Favorit gesetzt: einzeln ersetzt, die Favoriten-Reihe bekommt ihn
        val movie = store.rows.first { it.id.startsWith("latest:") }.items.first { it.isMovie }
        c.setFavorite(movie.id, true)
        store.refreshItem(c, movie.id)
        assertTrue(store.rows.first { it.id == HomeRows.FAVORITES }.items.any { it.id == movie.id })
        c.setFavorite(movie.id, false)
        store.refreshItem(c, movie.id)
        assertTrue(store.rows.firstOrNull { it.id == HomeRows.FAVORITES }?.items.orEmpty().none { it.id == movie.id })
    }
}

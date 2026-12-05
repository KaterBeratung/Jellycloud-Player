package dev.jellycloud.player

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.ui.person.PersonStore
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

/** Seite einer Person (K10) gegen den Testserver: aus der Besetzung eines Films, Lebensdaten, Kapsel der Mediathek, Reihen; nur Gastrolle. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1200dp-port-night-xxhdpi")
class PersonTest {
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
        val c0 = JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "person-test")
        val auth = c0.authenticateByName("demo", "demo")
        c0.withSession(auth.accessToken, auth.user.id)
    }

    @Test fun ausDerBesetzungZurPerson() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        screen.onNode(hasText("Brightwater") and hasClickAction()).performClick()
        waitText("Besetzung")
        // Rolle: bei Schauspiel die Figur
        waitText("Captain Reyes")
        screen.onNode(hasText("Mara Ellison") and hasClickAction()).performClick()
        waitText("Geboren am 7. April 1980")
        waitText("in deiner Bibliothek")
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/person.png")
    }

    @Test fun angabenUndTitel() = runBlocking {
        val c = client()
        // Gastrolle in Starfall Station, Staffel 1, Folge 2 (die Besetzung steht nur in den vollen Angaben eines Eintrags)
        val series = c.search("Starfall Station").first { it.type == "Series" }
        val episode = c.getEpisodes(series.id, null).first { it.parentIndexNumber == 1 && it.indexNumber == 2 }
        val nadia = c.getItem(episode.id).people.orEmpty().first { it.name == "Nadia Gast" }
        val store = PersonStore(nadia.id!!)
        store.load(c, 300)
        assertTrue(store.loaded)
        assertEquals(listOf("Episode"), store.items.map { it.type })
        assertEquals("Nadia Gast", store.profile?.name)
    }
}

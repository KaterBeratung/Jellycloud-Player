package dev.jellycloud.player

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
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
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ShellModel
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

    private fun debug(path: String): String =
        OkHttpClient().newCall(Request.Builder().url("${mock.trimEnd('/')}$path").post("".toRequestBody()).build()).execute().use { it.body?.string().orEmpty() }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
    }

    private fun open(id: String, name: String) = screen.runOnUiThread {
        androidx.lifecycle.ViewModelProvider(screen.activity)[ShellModel::class.java].navigator(model().accountEpoch.value).push(Page.Person(id, name))
    }

    @Test fun ausDerBesetzungZurPerson() {
        signIn()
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

    /** Der Name steht sofort da und bleibt an seinem Platz: Lebensdaten und Zahl der Titel kommen darunter dazu. */
    @Test fun derNameBleibtStehen() {
        val c = client()
        val film = runBlocking { c.search("Brightwater").first { it.type == "Movie" } }
        val mara = runBlocking { c.getItem(film.id).people.orEmpty().first { it.name == "Mara Ellison" }.id!! }
        signIn()
        val name = hasText("Mara Ellison") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        fun top(): Float { screen.mainClock.advanceTimeBy(1_000); return screen.onNode(name).fetchSemanticsNode().boundsInRoot.top }
        debug("/__debug/delay?lists=hold")
        try {
            open(mara, "Mara Ellison")
            screen.waitUntil(20_000) { screen.onAllNodes(name).fetchSemanticsNodes().isNotEmpty() }
            val early = top()
            assertTrue(screen.onAllNodesWithText("Geboren am", substring = true).fetchSemanticsNodes().isEmpty())
            debug("/__debug/delay?lists=0")
            waitText("Geboren am 7. April 1980")
            waitText("in deiner Bibliothek")
            assertEquals(early, top(), 1f)
        } finally {
            debug("/__debug/delay?lists=0")
        }
    }

    /** Eine Folge mit Gastrolle folgt ihrer Serie: "Gesehen" an der Serie zeigt auch die Karte der Folge auf der Seite der Person. */
    @Test fun gastrolleFolgtDerSerie() {
        val c = client()
        signIn()
        val series = runBlocking { c.search("Starfall Station").first { it.type == "Series" } }
        val nadia = runBlocking {
            val guest = c.getEpisodes(series.id, null).first { it.parentIndexNumber == 1 && it.indexNumber == 2 }
            c.getItem(guest.id).people.orEmpty().first { it.name == "Nadia Gast" }.id!!
        }
        open(nadia, "Nadia Gast")
        waitText("Starfall Station")
        try {
            for (played in listOf(false, true)) { // im Testserver ist diese Folge anfangs gesehen
                runBlocking { c.setPlayed(series.id, played) }
                screen.runOnUiThread { model().itemStateChanged(series) }
                screen.waitUntil(20_000) { screen.onAllNodes(hasContentDescription("Gesehen")).fetchSemanticsNodes().isNotEmpty() == played }
            }
        } finally {
            debug("/__debug/reset?all=1")
        }
    }

    /** Ein Titel wird gesehen, waehrend die Seite noch zum ersten Mal laedt: die Antwort koennte von davor sein, sie fragt noch einmal. */
    @Test fun gesehenWaehrendDesErstenLadens() {
        val c = client()
        val film = runBlocking { c.search("Brightwater").first { it.type == "Movie" } }
        val mara = runBlocking { c.getItem(film.id).people.orEmpty().first { it.name == "Mara Ellison" }.id!! }
        signIn()
        waitText("Weiterschauen") // sonst belegen die Anfragen der Startseite, festgehalten, alle fuenf Plaetze, die OkHttp einem Server laesst
        fun asked() = debug("/__debug/state").split("\"at\":\"/Items one\",\"id\":\"$mara\"").size - 1
        debug("/__debug/reset")
        debug("/__debug/delay?lists=hold")
        try {
            open(mara, "Mara Ellison")
            screen.waitUntil(20_000) { asked() == 1 }
            screen.runOnUiThread { model().itemStateChanged(film) }
            screen.waitUntil(20_000) { asked() == 2 }
            debug("/__debug/delay?lists=0")
            waitText("in deiner Bibliothek")
        } finally {
            debug("/__debug/delay?lists=0")
        }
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

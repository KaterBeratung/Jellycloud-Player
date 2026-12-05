package dev.jellycloud.player

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.ui.search.SearchStore
import org.junit.Assert.assertEquals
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

/** Suche (K9) gegen den Testserver: Hinweis bei leerem Feld, Treffer als Raster, "Keine Ergebnisse" nur fuer den beantworteten Text, Feld leeren. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
class SearchTest {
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

    @Test fun suchenTrefferUndHinweise() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.onNode(hasContentDescription("Suche") and hasClickAction()).performClick()
        waitText("Filme, Serien und Folgen finden.")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/suche-leer.png")

        val field = screen.onNode(hasSetTextAction())
        field.performTextInput("glass")
        waitText("The Glass Garden")
        screen.mainClock.advanceTimeBy(1000)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/suche.png")

        // Ein Text ohne Treffer: "Keine Ergebnisse" fuer genau diesen Text
        field.performTextClearance()
        field.performTextInput("zzqq")
        waitText("Keine Ergebnisse")
        waitText("„zzqq“")

        // Leeren ueber den Knopf: wieder der Hinweis
        screen.onNode(hasContentDescription("Suchtext löschen")).performClick()
        waitText("Filme, Serien und Folgen finden.")
        assertEquals(0, screen.onAllNodesWithText("Keine Ergebnisse", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun nurDieJuengsteSucheZaehlt() = kotlinx.coroutines.runBlocking {
        val probe = dev.jellycloud.player.core.JellyfinClient.probe(mock)
        val c0 = dev.jellycloud.player.core.JellyfinClient(probe.url, deviceId = "search-test")
        val auth = c0.authenticateByName("demo", "demo")
        val c = c0.withSession(auth.accessToken, auth.user.id)
        val store = SearchStore()
        store.text = "glass"
        store.search(c, "k1", quiet = false)
        assertEquals(listOf("The Glass Garden"), store.results.map { it.name })
        assertEquals("glass", store.answered)
        // Leerer Text: sofort leer, ohne Anfrage
        store.text = "  "
        store.search(c, "k2")
        assertEquals(emptyList<String>(), store.results.map { it.name })
        assertEquals(dev.jellycloud.player.core.SearchStatus.Status.Prompt, store.status)
    }
}

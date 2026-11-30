package dev.jellycloud.player

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.core.JellyfinClient
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Anmeldung durch die Oberflaeche gegen den Testserver (K3): Passwort falsch und richtig, Quick Connect mit Bestaetigung durch ein anderes Geraet.
 * Bildaufnahmen der Anmeldung mit Fehler und mit Quick-Connect-Code.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], qualifiers = "w393dp-h851dp-port-night-xxhdpi")
class ConnectFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : org.junit.rules.ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty()

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())

    private fun fields() = screen.onAllNodes(hasSetTextAction())

    private fun waitText(text: String, ms: Long = 20_000) = screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun anmeldenMitPasswort() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        fields()[0].performTextReplacement(mock)
        fields()[1].performTextInput("demo")
        fields()[2].performTextInput("falsch")
        screen.onNode(hasText("Anmelden") and hasClickAction()).performClick()
        waitText("Benutzername oder Passwort stimmt nicht")
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/anmelden-fehler.png")
        fields()[2].performTextReplacement("demo")
        screen.onNode(hasText("Anmelden") and hasClickAction()).performClick()
        // Angemeldet: das Profil ist gemerkt, die Hauptansicht steht da
        waitText("Mein Jellycloud")
        check(modelOf().account.value?.userName == "demo")
    }

    @Test fun quickConnect() {
        screen.waitUntil(15_000) { fields().fetchSemanticsNodes().size == 3 }
        fields()[0].performTextReplacement(mock)
        screen.onNode(hasText("Mit Quick Connect anmelden") and hasClickAction()).performClick()
        waitText("Warte auf Bestätigung")
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/anmelden-quick-connect.png")
        val code = modelOf().quickConnectCode.value!!
        runBlocking {
            val probe = JellyfinClient.probe(mock)
            val other = JellyfinClient(probe.url, deviceId = "anderes-geraet")
            val auth = other.authenticateByName("demo", "demo")
            check(other.withSession(auth.accessToken, auth.user.id).quickConnectAuthorize(code))
        }
        waitText("Mein Jellycloud")
    }

    private fun modelOf(): dev.jellycloud.player.app.AppModel =
        androidx.lifecycle.ViewModelProvider(screen.activity)[dev.jellycloud.player.app.AppModel::class.java]
}

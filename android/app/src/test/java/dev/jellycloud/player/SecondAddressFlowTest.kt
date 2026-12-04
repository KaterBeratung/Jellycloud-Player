package dev.jellycloud.player

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.SeerrError
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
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

/**
 * Zweite (externe) Adresse fuer Server und Seerr (Plan-Apple-B114 P5, Apple-App Build 113) gegen den Testserver: die interne Adresse ist 127.0.0.1, die
 * externe localhost (derselbe Server). Ein Ausfall der internen stellt der Testserver nach (/__debug/down: Anfragen an 127.0.0.1 enden ohne Antwort).
 * Eintragen mit Fehlern, Wechsel nach einem Ausfall (die Seiten bauen neu auf), still zurueck, Entfernen waehrend der Benutzung, dasselbe fuer Seerr.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h1300dp-port-night-xxhdpi")
class SecondAddressFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    /** Dieselbe Adresse mit anderem Namen: der Testserver lauscht auf 127.0.0.1, "localhost" fuehrt dorthin. */
    private val alt get() = mock.replace("127.0.0.1", "localhost")
    private val host get() = mock.removePrefix("http://")
    private fun debug(path: String) = OkHttpClient().newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().close()

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty() && mock.contains("127.0.0.1"))
        debug("/__debug/reset?seerr=1")
    }

    @After fun aufraeumen() { if (mock.isNotEmpty()) debug("/__debug/down?clear=1") }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) =
        screen.waitUntil(ms) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun has(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun shot(name: String) {
        screen.mainClock.advanceTimeBy(900)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
    private fun used() = model().client.value?.baseUrl
    private fun openProfileEditor() {
        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        waitText("Einstellungen")
        screen.onNode(hasText("Einstellungen") and hasClickAction()).performClick()
        waitText("Erscheinungsbild")
        screen.onNode(hasText("demo") and hasClickAction()).performClick()
        waitText("Profil hinzufügen")
        screen.onNode(hasText("· aktiv", substring = true) and hasClickAction()).performClick()
        waitText("Externe Adresse")
    }

    @Test fun zweiteAdresseDesServers() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        val account = model().account.value!!

        // Eintragen: dieselbe Adresse und eine ohne Server werden abgelehnt, nichts gespeichert
        val same = runCatching { runBlocking { model().setAlternateAddress(account, mock) } }.exceptionOrNull()
        assertTrue("$same", same is JellyfinError && same.message == AppModel.SAME_ADDRESS)
        val none = runCatching { runBlocking { model().setAlternateAddress(account, "http://127.0.0.1:9") } }.exceptionOrNull()
        assertTrue("$none", none is JellyfinError)
        assertNull(model().account.value?.alternateUrl)

        // In der Oberflaeche: interne und externe Adresse, gespeichert; "Verbunden über" nennt die benutzte (die interne)
        openProfileEditor()
        val fields = screen.onAllNodes(hasSetTextAction())
        fields[2].performTextInput(alt)
        screen.onNode(hasText("Speichern") and hasClickAction()).performClick()
        screen.waitUntil(15_000) { model().account.value?.alternateUrl == alt }
        waitText("Verbunden über")
        assertTrue(has(host))
        shot("zweite-adresse-profil")

        // Ausfall der internen Adresse: die App wechselt zur externen, die Seiten bauen neu auf, die Adresse ist fuer den naechsten Start gemerkt
        val epoch = model().accountEpoch.value
        debug("/__debug/down?host=$host")
        screen.runOnUiThread { model().checkAddress() }
        screen.waitUntil(15_000) { used() == alt }
        assertEquals(epoch + 1, model().accountEpoch.value)
        val prefs = screen.activity.getSharedPreferences("jellycloud", android.content.Context.MODE_PRIVATE)
        assertEquals("aktiv ${model().account.value?.id}, Profil ${account.id}, gemerkt ${prefs.all.filterKeys { it.startsWith("last") }}", alt,
            prefs.getString("lastAddress.${account.id}", null))
        openProfileEditor()
        waitText("localhost")
        shot("zweite-adresse-ausfall")

        // Die interne ist wieder da: still zurueck (kein Neuaufbau)
        debug("/__debug/down?host=$host&on=0")
        screen.runOnUiThread { model().checkAddress() }
        screen.waitUntil(15_000) { used() == mock }
        assertEquals(epoch + 1, model().accountEpoch.value)
        assertEquals(mock, prefs.getString("lastAddress.${account.id}", null))

        // Entfernt, waehrend sie benutzt wird: zurueck auf die interne
        debug("/__debug/down?host=$host")
        screen.runOnUiThread { model().checkAddress() }
        screen.waitUntil(15_000) { used() == alt }
        debug("/__debug/down?host=$host&on=0")
        runBlocking { model().setAlternateAddress(model().account.value!!, "") }
        screen.waitUntil(5_000) { used() == mock }
        assertNull(model().account.value?.alternateUrl)
    }

    @Test fun zweiteAdresseVonSeerr() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        // Seerr ist erst nach der Anmeldung bei Seerr bekannt: vorher laesst sich keine zweite Adresse eintragen
        screen.waitUntil(5_000) { model().seerr.profileId != null }
        runBlocking { model().seerr.connect(mock, "demo", "demo") }
        screen.waitUntil(10_000) { model().seerr.connection.value.status == SeerrHub.Status.CONNECTED }
        val same = runCatching { runBlocking { model().seerr.setAlternate(mock) } }.exceptionOrNull()
        assertTrue("$same", same is SeerrError && same.message == SeerrHub.SAME_ADDRESS)

        // In der Oberflaeche: Abschnitt "Zweite Adresse", gespeichert; "Verbunden über" in der Verbindung
        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        waitText("Einstellungen")
        screen.onNode(hasText("Einstellungen") and hasClickAction()).performClick()
        waitText("Erscheinungsbild")
        screen.onNode(hasText("Anfragen und Trends", substring = true) and hasClickAction()).performClick()
        waitText("Zweite Adresse")
        screen.onAllNodes(hasSetTextAction())[0].performTextReplacement(alt)
        screen.onNode(hasText("Speichern") and hasClickAction()).performClick()
        screen.waitUntil(15_000) { model().account.value?.seerr?.alternateUrl == alt }
        waitText("Verbunden über")
        shot("zweite-adresse-seerr")

        // Ausfall: Seerr wechselt zur externen und bleibt verbunden; danach still zurueck
        debug("/__debug/down?host=$host")
        runBlocking { model().seerr.check(quiet = true) }
        assertEquals(alt, model().seerr.client.value?.baseUrl)
        assertEquals(SeerrHub.Status.CONNECTED, model().seerr.connection.value.status)
        debug("/__debug/down?host=$host&on=0")
        runBlocking { model().seerr.check(quiet = true) }
        assertEquals(mock, model().seerr.client.value?.baseUrl)
        assertEquals(SeerrHub.Status.CONNECTED, model().seerr.connection.value.status)
    }
}

package dev.jellycloud.player

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * Einstellungen (K15) in der Reihenfolge der Apple-App gegen den Testserver: Konto oben, Rubriken mit Wert; Player (Auswahl schreibt die Einstellung,
 * eine wirkungslose Zeile ist ausgeschaltet und der Hinweis sagt warum), Erscheinungsbild (Akzentfarbe), Info, Konto mit Rueckfrage beim Abmelden;
 * Admin nur fuer Administratoren des Servers.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h1300dp-port-night-xxhdpi")
class SettingsFlowTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')
    private fun debug(path: String) = OkHttpClient().newCall(Request.Builder().url("$mock$path").post("".toRequestBody()).build()).execute().close()

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("/__debug/reset")
    }

    @After fun aufraeumen() { if (mock.isNotEmpty()) debug("/__debug/admin?on=0") }

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun waitText(text: String, ms: Long = 20_000) = screen.waitForText(text, ms)
    private fun has(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun shot(name: String) {
        screen.mainClock.advanceTimeBy(900)
        screen.waitForIdle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
    private fun back() {
        screen.onNode(hasContentDescription("Zurück") and hasClickAction()).performClick()
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
    }
    private fun open(title: String) = screen.onNode(hasText(title) and hasClickAction()).performClick()
    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
    }
    private fun openSettings() {
        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        waitText("Einstellungen")
        open("Einstellungen")
        waitText("Erscheinungsbild")
    }

    @Test fun rubrikenUndAuswahl() {
        signIn()
        openSettings()
        // Ohne Administratorrechte keine Rubrik "Admin"
        screen.waitUntil(5_000) { !model().serverAdmin.value }
        assertFalse(has("Diagnose und Verbindung"))
        assertTrue(has("Nicht verbunden")) // Seerr
        shot("einstellungen")

        // Player: die Untertitelsprache wirkt bei "Vorgabe des Servers" nicht (ausgeschaltet, mit Grund); eine Auswahl schreibt die Einstellung
        open("Player")
        waitText("Tonsprache")
        assertTrue(has("Die Untertitelsprache der App gilt hier nicht"))
        open("Tonsprache")
        waitText("Deutsch")
        screen.onNode(hasText("Deutsch") and hasClickAction()).performClick()
        screen.waitUntil(5_000) { model().prefs.value.audioLanguage == "de" }
        screen.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText("Überspringen", substring = true, ignoreCase = true))
        shot("einstellungen-player")
        back()

        // Erscheinungsbild: Akzentfarbe Violett
        open("Erscheinungsbild")
        waitText("Akzentfarbe")
        screen.onNode(hasContentDescription("Violett") and hasClickAction()).performClick()
        screen.waitUntil(5_000) { model().prefs.value.accentHex.equals("#8b5cf6", ignoreCase = true) }
        shot("einstellungen-erscheinungsbild")
        back()

        // Info: Version und Protokoll (ohne Wiedergabe nicht teilbar)
        open("Info")
        waitText("Version")
        assertTrue(has(BuildConfig.VERSION_NAME))
        assertTrue(has("Noch keine Wiedergabe"))
        // Updates in der App nur in der Fassung von GitHub; die Fassung fuer Google Play (Bauart play, testPlayUnitTest) aktualisiert der Play Store
        assertEquals(BuildConfig.IN_APP_UPDATES, has("Nach Updates suchen"))
        assertEquals(BuildConfig.IN_APP_UPDATES, has("Automatisch suchen"))
        shot("einstellungen-info")
        back()

        // Konto: Abmelden nur nach Rueckfrage
        screen.onNode(hasText("demo") and hasClickAction()).performClick()
        waitText("Profil hinzufügen")
        open("Abmelden")
        waitText("Abmelden?")
        open("Abbrechen")
        screen.waitUntil(5_000) { !has("Abmelden?") }
        assertEquals(AppModel.Phase.SIGNED_IN, model().phase.value)
    }

    /** "Bitratengrenze": die Stufen des Players; die 10 aus einer frueheren Version steht dabei, solange sie gewaehlt ist (seit 1.2.125). */
    @Test fun bitratengrenze() {
        signIn()
        kotlinx.coroutines.runBlocking { model().settings.update { it.copy(maxBitrateMbps = 10) } }
        openSettings()
        open("Player")
        waitText("Tonsprache")
        screen.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText("Bitratengrenze"))
        val row = hasText("Bitratengrenze") and hasClickAction()
        fun openList() {
            screen.onNode(row).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            waitText("4K · 40 Mbit/s")
        }
        screen.onNode(row and hasText("10 Mbit/s")).assertExists()
        openList()
        listOf("1080p hoch · 20 Mbit/s", "1080p · 8 Mbit/s", "720p · 4 Mbit/s", "480p · 2 Mbit/s").forEach { assertTrue(it, has(it)) }
        assertFalse(has("5 Mbit/s"))
        shot("einstellungen-bitratengrenze")
        open("1080p · 8 Mbit/s")
        screen.waitUntil(5_000) { model().prefs.value.maxBitrateMbps == 8 }
        screen.onNode(row and hasText("1080p · 8 Mbit/s")).assertExists()
        openList()
        assertFalse("nach einer anderen Wahl ist die 10 weg", has("10 Mbit/s"))
        shot("einstellungen-bitratengrenze-danach")
    }

    @Test fun ambientGlow() {
        signIn()
        openSettings()
        open("Erscheinungsbild")
        waitText("Intensität")
        // Allgemein: ein anderer Verlauf gilt sofort in jedem Bereich ohne eigene Einstellung
        screen.onAllNodes(hasScrollAction())[0].performScrollToNode(hasContentDescription("Rot zu Orange"))
        screen.onNode(hasContentDescription("Rot zu Orange") and hasClickAction()).performClick()
        screen.waitUntil(5_000) { dev.jellycloud.player.core.Glow.resolve(model().prefs.value, dev.jellycloud.player.core.Glow.Scope.MOVIES).rgb == 0xb02838 }
        shot("einstellungen-glow")
        // Ein Bereich mit eigener Einstellung: Suche in Einzelfarbe Tuerkis, die anderen bleiben beim Verlauf
        screen.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText("Suche"))
        // Die Zeile kann nach dem Scrollen unter der schwebenden Leiste liegen (die Seite laeuft unter ihr durch): ausloesen wie TalkBack
        screen.onNode(hasText("Suche") and hasClickAction() and hasText("Allgemein"))
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitText("Eigene Einstellung")
        screen.onNode(hasText("Eigene Einstellung") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitText("Einzelfarbe")
        open("Einzelfarbe")
        screen.waitUntil(5_000) { screen.onAllNodes(hasContentDescription("Türkis") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        screen.onNode(hasContentDescription("Türkis") and hasClickAction()).performClick()
        screen.waitUntil(5_000) {
            val p = model().prefs.value
            dev.jellycloud.player.core.Glow.resolve(p, dev.jellycloud.player.core.Glow.Scope.SEARCH).let { it.rgb == 0x148c8e && it.rgb2 == null } &&
                dev.jellycloud.player.core.Glow.resolve(p, dev.jellycloud.player.core.Glow.Scope.MOVIES).rgb2 != null
        }
        // Intensitaet ueber den Regler (wie TalkBack ihn stellt): in Schritten von 5 %
        screen.onNode(hasContentDescription("Intensität")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(42f) }
        screen.waitUntil(5_000) { dev.jellycloud.player.core.Glow.area(model().prefs.value, dev.jellycloud.player.core.Glow.Scope.SEARCH).intensity == 40 }
        shot("einstellungen-glow-bereich")
    }

    @Test fun adminNurFuerAdministratoren() {
        debug("/__debug/admin?on=1")
        signIn()
        screen.waitUntil(10_000) { model().serverAdmin.value }
        openSettings()
        waitText("Diagnose und Verbindung")
        open("Admin")
        waitText("Einstufung")
        waitText("· Administrator")
        shot("einstellungen-admin")
    }
}

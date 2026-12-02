package dev.jellycloud.player

import android.content.Intent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Fernseher (K17) gegen den Testserver: obere Leiste statt der Leiste unten, Fokus zu Beginn auf "Start", mit der Fernbedienung nach rechts wechselt
 * der Reiter (nach kurzer Ruhe), nach unten in die Karten, Auswaehlen oeffnet die Detailseite, Zurueck schliesst sie. Dazu: die App steht im
 * Startbildschirm des Fernsehers (LEANBACK_LAUNCHER, Banner). Bildaufnahmen tv-*.png.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-night-xhdpi")
class TvTest {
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
    private fun settle(ms: Long = 600) {
        Thread.sleep(ms)
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    private fun key(k: Key) {
        screen.onRoot().performKeyInput { pressKey(k) }
        settle(300)
    }
    private fun focusedLabel(): String = label(screen.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull())
    /** Fokus in der Tafel (eigenes Fenster: auch die Seite darunter hat ihren Fokus behalten). */
    private fun panelFocus(): String =
        label(screen.onAllNodes(isFocused() and hasAnyAncestor(hasTestTag("tvPanel"))).fetchSemanticsNodes().firstOrNull())
    private fun label(n: androidx.compose.ui.semantics.SemanticsNode?): String {
        if (n == null) return ""
        val c = n.config
        return (c.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } + c.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text })
            .joinToString(" ")
    }

    @Test fun obereLeisteUndFernbedienung() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Abspielen")
        settle(1200)
        // Obere Leiste da, keine Leiste unten
        assertTrue(screen.onAllNodes(hasTestTag("tvTopBar")).fetchSemanticsNodes().isNotEmpty())
        assertTrue(screen.onAllNodes(hasTestTag("tabBar")).fetchSemanticsNodes().isEmpty())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-start.png")
        assertTrue("Fokus zu Beginn auf dem gewaehlten Reiter: '${focusedLabel()}'", focusedLabel().startsWith("Start"))

        // Nach rechts: Fokus auf "Filme", nach kurzer Ruhe wechselt der Reiter
        key(Key.DirectionRight)
        assertTrue("Fokus auf Filme: '${focusedLabel()}'", focusedLabel().startsWith("Filme"))
        settle(500)
        waitText(" Titel")
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-filme.png")

        // Nach unten in das Raster: eine Karte hat den Fokus (angehoben, mit hellem Rand)
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        val card = focusedLabel()
        assertTrue("Fokus in den Karten: '$card'", card.isNotEmpty() && !card.startsWith("Filme"))
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-fokus-karte.png")

        // Auswaehlen oeffnet die Detailseite (ohne Leiste oben und ohne Zurueck-Knopf: Zurueck ist die Taste), Zurueck schliesst sie wieder
        key(Key.DirectionCenter)
        settle(800)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-nach-auswahl.png")
        // Der Fokus geht in die neue Seite, nicht in die obere Leiste (dort wechselte er sonst den Reiter)
        screen.waitUntil(20_000) { focusedLabel().contains("Abspielen") }
        settle(800)
        assertTrue("Leiste auf der Detailseite ausgeblendet", screen.onAllNodes(hasTestTag("tvTopBar")).fetchSemanticsNodes().isEmpty())
        assertTrue("Kein Zurueck-Knopf auf dem Fernseher", screen.onAllNodes(hasContentDescription("Zurück")).fetchSemanticsNodes().isEmpty())
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-detail.png")
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        settle(800)
        assertTrue("Detailseite geschlossen, Leiste wieder da", screen.onAllNodes(hasTestTag("tvTopBar")).fetchSemanticsNodes().isNotEmpty())
        // Zurueck: der Fokus liegt wieder auf der Karte, von der aus die Seite aufging
        assertEquals("Fokus wieder auf der Karte", card, focusedLabel())
        assertTrue(screen.onAllNodes(hasContentDescription("Filme") and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
    }

    /**
     * Plan 8 T1: Profil als Tafel am rechten Rand (Fokus auf dem aktiven Profil), Einstellungen als Liste ohne Leiste oben, eine Auswahl als Tafel mit
     * dem Fokus auf dem gewaehlten Wert. Bildaufnahmen tv-profil-tafel, tv-einstellungen, tv-auswahl-tafel.
     */
    @Test fun tafelUndEinstellungen() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Abspielen")
        settle(1200)
        // Wie auf einem Fernseher: ohne Beruehrmodus (Robolectric beginnt jedes neue Fenster sonst darin, Android TV nie)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        screen.onNode(hasContentDescription("Profil", substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvPanel")).fetchSemanticsNodes().isNotEmpty() }
        screen.waitUntil(5_000) { panelFocus().contains("demo") }
        captureScreenRoboImage("build/outputs/roborazzi/tv-profil-tafel.png")

        screen.onNode(hasText("Einstellungen") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        waitText("Erscheinungsbild")
        assertTrue("Tafel geschlossen", screen.onAllNodes(hasTestTag("tvPanel")).fetchSemanticsNodes().isEmpty())
        assertTrue("Keine Leiste auf den Einstellungen", screen.onAllNodes(hasTestTag("tvTopBar")).fetchSemanticsNodes().isEmpty())
        // Der Fokus liegt in der Seite; eine Zeile tiefer ist die erste Rubrik hell hinterlegt
        screen.waitUntil(5_000) { focusedLabel().isNotEmpty() }
        key(Key.DirectionDown)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tv-einstellungen.png")

        // Auswahl aus festen Werten: Tafel statt Dialog, Fokus auf dem gewaehlten Wert
        screen.onNode(hasText("Player") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        waitText("Untertitelstil")
        screen.onNode(hasText("Untertitelstil") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle(800)
        screen.waitUntil(5_000) { screen.onAllNodes(hasTestTag("tvPanel")).fetchSemanticsNodes().isNotEmpty() }
        screen.waitUntil(5_000) { panelFocus().contains("Mit Kontur") }
        captureScreenRoboImage("build/outputs/roborazzi/tv-auswahl-tafel.png")
    }

    /** Im Startbildschirm des Fernsehers: die Activity nimmt LEANBACK_LAUNCHER an, die App hat ein Banner. */
    @Test fun startbildschirmDesFernsehers() {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER).setPackage(context.packageName)
        val found = context.packageManager.queryIntentActivities(intent, 0)
        assertTrue("LEANBACK_LAUNCHER", found.any { it.activityInfo.name.endsWith(".MainActivity") })
        assertTrue("Banner", context.applicationInfo.banner != 0)
    }
}

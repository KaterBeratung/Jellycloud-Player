package dev.jellycloud.player

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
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
 * Bedienungshilfen (K16) gegen den Testserver, Seite fuer Seite (Start, Filme, Detailseite, Suche, Profilmenue, Einstellungen mit Unterseiten):
 * jedes antippbare Element hat eine Beschriftung fuer TalkBack (Text oder Beschreibung) und ist mindestens 44 x 44 dp gross (Apple 44 pt; Material
 * 48 dp nur fuer Material-Bausteine, die es selbst einhalten); jede Seite hat eine Ueberschrift. Dazu Bildaufnahmen bei doppelter Schriftgroesse.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class AccessibilityTest {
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
    private fun settle() {
        Thread.sleep(600)
        screen.mainClock.advanceTimeBy(800)
        screen.waitForIdle()
    }

    private fun signIn() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        waitText("Weiterschauen")
        settle()
    }

    /** Detailseite geladen: "Abspielen" zeigt seit 1.2.47 Laufzeit bzw. Restzeit (Apple Build 112), in Worten nur fuer Bildschirmleser. */
    private fun waitPlay() = screen.waitUntil(20_000) {
        screen.onAllNodes(hasContentDescription("Abspielen") or hasContentDescription("Fortsetzen", substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun label(n: SemanticsNode): String {
        val c = n.config
        return listOfNotNull(
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
            c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
            c.getOrNull(SemanticsProperties.EditableText)?.text,
        ).joinToString(" ").trim()
    }

    /** Prueft die gerade sichtbare Seite und sammelt Funde. */
    private fun audit(page: String, problems: MutableList<String>, needsHeading: Boolean = true) {
        settle()
        val density = screen.density
        screen.onAllNodes(hasClickAction()).fetchSemanticsNodes(atLeastOneRootRequired = true).forEach { n ->
            val name = label(n)
            val where = "$page [${name.ifEmpty { "?" }}] @${n.boundsInRoot}"
            if (name.isEmpty()) problems += "$where: ohne Beschriftung"
            // Groesse ohne Beschnitt durch den Bildschirmrand (Karten am Rand einer Reihe); die Beruehrflaeche zaehlt, wenn sie groesser ist
            val w = with(density) { maxOf(n.size.width.toFloat(), n.touchBoundsInRoot.width).toDp() }
            val h = with(density) { maxOf(n.size.height.toFloat(), n.touchBoundsInRoot.height).toDp() }
            if (w.value < 43.5f || h.value < 43.5f) problems += "$where: zu klein (%.0f x %.0f dp)".format(w.value, h.value)
        }
        if (needsHeading && screen.onAllNodes(isHeading()).fetchSemanticsNodes().isEmpty()) problems += "$page: keine Ueberschrift"
    }

    @Test fun alleSeitenBeschriftetUndGrossGenug() {
        signIn()
        val problems = mutableListOf<String>()
        audit("Start", problems)
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        audit("Filme", problems)
        screen.onNode(hasText("Brightwater") and hasClickAction()).performClick()
        waitPlay()
        audit("Detailseite", problems)
        screen.onNode(hasContentDescription("Suche")).performClick()
        screen.waitUntil(10_000) { screen.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        screen.onNode(hasSetTextAction()).performTextInput("a")
        waitText("Brightwater")
        audit("Suche", problems)
        screen.onNode(hasContentDescription("Start")).performClick()
        waitText("Weiterschauen")
        screen.onNode(hasContentDescription("Profil", substring = true)).performClick()
        waitText("Profil hinzufügen")
        audit("Profilmenue", problems, needsHeading = false)
        screen.onNode(hasText("Einstellungen")).performClick()
        waitText("Erscheinungsbild")
        audit("Einstellungen", problems)
        screen.onNode(hasText("Player") and hasClickAction()).performClick()
        waitText("Untertitel")
        audit("Einstellungen Player", problems)
        screen.activity.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        waitText("Erscheinungsbild")
        settle()
        screen.onNode(hasText("Erscheinungsbild") and hasClickAction()).performClick()
        waitText("Intensität")
        audit("Erscheinungsbild", problems)
        assertTrue("Funde:\n" + problems.distinct().joinToString("\n"), problems.isEmpty())
    }

    /** Doppelte Schriftgroesse (Android 14 erlaubt 200 %): Bildaufnahmen zum Ansehen, ob etwas abgeschnitten wird oder ueberlappt. */
    @Test fun doppelteSchrift() {
        RuntimeEnvironment.setFontScale(2f)
        signIn()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/schrift-200-start.png")
        screen.onNode(hasContentDescription("Filme")).performClick()
        waitText(" Titel")
        settle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/schrift-200-filme.png")
        screen.onNode(hasText("Brightwater") and hasClickAction()).performClick()
        waitPlay()
        settle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/schrift-200-detail.png")
        screen.onNode(hasContentDescription("Start")).performClick()
        waitText("Weiterschauen")
        screen.onNode(hasContentDescription("Profil", substring = true)).performClick()
        waitText("Profil hinzufügen")
        screen.onNode(hasText("Einstellungen")).performClick()
        waitText("Erscheinungsbild")
        settle()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/schrift-200-einstellungen.png")
    }
}

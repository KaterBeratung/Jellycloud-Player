package dev.jellycloud.player

import android.view.View
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Seiten mit Eingabefeldern und offener Tastatur (Apple 147.21, Plan-Apple-B147 U5): die Seite endet ueber der Tastatur, das Feld mit der
 * Einfuegemarke bleibt im Bild und der Knopf der Seite laesst sich herrollen. Bis 1.2.101 reichten die Seiten der Einstellungen unter die Tastatur.
 * Robolectric zeigt keine Tastatur: ihre Hoehe kommt hier als Rand des Fensters, wie das System ihn meldet. Kleines Handy (360 x 640 dp).
 * Bilder tastatur-*.png (ohne Tastatur im Bild; ihr Platz ist der leere Streifen unten).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w360dp-h640dp-port-night-xhdpi")
class KeyboardSpaceTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() = useTestAccounts(temp.root)
    }).around(screen)

    private val mock = System.getProperty("jc.mock").orEmpty()

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())

    private fun model() = androidx.lifecycle.ViewModelProvider(screen.activity)[AppModel::class.java]
    private fun settle(ms: Long = 700) {
        screen.mainClock.advanceTimeBy(ms)
        screen.waitForIdle()
    }
    private fun SemanticsNode.bottom() = positionInRoot.y + size.height

    /** Die Tastatur als Rand des Fensters (0: zu). */
    private fun keyboard(height: Int) {
        screen.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height))
                .setVisible(WindowInsetsCompat.Type.ime(), height > 0).build()
            ViewCompat.dispatchApplyWindowInsets(screen.activity.findViewById<View>(android.R.id.content), insets)
        }
        settle()
    }

    @Test fun einstellungenEndenUeberDerTastatur() {
        screen.waitUntil(15_000) { model().phase.value != AppModel.Phase.LAUNCHING }
        screen.runOnUiThread { model().login(mock, "demo", "demo") }
        screen.waitUntil(20_000) { model().phase.value == AppModel.Phase.SIGNED_IN }
        screen.onAllNodes(hasContentDescription("Profil", substring = true) and hasClickAction())[0].performClick()
        screen.waitForText("Einstellungen")
        screen.onNode(hasText("Einstellungen") and hasClickAction()).performClick()
        screen.waitForText("Seerr")
        screen.onNode(hasText("Seerr") and hasClickAction()).performScrollTo().performClick()
        screen.waitForText("Mit Passwort verbinden")
        settle()

        val height = screen.onRoot().fetchSemanticsNode().size.height
        val field = hasText("Jellyfin-Passwort") and hasSetTextAction()
        val action = hasText("Mit Passwort verbinden") and hasClickAction()
        // Das Feld steht unten im Bild und bekommt den Fokus
        screen.onNode(field).performScrollTo().performClick()
        settle()
        assertTrue("das Feld hat den Fokus", screen.onNode(field).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true)
        val ime = (height * 0.45f).toInt()
        val edge = (height - ime).toFloat()
        assertTrue("ohne Tastatur liegt das Feld dort, wo sie gleich steht (${screen.onNode(field).fetchSemanticsNode().bottom()}, Tastatur ab $edge)",
            screen.onNode(field).fetchSemanticsNode().bottom() > edge)

        // Die Tastatur kommt: das Feld bleibt im Bild, ueber ihr
        keyboard(ime)
        val shown = screen.onNode(field).fetchSemanticsNode().bottom()
        assertTrue("das Feld mit der Einfuegemarke steht ueber der Tastatur ($shown, Tastatur ab $edge)", shown <= edge + 0.5f)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tastatur-feld.png")
        // Der Knopf der Seite laesst sich herrollen und steht dann ueber der Tastatur
        screen.onNode(action).performScrollTo()
        settle()
        val button = screen.onNode(action).fetchSemanticsNode().bottom()
        assertTrue("\"Mit Passwort verbinden\" steht ueber der Tastatur ($button, Tastatur ab $edge)", button <= edge + 0.5f)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/tastatur-knopf.png")

        // Die Tastatur geht: die Seite reicht wieder bis unten (vom Anfang der Seite zum Knopf gerollt, steht er am unteren Ende des Bildes)
        keyboard(0)
        screen.onNode(hasText("Interne Adresse") and hasSetTextAction()).performScrollTo()
        screen.onNode(action).performScrollTo()
        settle()
        val free = screen.onNode(action).fetchSemanticsNode().bottom()
        assertTrue("ohne Tastatur wieder die ganze Hoehe ($free, Tastatur stand ab $edge)", free > edge)
    }
}

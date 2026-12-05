package dev.jellycloud.player

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.app.AppModel
import org.junit.After
import org.junit.Assert.assertTrue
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
 * Startanimation (K16): beim Kaltstart liegt sie ueber der Oberflaeche (die Anmeldung ist bis zum Einblenden unsichtbar), nach 2,7 s ist sie fort und die
 * Anmeldung steht; ein Tippen ueberspringt sie. Bildaufnahmen: Umriss halb gezeichnet, Dreieck mit Blitz und Schriftzug.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h852dp-port-night-xxhdpi")
class StartAnimationTest {
    private val temp = TemporaryFolder()
    private val screen = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun before() {
            useTestAccounts(temp.root)
            AppModel.showStartAnimation = true
        }
    }).around(screen)

    @After fun aus() { AppModel.showStartAnimation = false }

    private fun loginVisible() = screen.onAllNodesWithText("Anmelden", substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun laeuftUndGibtDieOberflaecheFrei() {
        screen.mainClock.autoAdvance = false
        screen.mainClock.advanceTimeBy(650)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-animation-umriss.png")
        screen.mainClock.advanceTimeBy(800)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-animation-schriftzug.png")
        screen.mainClock.advanceTimeBy(3500)
        screen.mainClock.autoAdvance = true
        screen.waitUntil(10_000) { loginVisible() }
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/start-animation-ende.png")
    }

    @Test fun tippenUeberspringt() {
        screen.mainClock.autoAdvance = false
        screen.mainClock.advanceTimeBy(400)
        screen.onRoot().performTouchInput { click(center) }
        screen.mainClock.advanceTimeBy(600)
        screen.mainClock.autoAdvance = true
        screen.waitUntil(5_000) { loginVisible() }
        assertTrue(loginVisible())
    }
}

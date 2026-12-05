package dev.jellycloud.player

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Bildaufnahmen ohne Geraet (Roborazzi, Plan-Android-Kotlin.md A8) nach build/outputs/roborazzi. Groesse wie ein OnePlus 7 Pro (393 x 851 dp)
 * und ein kleines Handy (360 x 640 dp).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {
    @get:Rule val temp = org.junit.rules.TemporaryFolder()
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    @org.junit.Before fun accounts() = useTestAccounts(temp.root)

    private fun signIn(name: String) {
        screen.waitUntil(15000) { screen.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 3 }
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test @Config(sdk = [31], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
    fun anmelden() = signIn("anmelden")

    @Test @Config(sdk = [31], qualifiers = "de-rDE-w360dp-h640dp-port-night-xhdpi")
    fun anmeldenKlein() = signIn("anmelden-klein")
}

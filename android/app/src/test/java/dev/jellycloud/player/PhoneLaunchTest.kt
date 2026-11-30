package dev.jellycloud.player

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], qualifiers = "w393dp-h780dp-port")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneLaunchTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    @Test fun onePlusSizedLoginRespondsToNativeTextInput() {
        val submit = hasText("Anmelden") and hasClickAction()
        screen.waitUntil(15000) { screen.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 3 }
        screen.onNode(submit).assertIsNotEnabled()
        screen.onAllNodes(hasSetTextAction())[0].performTextInput("http://")
        screen.onAllNodes(hasSetTextAction())[1].performTextInput("Demo")
        screen.onNode(submit).assertIsEnabled().performClick()
        screen.waitUntil(15000) {
            screen.onAllNodesWithText("Ungültige Serveradresse.").fetchSemanticsNodes().isNotEmpty()
        }
        screen.onNode(submit).assertIsEnabled()
    }
}

package dev.jellycloud.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.StoredAccount
import dev.jellycloud.player.design.JellycloudTheme
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.ThemeName
import dev.jellycloud.player.ui.connect.QuickConnectAuthorizeScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Maske "Quick Connect" fuer ein anderes Geraet (Apple Build 116.2, Plan-Apple-B118 R5): ist die Tastatur zu (Zurueck, Geste), das Feld aber noch
 * gewaehlt, holt ein Tipp auf die Kacheln sie zurueck; die naechste Ziffer kommt ans Ende des Codes, nicht an die Stelle des Tipps im unsichtbaren Text.
 * Mit der sechsten Ziffer geht sie weg. Die Tastatur ist hier ein Zaehler (Robolectric zeigt keine). Bild: build/outputs/roborazzi/quickconnect-tastatur.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class QuickConnectKeyboardTest {
    @get:Rule val compose = createComposeRule()

    private val mock = System.getProperty("jc.mock").orEmpty()

    @Before fun needsServer() = assumeTrue("Testserver fehlt", mock.isNotEmpty())

    private class CountingKeyboard : SoftwareKeyboardController {
        var shown = 0
        var hidden = 0
        override fun show() { shown++ }
        override fun hide() { hidden++ }
    }

    private val field = hasContentDescription("Code des anderen Geräts") and hasSetTextAction()
    private fun node() = compose.onNode(field).fetchSemanticsNode().config
    private fun code() = node().getOrNull(SemanticsProperties.EditableText)?.text
    private fun focused() = node().getOrNull(SemanticsProperties.Focused) == true

    @Test fun tippAufDieKachelnHoltDieTastatur() {
        val client = runBlocking { JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "qc-keyboard-test") }
        val account = StoredAccount(client.baseUrl, "Mock Jellyfin", "0", "demo", "token", deviceId = "qc-keyboard-test")
        val keyboard = CountingKeyboard()
        compose.setContent {
            JellycloudTheme(ThemeName.MIDNIGHT, "#f5f5f7", motionReduced = true) {
                CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                    Box(Modifier.fillMaxSize().background(LocalTheme.current.bg), contentAlignment = Alignment.Center) {
                        QuickConnectAuthorizeScreen(account, client, refused = { null }, onClose = {})
                    }
                }
            }
        }
        // Bereit: das Feld hat gleich den Fokus
        compose.waitUntil(10_000) { compose.onAllNodes(field).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) { focused() }
        compose.onNode(field).performTextInput("12")
        compose.waitUntil(5_000) { code() == "12" }

        // Die Tastatur ist zu, das Feld behaelt den Fokus: ein Tipp auf den linken Rand der ersten Kachel holt sie zurueck
        val before = keyboard.shown
        compose.onNodeWithTag("quickConnectDigits").performTouchInput { click(Offset(2f, centerY)) }
        compose.waitForIdle()
        assertTrue("Tastatur wieder angefordert (${keyboard.shown} nach $before)", keyboard.shown > before)
        assertTrue("das Feld behaelt den Fokus", focused())
        assertEquals("Einfuegemarke am Ende", androidx.compose.ui.text.TextRange(2), node().getOrNull(SemanticsProperties.TextSelectionRange))

        // Die naechste Ziffer kommt ans Ende, nicht an den Anfang (dort lag der Tipp)
        compose.onNode(field).performTextInput("3")
        compose.waitUntil(5_000) { code() != "12" }
        assertEquals("123", code())
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/quickconnect-tastatur.png")

        // Mit der sechsten Ziffer geht die Tastatur weg, das Feld bleibt gewaehlt (eine angeschlossene Tastatur bestaetigt und korrigiert weiter)
        assertEquals("solange Ziffern fehlen, bleibt sie", 0, keyboard.hidden)
        compose.onNode(field).performTextInput("456")
        compose.waitUntil(5_000) { code() == "123456" }
        assertTrue("Tastatur nach der sechsten Ziffer geschlossen", keyboard.hidden > 0)
        assertTrue("das Feld behaelt den Fokus", focused())
    }
}

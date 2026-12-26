package dev.jellycloud.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.JcLayout
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.SecondaryButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Knopf auf dem Fernseher (`TvSurface`), der gesperrt wird, waehrend der Fokus auf ihm liegt: solange er arbeitet (`busy`) und wenn danach nichts mehr zu
 * tun ist, behaelt er den Fokus ohne Wirkung; erst wer weitergeht, kommt nicht mehr zurueck. Bis 1.2.127 stand der Fokus dann nirgends.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-night-xhdpi")
class TvButtonTest {
    @get:Rule val screen = createComposeRule()

    private fun press(text: String, key: Key) {
        screen.onNodeWithText(text).performKeyInput { pressKey(key) }
        screen.waitForIdle()
    }

    @Test fun gesperrterKnopfBehaeltDenFokus() {
        var enabled by mutableStateOf(true)
        var busy by mutableStateOf(false)
        var presses = 0
        screen.setContent {
            CompositionLocalProvider(LocalLayout provides JcLayout(isTablet = false, isTV = true, width = 960.dp, height = 540.dp)) {
                Row {
                    SecondaryButton("Speichern", { presses++ }, enabled = enabled, busy = busy)
                    SecondaryButton("Daneben", {})
                }
            }
        }
        val save = screen.onNodeWithText("Speichern")
        save.performSemanticsAction(SemanticsActions.RequestFocus)
        press("Speichern", Key.DirectionCenter)
        assertEquals("ein Druck wirkt", 1, presses)

        screen.runOnIdle { enabled = false; busy = true }
        save.assertIsFocused().assertIsEnabled()
        press("Speichern", Key.DirectionCenter)
        assertEquals("waehrend er arbeitet ohne Wirkung", 1, presses)

        screen.runOnIdle { busy = false }
        save.assertIsFocused().assertIsNotEnabled()
        press("Speichern", Key.DirectionCenter)
        assertEquals("gesperrt ohne Wirkung", 1, presses)

        press("Speichern", Key.DirectionRight)
        screen.onNodeWithText("Daneben").assertIsFocused()
        press("Daneben", Key.DirectionLeft)
        screen.onNodeWithText("Daneben").assertIsFocused()
    }

    /** Zeilen einer Auswahl (Staffel, Sortieren, Filter): TalkBack nennt die gewaehlte "ausgewaehlt" (bis 1.2.128 war der Haken nur gezeichnet). */
    @Test fun gewaehlteZeileEinesMenues() {
        screen.setContent {
            CompositionLocalProvider(LocalLayout provides JcLayout(isTablet = false, isTV = true, width = 960.dp, height = 540.dp)) {
                Column {
                    AppMenuItem("Staffel 1", {})
                    AppMenuItem("Staffel 2", {}, checked = true)
                }
            }
        }
        screen.onNodeWithText("Staffel 2").assertIsSelected()
        assertNull("die uebrigen Zeilen sind keine Schalter", screen.onNodeWithText("Staffel 1").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
    }
}

package dev.jellycloud.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import dev.jellycloud.player.design.CapsuleField
import dev.jellycloud.player.design.SearchField
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Einfuegemarke der Eingabefelder (`CapsuleField`, `SearchField`): sie beginnt hinter dem Text, auch wenn die App ihn setzt. Bis 1.2.127 stand sie davor:
 * mit der Fernbedienung, ueber "Weiter" und nach dem Drehen tat Loeschen nichts, und Getipptes landete vor dem Text. Wohin der Nutzer sie setzt, bleibt
 * sie; gemeldet wird nur ein anderer Text.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-port-xxhdpi")
class FieldCaretTest {
    @get:Rule val screen = createComposeRule()

    private var text by mutableStateOf("Seerr")
    private val told = mutableListOf<String>()
    private fun change(next: String) { told += next; text = next }

    private val field get() = screen.onNode(hasSetTextAction())
    /** Der Text im Feld und die Marke darin. */
    private fun shown(): Pair<String, TextRange> {
        screen.waitForIdle()
        return field.fetchSemanticsNode().config.let { it[SemanticsProperties.EditableText].text to it[SemanticsProperties.TextSelectionRange] }
    }

    private fun edit() {
        field.performSemanticsAction(SemanticsActions.RequestFocus)
        assertEquals("Seerr" to TextRange(5), shown())
        field.performKeyInput { pressKey(Key.Backspace) }
        assertEquals("Loeschen wirkt gleich", "Seer" to TextRange(4), shown())
        screen.runOnIdle { text = "Jellyfin" }
        assertEquals("von der App gesetzt", "Jellyfin" to TextRange(8), shown())

        told.clear()
        field.performTextInputSelection(TextRange(5))
        assertEquals("vom Nutzer versetzt", "Jellyfin" to TextRange(5), shown())
        assertEquals("eine andere Stelle ist kein anderer Text", emptyList<String>(), told)
        field.performTextInput("-")
        assertEquals("Jelly-fin" to TextRange(6), shown())
        assertEquals(listOf("Jelly-fin"), told)
    }

    @Test fun formularfeld() {
        screen.setContent { CapsuleField(text, ::change, "Adresse") }
        edit()
    }

    @Test fun suchfeld() {
        screen.setContent { SearchField(text, ::change, "Suche") }
        edit()
    }
}

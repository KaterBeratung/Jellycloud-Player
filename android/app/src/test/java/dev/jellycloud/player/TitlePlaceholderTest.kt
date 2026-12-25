package dev.jellycloud.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.design.TitlePlaceholder
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Kachel ohne Bild: der Name bricht nur zwischen Woertern um ("Cartographer" + "s" stand sonst da), bei jeder Breite einer Kachel. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w360dp-h640dp-port-night-xhdpi")
class TitlePlaceholderTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bricht_nur_zwischen_woertern_um() {
        val titles = listOf("Midnight Cartographers", "Operation Daybreak", "The Winter Archive", "Wintersignale")
        var width by mutableIntStateOf(WIDTHS.first)
        compose.setContent {
            Box { for (title in titles) TitlePlaceholder(title, Modifier.size(width.dp, (width * 1.5f).dp)) }
        }
        val broken = mutableListOf<String>()
        for (w in WIDTHS) {
            width = w
            compose.waitForIdle()
            for (title in titles) {
                val results = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(title).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
                val layout = results.single()
                for (line in 0 until layout.lineCount - 1) if (title[layout.getLineEnd(line) - 1] != ' ') broken += "$title bei $w dp"
            }
        }
        assertTrue("Mitten im Wort umgebrochen: $broken", broken.isEmpty())
    }

    private companion object {
        /** Kacheln auf dem Handy: drei Spalten bei 360 dp bis zur grossen Karte. */
        val WIDTHS = 96..170
    }
}

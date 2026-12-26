package dev.jellycloud.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.JellycloudTheme
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.RowTitle
import dev.jellycloud.player.design.Segmented
import dev.jellycloud.player.design.ThemeName
import dev.jellycloud.player.ui.shell.HeaderTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Beschriftungen, die auf einem schmalen Handy nicht in voller Groesse passen, werden kleiner, statt nach wenigen Buchstaben abzubrechen: die vier Arten
 * unter "Problem melden" und der Titel einer Kopfzeile neben ihren Knoepfen. Bild: build/outputs/roborazzi/schmale-beschriftungen.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w360dp-h640dp-port-night-xxhdpi")
class FittingTextTest {
    @get:Rule val compose = createComposeRule()

    private fun layout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.single()
    }

    @Test fun ganzZuLesenStattAbgeschnitten() {
        val kinds = listOf("Video", "Ton", "Untertitel", "Sonstiges")
        lateinit var measurer: TextMeasurer
        lateinit var density: Density
        compose.setContent {
            JellycloudTheme(ThemeName.MIDNIGHT, "#f5f5f7", motionReduced = true) {
                measurer = rememberTextMeasurer()
                density = LocalDensity.current
                Column(Modifier.background(LocalTheme.current.bg).width(280.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { // 320 dp breit, 20 dp Rand
                    Segmented(kinds.map { it to it }, "Video", {})
                    Box(Modifier.width(110.dp)) { HeaderTitle("Entdecken", JcType.largeTitle) }
                    HeaderTitle("Filme", JcType.largeTitle)
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/schmale-beschriftungen.png")
        for (text in kinds + "Entdecken" + "Filme") {
            val l = layout(text)
            assertEquals("$text: eine Zeile", 1, l.lineCount)
            assertFalse("$text: ganz zu lesen", l.hasVisualOverflow || l.isLineEllipsized(0))
        }
        val full = { text: String -> measurer.measure(text, JcType.largeTitle, softWrap = false, maxLines = 1).size.width }
        assertTrue("\"Entdecken\" passt nicht in voller Groesse, sonst prueft der Test nichts", full("Entdecken") > with(density) { 110.dp.toPx() })
        assertEquals("mit Platz in voller Groesse", full("Filme").toFloat(), layout("Filme").size.width.toFloat(), 1f)
    }

    /** Ein langer Name einer Kollektion ueber ihrer Reihe: er bricht um und bleibt ganz zu lesen, der Pfeil steht daneben; andere Reihentitel bleiben eine Zeile. */
    @Test fun langerNameEinerKollektion() {
        val name = "Die gesammelten Abenteuer der Iron Meridian"
        compose.setContent {
            JellycloudTheme(ThemeName.MIDNIGHT, "#f5f5f7", motionReduced = true) {
                Column(Modifier.background(LocalTheme.current.bg).width(320.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    RowTitle(name, showsChevron = true, maxLines = 2, onClick = {})
                    RowTitle("$name.")
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/titel-kollektion-langer-name.png")
        layout(name).let {
            assertEquals(2, it.lineCount)
            assertFalse("ganz zu lesen", it.hasVisualOverflow || it.isLineEllipsized(1))
        }
        assertEquals(1, layout("$name.").lineCount)
    }
}

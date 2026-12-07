package dev.jellycloud.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.JellycloudTheme
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.ThemeName
import dev.jellycloud.player.ui.settings.InfoRow
import dev.jellycloud.player.ui.settings.SettingsGroup
import dev.jellycloud.player.ui.settings.SettingsRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Lange Adressen (Apple 115.9): einzeilig gekuerzt in der Mitte, Anfang und Port bleiben lesbar; Profilmenue, Zeilen der Einstellungen, "Verbunden
 * über". Kurze Adressen bleiben ganz. Vorgelesen wird immer die ganze Adresse. Bild: build/outputs/roborazzi/adresse-mitte.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h900dp-port-night-xxhdpi")
class AddressTextTest {
    @get:Rule val compose = createComposeRule()

    private val long = "https://jellyfin-wohnzimmer.zuhause.sehr-lange-domain.example.org:8920/jellyfin"
    private val short = "http://192.0.2.10:8096"

    /**
     * Layout genau dieses Texts. Im ungemischten Baum: der Knoten einer anklickbaren Zeile fasst Titel und Kurzbeschreibung zusammen und liefert das
     * Layout des Titels ("demo"), nicht das der Adresse.
     */
    private fun layout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.single().also { assertEquals("gemessen wird der Text selbst", text, it.layoutInput.text.text) }
    }

    @Test fun langeAdresseKuerztInDerMitte() {
        compose.setContent {
            JellycloudTheme(ThemeName.MIDNIGHT, "#f5f5f7", motionReduced = true) {
                Column(Modifier.background(LocalTheme.current.bg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SettingsGroup {
                        SettingsRow("demo", subtitle = "Mock Jellyfin · $long · aktiv", subtitleMiddle = true, onClick = {})
                        InfoRow("Verbunden über", long.removePrefix("https://"), middle = true)
                        InfoRow("Adresse", short, middle = true)
                    }
                    // Eintrag des Profilmenues (so breit wie das Menue hoechstens wird)
                    Column(Modifier.width(360.dp).background(LocalTheme.current.surface)) {
                        AppMenuItem("demo", {}, detail = "Aktiv · $long", checked = true, detailMiddle = true)
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/adresse-mitte.png")
        // Gekuerzt heisst: eine Zeile, und der ganze Text waere breiter als die Zeile. Ob die Zeile als "ellipsized" gilt, sagt das Layout bei der
        // Kuerzung in der Mitte nicht verlaesslich (bei einer Adresse ohne Leerzeichen nicht, obwohl "…" im Bild steht; erster Lauf am 7.12.2026)
        for (text in listOf("Mock Jellyfin · $long · aktiv", long.removePrefix("https://"), "Aktiv · $long")) {
            val l = layout(text)
            val full = l.multiParagraph.intrinsics.maxIntrinsicWidth
            assertEquals("$text: eine Zeile", 1, l.lineCount)
            assertTrue("$text: gekuerzt ($full > ${l.size.width})", full > l.size.width)
        }
        val s = layout(short)
        assertEquals(1, s.lineCount)
        assertTrue("kurze Adresse ganz", s.multiParagraph.intrinsics.maxIntrinsicWidth <= s.size.width && !s.isLineEllipsized(0))
    }
}

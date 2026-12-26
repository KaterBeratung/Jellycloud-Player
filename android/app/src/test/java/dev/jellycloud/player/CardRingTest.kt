package dev.jellycloud.player

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Rankings
import dev.jellycloud.player.core.UserData
import dev.jellycloud.player.design.JellycloudTheme
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.ThemeName
import dev.jellycloud.player.design.ThumbCard
import dev.jellycloud.player.ui.home.TopTenCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Ecke der Karten (Apple 119.22, Plan-Apple-B132 S4), ohne Server: ein angefangener Film zeigt auf dem Plakat und in den Top 10 seinen Fortschritt
 * als Ring, die breite Karte behaelt den Balken; beide nennen "NN Prozent gesehen". Gesehen schlaegt den Ring, Serien und Folgen bekommen keinen.
 * Bild karten-ring.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-rDE-w393dp-h851dp-port-night-xxhdpi")
class CardRingTest {
    @get:Rule val compose = createComposeRule()

    private val started = BaseItem(id = "m1", name = "Aurora Protocol", type = "Movie", productionYear = 2024, width = 3840, height = 2160,
        userData = UserData(playedPercentage = 37.4))

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { JellycloudTheme(ThemeName.MIDNIGHT, "#f5f5f7", motionReduced = true) { content() } }
        compose.waitForIdle()
    }
    /** Beschreibungen der Zeichen auf dem Bild (ungemischt: Ring, Balken, Haken, Zahl einzeln), ohne die Tags der Aufloesung. */
    private fun spoken(): List<String> = compose.onAllNodes(hasContentDescription("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.filterNot { it == "4K" || it == "HD" }
    private fun texts(): List<String> = compose.onAllNodes(androidx.compose.ui.test.hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    @Test fun plakatMitRingOhneBalkenUndNurDieAufloesung() {
        show { PosterCard(started, onClick = {}) }
        assertEquals("genau ein Ring, kein Balken, kein Haken", listOf("37 Prozent gesehen"), spoken())
        assertEquals("die Karte nennt den Fortschritt", 1, compose.onAllNodes(hasContentDescription("37 Prozent gesehen", substring = true)).fetchSemanticsNodes().size)
        assertTrue("Tag nur die Aufloesung: ${texts()}", "4K" in texts() && texts().none { it.contains("Dolby") || it == "Atmos" })
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/karten-ring.png")
    }

    @Test fun breiteKarteBehaeltDenBalken() {
        show { ThumbCard(started, onClick = {}) }
        // ThumbCard zeigt keinen Ring (PlayedMark ohne ring): die eine Beschreibung ist der Balken
        assertEquals(listOf("37 Prozent gesehen"), spoken())
    }

    /** Gesehen und noch einmal angefangen: Haken und Balken stehen da, gesagt wird es einmal, wie in der Windows-App. */
    @Test fun breiteKarteGesehenUndAngefangen() {
        show { ThumbCard(started.copy(userData = UserData(playedPercentage = 37.4, played = true)), onClick = {}) }
        assertEquals(listOf("Gesehen"), spoken())
    }

    @Test fun gesehenSchlaegtDenRingSerienUndFolgenOhne() {
        show {
            Column {
                PosterCard(started.copy(id = "m2", name = "Gesehen", userData = UserData(playedPercentage = 37.4, played = true)), onClick = {})
                PosterCard(BaseItem(id = "s1", name = "Nordlicht", type = "Series", userData = UserData(playedPercentage = 30.0, unplayedItemCount = 4)), onClick = {})
                PosterCard(BaseItem(id = "e1", name = "Ankunft", type = "Episode", seriesName = "Nordlicht", userData = UserData(playedPercentage = 45.0)), onClick = {})
            }
        }
        assertEquals(listOf("Gesehen", "4 ungesehen"), spoken())
    }

    @Test fun topZehnNenntDieEckeInDerBeschriftung() {
        show {
            Column {
                TopTenCard(2, started, Rankings.aura(0x7c5cff), onClick = {})
                TopTenCard(3, started.copy(id = "m2", userData = UserData(playedPercentage = 37.4, played = true)), Rankings.aura(0x7c5cff), onClick = {})
                TopTenCard(4, BaseItem(id = "s1", name = "Nordlicht", type = "Series", userData = UserData(unplayedItemCount = 4)), Rankings.aura(0x7c5cff), onClick = {})
                TopTenCard(5, BaseItem(id = "s2", name = "Hafen", type = "Series"), Rankings.aura(0x7c5cff), onClick = {})
            }
        }
        val labels = compose.onAllNodes(hasContentDescription("Platz", substring = true)).fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
        // Die Karte spricht als ein Ganzes (clearAndSetSemantics): Ring, Haken und Zahl stehen nur in ihrer Beschriftung (bis 1.2.128 nur der Ring)
        val ends = listOf("Platz 2: Aurora Protocol" to ", 37 Prozent gesehen", "Platz 3: Aurora Protocol" to ", Gesehen", "Platz 4: Nordlicht" to ", 4 ungesehen")
        assertEquals("$labels", 4, labels.size)
        ends.forEachIndexed { i, (start, end) -> assertTrue("'${labels[i]}' von '$start' bis '$end'", labels[i].startsWith(start) && labels[i].endsWith(end)) }
        assertEquals("ohne Ecke nichts dazu", "Platz 5: Hafen", labels[3])
    }

    @Test @Config(qualifiers = "en-rUS-w393dp-h851dp-port-night-xxhdpi")
    fun englisch() {
        show { PosterCard(started.copy(userData = UserData(playedPercentage = 0.3)), onClick = {}) }
        assertEquals(listOf("1 percent watched"), spoken())
    }
}

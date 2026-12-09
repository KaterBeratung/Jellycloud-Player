package dev.jellycloud.player

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.design.JcLayout
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.gridRise
import dev.jellycloud.player.design.rememberGridRise
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Auftritt eines Plakatrasters (Plan-Apple-B118 R6, Apple 117.4–117.4c): zeilenweise von oben nach unten; nach dem Rollen tritt nichts mehr auf, auch
 * nicht beim Zurueckrollen (das Raster baut die Karten dann neu auf); ein neuer Bestand tritt wieder auf. Gemessen an der Helligkeit weisser (zweiter
 * Bestand: roter) Karten auf schwarzem Grund (die wartende Karte ist unsichtbar).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-port-mdpi")
class GridRiseTest {
    @get:Rule val rule = createComposeRule()

    private val rowHeight = 150 // dp = px (mdpi)

    /**
     * Bild des Rasters (Roborazzi zeichnet auch bei angehaltener Uhr, `captureToImage` wartete auf ein Bild der Uhr) und darin die Helligkeit (0–1) der
     * Karte in Spalte 0 der sichtbaren Zeile (Mitte der Karte).
     */
    private fun frame(name: String, channel: (Int) -> Int = { c -> (android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c)) / 3 }): (Int) -> Float {
        val file = File("build/outputs/roborazzi/raster-$name.png")
        rule.onRoot().captureRoboImage(file.path)
        val image = BitmapFactory.decodeFile(file.path)
        return { row -> channel(image.getPixel(60, row * rowHeight + rowHeight / 2)) / 255f }
    }

    /** Ein Bild weiter (zwei Takte: Aufbau, dann Lage), mit angehaltener Uhr. */
    private fun nextFrame() {
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
    }

    @Test fun zeilenweiseUndNichtWiederBeimZurueckrollen() {
        val state = LazyGridState()
        var dataset by mutableStateOf("a")
        lateinit var scope: CoroutineScope
        rule.mainClock.autoAdvance = false
        rule.setContent {
            scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalLayout provides JcLayout(isTablet = false, isTV = false, width = 393.dp, height = 851.dp)) {
                val cells = JcLayout.Grid(3, 100.dp)
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    key(dataset) {
                        // Erster Bestand weiss, zweiter rot: ein Bild des alten ist vom neuen zu unterscheiden
                        val color = if (dataset == "a") Color.White else Color.Red
                        val rise = rememberGridRise(state, cells, dataset, 300) { null }
                        LazyVerticalGrid(GridCells.Fixed(3), state = state, modifier = Modifier.fillMaxSize().testTag("grid")) {
                            items(300, key = { "$dataset-$it" }) { i -> Box(Modifier.gridRise(rise, i).height(rowHeight.dp).fillMaxWidth().background(color)) }
                        }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(120)
        // Nach 0,12 s: die erste Zeile steigt schon auf, die vierte (0,15 s spaeter) wartet noch unsichtbar; Karten einer Zeile gleich weit
        val mid = frame("mitten")
        assertTrue("erste Zeile sichtbar (${mid(0)}), vierte noch nicht (${mid(3)})", mid(0) > 0.1f && mid(3) < 0.02f)
        rule.mainClock.advanceTimeBy(2_000)
        val done = frame("steht")
        assertTrue("danach alle Zeilen des ersten Bildes (${(0..5).map { done(it) }})", (0..4).all { done(it) > 0.95f })

        // Gerollt (Finger): die Karten oben fallen aus dem Bild und werden beim Zurueckrollen neu aufgebaut; sie stehen sofort da
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("grid").performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertTrue("gerollt", state.firstVisibleItemIndex > 6)
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { scope.launch { state.scrollToItem(0) } }
        nextFrame()
        assertEquals("oben, mit den neu aufgebauten Karten", "a-0", state.layoutInfo.visibleItemsInfo.firstOrNull()?.key)
        val back = frame("zurueck")
        assertTrue("zurueckgerollt: die oberen Zeilen stehen sofort da (${(0..2).map { back(it) }})", (0..2).all { back(it) > 0.95f })

        // Ein neuer Bestand ist ein neues Raster: er tritt wieder auf
        // Bei angehaltener Uhr meldet erst sendApplyNotifications die Aenderung an die Oberflaeche
        rule.runOnIdle {
            dataset = "b"
            Snapshot.sendApplyNotifications()
        }
        nextFrame()
        assertEquals("neuer Bestand steht im Raster", "b-0", state.layoutInfo.visibleItemsInfo.firstOrNull()?.key)
        val red = { c: Int -> android.graphics.Color.red(c) }
        val fresh = frame("neu", red)
        assertTrue("neuer Bestand: die erste Zeile beginnt unsichtbar (${fresh(0)})", fresh(0) < 0.5f)
        rule.mainClock.advanceTimeBy(2_000)
        val after = frame("neu-steht", red)
        assertTrue("und steht danach (${after(0)})", after(0) > 0.95f)
    }
}

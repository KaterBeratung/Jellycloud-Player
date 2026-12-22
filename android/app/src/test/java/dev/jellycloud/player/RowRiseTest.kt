package dev.jellycloud.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.jellycloud.player.design.JcLayout
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.rememberRowRise
import dev.jellycloud.player.design.rowRise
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
 * Auftritt der Karten einer waagerechten Reihe (Apple 147.1): auf einem breiten Tablet tritt jede Karte im Bild auf, auch die neunte (bis 1.2.97
 * stand sie sofort da, waehrend die vorderen einblendeten); nach dem Rollen tritt nichts mehr auf, auch nicht beim Zurueckrollen (die Reihe baut die
 * Karten dann neu auf); ein neuer Bestand tritt wieder auf; eine Reihe, die weiter hinten steht, beginnt mit ihrer ersten Karte im Bild; eine Reihe,
 * die erst durch das Rollen ihrer Seite ins Bild kam, steht sofort da. Gemessen an der Helligkeit weisser (zweiter Bestand: roter) Karten auf
 * schwarzem Grund (die wartende Karte ist unsichtbar).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1400dp-h900dp-land-mdpi")
class RowRiseTest {
    @get:Rule val rule = createComposeRule()

    // dp = px (mdpi); Masse eines Tablets: Karte 150, Abstand 12, Rand 28. 1400 breit: neun Karten im Bild, die neunte angeschnitten
    private val card = 150
    private val gap = 12
    private val pad = 28
    private val tablet = JcLayout(isTablet = true, isTV = false, width = 1400.dp, height = 900.dp)
    private val gray = { c: Int -> (android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c)) / 3 }
    private val red = { c: Int -> android.graphics.Color.red(c) }

    /** Bild der Reihe (Roborazzi zeichnet auch bei angehaltener Uhr). */
    private fun frame(name: String): Bitmap {
        val file = File("build/outputs/roborazzi/reihe-$name.png")
        rule.onRoot().captureRoboImage(file.path)
        return BitmapFactory.decodeFile(file.path)
    }

    /** Helligkeit (0–1) der Karte an der Stelle `slot`, solange die Reihe vorn steht (30 px hinter ihrer linken Kante). */
    private fun Bitmap.slot(slot: Int, channel: (Int) -> Int = gray): Float = channel(getPixel(pad + slot * (card + gap) + 30, 150)) / 255f

    /** Anteil heller Bildpunkte auf der Linie durch die Karten: stehen alle, sind es die Karten ohne ihre Abstaende (rund 0,93). */
    private fun Bitmap.lit(): Float = (0 until width).count { gray(getPixel(it, 150)) > 242 } / width.toFloat()

    private fun nextFrame() {
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
    }

    @Test fun alleKartenImBildUndNichtWiederBeimZurueckrollen() {
        val state = LazyListState()
        var dataset by mutableStateOf("a")
        lateinit var scope: CoroutineScope
        rule.mainClock.autoAdvance = false
        rule.setContent {
            scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalLayout provides tablet) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    val color = if (dataset == "a") Color.White else Color.Red
                    val rise = rememberRowRise(state, dataset)
                    LazyRow(Modifier.testTag("row"), state = state, contentPadding = PaddingValues(horizontal = pad.dp), horizontalArrangement = Arrangement.spacedBy(gap.dp)) {
                        items(40, key = { "$dataset-$it" }) { i -> Box(Modifier.rowRise(rise, i).width(card.dp).height(300.dp).background(color)) }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        // Gleich zu Beginn ist noch keine Karte zu sehen, auch nicht die neunte
        val start = frame("anfang")
        assertTrue("zu Beginn ist keine Karte zu sehen, auch die neunte nicht (${(0..8).map { start.slot(it) }})", (0..8).all { start.slot(it) < 0.2f })
        // Mitten im Auftritt: von links nach rechts, die neunte wartet noch
        rule.mainClock.advanceTimeBy(200)
        val mid = frame("mitten")
        assertTrue("die erste Karte ist weiter (${mid.slot(0)}) als die fuenfte (${mid.slot(4)}), die neunte wartet noch (${mid.slot(8)})",
            mid.slot(0) > mid.slot(4) && mid.slot(4) > mid.slot(8) && mid.slot(0) > 0.1f && mid.slot(8) < 0.05f)
        rule.mainClock.advanceTimeBy(2_000)
        val done = frame("steht")
        assertTrue("danach stehen alle (${(0..8).map { done.slot(it) }})", (0..8).all { done.slot(it) > 0.95f })

        // Gerollt (Finger): was hereinkommt, steht sofort da
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("row").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertTrue("gerollt (${state.firstVisibleItemIndex})", state.firstVisibleItemIndex > 3)
        rule.mainClock.autoAdvance = false
        val rolled = frame("gerollt")
        assertTrue("was das Rollen hereinholt, steht sofort da (${rolled.lit()})", rolled.lit() > 0.88f)
        // Zurueck an den Anfang: die vorderen Karten werden neu aufgebaut und stehen sofort da
        rule.runOnIdle { scope.launch { state.scrollToItem(0) } }
        nextFrame()
        assertEquals("vorn, mit den neu aufgebauten Karten", "a-0", state.layoutInfo.visibleItemsInfo.firstOrNull()?.key)
        val back = frame("zurueck")
        assertTrue("zurueckgerollt: die vorderen Karten stehen sofort da (${(0..8).map { back.slot(it) }})", (0..8).all { back.slot(it) > 0.95f })

        // Ein neuer Bestand tritt wieder auf
        // Bei angehaltener Uhr meldet erst sendApplyNotifications die Aenderung an die Oberflaeche
        rule.runOnIdle {
            dataset = "b"
            Snapshot.sendApplyNotifications()
        }
        nextFrame()
        assertEquals("neuer Bestand steht in der Reihe", "b-0", state.layoutInfo.visibleItemsInfo.firstOrNull()?.key)
        val fresh = frame("neu")
        assertTrue("neuer Bestand: die Karten beginnen unsichtbar (${fresh.slot(0, red)}, ${fresh.slot(8, red)})", fresh.slot(0, red) < 0.5f && fresh.slot(8, red) < 0.2f)
        rule.mainClock.advanceTimeBy(2_000)
        val after = frame("neu-steht")
        assertTrue("und stehen danach (${after.slot(0, red)}, ${after.slot(8, red)})", after.slot(0, red) > 0.95f && after.slot(8, red) > 0.95f)
    }

    /** Eine Reihe, die weiter hinten steht (gemerkter Stand), wartet nicht auf die Karten davor: die erste im Bild beginnt sofort. */
    @Test fun gemerkterStandBeginntMitDerErstenKarteImBild() {
        val state = LazyListState(firstVisibleItemIndex = 20)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalLayout provides tablet) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    val rise = rememberRowRise(state, "a")
                    LazyRow(state = state, contentPadding = PaddingValues(horizontal = pad.dp), horizontalArrangement = Arrangement.spacedBy(gap.dp)) {
                        items(40, key = { it }) { i -> Box(Modifier.rowRise(rise, i).width(card.dp).height(300.dp).background(Color.White)) }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(200)
        val mid = frame("gemerkt")
        val first = (0 until 300).maxOf { gray(mid.getPixel(it, 150)) } / 255f
        assertTrue("nach 0,2 s ist die erste Karte im Bild schon zu sehen ($first), nicht erst nach zwanzig Schritten", first > 0.1f)
    }

    /** Die Reihe kam erst durch das Rollen ihrer Seite ins Bild: ihre Karten stehen sofort da. */
    @Test fun reiheDieHereinrolltStehtSofortDa() {
        val state = LazyListState()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalLayout provides tablet) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    val rise = rememberRowRise(state, "a", open = false)
                    LazyRow(state = state, contentPadding = PaddingValues(horizontal = pad.dp), horizontalArrangement = Arrangement.spacedBy(gap.dp)) {
                        items(40, key = { it }) { i -> Box(Modifier.rowRise(rise, i).width(card.dp).height(300.dp).background(Color.White)) }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        val start = frame("hereingerollt")
        assertTrue("alle Karten stehen im ersten Bild (${(0..8).map { start.slot(it) }})", (0..8).all { start.slot(it) > 0.95f })
    }
}

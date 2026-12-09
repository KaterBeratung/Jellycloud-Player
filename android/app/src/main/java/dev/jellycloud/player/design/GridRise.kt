package dev.jellycloud.player.design

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/**
 * Schranke des Auftritts (Apple `RiseGate`): offen, bis das Raster zum ersten Mal rollt, danach zu. Kein beobachteter Zustand: Karten lesen sie, wenn
 * sie entstehen, und nichts zeichnet ihretwegen neu.
 */
class RiseGate {
    var open = true
}

/**
 * Auftritt eines Plakatrasters (Apple 117.4–117.4c, `PosterGrid`): ein Baustein fuer jedes Raster (Mediathek, Suche, Anfragen), kein Raster staffelt
 * seine Karten selbst (`Modifier.gridRise`). Bis 1.2.80 stieg jede Karte einzeln auf (von links nach rechts, nur die ersten drei Zeilen), Karten, die
 * beim Rollen hereinkamen, stiegen noch auf, und die oberen Zeilen jedes Mal wieder, wenn man zurueckrollte.
 * - Zeilenweise von oben nach unten: die Karten einer Zeile zusammen, je Zeile 0,05 s spaeter (`RiseRule.gridRow`).
 * - Nur die Zeilen, die auf den Bildschirm passen (`RiseRule.gridRows`); was tiefer liegt, steht beim Hereinrollen sofort da.
 * - Sobald das Raster rollt (Finger, Schwung, Fokus der Fernbedienung), tritt nichts mehr auf (`RiseGate`): das Raster baut Karten, die aus dem Bild
 *   gerollt waren, beim Zurueckrollen neu auf. Ein neuer Bestand (`key`) ist ein neues Raster und tritt wieder auf; der Sprung an den Anfang dafuer ist
 *   kein Rollen.
 * - Kommt eine Zeile ins Bild, laedt es die Plakate der naechsten drei Zeilen vorab (`RiseRule.preload`), in der Groesse der Karte: beim Rollen steht
 *   eine Zeile mit ihren Bildern da, statt erst mit Platzhaltern.
 */
@Stable
class GridRise internal constructor(val columns: Int, internal val rows: Int, internal val gate: RiseGate, internal val preload: (Int) -> Unit)

/**
 * Auftritt des Rasters `state` mit den Spalten und der Zellbreite `grid`. `key`: der Bestand (ein anderer tritt neu auf); `count` und `poster`: Zahl
 * der Karten und Adresse des Plakats der Karte an einer Stelle (fuer das Vorabladen; dieselbe Adresse, die die Karte laedt).
 */
@Composable
fun rememberGridRise(state: LazyGridState, grid: JcLayout.Grid, key: Any?, count: Int, poster: (Int) -> String?): GridRise {
    val layout = LocalLayout.current
    val density = LocalDensity.current
    val context = LocalContext.current
    val gate = remember(key) { RiseGate() }
    LaunchedEffect(state, gate) {
        snapshotFlow { state.isScrollInProgress }.first { it }
        gate.open = false
    }
    // Eine Zeile: Plakat (2:3), Abstand zum Text, zwei Zeilen Text, Abstand zur naechsten Zeile (mit der Schriftgroesse des Systems)
    val rows = with(density) {
        val text = JcType.cardTitle.lineHeight.toPx() + JcType.cardDetail.lineHeight.toPx() + 2.dp.toPx()
        RiseRule.gridRows(grid.cell.toPx() * 1.5f + 8.dp.toPx() + text + 18.dp.toPx(), layout.height.toPx())
    }
    val width = with(density) { grid.cell.toPx().roundToInt() }
    val currentCount by rememberUpdatedState(count)
    val currentPoster by rememberUpdatedState(poster)
    return remember(grid.columns, rows, width, gate, context) {
        GridRise(grid.columns, rows, gate) { index ->
            val loader = SingletonImageLoader.get(context)
            for (i in RiseRule.preload(index, grid.columns, currentCount)) {
                val url = currentPoster(i) ?: continue
                if (loader.memoryCache?.get(MemoryCache.Key(url)) != null) continue
                loader.enqueue(ImageRequest.Builder(context).data(url).size(width, (width * 1.5f).roundToInt()).build())
            }
        }
    }
}

/**
 * Karte an der Stelle `index` eines Plakatrasters (siehe `GridRise`). `firstRow`: Zeilen des Rasters davor (Suche: die Treffer bei Seerr stehen unter
 * denen der Mediathek und ihrer Ueberschrift und steigen nach ihnen auf).
 */
fun Modifier.gridRise(rise: GridRise, index: Int, firstRow: Int = 0): Modifier = composed {
    if (index % rise.columns == 0) LaunchedEffect(rise) { rise.preload(index) }
    appearRise(firstRow + RiseRule.gridRow(index, rise.columns), RiseRule.GRID_STEP_MS, rise.rows, enabled = rise.gate.open)
}

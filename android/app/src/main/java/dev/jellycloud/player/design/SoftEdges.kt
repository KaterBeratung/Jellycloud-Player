package dev.jellycloud.player.design

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Weiche Kanten rollender Inhalte: was unter eine feste Kopfzeile rollt, laeuft dort aus (iPhone: Auslauf des Systems unter jeder Leiste, Apple TV:
// `fadesAtTopEdge`), statt an einer unsichtbaren Linie abgeschnitten zu enden (bis 1.2.127 ausser auf der Startseite).

/** So weit laeuft der Inhalt unter einer Kopfzeile aus, wie hinter der der Startseite. */
private val HEADER_FADE = 16.dp

/** Weit herausgerollt: der Auslauf steht ganz da. */
internal const val FAR = Int.MAX_VALUE

/**
 * Laeuft oben und unten auf `fade` aus. `above` und `below`: wie viele Pixel dort gerade herausgerollt sind. Der Auslauf waechst mit ihnen: in Ruhe steht
 * alles voll da, und beim Losrollen springt nichts. Nur die Streifen selbst gehen ueber einen Zwischenspeicher, nicht die ganze Liste.
 */
internal fun Modifier.softEdges(fade: Dp, below: () -> Int = { 0 }, above: () -> Int): Modifier = drawWithContent {
    val edge = fade.roundToPx().toFloat().coerceAtMost(size.height / 2)
    val top = (above() / edge).coerceIn(0f, 1f)
    val bottom = (below() / edge).coerceIn(0f, 1f)
    if (top == 0f && bottom == 0f) return@drawWithContent drawContent()
    clipRect(top = if (top > 0f) edge else 0f, bottom = if (bottom > 0f) size.height - edge else size.height) { this@drawWithContent.drawContent() }
    if (top > 0f) fadedStrip(0f, edge, 1f - top, 1f)
    if (bottom > 0f) fadedStrip(size.height - edge, edge, 1f, 1f - bottom)
}

/** Ein Streifen des Inhalts, dessen Deckkraft von `from` (oben) nach `to` (unten) laeuft. */
private fun ContentDrawScope.fadedStrip(y: Float, height: Float, from: Float, to: Float) {
    val strip = Rect(0f, y, size.width, y + height)
    drawIntoCanvas { it.saveLayer(strip, Paint()) }
    clipRect(top = strip.top, bottom = strip.bottom) { this@fadedStrip.drawContent() }
    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = from), Color.Black.copy(alpha = to)), strip.top, strip.bottom), strip.topLeft, strip.size,
        blendMode = BlendMode.DstIn)
    drawIntoCanvas { it.restore() }
}

/** Liste, Raster oder rollende Spalte unter einer festen Kopfzeile. */
internal fun Modifier.fadesUnderHeader(list: LazyListState): Modifier =
    softEdges(HEADER_FADE) { if (list.firstVisibleItemIndex > 0) FAR else list.firstVisibleItemScrollOffset }

internal fun Modifier.fadesUnderHeader(grid: LazyGridState): Modifier =
    softEdges(HEADER_FADE) { if (grid.firstVisibleItemIndex > 0) FAR else grid.firstVisibleItemScrollOffset }

internal fun Modifier.fadesUnderHeader(scroll: ScrollState): Modifier = softEdges(HEADER_FADE) { scroll.value }

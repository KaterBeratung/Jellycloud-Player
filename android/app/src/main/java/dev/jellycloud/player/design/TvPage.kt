package dev.jellycloud.player.design

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

// Seiten auf dem Fernseher: Scrollen zum Fokus wie tvOS (Plan-Apple-B118 TV1 c, `TvScrollRule`) und der grosse Bildkopf der Detailseiten wie Apple TV
// (seit 1.2.76; die Startseite hat ihren eigenen, `TvHome`).

@OptIn(ExperimentalFoundationApi::class)
object TvScroll {
    /** Rollt so weit wie noetig, damit das Element mit dem Fokus mindestens `margin` (Pixel, aus der Groesse der Liste) vom Rand bleibt. */
    fun edge(margin: (containerSize: Float) -> Float): BringIntoViewSpec = object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
            dev.jellycloud.player.core.TvScrollRule.distance(offset, size, containerSize, margin(containerSize))
    }

    /**
     * Seiten (fuer den ganzen Fernseher gesetzt, `JellycloudTheme`): ein Sechstel der Hoehe Abstand zum Rand wie tvOS. Ersetzt auch den Drehpunkt bei
     * 30 %, den Android auf Fernsehern sonst fuer jede Liste nimmt.
     */
    val Page: BringIntoViewSpec = edge { it / 6f }
}

/**
 * Waagerechte Reihe von Karten: auf dem Fernseher rollt sie nur so weit, dass die Karte mit dem Fokus den Seitenrand (`Layout.pad`) frei laesst
 * (bis 1.2.68 Drehpunkt bei 30 % der Breite wie Google TV), sonst unveraendert.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvRowScroll(content: @Composable () -> Unit) {
    val layout = LocalLayout.current
    if (!layout.isTV) return content()
    val margin = with(LocalDensity.current) { layout.pad.toPx() }
    val spec = remember(margin) { TvScroll.edge { margin } }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/**
 * Seite mit Bildkopf auf dem Fernseher (Detailseite, Seite eines Seerr-Titels; Apple TV `DetailView`): ihr erster Eintrag ist der Bildkopf, so hoch wie
 * die Liste. Rollen zum Fokus nach `TvScrollRule.detail`: im Bildkopf steht die Seite am Anfang, darunter wie jede Seite. Auf Handy und Tablet
 * unveraendert.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvHeaderScroll(list: LazyListState, content: @Composable () -> Unit) {
    if (!LocalLayout.current.isTV) return content()
    val spec = remember(list) {
        object : BringIntoViewSpec {
            // Wie weit die Seite gerollt ist, weiss die Liste nur genau, solange ihr erster Eintrag (der Bildkopf) noch zu sehen ist
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                dev.jellycloud.player.core.TvScrollRule.detail(offset, size, containerSize,
                    list.firstVisibleItemScrollOffset.toFloat().takeIf { list.firstVisibleItemIndex == 0 })
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/**
 * Bildkopf einer Seite auf dem Fernseher (Apple TV `DetailBackdrop`): das Bild ueber die ganze Flaeche, von links abgedunkelt (dort stehen Titel und
 * Knoepfe, rechts bleibt es frei) und unten in die Farbe der Seite auslaufend (210 dp, Apple 420 pt). Bis 1.2.75 stand auf Detailseiten ein Bild oben
 * rechts, das nach links und unten durchsichtig auslief (Plan 8 T2).
 */
@Composable
fun TvHeaderBackdrop(url: String?, blurHash: String?, modifier: Modifier = Modifier) {
    val bg = LocalTheme.current.bg
    Box(modifier.fillMaxSize().clipToBounds()) {
        RemoteImage(url, Modifier.fillMaxSize(), blurHash = blurHash, bare = true)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to bg.copy(alpha = 0.78f), 0.31f to bg.copy(alpha = 0.25f), 0.62f to Color.Transparent)))
        Box(Modifier.fillMaxWidth().height(HEADER_FADE).align(Alignment.BottomCenter)
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.62f to bg.copy(alpha = 0.7f), 1f to bg)))
    }
}

/** Hoehe des Verlaufs unten im Bildkopf (Apple `DetailMetrics.headerFade` auf Apple TV: 420 pt). */
private val HEADER_FADE = 210.dp

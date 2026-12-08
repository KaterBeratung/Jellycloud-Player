package dev.jellycloud.player.design

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalDensity
import dev.jellycloud.player.core.Artwork
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Seiten auf dem Fernseher: Scrollen zum Fokus wie tvOS (Plan-Apple-B118 TV1 c, `TvScrollRule`) und das Bild oben rechts, das nach links und unten
// in die Seite auslaeuft (noch aus Plan 8 T2; der grosse Bildkopf wie Apple TV folgt mit TV2).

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

    /** Startseite (bis TV2): scrollt nicht selbst zum Fokus, die Reihe mit dem Fokus rueckt ganz nach oben (`snapRow`). */
    val Manual: BringIntoViewSpec = object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
    }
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

/** Bekommt etwas in Eintrag `index` von `list` den Fokus, rueckt der Eintrag an den oberen Rand der Liste (mit `TvScroll.Manual`; Startseite bis TV2). */
fun Modifier.snapRow(list: LazyListState, index: Int): Modifier = composed {
    val scope = rememberCoroutineScope()
    val reduced = LocalMotionReduced.current
    onFocusChanged {
        if (it.hasFocus) scope.launch { if (reduced) list.scrollToItem(index) else list.animateScrollToItem(index) }
    }
}

/**
 * Bild oben rechts: `widthFraction` der Breite im Format 16:9, nach links und unten durchsichtig auslaufend (darunter bleibt der Hintergrund der
 * Seite mit dem Ambient Glow sichtbar, ohne Kante). Wechselt weich, und erst wenn der Fokus kurz ruht (schnelles Durchlaufen laedt nicht jedes Bild).
 */
@Composable
fun TvBackdrop(image: Artwork.Image?, modifier: Modifier = Modifier, widthFraction: Float = 0.7f) {
    var settled by remember { mutableStateOf(image) }
    LaunchedEffect(image?.url) {
        if (settled?.url != image?.url && settled != null) delay(SETTLE_MS)
        settled = image
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = maxWidth * widthFraction
        // Immer 16:9, auch wenn der Bereich niedriger ist (Kopf einer Detailseite): dann laeuft das Bild unter den folgenden Inhalt aus
        Crossfade(settled, Modifier.align(Alignment.TopEnd).wrapContentSize(Alignment.TopEnd, unbounded = true).size(width, width * 9f / 16f).fadeOut(),
            animationSpec = Motion.crossfade(), label = "tvBackdrop") { shown ->
            if (shown != null) RemoteImage(shown.url, Modifier.fillMaxSize(), blurHash = shown.blurHash, bare = true)
            else Box(Modifier.fillMaxSize())
        }
    }
}

/** Wie lange der Fokus auf einem Titel ruhen muss, bis sein Bild geladen wird. */
private const val SETTLE_MS = 250L

/** Laeuft nach links (die Haelfte) und unten (das untere Drittel) durchsichtig aus. */
private fun Modifier.fadeOut(): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.5f to Color.Black), blendMode = BlendMode.DstIn)
    drawRect(Brush.verticalGradient(0.55f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
}

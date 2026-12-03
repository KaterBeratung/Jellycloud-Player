package dev.jellycloud.player.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.Glow

// Ambient Glow (Vorlage: AmbientGlow.swift der Apple-App, glow.js der Windows-App): ein weicher Lichtschein, der vom oberen und vom unteren Rand in
// die Seite faellt, wie eine sehr diffuse Taschenlampe. Je Rand ein elliptischer Verlauf mit Glockenabfall, Mittelpunkt 8 % ausserhalb des Randes,
// Radien so breit und so hoch wie die Flaeche; kein Bild, keine Unschaerfe, keine Bewegung: er kostet beim Zeichnen so gut wie nichts. Mit Verlauf
// laufen die zwei Farben quer ueber denselben Lichtfleck. Bei 0 % zeichnet er nichts. Liegt hinter dem Inhalt, nimmt keine Eingaben an und ist fuer die
// Bedienungshilfen unsichtbar.

/** Hoechste Reichweite eines Scheins: 600 auf dem Handy, 760 auf Tablet und Fernseher (mehr Flaeche). */
@Composable
fun glowReachLimit(): Float = LocalLayout.current.let { if (it.isTablet || it.isTV) 760f else 600f }

/**
 * Der Glow eines Bereichs hinter einer Seite. `bottomReach`: Reichweite des unteren Scheins (Startseite: bis unter das Banner); sonst 58 % der Hoehe,
 * hoechstens `glowReachLimit`. `bottom = false` und `topReach`: nur der obere Schein, so weit wie auf einer Seite dieser Hoehe (Flaeche hinter einer
 * Leiste, `GlowVeil`).
 */
@Composable
fun AmbientGlow(scope: Glow.Scope, modifier: Modifier = Modifier, bottomReach: Dp? = null, bottom: Boolean = true, topReach: Dp? = null) {
    val model = LocalAppModel.current
    val prefs by model.prefs.collectAsState()
    val style = remember(prefs, scope) { Glow.resolve(prefs, scope) }
    GlowLayer(style, modifier, bottomReach, bottom, topReach)
}

@Composable
fun GlowLayer(style: Glow.Style, modifier: Modifier = Modifier, bottomReach: Dp? = null, bottom: Boolean = true, topReach: Dp? = null) {
    val limit = glowReachLimit()
    // Farbe und Staerke aendern sich weich (am Regler laufend), der Lichtfleck selbst steht
    val first by animateColorAsState(rgbColor(style.rgb), Motion.fade(), label = "glow1")
    val second by animateColorAsState(rgbColor(style.rgb2 ?: style.rgb), Motion.fade(), label = "glow2")
    val peak by animateFloatAsState(Glow.peak(style.intensity / 100.0).toFloat(), Motion.fade(), label = "glowPeak")
    if (peak <= 0.001f) return
    val two = style.rgb2 != null
    BoxWithConstraints(modifier.fillMaxSize().clearAndSetSemantics { }) {
        val reach = Glow.edgeReach(maxHeight.value, limit).dp
        // Oben buendig; ist die Flaeche niedriger als der Schein (hinter einer Leiste), laeuft er unter ihrem Rand weiter und wird dort abgeschnitten
        Light(first, second, two, peak, fromTop = true,
            Modifier.align(Alignment.TopCenter).fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(topReach ?: reach))
        if (bottom) Light(first, second, two, peak, fromTop = false, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(bottomReach ?: reach))
    }
}

/**
 * Hoehe der Seiten (gemessen an der Wurzel der Hauptansicht, `MainShell`; wie glowCanvasHeight der Apple-App): Flaechen hinter Leisten zeichnen damit
 * den oberen Schein so weit wie die Seite darunter.
 */
val LocalGlowCanvas = compositionLocalOf<Dp?> { null }

/**
 * Flaeche hinter einer Leiste oder Kopfzeile oben (Vorlage: HeaderBackdrop in AmbientGlow.swift der Apple-App): Seitenfarbe und der obere Ambient
 * Glow der Seite darunter, oben buendig und so weit wie deren Schein (`LocalGlowCanvas`), in Ruhe also deckungsgleich mit ihr; nach unten laeuft die
 * Flaeche aus (`fade`: Lage zu Deckkraft). Inhalt, der unter die Leiste scrollt, tritt hinter ihr zurueck, und der Schein kommt trotzdem von ganz
 * oben (vorher deckte ein Schleier der Seitenfarbe ihn am Rand ab, auf dem Fernseher sah er aus wie ein Band unter der Leiste).
 *
 * `scope`: Bereich der Seite, null fuer Seiten ohne Glow (Detailseiten): dann blendet der zuletzt gezeigte weich aus, statt die Farbe zu wechseln.
 * `glow = false`: nur die Seitenfarbe (Startseite, solange ihr Banner darunter liegt). Ein anderer Bereich steht sofort, wie die Seite, die sofort
 * wechselt; sonst stuende die Flaeche einen Augenblick in der alten Farbe ueber der neuen Seite.
 */
@Composable
fun GlowVeil(scope: Glow.Scope?, glow: Boolean, modifier: Modifier, vararg fade: Pair<Float, Float>) {
    val theme = LocalTheme.current
    val last = remember { mutableStateOf(scope) }
    SideEffect { if (scope != null) last.value = scope }
    val area = scope ?: last.value
    val shown by animateFloatAsState(if (glow && scope != null) 1f else 0f, Motion.fade(), label = "veilGlow")
    val limit = glowReachLimit()
    val reach = LocalGlowCanvas.current?.let { Glow.edgeReach(it.value, limit) }?.dp ?: limit.dp
    val mask = Brush.verticalGradient(*fade.map { (at, alpha) -> at to Color.Black.copy(alpha = alpha) }.toTypedArray())
    Box(
        modifier
            .clipToBounds()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawRect(theme.bg)
                drawContent()
                drawRect(mask, blendMode = BlendMode.DstIn)
            }
            .clearAndSetSemantics { },
    ) {
        if (area != null) key(area) {
            AmbientGlow(area, Modifier.graphicsLayer { alpha = shown }, bottom = false, topReach = reach)
        }
    }
}

/** Ein Lichtfleck: einfarbig der elliptische Verlauf der Farbe; mit Verlauf die zwei Farben quer, in der Form desselben Flecks (Maske). */
@Composable
private fun Light(first: Color, second: Color, two: Boolean, peak: Float, fromTop: Boolean, modifier: Modifier) {
    Box(
        modifier
            .then(if (two) Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen) else Modifier)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val center = Offset(w / 2, if (fromTop) -0.08f * h else 1.08f * h)
                fun bell(color: Color) = Brush.radialGradient(
                    *Glow.bellStops(peak.toDouble()).map { (alpha, at) -> at to color.copy(alpha = alpha.toFloat()) }.toTypedArray(),
                    center = center, radius = h.coerceAtLeast(1f),
                )
                val shape = bell(if (two) Color.Black else first)
                val sweep = Brush.horizontalGradient(listOf(first, second))
                onDrawBehind {
                    if (two) drawRect(sweep)
                    // Kreis auf die Breite gestreckt: Radien so breit und so hoch wie die Flaeche
                    scale(scaleX = w / h.coerceAtLeast(1f), scaleY = 1f, pivot = center) {
                        drawRect(shape, topLeft = Offset(center.x - h, 0f), size = Size(2 * h, h), blendMode = if (two) BlendMode.DstIn else BlendMode.SrcOver)
                    }
                }
            },
    )
}

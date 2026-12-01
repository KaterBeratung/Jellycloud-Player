package dev.jellycloud.player.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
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

/**
 * Der Glow eines Bereichs hinter einer Seite. `bottomReach`: Reichweite des unteren Scheins (Startseite: bis unter das Banner); sonst 58 % der Hoehe,
 * hoechstens 600 (Handy) bzw. 760 (Tablet, Fernseher).
 */
@Composable
fun AmbientGlow(scope: Glow.Scope, modifier: Modifier = Modifier, bottomReach: Dp? = null, top: Boolean = true) {
    val model = LocalAppModel.current
    val prefs by model.prefs.collectAsState()
    val style = remember(prefs, scope) { Glow.resolve(prefs, scope) }
    GlowLayer(style, modifier, bottomReach, top)
}

@Composable
fun GlowLayer(style: Glow.Style, modifier: Modifier = Modifier, bottomReach: Dp? = null, top: Boolean = true) {
    val layout = LocalLayout.current
    val limit = if (layout.isTablet || layout.isTV) 760f else 600f
    // Farbe und Staerke aendern sich weich (am Regler laufend), der Lichtfleck selbst steht
    val first by animateColorAsState(rgbColor(style.rgb), Motion.fade(), label = "glow1")
    val second by animateColorAsState(rgbColor(style.rgb2 ?: style.rgb), Motion.fade(), label = "glow2")
    val peak by animateFloatAsState(Glow.peak(style.intensity / 100.0).toFloat(), Motion.fade(), label = "glowPeak")
    if (peak <= 0.001f) return
    val two = style.rgb2 != null
    BoxWithConstraints(modifier.fillMaxSize().clearAndSetSemantics { }) {
        val reach = Glow.edgeReach(maxHeight.value, limit).dp
        if (top) Light(first, second, two, peak, fromTop = true, Modifier.align(Alignment.TopCenter).fillMaxWidth().height(reach))
        Light(first, second, two, peak, fromTop = false, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(bottomReach ?: reach))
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

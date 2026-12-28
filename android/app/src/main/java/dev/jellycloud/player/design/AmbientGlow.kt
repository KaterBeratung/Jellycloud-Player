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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.Glow

// Ambient Glow (Vorlage: AmbientGlow.swift der Apple-App, glow.js der Windows-App): ein weicher Lichtschein, der vom oberen und vom unteren Rand in
// die Seite faellt, wie eine sehr diffuse Taschenlampe. Je Rand ein elliptischer Verlauf mit Glockenabfall, Mittelpunkt 8 % ausserhalb des Randes,
// Radien so breit und so hoch wie die Flaeche; kein Bild, keine Unschaerfe, keine eigene Bewegung: er kostet beim Zeichnen so gut wie nichts. Mit Verlauf
// laufen die zwei Farben quer ueber denselben Lichtfleck. Bei 0 % zeichnet er nichts. Liegt hinter dem Inhalt, nimmt keine Eingaben an und ist fuer die
// Bedienungshilfen unsichtbar.

/** Hoechste Reichweite eines Scheins: 600 auf dem Handy, 760 auf Tablet und Fernseher (mehr Flaeche). */
@Composable
fun glowReachLimit(): Float = LocalLayout.current.let { if (it.isTablet || it.isTV) 760f else 600f }

/**
 * Der Glow eines Bereichs hinter einer Seite, von oben und unten 58 % der Hoehe weit, hoechstens `glowReachLimit`. `bannerBottom`: Unterkante des Banners
 * im Bild (dp; 0: keines zu sehen), bis zu der der untere Schein reicht (Startseite). Sie wandert beim Rollen und wird deshalb erst beim Zeichnen
 * gelesen: der Schein waechst mit, ohne dass die Seite neu zusammengesetzt oder gemessen wird. `bottom = false` und `topReach`: nur der obere Schein, so
 * weit wie auf einer Seite dieser Hoehe (Flaeche hinter einer Leiste, `GlowVeil`). `top`: ob der obere gerade scheint (Startseite: nicht, solange ihr
 * Banner da ist); er blendet weich.
 */
@Composable
fun AmbientGlow(scope: Glow.Scope, modifier: Modifier = Modifier, bottom: Boolean = true, topReach: Dp? = null, top: Boolean = true, bannerBottom: () -> Float = { 0f }) {
    val model = LocalAppModel.current
    val prefs by model.prefs.collectAsState()
    val style = remember(prefs, scope) { Glow.resolve(prefs, scope) }
    GlowLayer(style, modifier, bottom, topReach, top, bannerBottom)
}

@Composable
fun GlowLayer(style: Glow.Style, modifier: Modifier = Modifier, bottom: Boolean = true, topReach: Dp? = null, top: Boolean = true, bannerBottom: () -> Float = { 0f }) {
    val limit = glowReachLimit()
    // Farbe und Staerke aendern sich weich (am Regler laufend), der Lichtfleck selbst wird dabei nicht neu gemessen
    val first by animateColorAsState(rgbColor(style.rgb), Motion.fade(), label = "glow1")
    val second by animateColorAsState(rgbColor(style.rgb2 ?: style.rgb), Motion.fade(), label = "glow2")
    val peak by animateFloatAsState(Glow.peak(style.intensity / 100.0).toFloat(), Motion.fade(), label = "glowPeak")
    val above by animateFloatAsState(if (top) 1f else 0f, Motion.fade(), label = "glowTop")
    if (peak <= 0.001f) return
    val two = style.rgb2 != null
    BoxWithConstraints(modifier.fillMaxSize().clearAndSetSemantics { }) {
        val reach = Glow.edgeReach(maxHeight.value, limit).dp
        // Oben buendig; ist die Flaeche niedriger als der Schein (hinter einer Leiste), laeuft er unter ihrem Rand weiter und wird dort abgeschnitten
        Light(first, second, two, peak, fromTop = true,
            Modifier.align(Alignment.TopCenter).fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(topReach ?: reach).graphicsLayer { alpha = above })
        if (bottom) Light(first, second, two, peak, fromTop = false, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(reach).graphicsLayer {
            transformOrigin = TransformOrigin(0.5f, 1f)
            scaleY = Glow.homeReach(maxHeight.value, bannerBottom(), reach.value) / reach.value.coerceAtLeast(1f)
        })
    }
}

/**
 * Hoehe der Seiten (gemessen an der Wurzel der Hauptansicht, `MainShell`): Flaechen hinter Leisten zeichnen damit den oberen Schein so weit wie die Seite
 * darunter (glowCanvasHeight der Apple-App), Banner und Bildkoepfe rechnen damit, was ueber der Reiterleiste Platz hat. `screenHeightDp` taugt dafuer nicht:
 * bis Android 14 zaehlt es die Leisten des Systems nicht mit, danach schon.
 */
val LocalPageHeight = compositionLocalOf<Dp?> { null }

/**
 * Flaeche oben auf einer Seite, hinter ihrer Kopfzeile bzw. unter der Statusleiste (Vorlage: HeaderBackdrop in AmbientGlow.swift der Apple-App):
 * Seitenfarbe und der obere Ambient Glow der Seite, oben buendig und so weit wie deren Schein (`LocalPageHeight`), in Ruhe also deckungsgleich mit ihr;
 * nach unten laeuft die Flaeche aus (`fade`: Lage zu Deckkraft). Inhalt, der darunter scrollt, tritt hinter ihr zurueck, und der Schein kommt trotzdem von
 * ganz oben (vorher deckte ein Schleier der Seitenfarbe ihn am Rand ab).
 *
 * `scope`: Bereich der Seite, null fuer Seiten ohne Glow (Detailseiten). `glow = false`: nur die Seitenfarbe (Startseite, solange ihr Banner darunter
 * liegt), wie der Schein der Seite selbst (`AmbientGlow`, `top`).
 */
@Composable
fun GlowVeil(scope: Glow.Scope?, glow: Boolean, modifier: Modifier, vararg fade: Pair<Float, Float>) {
    val theme = LocalTheme.current
    val limit = glowReachLimit()
    val reach = LocalPageHeight.current?.let { Glow.edgeReach(it.value, limit) }?.dp ?: limit.dp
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
        if (scope != null) AmbientGlow(scope, bottom = false, topReach = reach, top = glow)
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

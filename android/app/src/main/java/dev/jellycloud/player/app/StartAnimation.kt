package dev.jellycloud.player.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

// Startanimation (wie bei Netflix; Vorlage: Splash.swift der Apple-App, splash.js und der Abschnitt "Startanimation" in app.css der Windows-App): das
// Wolken-Logo zeichnet sich, das Dreieck springt auf mit Lichtblitz, Ring und Streif, der Schriftzug erscheint Buchstabe fuer Buchstabe, dann faehrt die
// Kamera durch das Logo, und die Oberflaeche kommt dahinter hervor. Ohne Bild- und Tondatei, alles aus einer Zeitachse abgeleitet:
//   0 bis 1,0 s Umriss | 0,88 s Dreieck, Blitz, Ring | 1,0 bis 1,7 s Schriftzug | 1,95 s Zoom, Oberflaeche blendet ein | 2,7 s fertig
// Laeuft bei jedem Kaltstart (kein Schalter, Entscheidung E7). "Animationen entfernen" des Systems: 45 % der Zeit, kein Zoom, kein Ring und Streif.
// Vorlauf (Apple Build 95): das erste Bild steht, bis die Oberflaeche bereit ist (hoechstens 1,5 s), damit die Animation nicht neben Ladearbeit ruckelt.
// Ein Tippen ueberspringt sie, solange sie die Oberflaeche verdeckt; ab dem Einblenden gehen Tipps an die Oberflaeche. Fuer die Bedienungshilfen unsichtbar.

private const val TOTAL_MS = 2700f
private const val REVEAL_MS = 1950f
private const val SKIP_MS = 260
private const val MAX_LEAD_MS = 1500L
private const val WORD = "JELLYCLOUD"
private const val CLOUD = "M126 351H400A64 64 0 0 0 400 223A64 64 0 0 0 312 152A103 103 0 0 0 127 198A77 77 0 0 0 126 351Z"
private const val PLAY = "M231 193L231 271L299 232Z"
// Sichtbarer Ausschnitt des Logos (viewBox der Windows-App)
private const val VB_X = 17f
private const val VB_Y = 81f
private const val VB_W = 480f
private const val VB_H = 300f

private val DRAW = CubicBezierEasing(0.55f, 0.05f, 0.25f, 1f)
private val ZOOM = CubicBezierEasing(0.62f, 0f, 0.9f, 0.35f)
private val EASE_IN = CubicBezierEasing(0.42f, 0f, 1f, 1f)
private val EASE_OUT = CubicBezierEasing(0f, 0f, 0.58f, 1f)

/** Fortschritt eines Abschnitts der Zeitachse (0..1) mit Kurve. */
private fun part(t: Float, startMs: Float, durMs: Float, k: Float, easing: Easing = LinearEasing): Float =
    easing.transform(((t - startMs * k) / (durMs * k)).coerceIn(0f, 1f))

/** Werte zwischen Schluesselstellen (wie @keyframes): stops als (Anteil, Wert). */
private fun keys(p: Float, vararg stops: Pair<Float, Float>): Float {
    if (p <= stops.first().first) return stops.first().second
    for (i in 1 until stops.size) {
        val (a, va) = stops[i - 1]
        val (b, vb) = stops[i]
        if (p <= b) return va + (vb - va) * ((p - a) / (b - a))
    }
    return stops.last().second
}

/**
 * Das Overlay. `ready`: die Oberflaeche steht (Startseite geladen oder Anmeldung zu sehen). `reveal` bekommt den Fortschritt des Einblendens der
 * Oberflaeche (0..1, fuer ihr leichtes Heranzoomen); `onDone` am Ende.
 */
@Composable
fun StartAnimation(ready: Boolean, reduced: Boolean, reveal: (Float) -> Unit, onDone: () -> Unit) {
    val accent = LocalTheme.current.accent
    val k = if (reduced) 0.45f else 1f
    val clock = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    var skipping by remember { mutableStateOf(false) }
    val readyNow by rememberUpdatedState(ready)
    val revealNow by rememberUpdatedState(reveal)
    val done by rememberUpdatedState(onDone)

    LaunchedEffect(skipping) {
        if (skipping) {
            // Ueberspringen: der Grund blendet von seinem jetzigen Stand aus, die Oberflaeche kommt sofort
            revealNow(1f)
            fade.animateTo(0f, tween(SKIP_MS))
            done()
            return@LaunchedEffect
        }
        // Erstes Bild halten, bis die Oberflaeche bereit ist (hoechstens 1,5 s)
        withTimeoutOrNull(MAX_LEAD_MS) { while (!readyNow) delay(16) }
        delay(32) // zwei Bildtakte: das Zeichnen der fertigen Seite faellt nicht in den ersten Takt der Animation
        clock.animateTo(TOTAL_MS * k, tween((TOTAL_MS * k).toInt(), easing = LinearEasing)) {
            revealNow(part(value, REVEAL_MS, 760f, k, Motion.Ease))
        }
        revealNow(1f)
        done()
    }

    val t = clock.value
    val cloud = remember { PathParser().parsePathString(CLOUD).toPath() }
    val play = remember { PathParser().parsePathString(PLAY).toPath() }
    val measure = remember { PathMeasure().apply { setPath(cloud, false) } }
    val segment = remember { Path() }

    // Dunkler Grund, gleich in jedem Design: das Logo wirkt wie ein Vorspann
    val bgAlpha = (1f - part(t, 1980f, 720f, k, EASE_IN)) * fade.value
    // Ein Tippen ueberspringt nur, solange die Oberflaeche noch verdeckt ist. Sobald sie einblendet (ab REVEAL_MS oder nach dem Ueberspringen), gehoeren
    // Tipps ihr: die Ebene nimmt dann nichts mehr an (was erscheint, nimmt Eingaben vom ersten Bild an; Apple Build 147, F2). Bis 1.2.99 machte sie
    // bis zu ihrem Ende aus jedem Tipp nur "Ueberspringen".
    val covering = !skipping && t < REVEAL_MS * k
    BoxWithConstraints(
        Modifier.fillMaxSize().clearAndSetSemantics { }
            .graphicsLayer { alpha = bgAlpha }
            .background(Brush.radialGradient(0f to Color(0xff11131f), 0.6f to Color(0xff09090e), 1f to Color(0xff050507)))
            .then(if (covering) Modifier.pointerInput(Unit) { detectTapGestures { skipping = true } } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        val logoW = (min(maxWidth.value, maxHeight.value) * 0.36f).coerceIn(190f, 400f).dp
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(28.dp), modifier = Modifier.offset(y = (-20).dp)) {
            Box(Modifier.width(logoW).aspectRatio(VB_W / VB_H)) {
                val fx = 1f - part(t, 1850f, 320f, k, EASE_IN)
                val zoomP = part(t, REVEAL_MS, 750f, k, if (reduced) EASE_IN else ZOOM)
                val zoomScale = if (reduced) 1f + 0.05f * zoomP else keys(zoomP, 0f to 1f, 1f to 18f)
                val zoomAlpha = if (reduced) 1f - zoomP else keys(zoomP, 0f to 1f, 0.72f to 1f, 1f to 0f)
                Canvas(Modifier.fillMaxSize()) {
                    val s = size.width / VB_W
                    // Lichtblitz hinter dem Logo
                    val bloomP = part(t, 800f, 1700f, k, EASE_OUT)
                    val bloomA = keys(bloomP, 0f to 0f, 0.16f to 0.95f, 1f to 0.28f) * fx * (if (t >= 800f * k) 1f else 0f)
                    if (bloomA > 0f) {
                        val r = size.width * 0.95f * keys(bloomP, 0f to 0.5f, 0.16f to 1f, 1f to 1.2f)
                        drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = 0.5f * bloomA), 0.45f to accent.copy(alpha = 0.2f * bloomA), 0.75f to Color.Transparent,
                            center = center, radius = r), r, center)
                    }
                    // Ring
                    if (!reduced && t >= 880f * k) {
                        val ringP = part(t, 880f, 900f, k, EASE_OUT)
                        val ringA = keys(ringP, 0f to 0.6f, 1f to 0f) * fx
                        if (ringA > 0f) drawCircle(Color.White.copy(alpha = 0.55f * ringA), size.width * 0.35f * keys(ringP, 0f to 0.72f, 1f to 2.3f), center,
                            style = Stroke(width = 2.dp.toPx()))
                    }
                    // Schein hinter dem Umriss in der Akzentfarbe (statt Weichzeichner: breite, leise Striche)
                    val glowA = keys(part(t, 300f, 1700f, k, EASE_OUT), 0f to 0f, 0.55f to 0.85f, 1f to 0.45f) * fx
                    translate(-VB_X * s, -VB_Y * s) {
                        scale(s, s, pivot = Offset.Zero) {
                            if (glowA > 0f) for (w in 0 until 8) drawPath(cloud, accent.copy(alpha = 0.05f * glowA),
                                style = Stroke(118f - w * 10f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                    // Streif
                    if (!reduced && t >= 880f * k) {
                        val streakP = part(t, 880f, 900f, k, EASE_OUT)
                        val a = keys(streakP, 0f to 0f, 0.25f to 1f, 1f to 0f) * fx
                        val sx = keys(streakP, 0f to 0f, 0.25f to 1f, 1f to 1.12f)
                        val half = size.width * 1.4f * sx
                        if (a > 0f) drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.95f * a), Color.Transparent),
                            startX = center.x - half, endX = center.x + half), Offset(center.x - half, center.y), Offset(center.x + half, center.y), 2.dp.toPx())
                    }
                }
                // Das Logo selbst: nur es zoomt (hochskaliert waeren Glanz, Blitz und Ring riesige, teure Flaechen)
                Canvas(Modifier.fillMaxSize().graphicsLayer { scaleX = zoomScale; scaleY = zoomScale; alpha = zoomAlpha }) {
                    val s = size.width / VB_W
                    translate(-VB_X * s, -VB_Y * s) {
                        scale(s, s, pivot = Offset.Zero) {
                            val stroke = Stroke(34f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            drawPath(cloud, Color.White.copy(alpha = 0.1f), style = stroke)
                            val drawn = part(t, 140f, 880f, k, DRAW)
                            if (drawn > 0f) {
                                segment.reset()
                                measure.getSegment(0f, measure.length * drawn, segment, true)
                                drawPath(segment, Color.White, style = stroke)
                            }
                            val popP = part(t, 880f, 520f, k, Motion.Ease)
                            if (t >= 880f * k) {
                                val ps = keys(popP, 0f to 0.3f, 0.6f to 1.14f, 1f to 1f)
                                val pa = keys(popP, 0f to 0f, 0.6f to 1f, 1f to 1f)
                                scale(ps, ps, pivot = Offset(255f, 232f)) {
                                    drawPath(play, Color.White.copy(alpha = pa))
                                    drawPath(play, Color.White.copy(alpha = pa), style = Stroke(18f, join = StrokeJoin.Round))
                                }
                            }
                        }
                    }
                }
            }
            // Schriftzug: Buchstabe fuer Buchstabe, geht mit dem Zoom
            val wordOut = part(t, REVEAL_MS, 380f, k, EASE_IN)
            val fontSize = (logoW.value * 0.095f).coerceIn(18f, 38f).sp
            Row(Modifier.graphicsLayer { alpha = 1f - wordOut; translationY = 10.dp.toPx() * wordOut; scaleX = 1f + 0.06f * wordOut; scaleY = scaleX }) {
                WORD.forEachIndexed { i, ch ->
                    val p = part(t, 1000f + i * 52f, 700f, k, Motion.Ease)
                    Text(ch.toString(), color = Color.White, fontSize = fontSize, fontWeight = FontWeight.Bold, letterSpacing = 0.36.em,
                        modifier = Modifier.graphicsLayer { alpha = p; translationY = fontSize.toPx() * 0.5f * (1f - p) })
                }
            }
        }
    }
}

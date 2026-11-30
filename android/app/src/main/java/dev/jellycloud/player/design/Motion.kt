package dev.jellycloud.player.design

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.min

// Bewegung der App (Vorlage: Motion.swift der Apple-App, app.css der Windows-App): kritisch gedaempfte Federn ohne Ueberschwingen, Rueckmeldung
// sofort beim Beruehren. "Animationen entfernen" des Systems (Bedienungshilfen) nimmt Auftritt, Schimmern und Zoom zurueck.

/** Wahr, wenn Bewegung zurueckgenommen werden soll ("Animationen entfernen" bzw. Animationsfaktor 0 des Systems). */
val LocalMotionReduced = staticCompositionLocalOf { false }

fun systemMotionReduced(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

object Motion {
    /** SwiftUI-Feder (Antwortzeit, Daempfung) als Compose-Feder: Steifigkeit (2π/Antwort)², gleiche Daempfung. */
    fun <T> spring(response: Double, damping: Float = 1f): FiniteAnimationSpec<T> =
        spring(dampingRatio = damping, stiffness = ((2 * PI / response) * (2 * PI / response)).toFloat())

    /** Ein- und Ausblenden: weich, 0,25 s. */
    fun <T> fade(): FiniteAnimationSpec<T> = tween(250, easing = Ease)
    /** Etwas rueckt an einen neuen Platz oder wechselt seinen Zustand: Antwort 0,4 s, Daempfung 1. */
    fun <T> move(): FiniteAnimationSpec<T> = spring(0.4)
    /** Langsame Ueberblendung zwischen zwei Bildern am selben Platz. */
    fun <T> crossfade(): FiniteAnimationSpec<T> = tween(700, easing = Ease)
    /** Druecken: sofort hinein (0,1 s, abbremsend) ... */
    fun <T> pressIn(): FiniteAnimationSpec<T> = tween(100, easing = CubicBezierEasing(0f, 0f, 0.58f, 1f))
    /** ... weich heraus, ohne Nachfedern. */
    fun <T> pressOut(): FiniteAnimationSpec<T> = spring(0.3)
    /** Fokus (Fernseher): kurz, ohne Nachfedern. */
    fun <T> focus(): FiniteAnimationSpec<T> = tween(150, easing = Ease)

    /** Die Kurve der Windows-App (--ease). */
    val Ease = CubicBezierEasing(0.22f, 0.9f, 0.24f, 1f)

    const val PRESS_SCALE = 0.94f
    const val PRESS_SCALE_WIDE = 0.97f
    const val PRESSED_OPACITY = 0.72f
    const val CARD_PRESS_SCALE = 0.95f
}

/** Druckreaktion jedes Knopfs: sofort etwas kleiner und blasser, weich zurueck (Apple `PressFeedback`). */
fun Modifier.pressFeedback(interaction: InteractionSource, scale: Float = Motion.PRESS_SCALE, fade: Boolean = true): Modifier = composed {
    val pressed by interaction.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) scale else 1f, if (pressed) Motion.pressIn() else Motion.pressOut(), label = "press")
    val a by animateFloatAsState(if (pressed && fade) Motion.PRESSED_OPACITY else 1f, if (pressed) Motion.pressIn() else Motion.pressOut(), label = "pressAlpha")
    graphicsLayer { scaleX = s; scaleY = s; alpha = a }
}

/** Karte als Knopf: federt beim Druecken leicht ein und dunkelt kurz ab (Bilder werden nicht blasser wie Knoepfe). */
fun Modifier.cardPress(interaction: InteractionSource): Modifier = composed {
    val pressed by interaction.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) Motion.CARD_PRESS_SCALE else 1f, if (pressed) Motion.pressIn() else Motion.pressOut(), label = "cardPress")
    val dim by animateFloatAsState(if (pressed) 0.18f else 0f, if (pressed) Motion.pressIn() else Motion.pressOut(), label = "cardDim")
    graphicsLayer { scaleX = s; scaleY = s }.drawWithContent {
        drawContent()
        if (dim > 0f) drawRect(Color.Black.copy(alpha = dim))
    }
}

/** Regel des Auftritts (ohne Oberflaeche pruefbar): nur die ersten `limit` Elemente treten auf, je Element ein Schritt mehr Verzoegerung. */
object RiseRule {
    fun rises(index: Int, limit: Int): Boolean = index < limit
    fun delayMs(index: Int, stepMs: Int, limit: Int): Int = min(index, limit) * stepMs
}

/**
 * Auftritt beim ersten Erscheinen: steigt leicht von unten auf, wird deutlich und waechst auf seine Groesse; `index` staffelt die Elemente einer
 * Reihe. Was weiter hinten liegt (ab `limit`), steht sofort da. `enabled = false`: steht sofort da (etwa beim Wiederkehren auf eine Seite).
 */
fun Modifier.appearRise(index: Int = 0, stepMs: Int = 35, limit: Int = 8, enabled: Boolean = true): Modifier = composed {
    val reduced = LocalMotionReduced.current
    val rises = enabled && !reduced && RiseRule.rises(index, limit)
    val progress = remember { Animatable(if (rises) 0f else 1f) }
    // Nimmt Antippen erst an, wenn es zu sehen ist (mit dem Beginn seines eigenen Auftritts), nicht waehrend seiner Wartezeit
    val live = remember { mutableStateOf(!rises) }
    val lift = with(LocalDensity.current) { 16.dp.toPx() }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) {
            delay(RiseRule.delayMs(index, stepMs, limit).toLong())
            live.value = true
            progress.animateTo(1f, Motion.spring(0.55))
        }
        live.value = true
    }
    (if (live.value) this else pointerInput(Unit) {
        awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
    }).graphicsLayer {
        val p = progress.value
        alpha = if (p >= 1f) 1f else maxOf(0.001f, p)
        translationY = (1f - p) * lift
        val s = 0.965f + 0.035f * p
        scaleX = s
        scaleY = s
    }
}

/** Heller Streifen, der ueber einen Platzhalter laeuft, solange das Bild noch laedt (nicht bei zurueckgenommener Bewegung). */
fun Modifier.shimmer(): Modifier = composed {
    if (LocalMotionReduced.current) return@composed this
    val transition = rememberInfiniteTransition(label = "shimmer")
    val phase by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    drawWithContent {
        drawContent()
        val w = size.width * 0.7f
        val x = -w + phase * size.width * 1.7f
        drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.1f), Color.Transparent), startX = x, endX = x + w),
            topLeft = Offset(x, 0f), size = androidx.compose.ui.geometry.Size(w, size.height),
        )
    }
}

/** Nur fuer Spring.* im restlichen Code: kritisch gedaempft. */
const val CriticallyDamped = Spring.DampingRatioNoBouncy

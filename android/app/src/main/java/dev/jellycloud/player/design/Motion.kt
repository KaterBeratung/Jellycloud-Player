package dev.jellycloud.player.design

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Bewegung der App (Vorlage: Motion.swift der Apple-App, app.css der Windows-App): kritisch gedaempfte Federn ohne Ueberschwingen, Rueckmeldung
// sofort beim Beruehren. "Animationen entfernen" des Systems (Bedienungshilfen) nimmt Auftritt, Schimmern und Zoom zurueck.

/**
 * Gedaechtnis des Fokus einer Seite (Fernbedienung): welche Karte zuletzt den Fokus hatte und wie sie ihn wieder bekommt. Kehrt man auf die Seite
 * zurueck, liegt er wieder auf dieser Karte (wie Apple TV), auch wenn die Seite dazwischen nicht gezeichnet war. Stellt der Seitenstapel je Seite.
 */
class FocusMemory {
    internal var focused: String? = null
    internal val requesters = HashMap<String, androidx.compose.ui.focus.FocusRequester>()
    /** Der Hauptknopf der Seite ("Abspielen", "Anfragen"): dort liegt der Fokus, wenn die Seite aufgeht (wie Apple TV). */
    internal var primary: androidx.compose.ui.focus.FocusRequester? = null
    /**
     * Die Seite ist eben aufgegangen und laedt noch: erscheint ihr Hauptknopf, nimmt er den Fokus (bis dahin liegt er auf dem Ersten der Seite). Endet,
     * sobald der Nutzer selbst eine Karte waehlt.
     */
    internal var wantsPrimary by mutableStateOf(false)
    /** Die Reihe oder das Raster, in dem die Karte mit dem Fokus zuletzt lag (`CardFocusList`). */
    internal var list: CardFocusList? = null
    /** Eine Seite mit mehreren Reihen: gibt den Fokus in die Reihe, die an den Platz einer verschwundenen gerueckt ist; false ohne eine. */
    internal var nextRow: (() -> Boolean)? = null
    /**
     * Gibt der zuletzt fokussierten Karte den Fokus zurueck, sonst dem Hauptknopf; false, wenn es beides (noch) nicht gibt. Lag sie in einer Reihe oder
     * einem Raster (`list`), entscheidet die Liste: sie kennt genau diese Karte, der Titel allein nicht (derselbe Titel steht etwa in "Weiterschauen"
     * und "Als Naechstes"). Ist die Karte fort (gesehen, aus "Weiterschauen" gefallen), bekommt ihn die an ihrem Platz in ihrer Reihe (Apple 115.6);
     * vorher die erste Karte der Seite, die an den Anfang rollte, bzw. dieselbe Folge in einer anderen Reihe. War sie die letzte ihrer Reihe, ist auch die
     * fort: dann `nextRow`.
     */
    fun restore(): Boolean {
        val list = list
        if (focused != null && list != null && (list.refocus() || nextRow?.invoke() == true)) return true
        val card = focused?.let { requesters[it] }
        if (card != null && runCatching { card.requestFocus() }.getOrDefault(false)) return true
        if (primary?.let { runCatching { it.requestFocus() }.getOrDefault(false) } == true) return true
        wantsPrimary = focused == null
        return false
    }
}
val LocalFocusMemory = staticCompositionLocalOf<FocusMemory?> { null }

/** Wahr, wenn Bewegung zurueckgenommen werden soll ("Animationen entfernen" bzw. Animationsfaktor 0 des Systems). */
val LocalMotionReduced = staticCompositionLocalOf { false }

fun systemMotionReduced(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/**
 * "Animationen entfernen" des Systems, laufend (Apple 145.21: "Bewegung reduzieren" gilt ueberall, sofort): aendert jemand die Einstellung,
 * waehrend die App lebt (Schnelleinstellung, geteilter Bildschirm, zurueck aus den Einstellungen), folgt die App ohne Neustart. Compose und die
 * Animatoren der Ansichten beenden ihre Animationen bei Faktor 0 selbst sofort; hieran haengt, was die App darueber hinaus zuruecknimmt (Auftritt
 * der Karten, Schimmern, Atmen des Logos, die ruhige Startanimation, das Blaettern des Banners). Bis 1.2.102 einmal je Aktivitaet gelesen: nach
 * dem Umschalten bewegte sich das alles weiter bzw. blieb stehen, bis die App neu startete.
 */
@Composable
fun rememberSystemMotionReduced(): Boolean {
    val context = LocalContext.current.applicationContext
    return produceState(systemMotionReduced(context), context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { value = systemMotionReduced(context) }
        }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        // Zwischen dem ersten Lesen und dem Anmelden kann sie sich geaendert haben
        value = systemMotionReduced(context)
        awaitDispose { context.contentResolver.unregisterContentObserver(observer) }
    }.value
}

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
    const val PRESSED_OPACITY = 0.72f
    const val CARD_PRESS_SCALE = 0.95f
    /** Mit dem Fokus (Apple TV: Knoepfe 1,06, Karten 1,07) und der helle Rand darum. */
    const val FOCUS_SCALE = 1.06f
    const val FOCUS_CARD_SCALE = 1.07f
    /** Zusaetzlicher Schatten einer Karte mit dem Fokus (zum festen von `cardChrome`). */
    val FOCUS_CARD_SHADOW = 16.dp
    val FOCUS_RING = 3.dp
}

/**
 * Druckreaktion jedes Knopfs: sofort etwas kleiner und blasser, weich zurueck (Apple `PressFeedback`). Mit dem Fokus (Fernbedienung, Tastatur;
 * beim Tippen bekommt nichts den Fokus) waechst er leicht und bekommt einen hellen Rand in `focusShape` (Apple TV: `TVBarItemStyle` 1,06).
 */
fun Modifier.pressFeedback(
    interaction: InteractionSource, scale: Float = Motion.PRESS_SCALE, fade: Boolean = true, focusShape: Shape? = RoundedCornerShape(percent = 50),
): Modifier = composed {
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val target = if (pressed) scale else if (focused) Motion.FOCUS_SCALE else 1f
    val s by animateFloatAsState(target, if (pressed) Motion.pressIn() else if (focused) Motion.focus() else Motion.pressOut(), label = "press")
    val a by animateFloatAsState(if (pressed && fade) Motion.PRESSED_OPACITY else 1f, if (pressed) Motion.pressIn() else Motion.pressOut(), label = "pressAlpha")
    graphicsLayer { scaleX = s; scaleY = s; alpha = a }.then(if (focusShape == null) Modifier else Modifier.focusRing(interaction, focusShape))
}

/** Der helle Rand des Fokus in `shape`. `pressFeedback` zeichnet ihn um das ganze Element; allein liegt er um einen Teil davon (das runde Bild einer Person). */
fun Modifier.focusRing(interaction: InteractionSource, shape: Shape): Modifier = composed {
    val focused by interaction.collectIsFocusedAsState()
    val ring by animateFloatAsState(if (focused) 1f else 0f, Motion.focus(), label = "focusRing")
    drawWithContent {
        drawContent()
        if (ring > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), Color.White.copy(alpha = ring * 0.95f), style = Stroke(Motion.FOCUS_RING.toPx()))
    }
}

/**
 * Karte als Knopf: federt beim Druecken leicht ein und dunkelt kurz ab (Bilder werden nicht blasser wie Knoepfe). Mit dem Fokus angehoben wie auf
 * Apple TV (`TVCardStyle` 1,07), mit hellem Rand in der Rundung der Karte und einem tieferen Schatten (Apple `Cards.swift`: Radius 24 statt 10,
 * Plan-Apple-B118 TV1 e); er kommt zum festen Schatten der Karte (`cardChrome`) hinzu und waechst mit dem Fokus.
 */
fun Modifier.cardPress(interaction: InteractionSource): Modifier = composed {
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val radius = LocalCardRadius.current
    val target = if (pressed) Motion.CARD_PRESS_SCALE else if (focused) Motion.FOCUS_CARD_SCALE else 1f
    val s by animateFloatAsState(target, if (pressed) Motion.pressIn() else if (focused) Motion.focus() else Motion.pressOut(), label = "cardPress")
    val dim by animateFloatAsState(if (pressed) 0.18f else 0f, if (pressed) Motion.pressIn() else Motion.pressOut(), label = "cardDim")
    val ring by animateFloatAsState(if (focused) 1f else 0f, Motion.focus(), label = "cardFocus")
    val outline = remember(radius) { RoundedCornerShape(radius) }
    graphicsLayer {
        scaleX = s
        scaleY = s
        if (ring > 0f) {
            shadowElevation = Motion.FOCUS_CARD_SHADOW.toPx() * ring
            shape = outline
            clip = false
            ambientShadowColor = Color.Black.copy(alpha = 0.5f)
            spotShadowColor = Color.Black.copy(alpha = 0.55f)
        }
    }.drawWithContent {
        drawContent()
        // Abdunkeln in der Rundung der Karte (bis 1.2.49 ein Rechteck: beim Druecken standen dunkle Ecken neben den runden Ecken)
        if (dim > 0f) drawRoundRect(Color.Black.copy(alpha = dim), cornerRadius = CornerRadius(radius.toPx()))
        if (ring > 0f) drawRoundRect(Color.White.copy(alpha = ring * 0.95f), cornerRadius = CornerRadius(radius.toPx()), style = Stroke(Motion.FOCUS_RING.toPx()))
    }
}

/** Regel des Auftritts (ohne Oberflaeche pruefbar): nur die ersten `limit` Elemente treten auf, je Element ein Schritt mehr Verzoegerung. */
object RiseRule {
    fun rises(index: Int, limit: Int): Boolean = index < limit
    fun delayMs(index: Int, stepMs: Int, limit: Int): Int = min(index, limit) * stepMs

    /**
     * Raster (Apple 117.4, `PosterGrid`): die Karten einer Zeile treten zusammen auf, Zeile fuer Zeile von oben nach unten; die Staffel einer Karte ist
     * ihre Zeile. Bis 1.2.80 war jede Karte einzeln gestaffelt (das Raster baute sich von links nach rechts auf) und nur die ersten drei Zeilen traten auf.
     */
    fun gridRow(index: Int, columns: Int): Int = index / max(columns, 1)

    /** Abstand zwischen zwei Zeilen eines Rasters (Apple `RiseRule.gridStep`, 0,05 s). */
    const val GRID_STEP_MS = 50

    /**
     * Zeilen eines Rasters, die auftreten: alle, die auf den Bildschirm passen, aufgerundet und eine dazu (Apple `gridRows`); was tiefer liegt, kommt
     * erst beim Rollen ins Bild und steht dann sofort da. `row`: Hoehe einer Zeile (Plakat, Text, Abstand), `screen`: Hoehe des Bildschirms.
     */
    fun gridRows(row: Float, screen: Float): Int = if (row <= 0f || screen <= 0f) 3 else ceil(screen / row).toInt() + 1

    /** Zeilen, deren Plakate das Raster vorab laedt (Apple `PosterGrid.ahead`). */
    const val GRID_AHEAD = 3

    /** Karten, deren Plakate vorab geladen werden, wenn die Zeile mit der Karte `index` ins Bild kommt: die der naechsten drei Zeilen. */
    fun preload(index: Int, columns: Int, count: Int): IntRange {
        val c = max(columns, 1)
        val first = (index / c + 1) * c
        return first until min(first + GRID_AHEAD * c, count)
    }

    /** Abstand zwischen zwei Karten einer waagerechten Reihe, solange hoechstens acht im Bild stehen (Apple `RiseRule.step`, 0,035 s). */
    const val ROW_STEP_MS = 35
    const val ROW_CARDS = 8

    /**
     * Karten, die beim Erscheinen einer waagerechten Reihe im Bild stehen: aufgerundet, mindestens acht (Apple 147.1, `rowCards`). `card`: Breite einer
     * Karte, `pad`: Rand vor der ersten, `screen`: Breite des Bildschirms.
     */
    fun rowCards(card: Float, gap: Float, pad: Float, screen: Float): Int {
        val pitch = card + gap
        return if (pitch <= 0f || screen <= 0f) ROW_CARDS else max(ROW_CARDS, ceil((screen - pad) / pitch).toInt())
    }

    /**
     * Abstand zwischen zwei Karten einer Reihe: 35 ms; stehen mehr als acht im Bild, 280 ms geteilt durch ihre Zahl (Apple 147.1, `rowStep`): eine
     * breite Reihe braucht nicht laenger als eine schmale. Dieselbe Regel wie in der Windows-App (src/shared/card-rows.js).
     */
    fun rowStepMs(cards: Int): Int = (ROW_STEP_MS * ROW_CARDS / max(cards, ROW_CARDS).toFloat()).roundToInt()
}

/**
 * Schranke des Auftritts (Apple `RiseGate`): offen, bis die Liste zum ersten Mal rollt, danach zu. Was das Rollen ins Bild holt oder neu aufbaut,
 * steht sofort da. Kein beobachteter Zustand: Karten lesen sie, wenn sie entstehen, und nichts zeichnet ihretwegen neu.
 */
class RiseGate(var open: Boolean = true)

/**
 * Die Schranke einer Liste, einer Reihe oder eines Rasters `state`: sie schliesst, sobald es rollt (Finger, Schwung, Fokus der Fernbedienung). Ein
 * anderer Bestand (`key`) tritt wieder auf: der Sprung an den Anfang dafuer ist kein Rollen. `open = false`: die Liste kam selbst erst durch Rollen
 * ins Bild, ihr erster Bestand steht sofort da (ein spaeterer tritt auf).
 */
@Composable
fun rememberRiseGate(state: ScrollableState, key: Any? = null, open: Boolean = true): RiseGate {
    val firstKey = remember { key }
    val born = remember { open }
    val gate = remember(key) { RiseGate(born || key != firstKey) }
    LaunchedEffect(state, gate) {
        if (gate.open) {
            snapshotFlow { state.isScrollInProgress }.first { it }
            gate.open = false
        }
    }
    return gate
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
    (if (live.value) this else ignoresTouch()).graphicsLayer {
        val p = progress.value
        alpha = if (p >= 1f) 1f else maxOf(0.001f, p)
        translationY = (1f - p) * lift
        val s = 0.965f + 0.035f * p
        scaleX = s
        scaleY = s
    }
}

/**
 * Inhalt, der das Ergebnis einer Abfrage zeigt (Apple Build 115.5, `resultSwap`; Regel in `ResultSwapRule`): solange eine andere Abfrage laeuft
 * (`hidden`), blendet er aus (nur Deckkraft, 0,25 s, auch bei zurueckgenommener Bewegung) und nimmt nichts mehr an: kein Tippen, kein Fokus der
 * Fernbedienung, fuer Bildschirmleser verborgen (unsichtbare Ansichten fangen keine Eingaben ab). Den neuen Inhalt (`key(shown)`: alle Karten treten neu
 * auf) und das Zurueckrollen macht die Seite; er steht ohne eigenes Einblenden da, seine Karten steigen mit `appearRise` auf.
 */
fun Modifier.resultSwap(hidden: Boolean): Modifier = composed {
    val alpha by animateFloatAsState(if (hidden) 0f else 1f, Motion.fade(), label = "resultSwap")
    graphicsLayer { this.alpha = alpha }.then(
        if (!hidden) Modifier
        else Modifier
            .clearAndSetSemantics { }
            .ignoresFocus()
            .ignoresTouch(),
    )
}

/** Nimmt keinen Fokus an (Fernbedienung, Tastatur), auch nicht, wenn etwas darin ihn selbst verlangt: Inhalt, der gerade geht oder verdeckt ist. */
fun Modifier.ignoresFocus(): Modifier = focusProperties { onEnter = { cancelFocusChange() } }.focusGroup()

/** Nimmt kein Tippen an und gibt auch keines weiter: Inhalt, der gerade geht oder noch nicht da ist. */
fun Modifier.ignoresTouch(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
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

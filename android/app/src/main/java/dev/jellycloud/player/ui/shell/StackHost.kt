package dev.jellycloud.player.ui.shell

import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.BackEventCompat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import dev.jellycloud.player.design.ignoresFocus
import dev.jellycloud.player.design.ignoresTouch
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

// Zeigt den Stapel des gewaehlten Reiters: die oberste Seite, beim Oeffnen und Schliessen dazu die darunter. Oeffnen: die neue Seite gleitet von
// rechts herein, die alte rueckt ein Stueck nach links und dunkelt ab. Zurueck mit der Geste des Systems: die Seite folgt dem Finger als Vorschau
// (wird kleiner, rueckt zur Seite, darunter erscheint die vorige) und geht beim Loslassen ganz oder kehrt zurueck. Seiten in Bewegung nehmen keine
// Eingaben an (kein zweites Tippen auf eine Seite, die gerade aufgeht oder geht; Apple: TapSettle).

private const val PUSH_MS = 340
private const val BELOW_SHIFT = 0.25f

/** `pageFocus`: Fernseher, der Fokus der obersten Seite (haengt immer an ihr; das Erste der Seite bzw. dort, wo er in ihr war). */
@Composable
fun StackHost(nav: Navigator, pageFocus: FocusRequester, content: @Composable (Entry) -> Unit) {
    val holder = rememberSaveableStateHolder()
    // Was von einer Seite gesichert ist, geht mit ihr (sonst wuechse es mit jeder geoeffneten Seite)
    DisposableEffect(nav, holder) {
        nav.onGone = holder::removeState
        onDispose { nav.onGone = null }
    }
    val stack = nav.stack()
    val top = stack.last()
    val below = stack.getOrNull(stack.size - 2)
    val reduced = LocalMotionReduced.current
    val scope = rememberCoroutineScope()

    // Oeffnen: Fortschritt der obersten Seite (0 = draussen rechts, 1 = steht). Nur die eben geoeffnete faehrt herein: bis 1.2.127 tat es auch eine laengst
    // offene Unterseite nach einem Wechsel des Reiters, dem Drehen und der Zurueck-Geste, und so lange nahm sie nichts an
    val enter = remember(top.key) { Animatable(if (reduced || nav.entering != top.key) 1f else 0f) }
    LaunchedEffect(top.key) {
        nav.entering = null
        if (enter.value < 1f) enter.animateTo(1f, tween(PUSH_MS, easing = Motion.Ease))
    }

    // Zurueck-Geste: Fortschritt der Vorschau (0 bis 1) und Rand, von dem sie kommt
    var gesture by remember { mutableFloatStateOf(0f) }
    var fromLeft by remember { mutableStateOf(true) }
    val gestureBack = remember { Animatable(0f) }
    // Auch waehrend eine Seite noch geht: ein zweites Zurueck schliesst die naechste bzw. tut auf der ersten nichts. Bis 1.2.126 ging es dann an der App
    // vorbei ans System, und schnelles doppeltes Zurueck verliess die App
    PredictiveBackHandler(enabled = stack.size > 1 || nav.leaving != null) { events ->
        try {
            events.collect { e ->
                fromLeft = e.swipeEdge == BackEventCompat.EDGE_LEFT
                gesture = e.progress
            }
            nav.pop(gesture)
            gesture = 0f
        } catch (e: CancellationException) {
            // Abgebrochen: die Seite kehrt an ihren Platz zurueck
            gestureBack.snapTo(gesture)
            gesture = 0f
            scope.launch { gestureBack.animateTo(0f, tween(200, easing = Motion.Ease)) }
            throw e
        }
    }

    // Schliessen: die gehende Seite, von der Stelle, an der die Geste losliess (`start`). Fuhr sie noch herein, von dort, wo sie gerade steht (`from`), und
    // eine Vorschau der Geste gab es dann nicht (bis 1.2.127 sprang sie dafuer erst an ihren Platz)
    val leaving = nav.leaving?.takeIf { nav.leavingTab == nav.tab }
    val shown = remember { ShownTop() }
    val from = remember(leaving?.key) { if (leaving != null && leaving.key == shown.key) 1f - (shown.enter?.value ?: 1f) else 0f }
    val start = if (from > 0f) 0f else nav.leavingByGesture
    val exit = remember(leaving?.key) { Animatable(from) }
    LaunchedEffect(leaving?.key) {
        val l = leaving ?: return@LaunchedEffect
        val way = (1f - start * 0.5f) * (1f - from)
        if (!reduced) exit.animateTo(1f, tween((PUSH_MS * way).toInt(), easing = Motion.Ease))
        nav.finishLeaving(l)
    }
    SideEffect {
        shown.key = top.key
        shown.enter = enter
    }

    // Fernseher (Fernbedienung): nach dem Oeffnen oder Schliessen einer Seite geht der Fokus in die neue oberste Seite; zurueck auf einer Seite liegt er
    // wieder dort, wo er war (`FocusMemory`). Der Wechsel des Reiters zaehlt nicht: dort bleibt der Fokus in der oberen Leiste. `pageFocus` haengt
    // an der obersten Seite (auch die obere Leiste fuehrt damit "nach unten" in sie, `TvTopBar`).
    // Bis 1.2.68 hing hier zusaetzlich ein `focusRestorer` ohne eigene Fokusgruppe: seine Regeln fuer Hinein und Hinaus galten damit fuer jede
    // Fokusgruppe direkt in der Seite und ersetzten deren eigene (aeussere Regeln gewinnen), etwa die Sperre eines ausgeblendeten Rasters
    // (`resultSwap`) und das Gedaechtnis der Reihen (`cardFocusList`).
    val tv = dev.jellycloud.player.design.LocalLayout.current.isTV
    val bar = LocalTvBar.current
    var topHasFocus by remember(top.key) { mutableStateOf(false) }
    var handledMoves by remember { mutableIntStateOf(nav.moves) }
    if (tv) LaunchedEffect(top.key, nav.moves) {
        if (nav.moves == handledMoves) return@LaunchedEffect
        handledMoves = nav.moves
        val led = bar?.led
        withFrameNanos { }
        // Zurueck auf einer Seite: die Karte, die zuletzt den Fokus hatte; sonst das Erste der Seite
        if (top.focus.restore()) return@LaunchedEffect
        // Hat die Seite den Fokus inzwischen (eigene Anfrage oder eine Taste), bleibt es dabei
        val taken = { topHasFocus || runCatching { pageFocus.requestFocus() }.getOrDefault(false) }
        // Viele Seiten laden ihren Inhalt erst (Person, Seerr-Titel): bis etwas darin den Fokus nehmen kann, je Bild noch einmal (etwa 5 s)
        repeat(300) {
            if (taken()) return@LaunchedEffect
            withFrameNanos { }
        }
        // Laedt sie laenger (langsame Verbindung), wartet der Fokus dort, wohin er mit der alten Seite gefallen ist (meist der gewaehlte Reiter der
        // Leiste). Von da an nur noch nach einer Aenderung der Oberflaeche, ohne selbst Bilder anzufordern (eine Seite ohne Waehlbares kostet so
        // nichts). Hat der Nutzer den Fokus seit dem Oeffnen in der Leiste selbst gefuehrt (`TvBarFocus.led`), bleibt er dort. Bis 1.2.105 war nach
        // den 300 Bildern Schluss, der Fokus blieb in der Leiste und die Leiste ueber der Seite stehen
        afterEachChange { bar?.led != led || taken() }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = with(LocalDensity.current) { maxWidth.toPx() }
        val preview = maxOf(gesture, gestureBack.value)
        val pushing = enter.value < 1f
        // Unter der obersten Seite: die vorige, waehrend sich oben etwas bewegt
        val showBelow = below != null && (pushing || preview > 0f) && leaving == null
        if (showBelow) {
            Layer(holder, below!!, content = content, interactive = false, dim = if (pushing) 0.3f * enter.value else 0.3f * (1f - preview)) {
                translationX = if (pushing) -BELOW_SHIFT * width * enter.value else -BELOW_SHIFT * width * 0.4f * (1f - preview)
            }
        }
        Layer(holder, top, content = content, interactive = !pushing && preview == 0f && leaving == null,
            dim = if (leaving != null) 0.3f * (1f - exit.value) else 0f,
            focus = if (tv) Modifier.focusRequester(pageFocus).onFocusChanged { topHasFocus = it.hasFocus } else Modifier) {
            when {
                leaving != null -> translationX = -BELOW_SHIFT * width * (1f - exit.value)
                pushing -> translationX = (1f - enter.value) * width
                preview > 0f -> previewTransform(preview, fromLeft, width)
            }
        }
        if (leaving != null) {
            Layer(holder, leaving, content = content, interactive = false, dim = 0f, rounded = start > 0f) {
                if (start > 0f) {
                    previewTransform(start * (1f - exit.value), fromLeft, width)
                    translationX += exit.value * width * (if (fromLeft) 1f else -1f)
                } else translationX = exit.value * width
            }
        }
    }
}

/** Die oberste Seite des letzten Bildes und wie weit sie hereingefahren war. */
private class ShownTop {
    var key: Long? = null
    var enter: Animatable<Float, AnimationVector1D>? = null
}

/**
 * Ruft `done` nach jeder Aenderung eines Zustands der Oberflaeche, im Bild danach, bis es wahr meldet (neuer Inhalt einer Seite ist immer eine solche
 * Aenderung). Ruht, solange sich nichts aendert.
 */
private suspend fun afterEachChange(done: () -> Boolean) {
    val changes = Channel<Unit>(Channel.CONFLATED)
    val observer = Snapshot.registerApplyObserver { _, _ -> changes.trySend(Unit) }
    try {
        do {
            changes.receive()
            withFrameNanos { }
        } while (!done())
    } finally {
        observer.dispose()
    }
}

/** Die Vorschau der Zurueck-Geste: kleiner, zur Seite des Fingers, runde Ecken. */
private fun androidx.compose.ui.graphics.GraphicsLayerScope.previewTransform(p: Float, fromLeft: Boolean, width: Float) {
    val s = 1f - 0.1f * p
    scaleX = s
    scaleY = s
    translationX = (if (fromLeft) 1f else -1f) * width * 0.06f * p
    shape = RoundedCornerShape((28 * p).dp)
    clip = p > 0f
}

/**
 * Eine Seite des Stapels. `focus`: der Fokus der obersten. Die darunter und die gehende werden fuer ihre Bewegung neu aufgebaut und nehmen keinen an: bis
 * 1.2.127 verlangte ihn dabei etwa das Feld von Quick Connect noch einmal, und mit der gehenden Seite fiel er in die obere Leiste.
 */
@Composable
private fun Layer(
    holder: SaveableStateHolder,
    entry: Entry,
    interactive: Boolean,
    dim: Float,
    rounded: Boolean = false,
    focus: Modifier = Modifier.ignoresFocus(),
    content: @Composable (Entry) -> Unit,
    transform: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit,
) {
    val theme = LocalTheme.current
    key(entry.key) {
        Box(
            Modifier.fillMaxSize()
                .then(focus)
                .graphicsLayer(transform)
                .then(if (rounded) Modifier.clip(RoundedCornerShape(28.dp)) else Modifier)
                .background(theme.bg)
                .then(if (interactive) Modifier else Modifier.ignoresTouch())
                .drawWithContent {
                    drawContent()
                    if (dim > 0f) drawRect(Color.Black.copy(alpha = dim))
                },
        ) {
            holder.SaveableStateProvider(entry.key) {
                CompositionLocalProvider(LocalEntry provides entry, dev.jellycloud.player.design.LocalFocusMemory provides entry.focus) { content(entry) }
            }
        }
    }
}

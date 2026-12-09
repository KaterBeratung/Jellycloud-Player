package dev.jellycloud.player.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import dev.jellycloud.player.core.TvMenuRule
import kotlin.math.roundToInt

// Menues auf dem Fernseher (Plan-Apple-B118 TV3): eine Glaskarte am Knopf wie die Profilkarte und die Menues von Apple TV (`TVProfileCover`), die
// Seite dahinter abgedunkelt (`TvMenuCard`; bis 1.2.77 die Tafel am rechten Rand wie Google TV, Plan 8 T1). Die Tafel (`TvPanel`) bleibt fuer die
// Auswahl in den Einstellungen, bis sie eine eigene Seite wird (TV3c). Beide sind ein eigenes Fenster ueber der Seite: der Fokus bleibt darin und
// liegt beim Oeffnen auf der gewaehlten Zeile (sonst der ersten); Zurueck schliesst.

/** Breite der Tafel: etwa ein Drittel des Bildes (960 dp breit). */
private val PanelWidth = 340.dp

/** Die Glaskarte (Apple TV: 660 pt breit, Ecken 44 pt, Rand 18 pt; 22 pt unter dem Knopf, 18 pt ueber seine Kante, 60 pt vom Bildrand). */
private val MenuWidth = 330.dp
private val MenuShape = RoundedCornerShape(22.dp)
private val MenuInset = 9.dp
private val MenuGap = 11.dp
private val MenuOutset = 9.dp
private val MenuMargin = 30.dp

/** Zeilen (Apple `TVProfileRowStyle`: Ecken 28 pt, Rand 22 × 12 pt, Schrift 29 pt, Angabe 22 pt, Symbol im Kreis von 60 pt). */
private val RowShape = RoundedCornerShape(14.dp)
private val RowText = TextStyle(fontSize = JcType.tvPoints(29f), fontWeight = FontWeight.Medium)
private val RowDetail = TextStyle(fontSize = JcType.tvPoints(22f))
private val MenuTitle = TextStyle(fontSize = JcType.tvPoints(24f), fontWeight = FontWeight.SemiBold)

/** Welche Zeile der Tafel beim Oeffnen den Fokus bekommt: die erste, eine gewaehlte geht vor. */
internal class PanelFocus {
    val requester = FocusRequester()
    var owner by mutableStateOf<Any?>(null)
        private set
    private var preferred = false

    fun offer(token: Any, prefer: Boolean) {
        if (owner == null || (prefer && !preferred)) {
            owner = token
            preferred = prefer
        }
    }

    fun release(token: Any) {
        if (owner === token) {
            owner = null
            preferred = false
        }
    }
}

internal val LocalPanelFocus = staticCompositionLocalOf<PanelFocus?> { null }

/**
 * Wo der Knopf eines Menues steht: das Menue liegt mit ihm im selben Behaelter (eine Box um Knopf und Menue), dessen Grenzen auf dem Bildschirm sind
 * die Stelle des Knopfs. Gelesen erst beim Oeffnen, damit das Rollen der Seite nichts neu aufbaut.
 */
internal class TvMenuAnchor {
    var coordinates: LayoutCoordinates? = null

    fun bounds(): TvMenuRule.Bounds? {
        val box = coordinates?.takeIf { it.isAttached }?.parentLayoutCoordinates ?: return null
        val start = box.localToScreen(Offset.Zero)
        val end = box.localToScreen(Offset(box.size.width.toFloat(), box.size.height.toFloat()))
        return TvMenuRule.Bounds(start.x, start.y, end.x, end.y)
    }
}

/**
 * Eigenes Fenster: auch hier bedient die Fernbedienung (Eingabeart Tastatur), und der Fokus geht hinein, sobald die Zeilen stehen. Die Zeilen
 * haengen erst nach dem ersten Bild an ihrem FocusRequester: darum je Bild erneut, hoechstens eine halbe Sekunde lang. Untermenue ("A–Z", "Genre",
 * Version, Ton ...): die Zeilen wechseln, und die mit dem Fokus geht mit den alten; dann bekommt wie beim Oeffnen die gewaehlte der neuen Zeilen den
 * Fokus (sonst die erste). Steht er noch darin (es kamen nur Zeilen dazu, etwa geladene Genres), bleibt er, wo er ist.
 */
@Composable
private fun TakesFocus(focus: PanelFocus, focusInside: () -> Boolean) {
    val inputMode = LocalInputModeManager.current
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        inputMode.requestInputMode(InputMode.Keyboard)
        repeat(30) {
            withFrameNanos { }
            if (inputMode.inputMode == InputMode.Keyboard && focus.owner != null &&
                runCatching { focus.requester.requestFocus() }.getOrDefault(false)) {
                opened = true
                return@LaunchedEffect
            }
        }
    }
    LaunchedEffect(focus.owner) {
        if (!opened || focus.owner == null) return@LaunchedEffect
        repeat(10) {
            withFrameNanos { }
            if (focusInside() || runCatching { focus.requester.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
}

/**
 * Ein Menue auf dem Fernseher: Glaskarte am Knopf (`anchor`, Grenzen auf dem Bildschirm; ohne in der Mitte), `title` klein oben, darunter die Zeilen
 * (`TvPanelItem`, ueber `AppMenuItem`). Die Seite dahinter dunkelt sich ab (Apple 40 % Schwarz), die Karte waechst aus der Ecke am Knopf (bei
 * zurueckgenommener Bewegung blendet sie nur ein). Passt sie nicht ins Bild, rollt sie in sich (`TvMenuRule.room`).
 */
@Composable
internal fun TvMenuCard(title: String?, anchor: TvMenuRule.Bounds?, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // Das Fenster dunkelt nicht selbst ab (sofort und ohne Uebergang), das tut die Karte weich
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        val theme = LocalTheme.current
        val reduced = LocalMotionReduced.current
        val focus = remember { PanelFocus() }
        var focusInside by remember { mutableStateOf(false) }
        TakesFocus(focus) { focusInside }
        val shown = remember { MutableTransitionState(false).apply { targetState = true } }
        val dim = remember { Animatable(0f) }
        LaunchedEffect(Unit) { dim.animateTo(0.4f, Motion.move()) }
        // Lage dieses Fensters auf dem Bildschirm (Vollbild: der Ursprung); der Knopf ist in Bildschirmkoordinaten gemessen
        var origin by remember { mutableStateOf(Offset.Zero) }
        val local = anchor?.let { TvMenuRule.Bounds(it.left - origin.x, it.top - origin.y, it.right - origin.x, it.bottom - origin.y) }
        val dismiss by rememberUpdatedState(onDismiss)
        BoxWithConstraints(
            Modifier.fillMaxSize().onPlaced { origin = it.localToScreen(Offset.Zero) }
                // Die Seite dahinter dunkelt weich ab (Apple 40 % Schwarz); Tippen daneben schliesst (Beruehrung, Maus)
                .drawBehind { drawRect(Color.Black.copy(alpha = dim.value)) }
                .pointerInput(Unit) { detectTapGestures { dismiss() } },
        ) {
            val screenW = constraints.maxWidth.toFloat()
            val screenH = constraints.maxHeight.toFloat()
            // Die Karte waechst aus der Ecke am Knopf: rechts oder links, oben (unter dem Knopf) oder unten (darueber)
            val pivot = if (local == null) TransformOrigin.Center else TransformOrigin(
                if (TvMenuRule.trailing(local, screenW)) 1f else 0f, if ((local.top + local.bottom) / 2f < screenH / 2f) 0f else 1f)
            Layout(
                content = {
                    AnimatedVisibility(shown, enter = if (reduced) fadeIn(Motion.fade()) else fadeIn(Motion.move()) + scaleIn(Motion.move(), 0.92f, pivot)) {
                        Column(
                            Modifier.width(MenuWidth).testTag("tvMenu")
                                // Tippen auf die Karte selbst (neben den Zeilen) schliesst sie nicht
                                .pointerInput(Unit) { detectTapGestures { } }
                                .onFocusChanged { focusInside = it.hasFocus }
                                .floatingGlass(MenuShape)
                                .clip(MenuShape)
                                .verticalScroll(rememberScrollState())
                                .padding(MenuInset),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            if (title != null) {
                                Text(title, style = MenuTitle, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 11.dp, end = 11.dp, top = 4.dp, bottom = 2.dp).semantics { heading() })
                            }
                            CompositionLocalProvider(LocalPanelFocus provides focus) {
                                Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(3.dp), content = content)
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            ) { measurables, constraints ->
                val gap = MenuGap.toPx()
                val margin = MenuMargin.toPx()
                val room = local?.let { TvMenuRule.room(it, screenH, gap, margin) } ?: (screenH - 2 * margin)
                val card = measurables.firstOrNull()?.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = room.roundToInt().coerceAtLeast(0)))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    if (card == null) return@layout
                    val spot = local?.let { TvMenuRule.place(it, card.width.toFloat(), card.height.toFloat(), screenW, screenH, gap, margin, MenuOutset.toPx()) }
                    card.place(spot?.x?.roundToInt() ?: ((screenW - card.width) / 2).roundToInt(), spot?.y?.roundToInt() ?: ((screenH - card.height) / 2).roundToInt())
                }
            }
        }
    }
}

/** Die Tafel am rechten Rand mit `title` oben; `content` sind Zeilen (`TvPanelItem`). Fuer die Auswahl in den Einstellungen. */
@Composable
fun TvPanel(title: String?, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val theme = LocalTheme.current
        val focus = remember { PanelFocus() }
        val shown = remember { MutableTransitionState(false).apply { targetState = true } }
        var focusInside by remember { mutableStateOf(false) }
        TakesFocus(focus) { focusInside }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
            AnimatedVisibility(shown, enter = slideInHorizontally(tween(220, easing = Motion.Ease)) { it / 4 } + fadeIn(tween(180))) {
                Column(
                    Modifier.fillMaxHeight().width(PanelWidth).testTag("tvPanel")
                        .onFocusChanged { focusInside = it.hasFocus }
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .verticalScroll(rememberScrollState())
                        // Oben und unten der Sicherheitsrand des Bildes (Overscan)
                        .padding(horizontal = 20.dp, vertical = 27.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (title != null) {
                        Text(title, style = MaterialTheme.typography.headlineSmall, color = theme.text, maxLines = 2,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).semantics { heading() })
                    }
                    CompositionLocalProvider(LocalPanelFocus provides focus) {
                        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
                    }
                }
            }
        }
    }
}

/**
 * Zeile eines Menues (Karte oder Tafel): Symbol im Kreis (oder `leading`, etwa ein Profilbild), Titel, auf Wunsch eine Angabe darunter, Haken bei der
 * gewaehlten (sie ist leicht hinterlegt, wie das aktive Profil bei Apple TV). Mit dem Fokus weiss mit dunkler Schrift und Schatten, leicht vergroessert.
 * `role` RadioButton: Auswahl aus festen Werten (fuer TalkBack "ausgewaehlt").
 */
@Composable
internal fun TvPanelItem(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    detail: String? = null,
    checked: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    role: Role = Role.Button,
    detailMiddle: Boolean = false,
) {
    val theme = LocalTheme.current
    val error = MaterialTheme.colorScheme.error
    val panel = LocalPanelFocus.current
    val token = remember { Any() }
    if (panel != null && enabled) {
        SideEffect { panel.offer(token, checked) }
        DisposableEffect(panel) { onDispose { panel.release(token) } }
    }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) TvFocus.PRESS else if (focused) TvFocus.ROW else 1f, Motion.focus(), label = "menuRowScale")
    val fill by animateColorAsState(
        when {
            focused -> Color.White
            checked -> theme.text.copy(alpha = 0.1f)
            else -> Color.Transparent
        }, Motion.focus(), label = "menuRowFill")
    val lift by animateDpAsState(if (focused) 7.dp else 0.dp, Motion.focus(), label = "menuRowLift")
    val ink = when {
        focused -> TvInk
        danger -> error
        else -> theme.text
    }
    val action = if (role == Role.RadioButton) Modifier.selectable(checked, interaction, null, enabled, role, onClick)
    else Modifier.clickable(interaction, null, enabled = enabled, role = role, onClick = onClick)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp)
            .then(if (panel != null && panel.owner === token) Modifier.focusRequester(panel.requester) else Modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.38f
                shadowElevation = lift.toPx()
                shape = RowShape
            }
            .clip(RowShape).background(fill)
            .then(action)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            when {
                leading != null -> leading()
                icon != null -> Box(Modifier.size(30.dp).background(ink.copy(alpha = 0.14f), CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = ink, modifier = Modifier.size(16.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(text, style = RowText, color = ink)
                // Eine Adresse kuerzt in der Mitte auf einer Zeile (Apple 115.9: Anfang und Port bleiben lesbar)
                if (detail != null) {
                    val sub = ink.copy(alpha = 0.65f)
                    if (detailMiddle) Text(detail, style = RowDetail, color = sub, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    else Text(detail, style = RowDetail, color = sub)
                }
            }
            if (checked) Icon(JcIcons.Check, null, tint = ink, modifier = Modifier.size(18.dp))
        }
    }
}

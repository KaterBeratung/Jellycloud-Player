package dev.jellycloud.player.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Shape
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import dev.jellycloud.player.core.TvMenuRule
import kotlin.math.roundToInt

// Menues auf dem Fernseher (Plan-Apple-B118 TV3): eine Glaskarte am Knopf wie die Profilkarte und die Menues von Apple TV (`TVProfileCover`), die
// Seite dahinter abgedunkelt (`TvMenuCard`; bis 1.2.77 die Tafel am rechten Rand wie Google TV, Plan 8 T1). Dialoge als Glaskarte in der Mitte
// (`TvDialogCard`, seit 1.2.79). Die Auswahl in den Einstellungen ist seit 1.2.80 eine eigene Seite (`TvChoicePage`), die Tafel gibt es nicht mehr.
// Beide sind ein eigenes Fenster ueber der Seite: der Fokus bleibt darin und liegt beim Oeffnen auf der gewaehlten Zeile (sonst der ersten); Zurueck
// schliesst.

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

/**
 * Welche Zeile der Tafel den Fokus bekommt, wenn ihre Zeilen erscheinen: die erste; eine gewaehlte geht vor (`CHECKED`), die, zu der man aus ihrem
 * Untermenue zurueckkehrt, vor beiden (`RETURN`: im Hauptmenue traegt oft eine andere Zeile den Haken).
 */
internal class PanelFocus {
    val requester = FocusRequester()
    var owner by mutableStateOf<Any?>(null)
        private set
    private var rank = PLAIN

    fun offer(token: Any, rank: Int) {
        if (owner == null || rank > this.rank) {
            owner = token
            this.rank = rank
        }
    }

    fun release(token: Any) {
        if (owner === token) {
            owner = null
            rank = PLAIN
        }
    }

    companion object {
        const val PLAIN = 0
        const val CHECKED = 1
        const val RETURN = 2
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
 * zurueckgenommener Bewegung blendet sie nur ein). Passt sie nicht ins Bild, rollt sie in sich (`TvMenuRule.room`). `onBack`: "Zurueck" der
 * Fernbedienung in einem Untermenue; wahr, wenn es damit ins Hauptmenue ging (die Karte bleibt offen).
 */
@Composable
internal fun TvMenuCard(
    title: String?, anchor: TvMenuRule.Bounds?, onDismiss: () -> Unit, onBack: () -> Boolean = { false }, content: @Composable ColumnScope.() -> Unit,
) {
    TvDimmedWindow(onDismiss, onBack) { backdrop ->
        val theme = LocalTheme.current
        val reduced = LocalMotionReduced.current
        val focus = remember { PanelFocus() }
        var focusInside by remember { mutableStateOf(false) }
        TakesFocus(focus) { focusInside }
        val shown = remember { MutableTransitionState(false).apply { targetState = true } }
        // Lage dieses Fensters auf dem Bildschirm (Vollbild: der Ursprung); der Knopf ist in Bildschirmkoordinaten gemessen
        var origin by remember { mutableStateOf(Offset.Zero) }
        val local = anchor?.let { TvMenuRule.Bounds(it.left - origin.x, it.top - origin.y, it.right - origin.x, it.bottom - origin.y) }
        BoxWithConstraints(backdrop.onPlaced { origin = it.localToScreen(Offset.Zero) }) {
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
                                .cardGlass(MenuShape)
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
                val room = TvMenuRule.room(screenH, margin)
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

/**
 * Eigenes Fenster ueber der Seite (Menuekarte, Dialogkarte): die Seite dahinter dunkelt sich weich ab (Apple 40 % Schwarz; das Fenster selbst dunkelt
 * nicht ab, das ginge sofort und ohne Uebergang), Tippen daneben schliesst (Beruehrung, Maus), Zurueck ebenso, ausser `onBack` nimmt es an (eine
 * Ebene im Fenster zurueck). `content` bekommt den Modifier fuer die Flaeche ueber den ganzen Bildschirm. Das Fokusgedaechtnis der Seite gilt darin
 * nicht: ein Hauptknopf im Fenster ist nicht der der Seite. Ihre Schriftgroesse dagegen gilt weiter (`TvBase`): ein Fenster beginnt mit der des Systems,
 * und bis 1.2.127 war die Schrift in den Karten 14 % groesser als auf den Seiten.
 */
@Composable
private fun TvDimmedWindow(onDismiss: () -> Unit, onBack: () -> Boolean = { false }, content: @Composable (backdrop: Modifier) -> Unit) {
    val back by rememberUpdatedState(onBack)
    val dismiss by rememberUpdatedState(onDismiss)
    val density = LocalDensity.current
    // Die Flaeche fuellt das ganze Fenster: `onDismissRequest` kommt nur von "Zurueck", der Tipp daneben von der Flaeche selbst
    Dialog(onDismissRequest = { if (!back()) dismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        val dim = remember { Animatable(0f) }
        LaunchedEffect(Unit) { dim.animateTo(0.4f, Motion.move()) }
        CompositionLocalProvider(LocalFocusMemory provides null, LocalDensity provides density) {
            content(Modifier.fillMaxSize()
                .drawBehind { drawRect(Color.Black.copy(alpha = dim.value)) }
                .pointerInput(Unit) { detectTapGestures { dismiss() } })
        }
    }
}

/**
 * Glas der Menue- und Dialogkarte: fast dicht, damit Text der Seite nicht durch die Karte scheint (bis 1.2.78 schwach lesbar, bis 1.2.127 zwischen den
 * Zeilen noch zu ahnen). Apple TV legt solche Karten auf den weichgezeichneten Grund des Systems; Android zeichnet dahinter nicht weich.
 */
private fun Modifier.cardGlass(shape: Shape): Modifier = background(Color.Black.copy(alpha = 0.96f), shape).floatingGlass(shape)

/** Dialogkarte (Apple TV `TVDialogCard`: 720 pt breit, Rand 54 × 50 pt, Abstand 30 pt, Ueberschrift 38 pt fett, Angabe 25 pt, Knoepfe 28 pt auseinander). */
private val DialogWidth = 360.dp
private val DialogShape = RoundedCornerShape(28.dp)
private val DialogTitle = TextStyle(fontSize = JcType.tvPoints(38f), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center).balanced()
private val DialogSubtitle = TextStyle(fontSize = JcType.tvPoints(25f), textAlign = TextAlign.Center).balanced()

/** Hinweis oder Fehler in einer Dialogkarte (Apple 24 pt, mittig). */
val TvDialogNote = TextStyle(fontSize = JcType.tvPoints(24f), textAlign = TextAlign.Center).balanced()

/**
 * Dialog auf dem Fernseher (Apple TV `TVDialogCard`; "Problem melden", "Staffeln anfragen"; bis 1.2.78 ein Blatt von unten wie auf dem Handy): eine
 * Glaskarte in der Mitte, die Seite dahinter abgedunkelt. Oben mittig `title` und `subtitle` (worum es geht), darunter `content` (Zeilen in
 * `TvDialogRows`, Hinweise mit `TvDialogNote`), unten `actions` nebeneinander und gleich breit (`Modifier.weight(1f)`, die Hauptaktion links). Der Fokus
 * liegt beim Oeffnen auf der gewaehlten Zeile (sonst der ersten; ohne Zeilen auf dem Knopf mit `panelFocus`) und bleibt in der Karte; Zurueck oder
 * Tippen daneben ruft `onDismiss`.
 */
@Composable
fun TvDialogCard(
    title: String,
    subtitle: String?,
    onDismiss: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    TvDimmedWindow(onDismiss) { backdrop ->
        val theme = LocalTheme.current
        val reduced = LocalMotionReduced.current
        val focus = remember { PanelFocus() }
        var focusInside by remember { mutableStateOf(false) }
        TakesFocus(focus) { focusInside }
        val shown = remember { MutableTransitionState(false).apply { targetState = true } }
        Box(backdrop, contentAlignment = Alignment.Center) {
            AnimatedVisibility(shown, enter = if (reduced) fadeIn(Motion.fade()) else fadeIn(Motion.move()) + scaleIn(Motion.move(), 0.92f)) {
                Column(
                    Modifier.width(DialogWidth).testTag("tvDialog")
                        // Tippen auf die Karte selbst schliesst sie nicht
                        .pointerInput(Unit) { detectTapGestures { } }
                        .onFocusChanged { focusInside = it.hasFocus }
                        .cardGlass(DialogShape)
                        .padding(horizontal = 27.dp, vertical = 25.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(15.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, style = DialogTitle, color = theme.text, modifier = Modifier.semantics { heading() })
                        if (subtitle != null) Text(subtitle, style = DialogSubtitle, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    CompositionLocalProvider(LocalPanelFocus provides focus) {
                        content()
                        Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically, content = actions)
                    }
                }
            }
        }
    }
}

/** Der Knopf einer Dialogkarte ohne Zeilen (Rueckfrage, Hinweis), auf dem der Fokus beginnt. */
@Composable
internal fun Modifier.panelFocus(): Modifier {
    val panel = LocalPanelFocus.current ?: return this
    val token = remember { Any() }
    SideEffect { panel.offer(token, PanelFocus.PLAIN) }
    DisposableEffect(panel) { onDispose { panel.release(token) } }
    return if (panel.owner === token) focusRequester(panel.requester) else this
}

/**
 * Zeilen einer Dialogkarte (`TvPanelItem`, `TvPanelInfo`; Apple 14 pt Abstand). Viele rollen in einem festen Bereich (Apple 460 pt), statt ueber den
 * Bildschirm zu reichen; der Rand oben und unten laesst der Zeile mit dem Fokus (groesser, mit Schatten) Platz.
 */
@Composable
fun TvDialogRows(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(max = 230.dp).selectableGroup().verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp), content = content)
}

/**
 * Zeile ohne Aktion in einer Karte (Apple TV `SettingsInfoRow`): Name gedaempft, rechts ihr Wert; nimmt keinen Fokus an. TalkBack liest sie als eine
 * Angabe. Etwa eine Staffel, die schon da oder angefragt ist.
 */
@Composable
fun TvPanelInfo(text: String, value: String?, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    Row(
        modifier.fillMaxWidth().heightIn(min = 40.dp).semantics(mergeDescendants = true) {}.padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(text, style = RowText, color = theme.text.copy(alpha = 0.6f), modifier = Modifier.weight(1f))
        if (value != null) Text(value, style = RowDetail, color = theme.muted)
    }
}

/**
 * Zeile eines Menues oder einer Dialogkarte: Symbol im Kreis (oder `leading`, etwa ein Profilbild), Titel, auf Wunsch eine Angabe darunter, Haken bei der
 * gewaehlten (sie ist leicht hinterlegt, wie das aktive Profil bei Apple TV). Mit dem Fokus weiss mit dunkler Schrift und Schatten, leicht vergroessert.
 * `role` RadioButton: Auswahl aus festen Werten (fuer TalkBack "ausgewaehlt"). `next`: die Zeile oeffnet ein Untermenue (Pfeil am Ende).
 * `startFocus`: erscheinen die Zeilen, bekommt diese den Fokus wie sonst die gewaehlte (zurueck aus ihrem Untermenue).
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
    next: Boolean = false,
    startFocus: Boolean = false,
) {
    val theme = LocalTheme.current
    val error = MaterialTheme.colorScheme.error
    val panel = LocalPanelFocus.current
    val token = remember { Any() }
    if (panel != null && enabled) {
        SideEffect { panel.offer(token, if (startFocus) PanelFocus.RETURN else if (checked) PanelFocus.CHECKED else PanelFocus.PLAIN) }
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
    // Auswahl aus festen Werten (RadioButton) bzw. Ein/Aus einer von mehreren (Checkbox): TalkBack sagt "ausgewaehlt" bzw. "angekreuzt"; in einem Menue
    // traegt nur die gewaehlte Zeile ihren Stand (wie `AppMenuItem` auf dem Handy)
    val action = when (role) {
        Role.RadioButton -> Modifier.selectable(checked, interaction, null, enabled, role, onClick)
        Role.Checkbox -> Modifier.toggleable(checked, interaction, null, enabled, role) { onClick() }
        else -> Modifier.clickable(interaction, null, enabled = enabled, role = role, onClick = onClick).then(if (checked) Modifier.semantics { selected = true } else Modifier)
    }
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
            else if (next) TvChevron(ink)
        }
    }
}

/** Fuehrt weiter (Rubrik, Auswahl, Untermenue): leicht gedaempfter Pfeil am Ende der Zeile (Apple `chevron.right`, 45 %). */
@Composable
internal fun TvChevron(ink: Color) {
    Icon(JcIcons.ChevronRight, null, tint = ink.copy(alpha = 0.45f), modifier = Modifier.size(16.dp))
}

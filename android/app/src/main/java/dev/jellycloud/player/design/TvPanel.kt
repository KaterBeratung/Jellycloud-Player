package dev.jellycloud.player.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// Tafel am rechten Rand des Fernsehers (Plan 8 T1, wie die Seitenleisten von Google TV): Auswahl, Menues und Profil statt der Menues am Knopf. Eigenes
// Fenster ueber der Seite (abgedunkelt), der Fokus bleibt darin und liegt beim Oeffnen auf der gewaehlten Zeile (sonst der ersten); Zurueck schliesst.

/** Breite der Tafel: etwa ein Drittel des Bildes (960 dp breit). */
private val PanelWidth = 340.dp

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

/** Die Tafel mit `title` oben; `content` sind Zeilen (`TvPanelItem`, ueber `AppMenuItem`). */
@Composable
fun TvPanel(title: String?, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val theme = LocalTheme.current
        val focus = remember { PanelFocus() }
        val inputMode = LocalInputModeManager.current
        val shown = remember { MutableTransitionState(false).apply { targetState = true } }
        var opened by remember { mutableStateOf(false) }
        var focusInside by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            // Eigenes Fenster: auch hier bedient die Fernbedienung (Eingabeart Tastatur), und der Fokus geht in die Tafel, sobald die Zeilen stehen.
            // Die Zeilen haengen erst nach dem ersten Bild an ihrem FocusRequester: darum je Bild erneut, hoechstens eine halbe Sekunde lang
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
        // Untermenue ("A–Z", "Genre", Version, Ton ...): die Zeilen wechseln, und die mit dem Fokus geht mit den alten; ohne das stuende der Fokus nirgends
        // (keine Zeile hell, erst ein Druck auf die Fernbedienung holte ihn zurueck). Dann bekommt wie beim Oeffnen die gewaehlte der neuen Zeilen den Fokus
        // (sonst die erste). Steht er noch in der Tafel (es kamen nur Zeilen dazu, etwa geladene Genres), bleibt er, wo er ist
        LaunchedEffect(focus.owner) {
            if (!opened || focus.owner == null) return@LaunchedEffect
            repeat(10) {
                withFrameNanos { }
                if (focusInside || runCatching { focus.requester.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            }
        }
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
 * Zeile der Tafel: Symbol (oder `leading`), Titel, auf Wunsch eine Angabe darunter, Haken bei der gewaehlten. Mit dem Fokus weiss mit dunkler Schrift,
 * leicht vergroessert. `role` RadioButton: Auswahl aus festen Werten (fuer TalkBack "ausgewaehlt").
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
    val scale by animateFloatAsState(if (pressed) TvFocus.PRESS else if (focused) TvFocus.ROW else 1f, Motion.focus(), label = "panelScale")
    val fill by animateColorAsState(if (focused) Color.White else Color.Transparent, Motion.focus(), label = "panelFill")
    val ink = when {
        focused -> TvInk
        danger -> error
        else -> theme.text
    }
    val sub = if (focused) TvInk.copy(alpha = 0.7f) else theme.muted
    val shape = RoundedCornerShape(12.dp)
    val action = if (role == Role.RadioButton) Modifier.selectable(checked, interaction, null, enabled, role, onClick)
    else Modifier.clickable(interaction, null, enabled = enabled, role = role, onClick = onClick)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .then(if (panel != null && panel.owner === token) Modifier.focusRequester(panel.requester) else Modifier)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.38f }
            .clip(shape).background(fill)
            .then(action)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            when {
                leading != null -> leading()
                icon != null -> Icon(icon, null, tint = ink, modifier = Modifier.size(24.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(text, style = MaterialTheme.typography.bodyLarge, color = ink)
                // Eine Adresse kuerzt in der Mitte auf einer Zeile (Apple 115.9: Anfang und Port bleiben lesbar)
                if (detail != null) {
                    if (detailMiddle) Text(detail, style = MaterialTheme.typography.bodyMedium, color = sub, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    else Text(detail, style = MaterialTheme.typography.bodyMedium, color = sub)
                }
            }
            if (checked) Icon(JcIcons.Check, null, tint = ink, modifier = Modifier.size(20.dp))
        }
    }
}

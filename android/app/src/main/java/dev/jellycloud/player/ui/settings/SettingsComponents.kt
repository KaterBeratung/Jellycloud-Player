package dev.jellycloud.player.ui.settings

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.design.FieldLabel
import dev.jellycloud.player.design.JcSwitch
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.TextButton
import dev.jellycloud.player.design.TvFocus
import dev.jellycloud.player.design.TvInk
import dev.jellycloud.player.design.TvPanel
import dev.jellycloud.player.design.TvPanelItem
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.SubpageHeader

// Bausteine der Einstellungen im Stil von Android (Material 3, Plan 8 M1): Gruppen mit grossen runden Ecken und schmalen Fugen zwischen den Zeilen,
// Abschnittstitel in der Akzentschrift, Zeilen mit Welle beim Tippen; eine Auswahl oeffnet einen Dialog mit Optionsfeldern. Eine Zeile, die gerade
// nichts bewirkt, bleibt sichtbar, ist ausgeschaltet, und der Hinweis darunter sagt warum (Audit der Einstellungen, K1).

/** Eine Unterseite der Einstellungen: Kopf mit Zurueck, darunter die Abschnitte in lesbarer Breite. */
@Composable
fun SettingsScaffold(title: String, content: @Composable ColumnScope.() -> Unit) {
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    Column(Modifier.fillMaxSize()) {
        SubpageHeader(title, { nav.pop() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = layout.pad)) {
            Column(Modifier.widthIn(max = layout.readable).fillMaxWidth().align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                content()
                BottomBarSpace()
            }
        }
    }
}

/** Ueberschrift eines Abschnitts ("Ton"): klein in der Akzentschrift, mit Abstand zum Abschnitt darueber. */
@Composable
fun SectionTitle(text: String) = FieldLabel(text, Modifier.padding(top = 16.dp))

/** Hinweis unter einem Abschnitt. */
@Composable
fun SectionNote(text: String) {
    if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodyMedium, color = LocalTheme.current.muted, modifier = Modifier.padding(horizontal = 16.dp))
}

/**
 * Zeile als Knopf: Welle beim Tippen, mit dem Fokus (Tastatur) ein heller Rand. Fernseher: ohne Welle und Rand, dort zeigt `SettingsLine` den Fokus
 * als helle Flaeche.
 */
@Composable
internal fun Modifier.rowClick(enabled: Boolean = true, role: Role = Role.Button, label: String? = null, onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    if (LocalLayout.current.isTV) return clickable(interaction, null, enabled = enabled, onClickLabel = label, role = role, onClick = onClick)
    return pressFeedback(interaction, scale = 1f, fade = false, focusShape = RectangleShape)
        .clickable(interaction, ripple(), enabled = enabled, onClickLabel = label, role = role, onClick = onClick)
}

/** Schrift einer Zeile, die auf dem Fernseher den Fokus hat (helle Flaeche): dunkel; sonst null (die Farben der Seite). */
internal val LocalRowInk = compositionLocalOf<Color?> { null }

/**
 * Grundform einer Zeile: 16 seitlich, mindestens 56 hoch (zweizeilig 72 wie die Listen von Android). Fernseher: hat die Zeile (ihr Knopf in
 * `modifier`) den Fokus, wird sie weiss mit dunkler Schrift und leicht groesser (Google TV).
 */
@Composable
internal fun SettingsLine(modifier: Modifier = Modifier, twoLine: Boolean = false, content: @Composable RowScope.() -> Unit) {
    val tv = LocalLayout.current.isTV
    var focused by remember { mutableStateOf(false) }
    val lit = tv && focused
    val scale by animateFloatAsState(if (lit) TvFocus.ROW else 1f, Motion.focus(), label = "rowScale")
    val fill by animateColorAsState(if (lit) Color.White else Color.Transparent, Motion.focus(), label = "rowFill")
    Row(
        (if (tv) Modifier.onFocusChanged { focused = it.hasFocus }.graphicsLayer { scaleX = scale; scaleY = scale }.clip(TvRowShape).background(fill)
        else Modifier)
            .then(modifier).fillMaxWidth().heightIn(min = if (twoLine) 72.dp else 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) { CompositionLocalProvider(LocalRowInk provides if (lit) TvInk else null) { content() } }
}

private val TvRowShape = RoundedCornerShape(12.dp)

/**
 * Titel und Kurzbeschreibung einer Zeile in den Rollen der Listen von Android. `summaryMiddle`: die Kurzbeschreibung nennt eine Adresse und steht auf
 * einer Zeile, zu lang kuerzt sie in der Mitte (Apple 115.9: Anfang und Port bleiben lesbar).
 */
@Composable
internal fun RowText(title: String, summary: String?, modifier: Modifier = Modifier, titleColor: Color? = null, emphasis: Boolean = false, summaryMiddle: Boolean = false) {
    val theme = LocalTheme.current
    val ink = LocalRowInk.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = if (emphasis) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge, color = ink ?: titleColor ?: theme.text)
        if (!summary.isNullOrEmpty()) {
            val style = MaterialTheme.typography.bodyMedium
            val color = ink?.copy(alpha = 0.7f) ?: theme.muted
            if (summaryMiddle) Text(summary, style = style, color = color, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            else Text(summary, style = style, color = color)
        }
    }
}

/** Farbiges Symbol einer Rubrik: Kreis in einem Hauch der Farbe, das Zeichen hell in ihr (wie die Startseite der Einstellungen von Android). */
@Composable
fun SettingsIcon(icon: ImageVector, tint: Color) {
    // Auf der hellen Flaeche des Fokus (Fernseher) das Zeichen dunkler, sonst verschwaende es im hellen Kreis
    val lit = LocalRowInk.current != null
    Box(Modifier.size(40.dp).background(tint.copy(alpha = 0.22f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = lerp(tint, if (lit) Color.Black else Color.White, if (lit) 0.25f else 0.3f), modifier = Modifier.size(22.dp))
    }
}

/** Rubrik der ersten Seite: farbiges Symbol, Titel mit Kurzbeschreibung, rechts der Wert; oeffnet ihre Seite. */
@Composable
fun CategoryRow(title: String, detail: String, icon: ImageVector, tint: Color, value: String? = null, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val large = largeText()
    SettingsLine(Modifier.rowClick(onClick = onClick), twoLine = true) {
        SettingsIcon(icon, tint)
        // Grosse Schrift: der Wert steht unter der Beschreibung, sonst bliebe dem Titel zu wenig Breite (er braeche mitten im Wort)
        RowText(title, if (large && value != null) "$detail\n$value" else detail, Modifier.weight(1f), emphasis = true)
        // Der Wert bricht nie ab ("Nicht verbunden"), die Kurzbeschreibung gibt nach
        if (!large) value?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = LocalRowInk.current?.copy(alpha = 0.7f) ?: theme.muted, maxLines = 1) }
    }
}

/** Schrift ab 130 % (Schriftgroessen der Bedienungshilfen): Zeilen stellen den Wert unter den Titel statt daneben. */
@Composable
internal fun largeText(): Boolean = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f

/**
 * Auswahl aus festen Werten wie in den Einstellungen von Android: Titel mit dem gewaehlten Wert darunter; ein Tipp oeffnet einen Dialog mit
 * Optionsfeldern, die Wahl schliesst ihn.
 */
@Composable
fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.first == selected }?.second ?: options.firstOrNull()?.second.orEmpty()
    SettingsLine(
        Modifier.alpha(if (enabled) 1f else 0.38f).rowClick(enabled, label = stringResource(R.string.choose_x, title)) { open = true },
        twoLine = true,
    ) { RowText(title, current, Modifier.weight(1f)) }
    if (open) ChoiceDialog(title, options, selected, onDismiss = { open = false }) { key ->
        open = false
        if (key != selected) onPick(key)
    }
}

/**
 * Dialog mit Optionsfeldern (eine Wahl schliesst ihn), wie die Auswahllisten in den Einstellungen von Android. Fernseher: die Tafel am rechten Rand,
 * der Fokus liegt auf der gewaehlten Zeile.
 */
@Composable
fun <T> ChoiceDialog(title: String, options: List<Pair<T, String>>, selected: T, onDismiss: () -> Unit, onPick: (T) -> Unit) {
    if (LocalLayout.current.isTV) {
        TvPanel(title, onDismiss) {
            options.forEach { (key, label) -> TvPanelItem(label, { onPick(key) }, checked = key == selected, role = Role.RadioButton) }
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                options.forEach { (key, label) ->
                    val on = key == selected
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                            .selectable(on, role = Role.RadioButton) { onPick(key) }
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = on, onClick = null, modifier = Modifier.padding(start = 4.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge, color = LocalTheme.current.text)
                    }
                }
            }
        },
        confirmButton = { TextButton(stringResource(R.string.cancel), onDismiss) },
    )
}

/** Schalter mit Titel und auf Wunsch Kurzbeschreibung. Die ganze Zeile schaltet (Beruehrflaeche, Fokus, ein Element fuer TalkBack). */
@Composable
fun ToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, detail: String? = null, enabled: Boolean = true) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val tv = LocalLayout.current.isTV
    SettingsLine(
        Modifier.alpha(if (enabled) 1f else 0.38f)
            .then(if (tv) Modifier else Modifier.pressFeedback(interaction, scale = 1f, fade = false, focusShape = RectangleShape))
            .toggleable(checked, interaction, if (tv) null else ripple(), enabled = enabled, role = Role.Switch) {
                haptic.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                onChange(it)
            },
        twoLine = detail != null,
    ) {
        RowText(title, detail, Modifier.weight(1f))
        JcSwitch(checked, null, enabled = enabled)
    }
}

/** Reine Angabe: Titel, darunter der Wert (wie "Info zum Telefon" von Android). */
@Composable
fun InfoRow(title: String, value: String, middle: Boolean = false) {
    SettingsLine(twoLine = true) { RowText(title, value, Modifier.weight(1f), summaryMiddle = middle) }
}

/** Fuge zwischen zwei Zeilen einer Gruppe (Android: schmaler Spalt in der Farbe der Seite statt einer Linie). */
@Composable
fun PlainDivider() = RowDivider()

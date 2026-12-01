package dev.jellycloud.player.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.design.FieldLabel
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcSwitch
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.SubpageHeader

// Bausteine der Einstellungen (Vorlage: SettingsComponents.swift der Apple-App): Seite mit Zurueck und lesbarer Breite, Rubrik-Zeile mit farbigem
// Symbol, Kurzbeschreibung und Wert, Auswahl (Menue mit Haken), Schalter, reine Angabe, Ueberschrift und Hinweis eines Abschnitts. Eine Zeile, die
// gerade nichts bewirkt, bleibt sichtbar, ist ausgeschaltet, und der Hinweis darunter sagt warum (Apple: Audit der Einstellungen, K1).

/** Eine Unterseite der Einstellungen: Kopf mit Zurueck, darunter die Abschnitte in lesbarer Breite. */
@Composable
fun SettingsScaffold(title: String, content: @Composable ColumnScope.() -> Unit) {
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    Column(Modifier.fillMaxSize()) {
        SubpageHeader(title, { nav.pop() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = layout.pad)) {
            Column(Modifier.widthIn(max = layout.readable).fillMaxWidth().align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                content()
                BottomBarSpace()
            }
        }
    }
}

/** Ueberschrift eines Abschnitts ("TON"). */
@Composable
fun SectionTitle(text: String) = FieldLabel(text.uppercase())

/** Hinweis unter einem Abschnitt. */
@Composable
fun SectionNote(text: String) {
    if (text.isNotBlank()) Text(text, style = JcType.footnote, color = LocalTheme.current.muted, modifier = Modifier.padding(horizontal = 6.dp))
}

/** Farbiges Symbol einer Rubrik (wie SettingsIcon der Apple-App). */
@Composable
fun SettingsIcon(icon: ImageVector, tint: Color) {
    Box(Modifier.size(30.dp).background(tint, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

/** Rubrik der ersten Seite: farbiges Symbol, Titel mit Kurzbeschreibung, rechts der Wert; oeffnet ihre Seite. */
@Composable
fun CategoryRow(title: String, detail: String, icon: ImageVector, tint: Color, value: String? = null, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).pressFeedback(interaction, 0.98f, focusShape = RoundedCornerShape(12.dp))
            .clickable(interaction, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SettingsIcon(icon, tint)
        val large = largeText()
        Column(Modifier.weight(1f)) {
            Text(title, style = JcType.body.copy(fontWeight = FontWeight.SemiBold), color = theme.text)
            Text(detail, style = JcType.footnote, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // Grosse Schrift: der Wert steht unter dem Titel, sonst bliebe dem Titel zu wenig Breite (er braeche mitten im Wort)
            if (large) value?.let { Text(it, style = JcType.subheadline, color = theme.muted) }
        }
        // Der Wert bricht nie ab ("Nicht verbunden"), die Kurzbeschreibung gibt nach
        if (!large) value?.let { Text(it, style = JcType.subheadline, color = theme.muted, maxLines = 1) }
        Icon(JcIcons.ChevronRight, null, tint = theme.faint, modifier = Modifier.size(18.dp))
    }
}

/** Schrift ab 130 % (Schriftgroessen der Bedienungshilfen): Zeilen stellen den Wert unter den Titel statt daneben. */
@Composable
internal fun largeText(): Boolean = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f

/** Auswahl aus festen Werten: Titel links, gewaehlter Wert rechts; ein Tipp oeffnet ein Menue mit Haken am gewaehlten. */
@Composable
fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, enabled: Boolean = true) {
    val theme = LocalTheme.current
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val current = options.firstOrNull { it.first == selected }?.second ?: options.firstOrNull()?.second.orEmpty()
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).alpha(if (enabled) 1f else 0.45f)
                .pressFeedback(interaction, 0.98f, focusShape = RoundedCornerShape(12.dp))
                .clickable(interaction, null, enabled = enabled, role = Role.Button, onClickLabel = "$title wählen") { open = true }
                .semantics { stateDescription = current }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (largeText()) {
                // Grosse Schrift: Wert unter dem Titel (wie die Zeilen des Systems bei Schriftgroessen der Bedienungshilfen)
                Column(Modifier.weight(1f)) {
                    Text(title, style = JcType.body, color = theme.text)
                    Text(current, style = JcType.subheadline, color = theme.muted)
                }
            } else {
                Text(title, style = JcType.body, color = theme.text, modifier = Modifier.weight(1f))
                Text(current, style = JcType.subheadline, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
            }
            Icon(JcIcons.ChevronDown, null, tint = theme.faint, modifier = Modifier.size(16.dp))
        }
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(20.dp), containerColor = theme.surface2) {
            options.forEach { (key, label) ->
                DropdownMenuItem(
                    text = { Text(label, style = JcType.body, color = theme.text) },
                    trailingIcon = { if (key == selected) Icon(JcIcons.Check, null, tint = theme.text, modifier = Modifier.size(18.dp)) },
                    onClick = { open = false; if (key != selected) onPick(key) },
                )
            }
        }
    }
}

/** Schalter mit Titel und auf Wunsch Kurzbeschreibung; buendig mit den Auswahl-Zeilen (ohne Symbolplatz). */
@Composable
fun ToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, detail: String? = null, enabled: Boolean = true) {
    val theme = LocalTheme.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    // Die ganze Zeile schaltet (Beruehrflaeche, Fokus mit der Fernbedienung, ein Element fuer TalkBack: Titel, Hinweis, Schalter an/aus)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).alpha(if (enabled) 1f else 0.45f)
            .pressFeedback(interaction, 0.98f, focusShape = RoundedCornerShape(12.dp))
            .toggleable(checked, interaction, indication = null, enabled = enabled, role = Role.Switch) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOn)
                onChange(it)
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = JcType.body, color = theme.text)
            if (detail != null) Text(detail, style = JcType.footnote, color = theme.muted)
        }
        JcSwitch(checked, null, enabled = enabled)
    }
}

/** Reine Angabe: Titel links, Wert rechts (oder darunter, wenn er lang ist). */
@Composable
fun InfoRow(title: String, value: String, below: Boolean = false) {
    val theme = LocalTheme.current
    if (below || largeText()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = JcType.body, color = theme.text)
            Text(value, style = JcType.footnote, color = theme.muted)
        }
    } else {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = JcType.body, color = theme.text, modifier = Modifier.weight(1f))
            Text(value, style = JcType.subheadline, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 240.dp))
        }
    }
}

/** Trennlinie zwischen Zeilen ohne Symbol. */
@Composable
fun PlainDivider() = androidx.compose.material3.HorizontalDivider(color = LocalTheme.current.line, modifier = Modifier.padding(start = 14.dp))

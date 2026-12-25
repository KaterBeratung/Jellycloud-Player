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
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.design.FieldLabel
import dev.jellycloud.player.design.JcSwitch
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.TextButton
import dev.jellycloud.player.design.TvChevron
import dev.jellycloud.player.design.TvInk
import dev.jellycloud.player.design.fadesUnderHeader
import dev.jellycloud.player.design.focusMemorySlot
import dev.jellycloud.player.design.pressFeedback
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.focusable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.SubpageHeader

// Bausteine der Einstellungen im Stil von Android (Material 3, Plan 8 M1): Gruppen mit grossen runden Ecken und schmalen Fugen zwischen den Zeilen,
// Abschnittstitel in der Akzentschrift, Zeilen mit Welle beim Tippen; eine Auswahl oeffnet einen Dialog mit Optionsfeldern. Eine Zeile, die gerade
// nichts bewirkt, bleibt sichtbar, ist ausgeschaltet, und der Hinweis darunter sagt warum (Audit der Einstellungen, K1).

/**
 * Eine Unterseite der Einstellungen: Kopf mit Zurueck, darunter die Abschnitte in lesbarer Breite. Fernseher: wie die Einstellungen von tvOS
 * (`TvSettingsScaffold`), links `aside` (die Rubrik der Seite), auf der ersten Seite (`root`) das der Zeile mit dem Fokus.
 */
@Composable
fun SettingsScaffold(
    title: String,
    aside: SettingsAside? = null,
    root: Boolean = false,
    /** Bloecke kommen und gehen (Seerr: Felder nach dem Verbinden): die Seite gleitet in die neue Hoehe. */
    animateSize: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    if (layout.isTV) {
        TvSettingsScaffold(title, aside, root, content)
        return
    }
    Column(Modifier.fillMaxSize()) {
        SubpageHeader(title, { nav.pop() })
        // Mit offener Tastatur endet die Seite ueber ihr (Apple 147.21): das Feld mit der Einfuegemarke bleibt im Bild, der Knopf darunter laesst sich
        // herrollen. Bis 1.2.101 reichte die Seite unter die Tastatur, "Verbinden" in den Seerr-Einstellungen lag auf kleinen Handys dahinter
        val scroll = rememberScrollState()
        Column(Modifier.fillMaxSize().imePadding().fadesUnderHeader(scroll).verticalScroll(scroll).padding(horizontal = layout.pad)) {
            Column(Modifier.widthIn(max = layout.readable).fillMaxWidth().align(Alignment.CenterHorizontally)
                .then(if (animateSize) Modifier.animateContentSize() else Modifier), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                content()
                BottomBarSpace()
            }
        }
    }
}

/** Ueberschrift eines Abschnitts ("Ton"): klein in der Akzentschrift, mit Abstand zum Abschnitt darueber. */
@Composable
fun SectionTitle(text: String) = FieldLabel(text, Modifier.padding(top = 16.dp))

/**
 * Hinweis unter einem Abschnitt, der nicht zu dessen Zeilen gehoert (etwa unter Feldern und Knoepfen). Zu Zeilen gehoert er in `SettingsGroup(note)`:
 * auf dem Fernseher steht er dann links, solange eine von ihnen den Fokus hat.
 */
@Composable
fun SectionNote(text: String) {
    if (text.isBlank()) return
    val tv = LocalLayout.current.isTV
    Text(text, style = if (tv) TvRowDetail else MaterialTheme.typography.bodyMedium, color = LocalTheme.current.muted,
        modifier = Modifier.padding(horizontal = if (tv) 15.dp else 16.dp))
}

/**
 * Flaeche eines eigenen Blocks in einer Gruppe (Akzentfarben, Regler, Reihen der Startseite): auf dem Fernseher dieselbe durchscheinende Flaeche wie
 * eine Zeile (Apple `GlassRowBackground`), und hat etwas darin den Fokus, steht der Hinweis der Gruppe links; sonst nichts (die Gruppe traegt die
 * Flaeche).
 */
@Composable
internal fun Modifier.settingsBlock(): Modifier {
    if (!LocalLayout.current.isTV) return this
    val page = LocalTvAside.current
    val note = LocalSectionNote.current
    return onFocusChanged { if (it.hasFocus) page?.report(null, note) }.background(TvRowSurface, TvRowShape)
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
 * Grundform einer Zeile: 16 seitlich, mindestens 56 hoch (zweizeilig 72 wie die Listen von Android). Fernseher (Apple `TVSettingsRowStyle`): eine
 * durchscheinende, gerundete Flaeche; hat die Zeile (ihr Knopf in `modifier`) den Fokus, wird sie weiss mit dunkler Schrift, leicht groesser und
 * hebt sich mit Schatten. Mit dem Fokus meldet sie, was links stehen soll: `aside` (erste Seite) bzw. `explanation`, sonst den Hinweis ihres
 * Abschnitts. `info`: eine reine Angabe; auf dem Fernseher nimmt sie trotzdem den Fokus (Apple `SettingsInfoRow`), sonst kaeme die Fernbedienung
 * nicht zu ihr und die Seite rollte nicht.
 */
@Composable
internal fun SettingsLine(
    modifier: Modifier = Modifier,
    twoLine: Boolean = false,
    aside: SettingsAside? = null,
    explanation: String? = null,
    info: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val tv = LocalLayout.current.isTV
    if (!tv) {
        Row(
            modifier.fillMaxWidth().heightIn(min = if (twoLine) 72.dp else 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) { CompositionLocalProvider(LocalRowInk provides null) { content() } }
        return
    }
    val page = LocalTvAside.current
    val note = LocalSectionNote.current
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) TvSettingsRowScale else 1f, Motion.focus(), label = "rowScale")
    val fill by animateColorAsState(if (focused) Color.White else TvRowSurface, Motion.focus(), label = "rowFill")
    val lift by animateDpAsState(if (focused) 8.dp else 0.dp, Motion.focus(), label = "rowLift")
    Row(
        Modifier.onFocusChanged {
            focused = it.hasFocus
            if (it.hasFocus) page?.report(aside, explanation ?: note)
        }
            .graphicsLayer { scaleX = scale; scaleY = scale; shadowElevation = lift.toPx(); shape = TvRowShape; clip = true }
            .background(fill)
            .then(modifier)
            .then(if (info) Modifier.semantics(mergeDescendants = true) { }.focusable() else Modifier)
            .fillMaxWidth().heightIn(min = 34.dp).padding(horizontal = 15.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) { CompositionLocalProvider(LocalRowInk provides if (focused) TvInk else null) { content() } }
}

/** Zeile auf dem Fernseher: Rundung 16 (Apple 32 pt), Flaeche 12,5 % Weiss, mit dem Fokus 1,02 groesser. */
private val TvRowShape = RoundedCornerShape(16.dp)
private val TvRowSurface = Color.White.copy(alpha = 0.125f)
private const val TvSettingsRowScale = 1.02f

/**
 * Beschriftung einer Zeile, die auf eine weitere Seite fuehrt, auf dem Fernseher (Apple `SettingsLinkLabel`): Titel, rechts der Stand gedaempft und
 * der Pfeil. `strong`: Rubrik der ersten Seite (halbfett).
 */
@Composable
internal fun RowScope.TvLinkLabel(title: String, value: String?, strong: Boolean = false) {
    val theme = LocalTheme.current
    val ink = LocalRowInk.current
    Text(title, style = if (strong) TvRowTitleStrong else TvRowTitle, color = ink ?: theme.text, modifier = Modifier.weight(1f))
    value?.let { Text(it, style = TvRowDetail, color = ink?.copy(alpha = 0.7f) ?: theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 180.dp)) }
    TvChevron(ink ?: theme.text)
}

/**
 * Titel und Kurzbeschreibung einer Zeile in den Rollen der Listen von Android. `summaryMiddle`: die Kurzbeschreibung nennt eine Adresse und steht auf
 * einer Zeile, zu lang kuerzt sie in der Mitte (Apple 115.9: Anfang und Port bleiben lesbar).
 */
@Composable
internal fun RowText(title: String, summary: String?, modifier: Modifier = Modifier, titleColor: Color? = null, emphasis: Boolean = false, summaryMiddle: Boolean = false) {
    val theme = LocalTheme.current
    val ink = LocalRowInk.current
    val tv = LocalLayout.current.isTV
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val titleStyle = when {
            tv -> if (emphasis) TvRowTitleStrong else TvRowTitle
            emphasis -> MaterialTheme.typography.titleMedium
            else -> MaterialTheme.typography.bodyLarge
        }
        // `titleColor` (Abmelden in Rot) gilt auch auf der hellen Flaeche des Fokus; der Aufrufer waehlt dafuer den dunkleren Ton
        // Ein Wort, das allein nicht in die Zeile passt (grosse Schrift), trennt an der Silbe statt mitten darin ("Datenschutzerklä/rung")
        Text(title, style = titleStyle.copy(hyphens = Hyphens.Auto), color = titleColor ?: ink ?: theme.text)
        if (!summary.isNullOrEmpty()) {
            val style = if (tv) TvRowDetail else MaterialTheme.typography.bodyMedium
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

/**
 * Rubrik der ersten Seite: farbiges Symbol, Titel mit Kurzbeschreibung, rechts der Wert; oeffnet ihre Seite. Fernseher (Apple TV): Titel, Wert und
 * Pfeil; Symbol und Kurzbeschreibung stehen gross links, solange die Zeile den Fokus hat. Zurueck von ihrer Seite liegt er wieder auf ihr
 * (`focusMemorySlot`; bis 1.2.127 auf der ersten Zeile).
 */
@Composable
fun CategoryRow(title: String, category: SettingsCategory, value: String? = null, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val large = largeText()
    val detail = category.detail?.let { stringResource(it) }.orEmpty()
    if (LocalLayout.current.isTV) {
        SettingsLine(Modifier.focusMemorySlot("settings-" + category.name).rowClick(onClick = onClick), aside = category.aside()) { TvLinkLabel(title, value, strong = true) }
        return
    }
    SettingsLine(Modifier.rowClick(onClick = onClick), twoLine = true) {
        SettingsIcon(category.icon, category.tint)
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
    var open by rememberSaveable { mutableStateOf(false) }
    val current = options.firstOrNull { it.first == selected }?.second ?: options.firstOrNull()?.second.orEmpty()
    val tv = LocalLayout.current.isTV
    SettingsLine(
        Modifier.alpha(if (enabled) 1f else 0.38f).rowClick(enabled, label = stringResource(R.string.choose_x, title)) { open = true },
        twoLine = true,
    ) {
        // Fernseher: Titel, rechts der Wert und der Pfeil zur Seite der Auswahl
        if (tv) TvLinkLabel(title, current) else RowText(title, current, Modifier.weight(1f))
    }
    if (open) ChoiceDialog(title, options, selected, onDismiss = { open = false }) { key ->
        open = false
        if (key != selected) onPick(key)
    }
}

/**
 * Dialog mit Optionsfeldern (eine Wahl schliesst ihn), wie die Auswahllisten in den Einstellungen von Android. Fernseher: eine eigene Seite
 * (`TvChoicePage`, Apple TV `ChoiceList`), der Fokus liegt auf der gewaehlten Zeile.
 */
@Composable
fun <T> ChoiceDialog(title: String, options: List<Pair<T, String>>, selected: T, onDismiss: () -> Unit, onPick: (T) -> Unit) {
    if (LocalLayout.current.isTV) {
        TvChoicePage(title, options, selected, onDismiss, onPick)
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

/**
 * Schalter mit Titel und auf Wunsch Kurzbeschreibung. Die ganze Zeile schaltet (Beruehrflaeche, Fokus, ein Element fuer TalkBack). Fernseher in einer
 * Rubrik (Apple `SettingsToggle`): die Kurzbeschreibung steht links unter dem Symbol, solange die Zeile den Fokus hat; TalkBack liest sie nach dem
 * Titel.
 */
@Composable
fun ToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, detail: String? = null, enabled: Boolean = true) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val tv = LocalLayout.current.isTV
    val aside = tv && LocalTvAside.current != null && detail != null
    SettingsLine(
        Modifier.alpha(if (enabled) 1f else 0.38f)
            .then(if (tv) Modifier else Modifier.pressFeedback(interaction, scale = 1f, fade = false, focusShape = RectangleShape))
            .toggleable(checked, interaction, if (tv) null else ripple(), enabled = enabled, role = Role.Switch) {
                haptic.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                onChange(it)
            }
            .then(if (aside) Modifier.semantics { contentDescription = "$title. $detail" } else Modifier),
        twoLine = detail != null && !aside,
        explanation = if (aside) detail else null,
    ) {
        RowText(title, if (aside) null else detail, Modifier.weight(1f))
        // Fernseher: der Stand in Worten wie in den Einstellungen von tvOS (die Zeile schaltet mit einem Druck)
        if (tv) Text(stringResource(if (checked) R.string.on else R.string.off), style = TvRowDetail,
            color = LocalRowInk.current?.copy(alpha = 0.7f) ?: LocalTheme.current.muted)
        else JcSwitch(checked, null, enabled = enabled)
    }
}

/**
 * Reine Angabe: Titel, darunter der Wert (wie "Info zum Telefon" von Android). Fernseher (Apple `SettingsInfoRow`): der Wert gedaempft rechts neben
 * dem Titel, hoechstens zwei Zeilen; die Zeile nimmt den Fokus.
 */
@Composable
fun InfoRow(title: String, value: String, middle: Boolean = false) {
    if (LocalLayout.current.isTV) {
        SettingsLine(info = true) {
            val theme = LocalTheme.current
            val ink = LocalRowInk.current
            Text(title, style = TvRowTitle, color = ink ?: theme.text)
            Text(value, style = TvRowDetail, color = ink?.copy(alpha = 0.7f) ?: theme.muted, textAlign = TextAlign.End,
                maxLines = if (middle) 1 else 2, overflow = if (middle) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        return
    }
    SettingsLine(twoLine = true) { RowText(title, value, Modifier.weight(1f), summaryMiddle = middle) }
}

/** Fuge zwischen zwei Zeilen einer Gruppe (Android: schmaler Spalt in der Farbe der Seite statt einer Linie). */
@Composable
fun PlainDivider() = RowDivider()

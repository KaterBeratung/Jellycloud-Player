package dev.jellycloud.player.design

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp

// Weitere Bedienelemente im Stil von Android (Material 3, Plan 8 M1): Schalter, Segmente, Auswahl-Chips. Mit dem Fokus (Fernbedienung, Tastatur)
// wachsen sie leicht und bekommen einen hellen Rand wie die Knoepfe.

/**
 * Schalter von Material 3 (an: Spur in der Primaerfarbe, Knopf mit Haken), mit leichter Haptik beim Umschalten. `onCheckedChange = null`: nur das
 * Bild des Schalters, die Zeile darum schaltet (`ToggleRow`: ganze Zeile als Beruehrflaeche und ein Element fuer TalkBack).
 */
@Composable
fun JcSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true, label: String? = null) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange?.let { change ->
            { on: Boolean ->
                haptic.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                change(on)
            }
        },
        modifier = modifier
            .then(if (onCheckedChange == null) Modifier else Modifier.pressFeedback(interaction, scale = 1f, fade = false))
            .then(if (label != null && onCheckedChange != null) Modifier.semantics { contentDescription = label } else Modifier),
        thumbContent = if (checked) {
            { Icon(JcIcons.Check, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
        } else null,
        enabled = enabled,
        // Der Haken in der Primaerfarbe auf dem Knopf (onPrimary): so steht er bei jeder Akzentfarbe deutlich (Vorgabe von M3 ist onPrimaryContainer,
        // das hier hell ist und auf dem hellen Knopf verschwindet)
        colors = SwitchDefaults.colors(checkedIconColor = MaterialTheme.colorScheme.primary),
        interactionSource = interaction,
    )
}

/**
 * Segment-Schalter von Material 3: die Wahl tonal gefuellt, ohne Haken und mit schmalem Rand (vier Segmente passen auf ein Handy; mit den 12 dp von
 * Material stand unter "Problem melden" sonst "Unterti…" und "Sonsti…"). Passt ein Wort trotzdem nicht (320 dp, grosse Schrift), wird es kleiner.
 * Fernseher: dieselben Reiter wie bei den Staffeln (`TabChips`); in der Leiste von Material war dort kaum zu sehen, wo der Fokus liegt.
 */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    if (LocalLayout.current.isTV) return TabChips(options, selected, onSelect, modifier)
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (value, title) ->
            val interaction = remember { MutableInteractionSource() }
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .pressFeedback(interaction, scale = 1f, fade = false, focusShape = SegmentedButtonDefaults.itemShape(i, options.size)),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                interactionSource = interaction,
                icon = {},
            ) {
                CappedFontScale {
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = LocalTextStyle.current.fontSize, stepSize = 0.5.sp))
                }
            }
        }
    }
}

/** Auswahl-Chips in einer waagerechten Reihe (Staffeln): die gewaehlte tonal gefuellt mit Haken. */
@Composable
fun <T> TabChips(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(0.dp)) {
    // Fernseher: Reiter wie in der Leiste oben (gewaehlter mit 10 % Weiss, mit dem Fokus weiss mit dunkler Schrift)
    if (LocalLayout.current.isTV) {
        val theme = LocalTheme.current
        val chosen = remember { FocusRequester() }
        val hasChosen = selected != null && options.any { it.first == selected }
        Row(
            // Der Reiter mit dem Fokus waechst: der Rollbereich ragt beidseits etwas hinaus, sonst schnitte seine Kante den ersten und den letzten an
            modifier.layout { measurable, constraints ->
                val room = 8.dp.roundToPx()
                val row = measurable.measure(constraints.offset(horizontal = 2 * room))
                layout((row.width - 2 * room).coerceAtLeast(0), row.height) { row.place(-room, 0) }
            }.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp).padding(contentPadding)
                // Wer von oben oder unten in die Reihe kommt, landet auf der gewaehlten Staffel, nicht auf der naechstgelegenen (Apple 115.8: "hoch"
                // von "Erneut versuchen" fuehrt zum Staffelmenue); erst als Fokusgruppe greift das
                .focusProperties { onEnter = { if (hasChosen) runCatching { chosen.requestFocus() } } }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, title) ->
                val on = value == selected
                TvSurface({ onSelect(value) }, Modifier.heightIn(min = 36.dp).then(if (on) Modifier.focusRequester(chosen) else Modifier).semantics { this.selected = on },
                    true, CircleShape, TvFocus.BUTTON,
                    container = if (on) TvFill else Color.Transparent, content = if (on) theme.text else theme.muted, role = Role.Tab) { ink ->
                    Text(title, style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1, modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
        }
        return
    }
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (value, title) ->
            val on = value == selected
            val interaction = remember { MutableInteractionSource() }
            FilterChip(
                selected = on,
                onClick = { onSelect(value) },
                label = { CappedFontScale { Text(title, maxLines = 1) } },
                modifier = Modifier.pressFeedback(interaction, scale = 1f, fade = false, focusShape = RoundedCornerShape(8.dp)),
                leadingIcon = if (on) {
                    { Icon(JcIcons.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
                } else null,
                interactionSource = interaction,
            )
        }
    }
}

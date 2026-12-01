package dev.jellycloud.player.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// Weitere Bedienelemente der Windows-App (app.css .switch, .segmented, .tab), mit den Bewegungen aus Motion.

/** Schalter: 46 x 28, an in kraeftigem Gruen (nie die Akzentfarbe), weisser Knopf mit Schatten; mit leichter Haptik beim Umschalten. */
@Composable
fun JcSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true, label: String? = null) {
    val theme = LocalTheme.current
    val haptic = LocalHapticFeedback.current
    val track by animateColorAsState(if (checked) JcTheme.SwitchOn else theme.surface3, Motion.move(), label = "switchTrack")
    val x by animateDpAsState(if (checked) 18.dp else 0.dp, Motion.move(), label = "switchThumb")
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            // Allein stehend (mit eigener Aktion) mindestens 48 dp Beruehrflaeche; in einer schaltenden Zeile ist die Zeile die Flaeche
            .then(if (onCheckedChange != null) Modifier.minimumInteractiveComponentSize() else Modifier)
            .size(46.dp, 28.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .background(track, RoundedCornerShape(50))
            .border(1.dp, theme.line2, RoundedCornerShape(50))
            // Ohne eigene Aktion nur das Bild des Schalters: die Zeile darum schaltet (`ToggleRow`, ganze Zeile als Beruehrflaeche und ein Element fuer TalkBack)
            .then(if (onCheckedChange == null) Modifier else Modifier.toggleable(checked, interaction, indication = null, enabled = enabled, role = Role.Switch) {
                haptic.performHapticFeedback(HapticFeedbackType.ToggleOn)
                onCheckedChange(it)
            })
            .padding(2.dp),
    ) {
        Box(Modifier.offset(x = x).size(22.dp).shadow(3.dp, CircleShape).background(Color.White, CircleShape))
    }
}

/** Segment-Schalter: Glaskapsel mit einer Akzentflaeche, die zur Wahl gleitet. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    BoxWithConstraints(modifier.fillMaxWidth().height(40.dp).glass(RoundedCornerShape(50)).padding(3.dp)) {
        val cell = maxWidth / options.size
        val offset by animateDpAsState(cell * index, Motion.move(), label = "segment")
        Box(
            Modifier.offset(x = offset).width(cell).fillMaxHeight()
                .shadow(6.dp, RoundedCornerShape(50), ambientColor = theme.accent, spotColor = theme.accent)
                .drawBehind {
                    val o = RoundedCornerShape(50).createOutline(size, layoutDirection, this)
                    drawOutline(o, Brush.verticalGradient(listOf(lerp(theme.accent, Color.White, 0.12f), theme.accent)))
                },
        )
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEachIndexed { i, (value, title) ->
                val on = i == index
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .selectable(on, remember { MutableInteractionSource() }, null, role = Role.Tab) { onSelect(value) },
                    contentAlignment = Alignment.Center,
                ) {
                    CappedFontScale {
                        Text(title, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = if (on) theme.ink else theme.muted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Reiter als Kapseln in einer waagerechten Reihe (Staffeln, Bibliotheken): die gewaehlte in der Akzentfarbe. */
@Composable
fun <T> TabChips(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(0.dp)) {
    val theme = LocalTheme.current
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (value, title) ->
            val on = value == selected
            val interaction = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .pressFeedback(interaction)
                    .defaultMinSize(minHeight = 38.dp)
                    .then(
                        if (on) Modifier.shadow(6.dp, RoundedCornerShape(50), ambientColor = theme.accent, spotColor = theme.accent)
                            .background(Brush.verticalGradient(listOf(lerp(theme.accent, Color.White, 0.14f), theme.accent)), RoundedCornerShape(50))
                            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(50))
                        else Modifier.glass(RoundedCornerShape(50))
                    )
                    .selectable(on, interaction, null, role = Role.Tab) { onSelect(value) }
                    .padding(horizontal = 18.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                CappedFontScale {
                    Text(title, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = if (on) theme.ink else theme.muted, maxLines = 1)
                }
            }
        }
    }
}

/** Punkt fuer Ungelesenes (Mitteilungen): das Rot der Kennzeichen. */
@Composable
fun UnreadDot(modifier: Modifier = Modifier) {
    Box(modifier.size(9.dp).background(JcTheme.Badge, CircleShape))
}

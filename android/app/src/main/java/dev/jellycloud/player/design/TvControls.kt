package dev.jellycloud.player.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Bedienelemente auf dem Fernseher (Plan 8 T1, Vorbild Google TV und Swiftly Player): ohne Fokus eine zurueckhaltende Flaeche (10 % Weiss), mit dem
// Fokus weiss mit dunkler Schrift und leicht vergroessert; kein Rand, keine Welle (bedient wird mit der Fernbedienung, nie durch Beruehren).

/** Schrift und Symbole auf der hellen Flaeche des Fokus. */
val TvInk = Color(0xff12131a)

/** Flaeche eines Bedienelements ohne Fokus. */
val TvFill = Color.White.copy(alpha = 0.1f)

/** Vergroesserung mit dem Fokus: Knoepfe, runde Symbolknoepfe, Listenzeilen; beim Druecken etwas kleiner. */
object TvFocus {
    const val BUTTON = 1.06f
    /** Hauptknopf (immer weiss): zeigt den Fokus nur durch Groesse und Schatten, deutlicher (Apple TV `PrimaryLift`). */
    const val PRIMARY = 1.08f
    const val ICON = 1.1f
    const val ROW = 1.03f
    const val PRESS = 0.97f
}

/**
 * Knopfflaeche auf dem Fernseher. `container`/`content`: Flaeche und Schrift ohne Fokus; mit dem Fokus `focusContainer`/`focusContent`. Gesperrt
 * nimmt der Knopf keinen Fokus an und ist blass. `lift`: ein Schatten darunter, mit dem Fokus tiefer (Hauptknopf, der sich nicht umfaerbt). `body`
 * bekommt die Schriftfarbe (auch als `LocalContentColor`).
 */
@Composable
internal fun TvSurface(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    focusScale: Float,
    container: Color,
    content: Color,
    focusContainer: Color = Color.White,
    focusContent: Color = TvInk,
    role: Role = Role.Button,
    lift: Boolean = false,
    body: @Composable (ink: Color) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) TvFocus.PRESS else if (focused) focusScale else 1f, Motion.focus(), label = "tvScale")
    val fill by animateColorAsState(if (focused) focusContainer else container, Motion.focus(), label = "tvFill")
    val ink by animateColorAsState(if (focused) focusContent else content, Motion.focus(), label = "tvInk")
    // Apple TV: ohne Fokus ein leichter Schatten (8 pt), mit dem Fokus ein tiefer (24 pt)
    val elevation by animateDpAsState(if (!lift) 0.dp else if (focused) 12.dp else 3.dp, Motion.focus(), label = "tvLift")
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.38f
                if (lift) {
                    shadowElevation = elevation.toPx()
                    this.shape = shape
                }
            }
            .clip(shape)
            .background(fill)
            .clickable(interaction, indication = null, enabled = enabled, role = role, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { CompositionLocalProvider(LocalContentColor provides ink) { body(ink) } }
}

/** Altersfreigabe als umrandete Marke hinter den Angaben (Apple TV `TVRatingBadge`), in der Farbe der Zeile, in der sie steht. */
@Composable
fun TvRatingBadge(text: String, ink: Color) {
    Text(text, style = TextStyle(fontSize = JcType.tvPoints(19f), fontWeight = FontWeight.Bold), color = ink, maxLines = 1, softWrap = false,
        modifier = Modifier.border(1.dp, ink, RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
}

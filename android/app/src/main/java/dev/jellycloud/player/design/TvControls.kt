package dev.jellycloud.player.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
 * nimmt der Knopf keinen Fokus an und ist blass; wird er es, waehrend der Fokus auf ihm liegt (nichts mehr zurueckzusetzen, die Reihe steht oben),
 * behaelt er ihn ohne Wirkung, bis er weitergeht. Bis 1.2.127 stand der Fokus dann nirgends, und der naechste Druck begann wieder oben auf der Seite.
 * `lift`: ein Schatten darunter, mit dem Fokus tiefer (Hauptknopf, der sich nicht umfaerbt). `body` bekommt die Schriftfarbe (auch als
 * `LocalContentColor`).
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
    val scale by animateFloatAsState(if (pressed && enabled) TvFocus.PRESS else if (focused) focusScale else 1f, Motion.focus(), label = "tvScale")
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
            .clickable(interaction, indication = null, enabled = enabled || focused, role = role) { if (enabled) onClick() }
            .semantics { if (!enabled) disabled() },
        contentAlignment = Alignment.Center,
    ) { CompositionLocalProvider(LocalContentColor provides ink) { body(ink) } }
}

/**
 * Heller Platz hinter Text, der den Fokus annimmt (Apple TV `TVPlatterButtonStyle`): ohne Fokus unsichtbar, mit ihm die Schriftfarbe zu 16 % und
 * leicht angehoben (1,015). Fuer Text als Bedienelement: aufklappbare Handlung, Angaben einer Folge.
 */
fun Modifier.tvPlatter(interaction: InteractionSource, radius: Dp): Modifier = composed {
    val theme = LocalTheme.current
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.015f else 1f, Motion.focus(), label = "platterScale")
    val fill by animateColorAsState(theme.text.copy(alpha = if (focused) 0.16f else 0f), Motion.focus(), label = "platter")
    graphicsLayer { scaleX = scale; scaleY = scale }.clip(RoundedCornerShape(radius)).background(fill)
}

/**
 * Glasfeld auf dem Fernseher (Apple TV `GlassPanelButtonStyle`, Plan-Apple-B118 TV2c): Inhalt auf Glas, der den Fokus annimmt, damit die
 * Fernbedienung ihn erreicht und die Seite zu ihm rollt (Informationen, Staffeln bei Seerr, Biografie). Mit dem Fokus heller (12 % Weiss), ein heller
 * Rand (60 %) und leicht vergroessert (1,02); die Schrift bleibt hell, er wird nicht weiss wie ein Knopf. Kein Schatten: unter dem durchscheinenden
 * Glas daempfte er die Flaeche selbst. `onClick` null: nur zum Lesen, fuer die Bedienungshilfen dann ein Block statt eines Knopfs.
 */
@Composable
fun TvGlassPanel(
    modifier: Modifier = Modifier, radius: Dp = 16.dp, onClick: (() -> Unit)? = null, onClickLabel: String? = null, content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = remember(radius) { RoundedCornerShape(radius) }
    val scale by animateFloatAsState(if (focused) 1.02f else 1f, Motion.focus(), label = "panelScale")
    val lit by animateFloatAsState(if (focused) 1f else 0f, Motion.focus(), label = "panelLit")
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .glass(shape)
            .drawBehind {
                if (lit > 0f) {
                    val outline = shape.createOutline(size, layoutDirection, this)
                    drawOutline(outline, Color.White.copy(alpha = 0.12f * lit))
                    drawOutline(outline, Color.White.copy(alpha = 0.6f * lit), style = Stroke(1.5.dp.toPx()))
                }
            }
            .then(
                if (onClick != null) Modifier.clickable(interaction, null, role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
                else Modifier.focusable(interactionSource = interaction).semantics(mergeDescendants = true) {},
            ),
    ) { content() }
}

/**
 * Fernseher: Reihentitel, der zur ganzen Bibliothek fuehrt (Apple TV `RowTitleButtonStyle`): ohne Fokus nur Titel und Pfeil wie jede Ueberschrift,
 * mit dem Fokus eine weisse Kapsel (94 %) mit dunkler Schrift, nach rechts vergroessert (1,05, der Anfang bleibt stehen). Die Kapsel ragt links um
 * ihren Innenabstand ueber den Rand der Seite hinaus, der Titel steht buendig mit den Karten darunter.
 */
@Composable
fun TvRowTitleButton(title: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) TvFocus.PRESS else if (focused) 1.05f else 1f, Motion.focus(), label = "titleScale")
    val lit by animateFloatAsState(if (focused) 1f else 0f, Motion.focus(), label = "titleLit")
    val ink by animateColorAsState(if (focused) TvInk else theme.text, Motion.focus(), label = "titleInk")
    val chevron by animateColorAsState(if (focused) TvInk.copy(alpha = 0.6f) else theme.muted, Motion.focus(), label = "titleChevron")
    Row(
        modifier.offset(x = -ROW_TITLE_INSET)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
                shadowElevation = 8.dp.toPx() * lit
                shape = CircleShape
            }
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.94f * lit))
            .clickable(interaction, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = ROW_TITLE_INSET, vertical = 5.dp)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = JcType.rowTitle, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Icon(JcIcons.ChevronRight, null, tint = chevron, modifier = Modifier.size(16.dp))
    }
}

/** Innenabstand der Kapsel eines Reihentitels (Apple TV 26 Punkte). */
private val ROW_TITLE_INSET = 13.dp

/** Altersfreigabe als umrandete Marke hinter den Angaben (Apple TV `TVRatingBadge`), in der Farbe der Zeile, in der sie steht. */
@Composable
fun TvRatingBadge(text: String, ink: Color) {
    Text(text, style = TextStyle(fontSize = JcType.tvPoints(19f), fontWeight = FontWeight.Bold), color = ink, maxLines = 1, softWrap = false,
        modifier = Modifier.border(1.dp, ink, RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
}

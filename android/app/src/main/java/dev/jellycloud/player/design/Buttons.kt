package dev.jellycloud.player.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Knoepfe der App (Vorlage: ButtonStyles.swift der Apple-App, .btn der Windows-App): Kapseln, mindestens 48 hoch, mit der Druckreaktion
// aller Knoepfe (`pressFeedback`). Hauptknopf in der Akzentfarbe mit Schein, zweiter Knopf aus Glas, runde Symbolknoepfe aus Glas.

private val Capsule = RoundedCornerShape(percent = 50)

/** Hauptknopf: Akzentflaeche mit Lichtkante und weichem Schein in der Akzentfarbe, Schrift in der passenden Farbe (dunkel auf Silberweiss). */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fullWidth: Boolean = true,
    enabled: Boolean = true,
    busy: Boolean = false,
    glow: Boolean = true,
    icon: ImageVector? = null,
) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    val top = lerp(theme.accent, Color.White, 0.14f)
    // Der erste Hauptknopf einer Seite bekommt beim Oeffnen den Fokus der Fernbedienung (`FocusMemory.primary`)
    val memory = LocalFocusMemory.current
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    if (memory != null) {
        androidx.compose.runtime.DisposableEffect(memory) {
            if (memory.primary == null) memory.primary = focus
            onDispose { if (memory.primary === focus) memory.primary = null }
        }
        // Die Seite ging auf, als es den Knopf noch nicht gab (sie lud): jetzt bekommt er den Fokus
        androidx.compose.runtime.LaunchedEffect(memory.wantsPrimary) {
            if (memory.wantsPrimary && memory.primary === focus) {
                androidx.compose.runtime.withFrameNanos { }
                if (runCatching { focus.requestFocus() }.getOrDefault(false)) memory.wantsPrimary = false
            }
        }
    }
    ButtonFrame(
        modifier = modifier
            .then(if (memory != null) Modifier.focusRequester(focus) else Modifier)
            .then(if (glow && enabled) Modifier.shadow(10.dp, Capsule, clip = false, ambientColor = theme.accent, spotColor = theme.accent) else Modifier)
            .drawBehind {
                val outline = Capsule.createOutline(size, layoutDirection, this)
                drawOutline(outline, Brush.verticalGradient(listOf(top, theme.accent)))
                drawOutline(outline, Brush.verticalGradient(0f to Color.White.copy(alpha = 0.55f), 0.3f to Color.White.copy(alpha = 0.22f), 1f to Color.Black.copy(alpha = 0.14f)),
                    style = Stroke(1.dp.toPx()))
            },
        onClick = onClick, enabled = enabled && !busy, fullWidth = fullWidth, interaction = interaction, label = text,
        padding = PaddingValues(horizontal = if (fullWidth) 20.dp else 22.dp, vertical = 13.dp), dimmed = 0.5f,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = theme.ink, strokeWidth = 2.dp)
        else ButtonLabel(text, icon, theme.ink)
    }
}

/** Zweiter Knopf: Glas, Schrift in der Textfarbe. `danger`: zerstoererische Aktion (Abmelden, Ablehnen) in Rot. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fullWidth: Boolean = false,
    enabled: Boolean = true,
    busy: Boolean = false,
    danger: Boolean = false,
    icon: ImageVector? = null,
) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    val tint = if (danger) Color(0xffff4d6d).copy(alpha = 0.18f) else null
    ButtonFrame(
        modifier = modifier.glass(Capsule, tint = tint),
        onClick = onClick, enabled = enabled && !busy, fullWidth = fullWidth, interaction = interaction, label = text,
        padding = PaddingValues(horizontal = 20.dp, vertical = 13.dp), dimmed = 0.45f,
    ) {
        val color = if (danger) JcTheme.Danger else theme.text
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = color, strokeWidth = 2.dp)
        else ButtonLabel(text, icon, color)
    }
}

@Composable
private fun ButtonFrame(
    modifier: Modifier,
    onClick: () -> Unit,
    enabled: Boolean,
    fullWidth: Boolean,
    interaction: MutableInteractionSource,
    label: String,
    padding: PaddingValues,
    dimmed: Float,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .pressFeedback(interaction, if (fullWidth) Motion.PRESS_SCALE_WIDE else Motion.PRESS_SCALE)
            // Gesperrt: der ganze Knopf blasser (Flaeche und Schrift), wie Knoepfe des Systems
            .alpha(if (enabled) 1f else dimmed)
            .then(modifier)
            .then(if (fullWidth) Modifier.fillMaxWidth() else Modifier)
            .defaultMinSize(minHeight = 48.dp)
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(padding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun RowScope.ButtonLabel(text: String, icon: ImageVector?, color: Color) {
    CappedFontScale {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(19.dp))
            Text(text, style = JcType.button, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Runder Glasknopf fuer Symbole (Favorit, Gesehen, Schliessen ...). `shade`: dunkle Toenung, damit weisse Symbole auf hellen Bildern lesbar bleiben. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    iconSize: Dp = 20.dp,
    shade: Color? = null,
    tint: Color? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .pressFeedback(interaction)
            .size(size)
            .glass(CircleShape, shade = shade, tint = if (selected) theme.accentTint.copy(alpha = 0.35f) else null)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint ?: theme.text, modifier = Modifier.size(iconSize))
    }
}

/** Runder Zurueck-Knopf oben links ueber Bildern (Detailseite, Person): dunkel getoent, auf jedem Bild lesbar. */
@Composable
fun GlassBackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    GlassIconButton(JcIcons.ChevronLeft, "Zurück", onClick, modifier, size = 44.dp, iconSize = 22.dp, shade = Color.Black.copy(alpha = 0.35f), tint = Color.White)
}

/** Knopf als reiner Text (Kopfzeilen, "Alle anzeigen"): Akzent-Schrift, Druckreaktion, mindestens 48 hoch. */
@Composable
fun TextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color? = null, enabled: Boolean = true) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .pressFeedback(interaction)
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        CappedFontScale { Text(text, style = JcType.callout, color = color ?: theme.accentFg, maxLines = 1) }
    }
}

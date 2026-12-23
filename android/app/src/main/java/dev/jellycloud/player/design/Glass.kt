package dev.jellycloud.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Glas wie in der Windows-App (Liquid Glass ohne Weichzeichner, siehe app.css "Liquid Glass" und data-blur='off'): eine durchscheinende Flaeche
// mit Glanz von oben links, feiner heller Kante und einer helleren Lichtkante oben. Glas gehoert zu Bedienelementen; Inhalt (Infokasten, Zeilen)
// bekommt eine einfache Flaeche (`contentCard`). Android hat keinen Weichzeichner fuer den Hintergrund einer Ansicht; schwebende Leisten sind
// deshalb dichter (`JcTheme.glass`), Knoepfe auf dem Inhalt bleiben durchscheinend wie in Windows. Ausnahme ab Android 12: Leisten ausserhalb der
// Seite (Reiterleiste) zeichnen die Seite darunter weichgezeichnet (`Backdrop`) und sind dann so durchscheinend wie in Windows mit Weichzeichner.

private val LgEdge = Color.White.copy(alpha = 0.2f)
private val LgEdgeTop = Color.White.copy(alpha = 0.55f)

/** Glas eines Bedienelements im Inhalt (Knoepfe, Auswahlfelder, runde Symbolknoepfe). `shade`: dunkle Toenung, etwa ueber Bildern. */
fun Modifier.glass(shape: Shape, shade: Color? = null, tint: Color? = null): Modifier = composed {
    val theme = LocalTheme.current
    val edge = JcTheme.edgeOpacity(0.2f, theme.increasedContrast)
    drawBehind {
        val outline = shape.createOutline(size, layoutDirection, this)
        shade?.let { drawOutline(outline, it) }
        drawOutline(outline, Color.White.copy(alpha = 0.07f))
        tint?.let { drawOutline(outline, it) }
        drawOutline(outline, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.05f))))
        // Kante: oben die helle Lichtkante, nach unten die feine Kante
        drawOutline(outline, Brush.verticalGradient(0f to LgEdgeTop, 0.35f to Color.White.copy(alpha = edge), 1f to Color.White.copy(alpha = edge * 0.6f)),
            style = Stroke(width = 1.dp.toPx()))
    }
}

/**
 * Glas einer schwebenden Flaeche (Tab-Leiste, Kopfleiste, Menue, Hinweis): dichter, damit Inhalt darunter nicht durchscheint, mit dem
 * Glanzverlauf (--lg-grad) und Schatten.
 */
fun Modifier.floatingGlass(shape: Shape, elevation: Dp = 18.dp, fill: Color? = null, backdrop: Backdrop? = null): Modifier = composed {
    val theme = LocalTheme.current
    val edge = JcTheme.edgeOpacity(0.2f, theme.increasedContrast)
    shadow(elevation, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.6f), spotColor = Color.Black.copy(alpha = 0.6f))
        // Der weichgezeichnete Hintergrund liegt unter der Fuellung (und ueber dem Schatten)
        .then(if (backdrop != null) Modifier.backdropBlur(backdrop, shape) else Modifier)
        .drawBehind {
            val outline = shape.createOutline(size, layoutDirection, this)
            drawOutline(outline, fill ?: theme.glass)
            drawOutline(outline, Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.16f), 0.32f to Color.White.copy(alpha = 0.05f), 0.6f to Color.White.copy(alpha = 0.015f),
                1f to Color.White.copy(alpha = 0.08f),
            ))
            drawOutline(outline, Brush.verticalGradient(0f to LgEdgeTop.copy(alpha = 0.45f), 0.3f to Color.White.copy(alpha = edge), 1f to Color.White.copy(alpha = edge * 0.5f)),
                style = Stroke(width = 1.dp.toPx()))
        }
}

/**
 * Fuellung einer Leiste: mit Weichzeichner (ab Android 12, `Backdrop`) 0,84, so dass die Farben darunter weich durchscheinen und Schrift auch dann
 * nicht lesbar wird, wenn ein Geraet den Weichzeichner nicht ausfuehrt (in den Tests unter Robolectric bleibt er wirkungslos); ohne ihn dichter.
 */
fun barFill(theme: JcTheme) = theme.glass.copy(alpha = if (Backdrop.BLURS) 0.84f else 0.94f)

/**
 * Glas der Leisten auf dem Fernseher: die obere Leiste und die Glasleiste der Knoepfe einer Kopfzeile (`TvHeaderButtons`) sind dasselbe Glas (Apple
 * 132.11; bis 1.2.114 war die Leiste der Kopfzeile heller und ohne Schatten, das Glas eines Knopfs im Inhalt). `backdrop`: die Seite darunter, nur
 * fuer eine Leiste ausserhalb von ihr. Die Kopfzeile liegt in der Seite und ueber deren Hintergrund, nie ueber Karten (sie rollt mit ihnen): der
 * weiche Schein scheint dort von selbst durch.
 */
fun Modifier.tvBarGlass(backdrop: Backdrop? = null): Modifier = composed {
    floatingGlass(CircleShape, elevation = 12.dp, fill = barFill(LocalTheme.current), backdrop = backdrop)
}

/** Flaeche fuer Inhalt (Infokasten, Zeilen der Einstellungen): leicht abgehoben mit feiner Kante, kein Glas. */
fun Modifier.contentCard(radius: Dp = 18.dp): Modifier = composed {
    val theme = LocalTheme.current
    val shape = RoundedCornerShape(radius)
    background(Color.White.copy(alpha = 0.06f), shape)
        .border(1.dp, Color.White.copy(alpha = JcTheme.edgeOpacity(0.08f, theme.increasedContrast)), shape)
}

/** Flaechen der gewoehnlichen Kennzeichen (Tags ohne Hervorhebung). */
object ChipFill {
    val onImage = Color.Black.copy(alpha = 0.55f)
    val onDark = Color.White.copy(alpha = 0.16f)
    fun onPage(text: Color) = text.copy(alpha = 0.12f)
}

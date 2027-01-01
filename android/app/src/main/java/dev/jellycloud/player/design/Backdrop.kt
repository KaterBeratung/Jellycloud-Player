package dev.jellycloud.player.design

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Weichgezeichneter Hintergrund fuer schwebende Leisten (Reiterleiste), wie das Glas der Leiste von iOS 26: was unter der Leiste liegt, erscheint
// darin nur als weicher Farbschein, Schrift darunter ist nicht mehr zu lesen. Android hat dafuer keine Schnittstelle des Systems. Ab Android 12
// (RenderEffect) haelt die Seite ihr Bild deshalb fest (`backdropSource`, eine Aufzeichnung, kein zweites Zeichnen der Seite), und die Leiste
// zeichnet den Ausschnitt darunter noch einmal, weichgezeichnet und auf ihre Form beschnitten (`backdropBlur`). Davor gibt es keinen
// Weichzeichner: die Leiste bekommt dann eine dichtere Fuellung (`Backdrop.BLURS`, `barFill`).
//
// Nur fuer Elemente AUSSERHALB der aufgezeichneten Flaeche: ein Element darin wuerde sich selbst aufzeichnen.
//
// Nicht am Fernseher (`MainShell` haelt dort nichts fest): der Weichzeichner rechnete bei jedem Bild, in dem sich die Seite bewegt, die Seite noch
// einmal, fuer einen Schimmer durch die zu 84 % deckende Leiste, auf schwachen Geraeten (Google TV Streamer). Die Leiste ist dort dichter gefuellt.

/** Das festgehaltene Bild der Seite (ohne Weichzeichner keines: `layer` null). */
@Stable
class Backdrop internal constructor(internal val layer: GraphicsLayer?) {
    internal var origin by mutableStateOf(Offset.Zero)

    companion object {
        /** Gibt es auf diesem Geraet den Weichzeichner (ab Android 12)? */
        val BLURS: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    }
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = if (Backdrop.BLURS) rememberGraphicsLayer() else null
    return remember(layer) { Backdrop(layer) }
}

/** Zeichnet den Inhalt wie gewohnt und haelt ihn fuer `backdropBlur` fest. */
fun Modifier.backdropSource(backdrop: Backdrop): Modifier {
    val layer = backdrop.layer ?: return this
    return onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }
}

/** Zeichnet hinter dem Element den weichgezeichneten Ausschnitt der Seite in seiner Form. */
fun Modifier.backdropBlur(backdrop: Backdrop, shape: Shape, radius: Dp = 22.dp): Modifier {
    val source = backdrop.layer ?: return this
    return composed {
        val blurred = rememberGraphicsLayer()
        var position by remember { mutableStateOf(Offset.Zero) }
        onGloballyPositioned { position = it.positionInRoot() }
            .drawBehind {
                val r = radius.toPx()
                blurred.clip = true
                // Clamp: am Rand der Leiste wiederholt sich die letzte Farbe, statt nach aussen ins Durchsichtige zu laufen
                blurred.renderEffect = BlurEffect(r, r, TileMode.Clamp)
                val dx = backdrop.origin.x - position.x
                val dy = backdrop.origin.y - position.y
                blurred.record { translate(dx, dy) { drawLayer(source) } }
                clipPath(Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawBehind)) }) { drawLayer(blurred) }
            }
    }
}

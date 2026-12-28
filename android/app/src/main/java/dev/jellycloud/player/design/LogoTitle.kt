package dev.jellycloud.player.design

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Size
import coil3.transform.Transformation
import dev.jellycloud.player.core.AlphaBounds

/**
 * Titel als Logo (Vorlage: LogoTitle.swift der Apple-App): hat der Server ein Logo (Schriftzug mit Transparenz), steht es statt des Textes; sonst,
 * oder wenn es sich nicht laden laesst, der Text (`text`). Solange es laedt, bleibt sein Platz leer, ohne Kasten oder Symbol, damit nichts
 * springt, wenn es kommt. Das Logo ist auf seine sichtbaren Pixel zugeschnitten (`LogoTrim`, Apple Build 113) und steht nach `alignment` in seinem
 * Rahmen: links wie der Text, mittig in mittigen Koepfen. Fuer die Bedienungshilfen ist es die Ueberschrift mit dem Namen.
 */
@Composable
fun LogoTitle(
    logoUrl: String?,
    title: String,
    width: Dp,
    height: Dp,
    alignment: Alignment = Alignment.CenterStart,
    text: @Composable () -> Unit,
) {
    if (logoUrl == null) return text()
    val attempt = rememberImageAttempt(logoUrl)
    var failed by remember(logoUrl) { mutableStateOf(false) }
    val context = LocalContext.current
    val reduced = LocalMotionReduced.current
    val request = remember(logoUrl, reduced) {
        ImageRequest.Builder(context).data(logoUrl).transformations(LogoTrim).crossfade(if (reduced) 0 else 320).build()
    }
    Box {
        if (failed) text()
        key(attempt.number) {
            AsyncImage(
                request,
                contentDescription = title.takeUnless { failed },
                // Neben dem Namen laedt es ungesehen in seiner vollen Groesse, ohne Platz zu nehmen
                modifier = if (failed) Modifier.layout { image, _ ->
                    image.measure(Constraints.fixed(width.roundToPx(), height.roundToPx()))
                    layout(0, 0) { }
                } else Modifier.size(width, height).semantics { heading() },
                alignment = alignment,
                contentScale = ContentScale.Fit,
                onState = {
                    attempt.report(it)
                    // Fragt es noch einmal, bleibt der Name stehen, bis das Logo da ist
                    if (it is AsyncImagePainter.State.Error) failed = true else if (it is AsyncImagePainter.State.Success) failed = false
                },
            )
        }
    }
}

/**
 * Schneidet ein Logo auf seine sichtbaren Pixel zu (`AlphaBounds`): ein durchsichtiger Rand an einer Seite verschoebe sonst den Schriftzug im Rahmen.
 * Ohne Transparenz, ohne Rand oder ohne sichtbare Pixel bleibt das Bild, wie es ist. Laeuft beim Laden (Coil, nicht auf dem Hauptthread); das
 * Ergebnis liegt im Speicher von Coil unter eigenem Schluessel.
 */
object LogoTrim : Transformation() {
    override val cacheKey: String = "jellycloud.logoTrim.${AlphaBounds.THRESHOLD}"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        if (!input.hasAlpha() || (Build.VERSION.SDK_INT >= 26 && input.config == Bitmap.Config.HARDWARE)) return input
        val w = input.width
        val h = input.height
        val pixels = IntArray(w * h)
        input.getPixels(pixels, 0, w, 0, 0, w, h)
        val box = AlphaBounds.box(pixels, w, h)
        if (!AlphaBounds.trims(box, w, h)) return input
        return Bitmap.createBitmap(input, box!!.x, box.y, box.width, box.height)
    }
}

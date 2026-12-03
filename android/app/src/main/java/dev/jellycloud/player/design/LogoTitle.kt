package dev.jellycloud.player.design

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade

/**
 * Titel als Logo (Vorlage: LogoTitle.swift der Apple-App): hat der Server ein Logo (Schriftzug mit Transparenz), steht es statt des Textes; sonst,
 * oder wenn es sich nicht laden laesst, der Text (`text`). Solange es laedt, bleibt sein Platz leer, ohne Kasten oder Symbol, damit nichts
 * springt, wenn es kommt. Das Logo steht links in seinem Rahmen wie der Text. Fuer die Bedienungshilfen ist es die Ueberschrift mit dem Namen.
 */
@Composable
fun LogoTitle(logoUrl: String?, title: String, width: Dp, height: Dp, text: @Composable () -> Unit) {
    var failed by remember(logoUrl) { mutableStateOf(false) }
    if (logoUrl == null || failed) {
        text()
        return
    }
    val context = LocalContext.current
    val reduced = LocalMotionReduced.current
    val request = remember(logoUrl, reduced) { ImageRequest.Builder(context).data(logoUrl).crossfade(if (reduced) 0 else 320).build() }
    AsyncImage(
        request,
        contentDescription = title,
        modifier = Modifier.size(width, height).semantics { heading() },
        alignment = Alignment.CenterStart,
        contentScale = ContentScale.Fit,
        onState = { if (it is AsyncImagePainter.State.Error) failed = true },
    )
}

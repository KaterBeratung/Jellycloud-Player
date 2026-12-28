package dev.jellycloud.player.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.network.HttpException
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.jellycloud.player.core.ConnectionTrouble
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

// Bild vom Server (Vorlage: RemoteImage.swift der Apple-App) ueber Coil (Zwischenspeicher im Speicher und auf der Platte). Solange es laedt:
// der Blurhash des Bildes, sonst ein Schimmer; gibt es keines oder scheitert es, der Name auf einem ruhigen Farbverlauf (`TitlePlaceholder`).
// Bilder sind Schmuck fuer die Bedienungshilfen: was sie zeigen, sagt der Text daneben.

/** Zaehlt das stille Nachladen der Seiten (`AppModel.refresh`, `MainShell`); ohne App keines. */
val LocalContentRefresh = staticCompositionLocalOf<StateFlow<Int>> { MutableStateFlow(0) }

/**
 * Ein Bild, das nicht kam, weil der Server nicht antwortete, fragt mit dem naechsten Nachladen der Seiten noch einmal (`rememberImageAttempt`). Coil laedt
 * dasselbe Bild nur neu, wenn es unter einem anderen Schluessel steht (`number`). Bis 1.2.138 blieb der Platzhalter, bis man die Seite neu oeffnete.
 */
@Stable
class ImageAttempt internal constructor(refresh: Int) {
    var number by mutableIntStateOf(refresh)
        internal set
    internal var unanswered by mutableStateOf(false)

    /** Sagte der Server, dass es das Bild nicht gibt, oder laesst es sich nicht lesen, bleibt es dabei. */
    fun report(state: AsyncImagePainter.State) {
        val e = (state as? AsyncImagePainter.State.Error)?.result?.throwable ?: return
        unanswered = if (e is HttpException) ConnectionTrouble.isGatewayStatus(e.response.code) else ConnectionTrouble.isConnectionError(e)
    }
}

@Composable
fun rememberImageAttempt(url: String?): ImageAttempt {
    val refresh = LocalContentRefresh.current
    val attempt = remember(url) { ImageAttempt(refresh.value) }
    if (attempt.unanswered) LaunchedEffect(attempt) {
        attempt.number = refresh.first { it != attempt.number }
        attempt.unanswered = false
    }
    return attempt
}

@Composable
fun RemoteImage(
    url: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    placeholderTitle: String? = null,
    /** false: der Farbverlauf zum Namen ohne ihn selbst (in der Mitte steht schon ein Zeichen, oder der Titel steht gleich darunter). */
    placeholderText: Boolean = true,
    blurHash: String? = null,
    /** Dasselbe Bild kleiner, falls schon im Speicher: steht da, bis `url` geladen ist (Detailseite aus einer Karte). */
    fallbackUrl: String? = null,
    /** Ohne eigenen Platzhalter: bis das Bild da ist (oder wenn es scheitert) bleibt sichtbar, was darunter liegt (Initialen einer Person). */
    bare: Boolean = false,
) {
    val context = LocalContext.current
    val reduced = LocalMotionReduced.current
    val attempt = rememberImageAttempt(url)
    var state by remember(url) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    val hashImage = remember(blurHash) { Blurhash.decode(blurHash)?.asImageBitmap() }
    Box(if (bare) modifier else modifier.background(Color.White.copy(alpha = 0.08f))) {
        val loaded = state is AsyncImagePainter.State.Success
        if (!loaded && !bare) {
            when {
                url == null || state is AsyncImagePainter.State.Error ->
                    if (!placeholderTitle.isNullOrEmpty()) TitlePlaceholder(placeholderTitle, Modifier.fillMaxSize(), placeholderText)
                    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(JcIcons.Film, null, tint = LocalTheme.current.faint, modifier = Modifier.size(26.dp))
                    }
                hashImage != null -> Image(hashImage, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else -> Box(Modifier.fillMaxSize().shimmer())
            }
        }
        if (url != null) {
            val request = remember(url, fallbackUrl, reduced) {
                ImageRequest.Builder(context).data(url).crossfade(if (reduced) 0 else 320)
                    .apply { if (fallbackUrl != null) placeholderMemoryCacheKey(fallbackUrl) }
                    .build()
            }
            key(attempt.number) {
                AsyncImage(request, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = contentScale, onState = {
                    attempt.report(it)
                    // Fragt es noch einmal, bleibt der Name stehen, bis das Bild da ist
                    if (state !is AsyncImagePainter.State.Error || it is AsyncImagePainter.State.Success) state = it
                })
            }
        }
    }
}

/** Platzhalter fuer Eintraege ohne Bild: dunkler Farbverlauf mit dem Namen (`text`); die Farbe ergibt sich aus dem Namen. */
@Composable
fun TitlePlaceholder(title: String, modifier: Modifier = Modifier, text: Boolean = true) {
    val hue = remember(title) {
        var h = 7L
        for (c in title.codePoints()) h = (h * 31 + c) and 0xffffffffL
        (h % 360).toFloat()
    }
    BoxWithConstraints(
        modifier.background(Brush.linearGradient(listOf(Color.hsv(hue, 0.38f, 0.46f), Color.hsv((hue + 25.2f) % 360f, 0.5f, 0.2f)))),
        contentAlignment = Alignment.Center,
    ) {
        if (!text) return@BoxWithConstraints
        val side = minOf(maxWidth.value, maxHeight.value * 0.75f)
        val size = with(LocalDensity.current) { maxOf(11f, side * 0.13f).dp.toSp() }
        val style = TextStyle(fontSize = size, fontWeight = FontWeight.Bold, shadow = Shadow(Color.Black.copy(alpha = 0.3f), blurRadius = 4f))
        // Das laengste Wort passt in eine Zeile, notfalls etwas kleiner: sonst braeche es mitten im Wort um ("Cartographer" + "s"). Gemessen wird in jeder
        // Groesse: die Breiten der Buchstaben sind gerundet, ein Wort schrumpft nicht im selben Verhaeltnis wie die Schrift
        val measurer = rememberTextMeasurer(cacheSize = 0)
        val room = constraints.maxWidth - 2 * (constraints.maxWidth * 0.1f).roundToInt()
        val shrink = remember(title, size, room, measurer) {
            val words = title.split(' ')
            generateSequence(1f) { it - 0.05f }.takeWhile { it > 0.6f }.firstOrNull { f ->
                words.all { measurer.measure(it, style.copy(fontSize = size * f), softWrap = false, maxLines = 1).size.width <= room }
            } ?: 0.6f
        }
        Text(
            title, maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, color = Color.White.copy(alpha = 0.92f),
            style = style.copy(fontSize = size * shrink, lineHeight = size * shrink * 1.15f),
            modifier = Modifier.padding(horizontal = maxWidth * 0.1f),
        )
    }
}

package dev.jellycloud.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal class ArtCache {
    private data class Key(val id: String, val tag: String?, val width: Int)
    private val cached = object : LruCache<Key, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: Key, value: Bitmap) = value.allocationByteCount
    }
    private val slots = Semaphore(4)

    suspend fun load(s: Session, item: Title, width: Int): Bitmap? {
        val key = Key(item.id, item.imageTag, width)
        cached.get(key)?.let { return it }
        return slots.withPermit {
            withContext(Dispatchers.IO) {
                cached.get(key)?.let { return@withContext it }
                val bytes = Catalog.image(s, item, width) ?: return@withContext null
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                var sample = 1
                while (options.outWidth / sample > width * 2 || options.outHeight / sample > width * 3) sample *= 2
                options.inSampleSize = sample
                options.inJustDecodeBounds = false
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.also { cached.put(key, it) }
            }
        }
    }
}

internal val LocalArtwork = staticCompositionLocalOf<ArtCache> { error("Artwork cache missing") }

@Composable
internal fun Artwork(s: Session, title: Title, width: Int, modifier: Modifier = Modifier) {
    val cache = LocalArtwork.current
    var art by remember(cache, title.id, title.imageTag, width) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(cache, title.id, title.imageTag, width) {
        art = try { cache.load(s, title, width)?.asImageBitmap() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }
    Box(modifier.clipToBounds().background(Brush.linearGradient(listOf(Color(0xff372d43), Color(0xff201d2a)))),
        contentAlignment = Alignment.Center) {
        val loaded = art
        if (loaded == null) Glyph("Cloud", Modifier.size(28.dp), Muted.copy(alpha = .55f))
        else Image(loaded, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

@Composable
internal fun Glyph(name: String, modifier: Modifier, tint: Color) {
    Canvas(modifier) {
        val factor = size.minDimension / 24f
        val stroke = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        withTransform({ scale(factor, factor, Offset.Zero) }) {
            val path = Path()
            when (name) {
                "Home" -> { path.moveTo(3f, 10f); path.lineTo(12f, 3f); path.lineTo(21f, 10f); path.lineTo(21f, 21f)
                    path.lineTo(15f, 21f); path.lineTo(15f, 14f); path.lineTo(9f, 14f); path.lineTo(9f, 21f); path.lineTo(3f, 21f); path.close() }
                "Heart" -> { path.moveTo(12f, 21f); path.cubicTo(8f, 17.5f, 2f, 13f, 2f, 8f)
                    path.cubicTo(2f, 2.5f, 9f, 1.5f, 12f, 6.6f); path.cubicTo(15f, 1.5f, 22f, 2.5f, 22f, 8f)
                    path.cubicTo(22f, 13f, 16f, 17.5f, 12f, 21f); path.close() }
                "Search" -> { drawCircle(tint, 7f, Offset(10f, 10f), style = stroke); path.moveTo(15f, 15f); path.lineTo(21f, 21f) }
                "Profile" -> { drawCircle(tint, 4f, Offset(12f, 7f), style = stroke)
                    path.moveTo(3f, 21f); path.cubicTo(4f, 12f, 20f, 12f, 21f, 21f) }
                "Back" -> { path.moveTo(15f, 4f); path.lineTo(7f, 12f); path.lineTo(15f, 20f) }
                "Play" -> { path.moveTo(7f, 3f); path.lineTo(21f, 12f); path.lineTo(7f, 21f); path.close() }
                else -> { path.moveTo(6f, 18.5f); path.cubicTo(-.3f, 18.5f, .8f, 9f, 6.4f, 9f)
                    path.cubicTo(8.2f, 1f, 18f, 3.4f, 18.6f, 10f); path.cubicTo(24.4f, 10.4f, 24f, 18.5f, 18.5f, 18.5f); path.close() }
            }
            if (name == "Play") drawPath(path, tint) else drawPath(path, tint, style = stroke)
        }
    }
}

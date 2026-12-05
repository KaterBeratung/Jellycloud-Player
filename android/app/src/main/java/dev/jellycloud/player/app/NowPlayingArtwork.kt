package dev.jellycloud.player.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.toBitmap
import dev.jellycloud.player.design.LogoTrim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bild fuer „Laeuft gerade“ des Systems (Mediensteuerung in den Schnelleinstellungen und auf dem Sperrbildschirm; Apple: NowPlayingArtwork, Build 105;
 * Windows: src/main/now-playing-art.js). Das System schneidet das Bild zu; das Logo (Schriftzug mit Transparenz, auf seine sichtbaren Pixel zugeschnitten)
 * steht deshalb ganz und mittig auf einem schwarzen Quadrat. Ohne Logo das Plakat (bei einer Folge das der Serie).
 */
object NowPlayingArtwork {
    /** Kantenlaenge des Quadrats in Pixeln: scharf genug fuer den Sperrbildschirm, klein genug fuer den Speicher. */
    const val SIDE = 600

    /** Rand um das Logo, je Seite als Anteil der Kante. */
    const val INSET = 0.08f

    /** Lage des Logos im Quadrat: so gross wie moeglich innerhalb des Rands, Seitenverhaeltnis erhalten, mittig; null ohne Groesse. */
    fun logoFrame(width: Int, height: Int, side: Int = SIDE): RectF? {
        if (width <= 0 || height <= 0 || side <= 0) return null
        val box = side * (1 - 2 * INSET)
        val scale = minOf(box / width, box / height)
        val w = width * scale
        val h = height * scale
        val x = (side - w) / 2
        val y = (side - h) / 2
        return RectF(x, y, x + w, y + h)
    }

    /** Das Logo mittig auf Schwarz, als undurchsichtiges Quadrat mit `side` Pixeln Kante. */
    fun square(logo: Bitmap, side: Int = SIDE): Bitmap? {
        val frame = logoFrame(logo.width, logo.height, side) ?: return null
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.BLACK)
            drawBitmap(logo, null, frame, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        out.setHasAlpha(false)
        return out
    }

    /** Logo (zugeschnitten, auf Schwarz) oder Plakat ueber den Bildlader der App; null, wenn keins da ist oder sich keins laden laesst. */
    suspend fun load(context: Context, logoUrl: String?, posterUrl: String?): Bitmap? {
        val loader = SingletonImageLoader.get(context)
        // Ohne Hardware-Bitmaps: auf die Leinwand zeichnen und an das System weitergeben geht nur mit gewoehnlichen
        suspend fun fetch(url: String, trim: Boolean): Bitmap? {
            val request = ImageRequest.Builder(context).data(url).allowHardware(false).apply { if (trim) transformations(LogoTrim) }.build()
            return (loader.execute(request) as? SuccessResult)?.image?.toBitmap()
        }
        val logo = logoUrl?.let { fetch(it, trim = true) }?.let { withContext(Dispatchers.Default) { square(it) } }
        return logo ?: posterUrl?.let { fetch(it, trim = false) }
    }
}

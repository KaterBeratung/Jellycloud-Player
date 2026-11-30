package dev.jellycloud.player.design

import android.graphics.Bitmap
import android.util.LruCache
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.withSign

// Blurhash (Jellyfin liefert ihn je Bild in "ImageBlurHashes"): ein paar Bytes, aus denen ein weicher Farbverlauf des Bildes entsteht. Er steht
// da, bis das Bild geladen ist, statt einer grauen Flaeche. Entschluesselung nach der offenen Beschreibung des Formats (woltapp/blurhash),
// klein gerechnet (32 x 32), danach vom Bild gedehnt.

object Blurhash {
    private const val CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#\$%*+,-.:;=?@[]^_{|}~"
    private val cache = LruCache<String, Bitmap>(64)

    /** Das Bild zum Blurhash, oder null bei ungueltigem Text. Ergebnis zwischengespeichert. */
    fun decode(hash: String?, width: Int = 32, height: Int = 32): Bitmap? {
        if (hash == null || hash.length < 6) return null
        cache.get(hash)?.let { return it }
        val bitmap = runCatching { decodeRaw(hash, width, height) }.getOrNull() ?: return null
        cache.put(hash, bitmap)
        return bitmap
    }

    /** Die Pixel (ARGB) ohne Bitmap, fuer Tests. */
    fun pixels(hash: String, width: Int, height: Int): IntArray? = runCatching { render(hash, width, height) }.getOrNull()

    private fun decodeRaw(hash: String, width: Int, height: Int): Bitmap? {
        val pixels = render(hash, width, height) ?: return null
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun base83(s: String, from: Int, to: Int): Int {
        var value = 0
        for (i in from until to) {
            val digit = CHARS.indexOf(s[i])
            require(digit >= 0) { "Ungueltiges Zeichen" }
            value = value * 83 + digit
        }
        return value
    }

    private fun render(hash: String, width: Int, height: Int): IntArray? {
        val sizeFlag = base83(hash, 0, 1)
        val numY = sizeFlag / 9 + 1
        val numX = sizeFlag % 9 + 1
        if (hash.length != 4 + 2 * numX * numY) return null
        val maxAc = (base83(hash, 1, 2) + 1) / 166f
        val colors = Array(numX * numY) { i ->
            if (i == 0) {
                val v = base83(hash, 2, 6)
                floatArrayOf(toLinear(v shr 16), toLinear((v shr 8) and 255), toLinear(v and 255))
            } else {
                val v = base83(hash, 4 + i * 2, 6 + i * 2)
                floatArrayOf(
                    signedPow2((v / (19 * 19) - 9) / 9f) * maxAc,
                    signedPow2(((v / 19) % 19 - 9) / 9f) * maxAc,
                    signedPow2((v % 19 - 9) / 9f) * maxAc,
                )
            }
        }
        val out = IntArray(width * height)
        val cosX = Array(numX) { i -> FloatArray(width) { x -> cos(PI * x * i / width).toFloat() } }
        val cosY = Array(numY) { j -> FloatArray(height) { y -> cos(PI * y * j / height).toFloat() } }
        for (y in 0 until height) for (x in 0 until width) {
            var r = 0f
            var g = 0f
            var b = 0f
            for (j in 0 until numY) for (i in 0 until numX) {
                val basis = cosX[i][x] * cosY[j][y]
                val c = colors[i + j * numX]
                r += c[0] * basis
                g += c[1] * basis
                b += c[2] * basis
            }
            out[x + y * width] = (0xff shl 24) or (toSrgb(r) shl 16) or (toSrgb(g) shl 8) or toSrgb(b)
        }
        return out
    }

    private fun signedPow2(v: Float): Float = (abs(v).pow(2f)).withSign(sign(v))

    private fun toLinear(v: Int): Float {
        val x = v / 255f
        return if (x <= 0.04045f) x / 12.92f else ((x + 0.055f) / 1.055f).pow(2.4f)
    }

    private fun toSrgb(v: Float): Int {
        val x = v.coerceIn(0f, 1f)
        return if (x <= 0.0031308f) (x * 12.92f * 255f + 0.5f).toInt() else ((1.055f * x.pow(1 / 2.4f) - 0.055f) * 255f + 0.5f).roundToInt().coerceIn(0, 255)
    }
}

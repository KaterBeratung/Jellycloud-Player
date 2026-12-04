package dev.jellycloud.player.core

/**
 * Der Bereich eines Bildes, in dem etwas zu sehen ist (wie AlphaBounds der Apple-App, Build 113; Windows: src/main/alpha-bounds.js). Logos der Server
 * (Schriftzug mit Transparenz) haben oft an einer Seite mehr durchsichtigen Rand als an der anderen: das Bild stand dann buendig oder mittig, der
 * Schriftzug darin nicht. Logos werden deshalb beim Laden auf diesen Bereich zugeschnitten (`design/LogoTitle`, `LogoTrim`).
 */
object AlphaBounds {
    /** Ab dieser Deckkraft (von 255) zaehlt ein Pixel als sichtbar: darunter liegen Reste weicher Schatten und Kantenglaettung. */
    const val THRESHOLD = 16

    data class Box(val x: Int, val y: Int, val width: Int, val height: Int)

    /** Das kleinste Rechteck um alle sichtbaren Pixel; null, wenn keins sichtbar ist. `argb`: Pixel zeilenweise von oben, wie `Bitmap.getPixels`. */
    fun box(argb: IntArray, width: Int, height: Int, threshold: Int = THRESHOLD): Box? {
        if (width <= 0 || height <= 0 || argb.size < width * height) return null
        var minX = width
        var maxX = -1
        var minY = height
        var maxY = -1
        for (y in 0 until height) {
            val row = y * width
            var first = -1
            var last = -1
            for (x in 0 until width) {
                if ((argb[row + x] ushr 24) >= threshold) {
                    if (first < 0) first = x
                    last = x
                }
            }
            if (first < 0) continue
            if (minY == height) minY = y
            maxY = y
            if (first < minX) minX = first
            if (last > maxX) maxX = last
        }
        if (maxX < minX || maxY < minY) return null
        return Box(minX, minY, maxX - minX + 1, maxY - minY + 1)
    }

    /** Lohnt der Zuschnitt? Nur, wenn etwas sichtbar ist und der Bereich kleiner als das Bild ist. */
    fun trims(box: Box?, width: Int, height: Int): Boolean = box != null && (box.width < width || box.height < height)
}

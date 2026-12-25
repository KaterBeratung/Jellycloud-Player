package dev.jellycloud.player.core

/**
 * Fernseher: wo die Glaskarte eines Menues steht (Apple TV `TVProfileCover` und die Menues des Systems am Knopf, Plan-Apple-B118 TV3; bis 1.2.77 eine
 * Tafel am rechten Rand wie Google TV). Unter dem Knopf mit `gap` Abstand; rechts der Bildmitte an der rechten Kante des Knopfs (Profil, Werkzeuge der
 * Kopfzeile), sonst an der linken (Karten, Staffelwahl, Spuren), dabei `outset` ueber den Knopf hinaus wie bei Apple (18 pt). Nie naeher als `margin`
 * am Rand des Bildes. Passt die Karte unter dem Knopf nicht, steht sie darueber; passt sie nirgends ganz, rueckt sie auf der Seite mit mehr Platz so
 * weit ueber den Knopf, dass alle Zeilen zu sehen sind (bis 1.2.127 fehlten die letzten ohne Hinweis, etwa "Entfernen"). Erst hoeher als das Bild
 * rollt sie in sich (`room`). Masse in Pixeln.
 */
object TvMenuRule {
    data class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /** `x`, `y`: linke obere Ecke der Karte. `below`: unter dem Knopf (von seiner Unterkante aus erscheint sie). `trailing`: an seiner rechten Kante. */
    data class Placement(val x: Float, val y: Float, val below: Boolean, val trailing: Boolean)

    fun trailing(anchor: Bounds, screenWidth: Float): Boolean = (anchor.left + anchor.right) / 2f > screenWidth / 2f

    private fun spaceBelow(anchor: Bounds, screenHeight: Float, gap: Float, margin: Float) = screenHeight - margin - anchor.bottom - gap
    private fun spaceAbove(anchor: Bounds, gap: Float, margin: Float) = anchor.top - gap - margin

    /** So hoch darf die Karte werden: bis an den Rand oben und unten. */
    fun room(screenHeight: Float, margin: Float): Float = maxOf(screenHeight - 2 * margin, 0f)

    fun place(anchor: Bounds, width: Float, height: Float, screenWidth: Float, screenHeight: Float, gap: Float, margin: Float, outset: Float): Placement {
        val trailing = trailing(anchor, screenWidth)
        val wanted = if (trailing) anchor.right + outset - width else anchor.left - outset
        val x = wanted.coerceIn(margin, maxOf(margin, screenWidth - margin - width))
        val below = spaceBelow(anchor, screenHeight, gap, margin)
        val above = spaceAbove(anchor, gap, margin)
        val under = height <= below || below >= above
        val y = if (under) minOf(anchor.bottom + gap, screenHeight - margin - height) else anchor.top - gap - height
        return Placement(x, y.coerceAtLeast(margin), under, trailing)
    }
}

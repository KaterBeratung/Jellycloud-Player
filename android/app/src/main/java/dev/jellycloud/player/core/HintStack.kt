package dev.jellycloud.player.core

/**
 * Die Karten des Hinweises "Neu verfügbar" als Stapel (`progress` 0) oder untereinander (1), dazwischen stufenlos (Apple 116.11, `HintStackLayout`;
 * Windows: `stackLayout` in available-hint.js). So laesst sich das Aufklappen mit einer Feder bewegen und mittendrin umkehren. Zugeklappt liegt jede
 * weitere Karte hinter der obersten, je Stufe etwas kleiner und `step` tiefer (hoechstens zwei Stufen); aufgeklappt stehen sie mit `spacing`
 * untereinander, zuletzt mittig die Knoepfe "Weniger anzeigen" und "Alle schließen". Masse in einer Einheit nach Wahl (die Oberflaeche: Pixel, `step`
 * und `spacing` umgerechnet aus [STEP] und [SPACING] dp); ohne Vorgriff pruefbar.
 */
object HintStack {
    const val STEP = 8f
    const val SPACING = 8f
    /** Je Stufe so viel kleiner (zugeklappt). */
    const val SHRINK = 0.06f
    /** Zugeklappt so viele Kanten unter der obersten Karte. */
    const val EDGES = 2

    data class Card(val y: Float, val scale: Float)
    data class Geometry(val cards: List<Card>, val buttonY: Float, val height: Float)

    /** Massstab einer Karte: zugeklappt je Stufe ein Stueck kleiner (von ihrer Unterkante aus), aufgeklappt in voller Groesse. */
    fun scale(index: Int, progress: Float): Float {
        val closed = 1f - SHRINK * minOf(index, EDGES)
        return closed + (1f - closed) * progress
    }

    /**
     * Lage aller Karten und der Knoepfe. `heights`: Hoehe jeder Karte (in voller Breite gemessen), `button`: Hoehe der Knopfzeile (null: ein Titel, keine
     * Knoepfe). Zugeklappt schaut jede Kante genau `step` unter der Karte davor hervor, auch wenn die Karte hoeher ist als die oberste (Miniaturbild statt
     * Logo, umbrochener Titel): ihre Unterkante zaehlt. Die Knoepfe kommen unter der letzten Karte hervor; zugeklappt liegen sie hinter der obersten.
     */
    fun layout(heights: List<Float>, button: Float?, progress: Float, step: Float = STEP, spacing: Float = SPACING): Geometry {
        val first = heights.firstOrNull() ?: return Geometry(emptyList(), 0f, 0f)
        var above = 0f
        val cards = heights.mapIndexed { i, h ->
            val closed = minOf(i, EDGES) * step + first - h
            Card(closed + (above - closed) * progress, scale(i, progress)).also { above += h + spacing }
        }
        val buttonClosed = maxOf(0f, first - (button ?: 0f))
        val buttonY = buttonClosed + (above - buttonClosed) * progress
        val closedHeight = first + minOf(heights.size - 1, EDGES) * step
        val all = heights + listOfNotNull(button)
        val openHeight = all.sum() + spacing * (all.size - 1)
        return Geometry(cards, buttonY, closedHeight + (openHeight - closedHeight) * progress)
    }

    /**
     * Von oben so viel einer zugeklappten Kante abgeschnitten (in ihrem eigenen Mass, vor der Verkleinerung): zu sehen bleibt nur der Streifen unter der
     * Karte davor. Das ganze Glas dahinter schiene sonst durch die oberste Karte und machte sie dunkler als eine einzelne (Glas auf Glas). Die oberste
     * und aufgeklappte Karten: nichts (0). Dazwischen waechst der Zuschnitt mit der Bewegung zurueck.
     */
    fun clipTop(index: Int, height: Float, progress: Float, step: Float = STEP): Float {
        if (index == 0) return 0f
        val closed = maxOf(0f, height - step / scale(index, 0f))
        return closed * (1f - progress)
    }
}

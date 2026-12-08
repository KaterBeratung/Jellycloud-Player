package dev.jellycloud.player.core

/**
 * Fernseher: wie weit eine Liste rollt, damit das Element mit dem Fokus zu sehen ist (wie tvOS, gemessen in `tvos-fokus.md` der Apple-App): es
 * bleibt mindestens `margin` vom Anfang und vom Ende der Liste entfernt; liegt es naeher am Rand, rollt die Liste um genau das Fehlende, liegt es
 * innerhalb, gar nicht. Ist es groesser als der Platz zwischen den Raendern, kommt die naehere Kante an ihren Rand (von oben hinein sein Anfang,
 * von unten sein Ende); fuellt es den Platz schon, bleibt die Liste stehen. Seiten nehmen ein Sechstel ihrer Hoehe, Reihen den Seitenrand
 * (Plan-Apple-B118 TV1 c; bis 1.2.68 Drehpunkt bei 30 % und einrastende Reihen wie Google TV).
 *
 * `offset`: Anfang des Elements, gemessen vom Anfang der sichtbaren Liste; Ergebnis: um so viel rollt die Liste weiter (negativ: zurueck).
 */
object TvScrollRule {
    fun distance(offset: Float, size: Float, container: Float, margin: Float): Float {
        val m = margin.coerceIn(0f, container / 2f)
        val start = m
        val stop = container - m
        val end = offset + size
        if (size > stop - start) return when {
            offset > start -> offset - start
            end < stop -> end - stop
            else -> 0f
        }
        return when {
            offset < start -> offset - start
            end > stop -> end - stop
            else -> 0f
        }
    }
}

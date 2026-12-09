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

    /**
     * Startseite mit Bildkopf (Apple TV `HomeView+TV`, Plan-Apple-B118 TV2): liegt das Element im Bildkopf (`hero` hoch, oben auf der Seite), rollt die
     * Seite an ihren Anfang; liegt es in den Reihen, wie `distance` mit einem Sechstel der Hoehe, aber mindestens so weit, dass der Anfang der Reihen
     * `inset` unter dem oberen Rand steht (Apple: 180 von 1080 Punkten, der Fokusrand des Systems; daran sind sich Seite und Fokus einig, nach oben
     * fuehrt das Sechstel nie ueber diesen Anfang hinaus). `scroll`: wie weit die Seite gerade gerollt ist. Ohne Bildkopf (`hero` 0) wie jede Seite.
     */
    fun home(offset: Float, size: Float, container: Float, scroll: Float, hero: Float, inset: Float): Float {
        val rule = distance(offset, size, container, container / 6f)
        if (hero <= 0f) return rule
        if (offset + scroll < hero) return -scroll
        return maxOf(rule, hero - inset - scroll)
    }

    /**
     * Detailseite und Seite eines Seerr-Titels mit Bildkopf (Apple TV `DetailView`, `HeaderStaysPut`, Plan-Apple-B118 TV2b): der Bildkopf ist so hoch
     * wie die Seite. Liegt das Element darin, rollt sie an ihren Anfang, auch zurueck auf "Abspielen" aus den Abschnitten darunter (Apple: sonst stuende
     * das Bild halb verdeckt; die Knoepfe unten im Bild wollten sonst ein Stueck rollen, Apple faengt das mit einer Schwelle von 200 Punkten ab). Sonst
     * wie `distance` mit einem Sechstel der Hoehe. `scroll`: wie weit die Seite gerollt ist; null, wenn der Bildkopf ganz hinausgerollt ist (dann wie
     * jede Seite).
     */
    fun detail(offset: Float, size: Float, container: Float, scroll: Float?): Float {
        if (scroll != null && offset + scroll < container) return -scroll
        return distance(offset, size, container, container / 6f)
    }
}

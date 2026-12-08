package dev.jellycloud.player.core

/**
 * Fernseher: wohin der Fokus einer Reihe oder eines Rasters von Karten geht, wenn die Karte mit dem Fokus verschwindet (Apple Build 115.6, R115-14,
 * `CardFocusDefault`): aus "Favoriten" entfernt, aus "Weiterschauen" entfernt oder gesehen, eine Anfrage abgeschlossen. Die Liste merkt sich die Karte
 * und ihren Platz; fehlt sie in der neuen Liste, bekommt die Karte den Fokus, die an ihre Stelle gerueckt ist (war sie die letzte, die davor). Bis dahin
 * lag er danach nirgends: der naechste Druck der Fernbedienung fing oben links auf der Seite an, die Seite rollte an den Anfang.
 */
object CardFocusRules {
    /** Die Karte fuer den Fokus: die gemerkte, wenn es sie in `ids` gibt, sonst die an ihrem Platz; ohne gemerkte Karte oder Platz keine. */
    fun <K> target(last: K?, ids: List<K>, place: Int?): K? {
        if (last == null) return null
        if (last in ids) return last
        if (place == null || place < 0 || ids.isEmpty()) return null
        return ids[minOf(place, ids.size - 1)]
    }

    /**
     * Wohin der Fokus geht, wenn man von aussen in die Liste wandert (obere Leiste, andere Reihe, Kopf der Seite; Apple `CardFocusDefault.target`):
     * die gemerkte Karte bzw. die an ihrem Platz, sonst (zum ersten Mal, neues Ergebnis) die erste; in einer leeren Liste keine.
     */
    fun <K> entry(last: K?, ids: List<K>, place: Int?): K? = target(last, ids, place) ?: ids.firstOrNull()

    /** Der Platz der gemerkten Karte in einer neuen Liste: rueckt sie nur weiter (Nachladen, neu sortiert), wandert er mit; fehlt sie, bleibt der alte. */
    fun <K> place(last: K?, ids: List<K>, place: Int?): Int? = last?.let { ids.indexOf(it).takeIf { i -> i >= 0 } } ?: place

    /** Ist die gemerkte Karte verschwunden (dann gibt die Liste den Fokus selbst weiter)? */
    fun <K> vanished(last: K?, ids: List<K>): Boolean = last != null && last !in ids
}

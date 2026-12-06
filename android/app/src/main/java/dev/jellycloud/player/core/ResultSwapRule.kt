package dev.jellycloud.player.core

/**
 * Eine Liste zeigt das Ergebnis einer anderen Abfrage (Apple Build 115.5, `ResultSwapRule`): Filter, Sortierung, Buchstabe, Genre, Suchbegriff, Staffel.
 * Die Identitaet des Inhalts gehoert zur Abfrage seines Ergebnisses: eine andere Abfrage ist ein neuer Inhalt, alle Karten treten gemeinsam auf, keine
 * bleibt stehen oder springt an einen anderen Platz. Waehrend die andere Abfrage laeuft, blendet der alte Inhalt aus und nimmt nichts mehr an
 * (`Modifier.resultSwap`); dieselbe Abfrage noch einmal (Aktualisieren, Nachladen am Ende) behaelt die Identitaet, dann bleibt alles stehen.
 */
object ResultSwapRule {
    /** Ausblenden, solange eine andere Abfrage laeuft und schon ein Ergebnis dasteht. `wanted` null: der Inhalt bleibt stehen, bis das neue kommt. */
    fun <K> hidesOld(shown: K?, wanted: K?): Boolean = shown != null && wanted != null && shown != wanted

    /** Zum Anfang der Liste, wenn ein anderes Ergebnis kommt (nicht beim ersten und nicht bei derselben Abfrage). */
    fun <K> scrollsToTop(old: K?, new: K?): Boolean = old != null && new != null && old != new
}

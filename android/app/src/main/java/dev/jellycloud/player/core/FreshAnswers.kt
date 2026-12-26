package dev.jellycloud.player.core

/**
 * Antworten zum Stand von Eintraegen (gesehen, Favorit), die nicht aelter sind als die letzte Aenderung daran: nimmt der Server waehrend einer Frage eine
 * an, koennte die Antwort von davor sein und naehme sie auf der Seite zurueck.
 */
class FreshAnswers {
    private var changes = 0

    /** Der Server hat eine Aenderung angenommen, von dieser Seite oder von anderswo gemeldet (`AppModel.itemStateChanged`). */
    fun changed() { changes++ }

    /** Fragt noch einmal, solange waehrend der Frage eine Aenderung dazukam. */
    suspend fun <T> current(ask: suspend () -> T): T {
        while (true) {
            val at = changes
            val answer = ask()
            if (at == changes) return answer
        }
    }
}

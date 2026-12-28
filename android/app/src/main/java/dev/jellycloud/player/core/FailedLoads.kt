package dev.jellycloud.player.core

/**
 * Was ueber eine Verbindung zuletzt nicht zu laden war, weil der Dienst nicht antwortete. Antwortet er wieder, laden die offenen Seiten einmal still nach (`take`).
 * Was dann immer noch scheitert (eine Liste mit 503, waehrend die Anmeldung antwortet), zaehlt erst wieder, wenn es einmal gelungen ist: sonst loeste jedes
 * Nachladen das naechste aus.
 */
class FailedLoads {
    private val due = HashSet<String>()
    private val tried = HashSet<String>()
    /** Was auch beim Nachladen scheiterte. Nicht alles in `tried`: die Seite kann schon zu sein, dann fragt niemand mehr. */
    private val stuck = HashSet<String>()
    /** Was gerade laedt, jede Anfrage einzeln: zwei Seiten koennen dasselbe lesen. */
    private val underway = ArrayList<String>()

    /** Steht etwas aus? */
    val isDue: Boolean @Synchronized get() = due.isNotEmpty()

    /** Fragt mit `load` und merkt sich, wie es ausging; nur was liest, laedt eine Seite noch einmal. */
    suspend fun <T> track(method: String, url: String, load: suspend () -> T): T {
        if (method != "GET") return load()
        synchronized(this) { underway.add(url) }
        try {
            return load().also { synchronized(this) { due.remove(url); tried.remove(url); stuck.remove(url) } }
        } catch (e: Exception) {
            if (ConnectionTrouble.isConnectionError(e)) synchronized(this) { (if (url in tried) stuck else due).add(url) }
            throw e
        } finally {
            synchronized(this) { underway.remove(url) }
        }
    }

    /**
     * Der Dienst antwortet: laden die offenen Seiten noch einmal? Ja, wenn etwas aussteht oder er fort war (`wasOut`). Antwortete er nur zu spaet (`late`), nicht,
     * solange etwas auch beim Nachladen scheitert: jedes weitere loeste die naechste Pruefung aus, und wieder kaeme die Antwort zu spaet. Als versucht gilt dann
     * alles, was noch einmal gefragt wird, auch was gerade erst laedt: scheitern die Listen einer Seite nacheinander, laedt sie sonst fuer jede von vorn.
     */
    @Synchronized
    fun take(wasOut: Boolean = false, late: Boolean = false): Boolean {
        if (due.isEmpty() && (!wasOut || late && stuck.isNotEmpty())) return false
        tried.addAll(due)
        tried.addAll(underway)
        due.clear()
        return true
    }
}

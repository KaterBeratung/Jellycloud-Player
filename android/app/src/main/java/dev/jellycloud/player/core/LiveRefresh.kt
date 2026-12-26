package dev.jellycloud.player.core

/** Was der Server ueber seine offene Verbindung meldet (WebSocket `/socket`, Apple 116.12 `ServerChange`). */
sealed interface ServerChange {
    /** Die Mediathek hat sich geaendert; `added`: es kam etwas dazu (dann lohnt auch der Abgleich mit Seerr). */
    data class Library(val added: Boolean) : ServerChange
    /** Spielstand, Gesehen oder Favorit des Kontos haben sich geaendert, hier oder auf einem anderen Geraet. */
    data object UserData : ServerChange
}

/**
 * Wann die offenen Seiten nach einer Meldung des Servers nachladen (Apple 116.12, `LiveRefresh`; Windows: src/shared/live-refresh.js). Die Meldung selbst
 * laedt nichts: sie stoesst dasselbe stille Nachladen an wie der Takt bei offener App (`AppModel.refreshAll`).
 * - Nie sofort: ein Scan des Servers meldet in Schueben, und ein Titel ist erst nach seinen Metadaten vollstaendig ([SETTLE_MS]).
 * - Nie dauernd: zwischen zwei Nachladen liegt ein Mindestabstand. Spielt ein anderes Geraet, meldet Jellyfin den Spielstand alle paar Sekunden; die
 *   Startseite laedt dann hoechstens einmal je [USER_DATA_GAP_MS] neu.
 * - Nie unter dem Player und nie im Hintergrund: was dann faellig war, holt die App nach dem Schliessen des Players bzw. bei der Rueckkehr einmal nach.
 * Der Takt jede Viertelstunde (`Notifications.contentDue`) bleibt als Rueckfall: fuer Server, deren Proxy keine WebSockets durchreicht, und fuer
 * Seerr, das keine solche Verbindung hat.
 */
object LiveRefresh {
    /** Wartezeit nach einer Meldung, bevor nachgeladen wird. */
    const val SETTLE_MS = 3_000L
    /** Mindestabstand zwischen zwei Nachladen wegen der Mediathek. */
    const val LIBRARY_GAP_MS = 10_000L
    /** Mindestabstand zwischen zwei Nachladen wegen des Spielstands. */
    const val USER_DATA_GAP_MS = 60_000L

    /** Millisekunden bis zum Nachladen. `sinceLastMs`: seit dem letzten Nachladen der Inhalte, null: noch keines. */
    fun delayMs(change: ServerChange, sinceLastMs: Long?): Long {
        val gap = when (change) {
            is ServerChange.Library -> LIBRARY_GAP_MS
            ServerChange.UserData -> USER_DATA_GAP_MS
        }
        if (sinceLastMs == null) return SETTLE_MS
        return maxOf(SETTLE_MS, gap - maxOf(0L, sinceLastMs))
    }

    /** Darf jetzt nachgeladen werden? Sonst wird es nachgeholt (`AppModel.catchUpReload`). */
    fun reloads(playerOpen: Boolean, active: Boolean): Boolean = !playerOpen && active
}

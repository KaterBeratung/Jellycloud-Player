package dev.jellycloud.player.design

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import dev.jellycloud.player.core.ConnectionTrouble

/** Ort eines Hinweises: die Seite im Stapel (`Entry.key`, null ausserhalb einer Seite) und ob er im Inhalt steht (Seite und Staffel haben je einen). */
data class RetryPlace(val page: Long?, val inline: Boolean)

/**
 * Rueckmeldung eines vergeblichen "Erneut versuchen" unter dem Knopf (Apple 121.7 `RetryFeedback`): auf dem Fernseher statt der Kapsel ueber der
 * Reiterleiste, die es dort nicht gibt. Einer fuer die ganze Hauptansicht (`MainShell`), nicht einer je Hinweis: waehrend des Versuchs zeigt die Seite
 * ihr Laden, Hinweis und Knopf verschwinden und kommen danach neu; der Satz muss das ueberdauern. Er gehoert dem Hinweis an `place` und geht, sobald
 * der Hinweis aus anderem Grund verschwindet (andere Seite, neues Laden); ein laufender Versuch bleibt dabei stehen.
 *
 * Danach geht der Fokus zurueck auf "Erneut versuchen" (der Knopf war mit dem Laden weg), ausser der Nutzer hat ihn inzwischen selbst bewegt (`userMoved`).
 */
@Stable
class RetryFeedback {
    /** Der kurze Grund des letzten gescheiterten Versuchs (`ConnectionTrouble.retryNotice`), nur an `place` zu zeigen. */
    var notice by mutableStateOf<ConnectionTrouble.Notice?>(null)
        private set
    var place by mutableStateOf<RetryPlace?>(null)
        private set
    private var attempt = 0
    private var running: Int? = null
    private var moved = false

    /** Ein Versuch beginnt: ein Satz von vorher geht, der Fokus folgt wieder dem Ausgang. */
    fun begin(at: RetryPlace): Int {
        attempt++
        running = attempt
        place = at
        notice = null
        moved = false
        return attempt
    }

    /** Der Versuch gelang: er ist zu Ende, nichts erscheint. */
    fun end(attempt: Int) {
        if (attempt == running) running = null
    }

    /**
     * Der Versuch scheiterte: der Satz erscheint, wenn kein neuerer Versuch begann und der Hinweis noch vorn steht (`stillThere`: sein Reiter und seine
     * Seite oben); sonst geht er.
     */
    fun finish(attempt: Int, at: RetryPlace, shown: ConnectionTrouble.Notice, stillThere: Boolean) {
        if (attempt != this.attempt) return
        running = null
        if (stillThere) {
            place = at
            notice = shown
        } else {
            place = null
            notice = null
        }
    }

    fun shown(at: RetryPlace): ConnectionTrouble.Notice? = if (at == place) notice else null

    /** Der Knopf an `at` nimmt den Fokus: sein Satz steht da und der Nutzer hat seither nichts bewegt. */
    fun grabsFocus(at: RetryPlace): Boolean = shown(at) != null && !moved

    /** Der Knopf hat den Fokus genommen: erst ein neuer Versuch holt ihn wieder. */
    fun focusTaken() { moved = true }

    /** Der Hinweis an `at` ist verschwunden: sein Satz geht mit, ausser ein Versuch laeuft (dann zeigt die Seite nur ihr Laden). */
    fun clear(at: RetryPlace) {
        if (at != place || running != null) return
        place = null
        notice = null
    }

    /** Eine Richtungstaste der Fernbedienung: der Nutzer bewegt den Fokus selbst, der Knopf holt ihn nicht mehr zurueck. */
    fun userMoved() { moved = true }
}

/** Die Zeile unter dem Knopf (Fernseher, `MainShell`); null: der Grund geht an `LocalRetryCapsule`. */
val LocalRetryFeedback = staticCompositionLocalOf<RetryFeedback?> { null }

/** Handy und Tablet: der Grund eines vergeblichen Versuchs geht an die Kapsel ueber der Reiterleiste (`MainShell`). */
val LocalRetryCapsule = staticCompositionLocalOf<((String) -> Unit)?> { null }

/**
 * "Erneut versuchen" sieht auch unter der anderen Adresse des Servers nach (`AppModel.retryConnection`); wahr, wenn die Seiten danach von selbst neu laden.
 * null: das Profil hat keine zweite.
 */
val LocalRetryConnection = staticCompositionLocalOf<(suspend () -> Boolean)?> { null }

/** Ob der Hinweis an `place` noch vorn steht (Fernseher: sein Reiter gewaehlt, seine Seite oben). Ohne Navigation immer. */
val LocalRetryStillThere = staticCompositionLocalOf<(RetryPlace) -> Boolean> { { true } }

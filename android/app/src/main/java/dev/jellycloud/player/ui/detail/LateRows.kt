package dev.jellycloud.player.ui.detail

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged

/**
 * Reihen, die nach der Seite eintreffen koennen (Kollektionen, "Empfohlen", "Aehnliche Titel"): eine Reihe, die schon steht, rueckt nicht. Eine neue
 * erscheint, solange die Seite an ihrem Anfang steht oder ihre Stelle noch unter dem Bild liegt. Sieht der Nutzer die Stelle schon, ist er an ihr vorbei
 * oder liegt der Fokus dort oder darunter, wartet sie auf den naechsten Besuch der Seite. Lebt so lange wie die Seite (`retained`).
 */
internal class LateRows(private val list: LazyListState) {
    private var visit: Any? = null
    private var standing = emptySet<String>()
    private var waiting = emptySet<String>()
    /** Der Eintrag mit dem Fokus; verlaesst man die Seite, der, auf den er zurueckkehrt. */
    private var focused: String? = null
    private var hold: (() -> Unit)? = null

    /** `order`: die Eintraege am Ende der Seite von oben nach unten, `ready`: welche Reihen davon Titel haben. Ergebnis: welche jetzt dastehen. */
    @Composable
    fun shown(order: List<String>, ready: List<String>): Set<String> {
        val visit = remember { Any() }
        val rows = Snapshot.withoutReadObservation { update(order, ready, visit) }
        SideEffect { hold?.invoke(); hold = null }
        return rows
    }

    private fun update(order: List<String>, ready: List<String>, visit: Any): Set<String> {
        val opened = visit !== this.visit
        this.visit = visit
        standing = standing.intersect(ready.toSet())
        waiting = if (opened) emptySet() else waiting.intersect(ready.toSet())
        val new = ready.filter { it !in standing && it !in waiting }
        val now = if (opened) new else new.filter { mayAppear(order, order.indexOf(it)) }
        if (opened) holdFocused(order, now)
        standing = standing + now
        waiting = waiting + (new - now.toSet())
        return standing
    }

    private fun mayAppear(order: List<String>, place: Int): Boolean = when {
        focused?.let { order.indexOf(it) >= place } == true -> false
        !list.canScrollBackward -> true
        else -> list.layoutInfo.visibleItemsInfo.none { shown -> order.indexOfFirst { it == shown.key } > place }
    }

    /** Zurueck auf der Seite, und ueber der Reihe mit dem Fokus kommen neue dazu: sie bleibt an ihrer Stelle, sonst faende der Fokus seine Karte nicht wieder. */
    private fun holdFocused(order: List<String>, new: List<String>) {
        val key = focused ?: return
        val before = new.count { order.indexOf(it) < order.indexOf(key) }
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        if (before > 0) hold = { list.requestScrollToItem(item.index + before, -item.offset) }
    }

    /** Merkt sich den Fokus im Eintrag `key`. `inFront`: die Seite liegt vorn; geht der Fokus, weil sie verlassen wird, kehrt er hierher zurueck. */
    fun Modifier.notesFocus(key: String, inFront: () -> Boolean): Modifier = onFocusChanged {
        if (it.hasFocus) focused = key else if (focused == key && inFront()) focused = null
    }
}

package dev.jellycloud.player.design

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import dev.jellycloud.player.core.CardFocusRules
import kotlinx.coroutines.launch

/**
 * Fernseher: Fokus-Gedaechtnis einer Reihe oder eines Rasters von Karten (Vorlage: `cardFocusMemory` der Apple-App; Regeln in `CardFocusRules`). Es
 * kennt die Karte, die zuletzt den Fokus hatte, und ihren Platz. Wer von aussen hineinwandert (obere Leiste, andere Reihe, Kopf der Seite), landet auf
 * ihr, beim ersten Mal auf der ersten Karte (Apple Build 118, Plan-Apple-B118 TV1); vorher bekam ihn die Karte, die zufaellig unter dem Ausgangspunkt
 * stand. Verschwindet sie, waehrend sie den Fokus hat (Aktion im Menue der Karte, neu geladene Reihe), gibt die Liste ihn selbst der Karte an ihrem
 * Platz (Apple 115.6); ohne das lag er nirgends, und der naechste Druck der Fernbedienung fing oben links auf der Seite an. Kehrt man auf die Seite
 * zurueck und fehlt die Karte, gilt dasselbe (`FocusMemory.restore`). Lebt so lange wie die Seite (`retained`), damit es die Rueckkehr auf eine neu
 * aufgebaute Seite ueberdauert.
 */
class CardFocusList {
    internal var last: Any? = null
    internal var place: Int? = null
    internal var ids: List<Any> = emptyList()
    internal val requesters = HashMap<Any, FocusRequester>()
    /** Der Fokus liegt gerade in der Liste (`cardClick` erkennt daran eine Karte ausserhalb jeder Liste). */
    internal var hasFocus = false

    /** Gibt der gemerkten Karte den Fokus, fehlt sie, der an ihrem Platz; false, wenn es keine gibt oder sie (noch) nicht steht. */
    internal fun refocus(): Boolean {
        val target = CardFocusRules.target(last, ids, place) ?: return false
        val requester = requesters[target] ?: return false
        return runCatching { requester.requestFocus() }.getOrDefault(false)
    }

    /**
     * Von aussen hinein: die Karte aus `CardFocusRules.entry`. Steht sie gerade nicht (die Liste ist weit von ihr weg gerollt, etwa an den Anfang der
     * Seite, weil der Fokus in der oberen Leiste war), die erste Karte; steht auch die nicht, false (dann die naechste Karte in Richtung der Taste).
     */
    internal fun enter(): Boolean {
        val target = CardFocusRules.entry(last, ids, place) ?: return false
        val requester = requesters[target] ?: ids.firstOrNull()?.let { requesters[it] } ?: return false
        return runCatching { requester.requestFocus() }.getOrDefault(false)
    }

    /** Ein anderes Ergebnis (`resultSwap`): der Platz gehoert zum alten (Apple: neue Identitaet des Gedaechtnisses); die gemerkte Karte zaehlt weiter. */
    fun forgetPlace() { place = null }
}

/**
 * Die Liste selbst (Reihe oder Raster) mit den Kennungen ihrer Karten in ihrer Reihenfolge, als eigene Fokusgruppe: wer mit einer Pfeiltaste von
 * aussen hineinkommt, landet auf der Karte des Gedaechtnisses (`CardFocusList.enter`); ein ausdruecklicher Wunsch (Rueckkehr auf die Seite, eine
 * Karte, die sich selbst den Fokus nimmt) bleibt, wie er ist. Verliert sie den Fokus, weil die Karte mit ihm verschwunden ist, geht er an die Karte
 * an ihrem Platz. Ohne Gedaechtnis (nicht auf dem Fernseher) unveraendert.
 */
fun Modifier.cardFocusList(list: CardFocusList?, ids: List<Any>): Modifier = if (list == null) this else composed {
    val scope = rememberCoroutineScope()
    val inside = remember { booleanArrayOf(false) }
    SideEffect {
        list.place = CardFocusRules.place(list.last, ids, list.place)
        list.ids = ids
    }
    DisposableEffect(list) { onDispose { list.hasFocus = false } }
    onFocusChanged { state ->
        list.hasFocus = state.hasFocus
        if (state.hasFocus) { inside[0] = true; return@onFocusChanged }
        if (!inside[0]) return@onFocusChanged
        inside[0] = false
        // Der Fokus ging woanders hin (Leiste, andere Reihe, eine neue Seite): die Karte gibt es noch. Ist sie fort, lag er auf ihr; gleich danach (die
        // Liste kennt dann ihre neuen Karten) bekommt ihn die an ihrem Platz, noch bevor das naechste Bild ohne Fokus gezeichnet ist
        scope.launch { if (CardFocusRules.vanished(list.last, list.ids)) list.refocus() }
    }
        .focusProperties {
            onEnter = {
                when (requestedFocusDirection) {
                    FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right -> list.enter()
                    else -> Unit
                }
            }
        }
        .focusGroup()
}

/**
 * Fernseher: ein Knopf ausserhalb der Karten, den sich die Seite merkt wie eine Karte (`FocusMemory`; Knoepfe im Bildkopf der Startseite): kehrt man
 * auf die Seite zurueck, liegt der Fokus wieder auf ihm (Apple: das System merkt sich den Fokus jeder Seite), nicht auf der Karte, die ihn davor hatte.
 * `key` ist auf der Seite eindeutig und keinem Titel einer Karte gleich.
 */
fun Modifier.focusMemorySlot(key: String): Modifier = composed {
    val memory = LocalFocusMemory.current ?: return@composed Modifier
    val requester = remember { FocusRequester() }
    DisposableEffect(memory, key) {
        memory.requesters[key] = requester
        onDispose { if (memory.requesters[key] === requester) memory.requesters.remove(key) }
    }
    Modifier.focusRequester(requester).onFocusChanged {
        if (it.isFocused) {
            memory.focused = key
            memory.wantsPrimary = false
            if (memory.list?.hasFocus != true) memory.list = null
        }
    }
}

/**
 * Fernseher: eine Zeile einer Liste mit Gedaechtnis, die keine Karte ist (Mitteilungen; `key` wie in `ids`, `index` ihr Platz). Wie `cardFocusSlot`,
 * dazu merkt sich die Seite, dass der Fokus in dieser Liste lag (bei Karten tut das `cardClick`): kehrt man auf die Seite zurueck, liegt er wieder
 * auf der Zeile bzw. auf der an ihrem Platz (`FocusMemory.restore`).
 */
fun Modifier.rowFocusSlot(list: CardFocusList?, key: String, index: Int): Modifier = if (list == null) this else composed {
    val memory = LocalFocusMemory.current
    cardFocusSlot(list, key, index).onFocusChanged {
        if (it.isFocused && memory != null) {
            memory.focused = key
            memory.wantsPrimary = false
        }
    }
}

/** Eine Karte der Liste (`key` wie in `ids`, `index` ihr Platz): meldet ihren Fokus der Liste und der Seite und nimmt ihn auf Bitte der Liste. */
fun Modifier.cardFocusSlot(list: CardFocusList?, key: Any, index: Int): Modifier = if (list == null) this else composed {
    val requester = remember { FocusRequester() }
    val memory = LocalFocusMemory.current
    val at by rememberUpdatedState(index)
    DisposableEffect(list, key) {
        list.requesters[key] = requester
        onDispose { if (list.requesters[key] === requester) list.requesters.remove(key) }
    }
    focusRequester(requester).onFocusChanged {
        if (it.hasFocus) {
            list.last = key
            list.place = at
            memory?.list = list
        }
    }
}

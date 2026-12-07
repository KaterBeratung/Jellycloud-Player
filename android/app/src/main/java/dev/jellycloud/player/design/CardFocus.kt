package dev.jellycloud.player.design

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import dev.jellycloud.player.core.CardFocusRules
import kotlinx.coroutines.launch

/**
 * Fernseher: Fokus-Gedaechtnis einer Reihe oder eines Rasters von Karten (Vorlage: `CardFocusMemory` der Apple-App, Build 115.6; Regeln in
 * `CardFocusRules`). Es kennt die Karte, die zuletzt den Fokus hatte, und ihren Platz. Verschwindet sie, waehrend sie den Fokus hat (Aktion im Menue
 * der Karte, neu geladene Reihe), gibt die Liste ihn selbst der Karte an ihrem Platz; ohne das lag er nirgends, und der naechste Druck der
 * Fernbedienung fing oben links auf der Seite an. Kehrt man auf die Seite zurueck und fehlt die Karte, gilt dasselbe (`FocusMemory.restore`).
 * Lebt so lange wie die Seite (`retained`), damit es die Rueckkehr auf eine neu aufgebaute Seite ueberdauert.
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
}

/**
 * Die Liste selbst (Reihe oder Raster) mit den Kennungen ihrer Karten in ihrer Reihenfolge. Verliert sie den Fokus, weil die Karte mit ihm verschwunden
 * ist, geht er an die Karte an ihrem Platz. Ohne Gedaechtnis (nicht auf dem Fernseher) unveraendert.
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

package dev.jellycloud.player.design

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.unit.Dp

/**
 * Auftritt der Karten einer waagerechten Reihe (Apple 147.1, `appearRise(index)` ohne Grenze): ein Baustein fuer jede Reihe, deren Karten einzeln
 * auftreten (`Modifier.rowRise`). Bis 1.2.97 traten nur die ersten acht Karten auf: auf einem breiten Tablet standen die neunte und alle weiteren
 * schon fertig da, waehrend die vorderen einblendeten, und die vorderen traten jedes Mal wieder auf, wenn man zurueckrollte.
 * - Jede Karte, die beim Erscheinen der Reihe im Bild steht, tritt auf, von links nach rechts; die erste im Bild beginnt sofort, auch wenn die Reihe
 *   weiter hinten steht.
 * - Abstand 35 ms; stehen mehr als acht Karten im Bild, 280 ms geteilt durch ihre Zahl (`RiseRule.rowStepMs`).
 * - Sobald die Reihe rollt, tritt nichts mehr auf (`RiseGate`): was das Rollen hereinholt oder neu aufbaut, steht sofort da. Ein neuer Bestand (`key`)
 *   tritt wieder auf.
 */
@Stable
class RowRise internal constructor(internal val stepMs: Int, internal val gate: RiseGate) {
    private var first = -1

    /** Platz der Karte im Auftritt, gezaehlt von der ersten, die entsteht: die Reihe baut ihre Karten von der ersten im Bild an auf. */
    internal fun slot(index: Int): Int {
        if (first < 0 || index < first) first = index
        return index - first
    }
}

/**
 * Auftritt der Reihe `state`. `key`: der Bestand (ein anderer tritt neu auf); `card`: Breite einer Karte; `open = false`: die Reihe kam selbst erst
 * durch das Rollen ihrer Seite ins Bild, ihre Karten stehen sofort da.
 */
@Composable
fun rememberRowRise(state: LazyListState, key: Any?, card: Dp = LocalLayout.current.posterWidth, open: Boolean = true): RowRise {
    val layout = LocalLayout.current
    val gate = rememberRiseGate(state, key, open)
    val step = RiseRule.rowStepMs(RiseRule.rowCards(card.value, layout.gap.value, layout.pad.value, layout.width.value))
    return remember(step, gate) { RowRise(step, gate) }
}

/** Karte an der Stelle `index` einer waagerechten Reihe (siehe `RowRise`). */
fun Modifier.rowRise(rise: RowRise, index: Int): Modifier = composed {
    val slot = remember(rise) { rise.slot(index) }
    appearRise(slot, rise.stepMs, Int.MAX_VALUE, enabled = rise.gate.open)
}

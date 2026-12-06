package dev.jellycloud.player.ui.home

import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.ResultSwapRule
import dev.jellycloud.player.ui.detail.EpisodeArrival
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ruhiges Neuladen (Apple Build 115.5, Plan-Apple-B115 N2): wann das Gezeigte ausblendet, wann es nach oben geht, welche Reihe neu beginnt. */
class ResultSwapRulesTest {
    @Test fun ausblendenUndNachOben() {
        // Ausgeblendet nur, solange etwas anderes gefragt ist als gezeigt wird; vor dem ersten Ergebnis gibt es nichts auszublenden
        assertFalse(ResultSwapRule.hidesOld<String>(null, "a"))
        assertFalse(ResultSwapRule.hidesOld("a", "a"))
        assertTrue(ResultSwapRule.hidesOld("a", "b"))
        assertFalse(ResultSwapRule.hidesOld<String>("a", null))
        // Nach oben, wenn ein anderes Ergebnis da ist; das erste Ergebnis und dasselbe noch einmal lassen die Stelle
        assertFalse(ResultSwapRule.scrollsToTop<String>(null, "a"))
        assertFalse(ResultSwapRule.scrollsToTop("a", "a"))
        assertTrue(ResultSwapRule.scrollsToTop("a", "b"))
    }

    private fun item(id: String) = BaseItem(id = id, name = id, type = "Movie")
    private fun row(id: String, vararg ids: String) = HomeStore.Row(id, id, HomeStore.Style.POSTER, ids.map(::item))

    @Test fun reiheBeginntNurMitAnderenTiteln() {
        val before = listOf(row("neu", "a", "b").copy(content = 3), row("fav", "x"), row("weiter", "p", "q"))
        val after = HomeStore.revised(listOf(row("neu", "a", "b"), row("fav", "y", "x"), row("weiter", "q", "p"), row("frisch", "z")), before)
        // Gleiche Titel in gleicher Reihenfolge: Stand bleibt (Stelle, kein Einsteigen); andere Titel oder Reihenfolge: neuer Stand; neue Reihe: 0
        assertEquals(listOf(3, 1, 1, 0), after.map { it.content })
        // Die Reihe mit dem Fokus (Fernseher) behaelt ihren Stand, auch mit anderen Titeln: der Fokus bleibt auf seiner Karte
        assertEquals(0, HomeStore.revised(listOf(row("fav", "y", "x")), before, held = "fav").single().content)
    }

    @Test fun folgenTretenNurNachEinemWechselAuf() {
        val arrival = EpisodeArrival()
        // Die Staffel, mit der die Seite oeffnet, steht mit ihr da
        assertFalse(arrival.rises("s1", "e1"))
        assertFalse(arrival.rises(null, "e1"))
        // Eine andere Staffel: jede Folge tritt einmal auf, beim Zurueckrollen zu ihr nicht noch einmal
        assertTrue(arrival.rises("s2", "e1"))
        assertTrue(arrival.rises("s2", "e2"))
        assertFalse(arrival.rises("s2", "e1"))
        // Wieder die erste: auch sie tritt an die Stelle einer anderen, ihre Folgen treten auf (je einmal)
        assertTrue(arrival.rises("s1", "e1"))
        assertFalse(arrival.rises("s1", "e1"))
        // Eine neue Seite (neue Regel) oeffnet ohne Auftritt
        assertFalse(EpisodeArrival().rises("s2", "e1"))
    }
}

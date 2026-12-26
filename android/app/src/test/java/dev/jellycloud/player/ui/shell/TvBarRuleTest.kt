package dev.jellycloud.player.ui.shell

import androidx.compose.ui.input.key.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Obere Leiste des Fernsehers wie Apple TV (1.2.68): wann sie verborgen ist und wo die Glaskapsel steht. */
class TvBarRuleTest {
    @Test fun verborgenNurAufUnterseitenOhneFokus() {
        // Erste Seite eines Reiters: immer zu sehen
        assertFalse(TvBarRule.concealed(atRoot = true, barHasFocus = false))
        assertFalse(TvBarRule.concealed(atRoot = true, barHasFocus = true))
        // Unterseite: verborgen, bis der Fokus in die Leiste geht
        assertTrue(TvBarRule.concealed(atRoot = false, barHasFocus = false))
        assertFalse(TvBarRule.concealed(atRoot = false, barHasFocus = true))
    }

    @Test fun kapselMittigOderNebenDemAngebot() {
        fun x(left: Int, right: Int, width: Int = 1000) = TvBarRule.capsuleX(width, capsule = 600, left = left, right = right)
        // Allein mittig
        assertEquals(200, x(0, 0))
        // Was links oder rechts neben die mittige Kapsel passt, laesst sie dort
        assertEquals(200, x(150, 0))
        assertEquals(200, x(200, 200))
        // Breiter: sie rueckt so weit zur Seite wie noetig
        assertEquals(320, x(320, 0))
        assertEquals(170, x(0, 230))
        assertEquals(320, x(320, 60))
        // Hoechstens bis an den Rand
        assertEquals(400, x(500, 0))
        assertEquals(0, x(0, 500))
        // Breiter als die Reihe: am linken Rand
        assertEquals(0, x(0, 0, width = 500))
    }

    /** Seit 1.2.106: mit welchen Tasten der Nutzer den Fokus in der Leiste selbst fuehrt (eine Seite, die noch laedt, holt ihn dann nicht mehr). */
    @Test fun tastenDieDenFokusFuehren() {
        listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionCenter, Key.Enter).forEachIndexed { i, k -> assertTrue("fuehrt $i", TvBarRule.leads(k)) }
        // "Nach unten" will in die Seite, "nach oben" fuehrt nirgends hin, Zurueck schliesst die Seite
        listOf(Key.DirectionDown, Key.DirectionUp, Key.Back).forEachIndexed { i, k -> assertFalse("fuehrt nicht $i", TvBarRule.leads(k)) }
    }

    @Test fun gewaehltErscheintDerReiterMitDemFokus() {
        assertEquals(MainTab.MOVIES, shownTab(MainTab.MOVIES, MainTab.HOME))
        assertEquals(MainTab.HOME, shownTab(null, MainTab.HOME))
    }
}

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
        // Ohne Angebot mittig
        assertEquals(200, TvBarRule.capsuleX(width = 1000, capsule = 600, reserved = 0))
        // Ein Angebot, das links neben die mittige Kapsel passt: sie bleibt mittig
        assertEquals(200, TvBarRule.capsuleX(width = 1000, capsule = 600, reserved = 150))
        assertEquals(200, TvBarRule.capsuleX(width = 1000, capsule = 600, reserved = 200))
        // Breiter: die Kapsel rueckt so weit nach rechts wie noetig
        assertEquals(320, TvBarRule.capsuleX(width = 1000, capsule = 600, reserved = 320))
        // Hoechstens bis an den rechten Rand
        assertEquals(400, TvBarRule.capsuleX(width = 1000, capsule = 600, reserved = 500))
        // Breiter als die Reihe: am linken Rand
        assertEquals(0, TvBarRule.capsuleX(width = 500, capsule = 600, reserved = 0))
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

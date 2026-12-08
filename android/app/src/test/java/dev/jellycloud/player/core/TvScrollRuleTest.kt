package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** Scrollen zum Fokus auf dem Fernseher (Plan-Apple-B118 TV1 c; Messungen aus `tvos-fokus.md` der Apple-App: 180 von 1080 pt, nur das Fehlende). */
class TvScrollRuleTest {
    private val page = 1080f
    private val edge = page / 6f

    @Test fun innerhalbDerRaenderRolltNichts() {
        assertEquals(0f, TvScrollRule.distance(300f, 400f, page, edge), 0.01f)
        assertEquals("genau am Rand", 0f, TvScrollRule.distance(180f, 720f, page, edge), 0.01f)
    }

    @Test fun nurDasFehlende() {
        assertEquals("unten zu nah: Unterkante auf 900", 100f, TvScrollRule.distance(600f, 400f, page, edge), 0.01f)
        assertEquals("oben zu nah: Oberkante auf 180", -58f, TvScrollRule.distance(122f, 300f, page, edge), 0.01f)
        assertEquals("weit unten ausserhalb", 1500f, TvScrollRule.distance(2000f, 400f, page, edge), 0.01f)
    }

    @Test fun groesserAlsDerPlatzDieNaehereKante() {
        assertEquals("von oben hinein: Anfang an den Rand", 20f, TvScrollRule.distance(200f, 800f, page, edge), 0.01f)
        assertEquals("von unten hinein: Ende an den Rand", -400f, TvScrollRule.distance(-500f, 1000f, page, edge), 0.01f)
        assertEquals("fuellt den Platz schon", 0f, TvScrollRule.distance(0f, 1000f, page, edge), 0.01f)
    }

    @Test fun reiheMitSeitenrand() {
        val row = 960f
        val pad = 48f
        assertEquals("erste Karte am Rand", 0f, TvScrollRule.distance(48f, 128f, row, pad), 0.01f)
        assertEquals("rechts hinaus: nur bis zum Rand", 24f, TvScrollRule.distance(808f, 128f, row, pad), 0.01f)
    }

    @Test fun randHoechstensDieHaelfte() {
        assertEquals(0f, TvScrollRule.distance(0f, 10f, 10f, 100f), 0.01f)
    }
}

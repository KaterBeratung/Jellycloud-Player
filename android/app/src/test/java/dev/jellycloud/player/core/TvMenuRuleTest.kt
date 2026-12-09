package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Glaskarte eines Menues am Knopf auf dem Fernseher (Plan-Apple-B118 TV3; Apple `TVProfileCover`: 22 pt unter dem Knopf, 18 pt ueber seine Kante). */
class TvMenuRuleTest {
    private val w = 1920f
    private val h = 1080f
    private val gap = 22f
    private val margin = 60f
    private val outset = 18f
    private val card = 660f

    private fun place(anchor: TvMenuRule.Bounds, height: Float) = TvMenuRule.place(anchor, card, height, w, h, gap, margin, outset)

    @Test fun rechtsUnterDemKnopfAnSeinerRechtenKante() {
        // Profil oben rechts in der Leiste
        val p = place(TvMenuRule.Bounds(1400f, 40f, 1480f, 120f), 500f)
        assertTrue(p.trailing)
        assertTrue(p.below)
        assertEquals("rechte Kante 18 ueber den Knopf", 1480f + 18f - card, p.x, 0.01f)
        assertEquals("22 unter dem Knopf", 142f, p.y, 0.01f)
    }

    @Test fun linksAnDerLinkenKante() {
        val p = place(TvMenuRule.Bounds(300f, 500f, 520f, 560f), 300f)
        assertFalse(p.trailing)
        assertEquals(300f - 18f, p.x, 0.01f)
    }

    @Test fun nieUeberDenRand() {
        assertEquals("links am Rand", margin, place(TvMenuRule.Bounds(10f, 100f, 90f, 160f), 300f).x, 0.01f)
        assertEquals("rechts am Rand", w - margin - card, place(TvMenuRule.Bounds(1850f, 100f, 1910f, 160f), 300f).x, 0.01f)
    }

    @Test fun ohnePlatzUntenDarueber() {
        val anchor = TvMenuRule.Bounds(200f, 800f, 500f, 880f)
        val p = place(anchor, 400f)
        assertFalse(p.below)
        assertEquals("Unterkante 22 ueber dem Knopf", 800f - 22f - 400f, p.y, 0.01f)
    }

    @Test fun passtNirgendsGanzDieGroessereSeite() {
        val anchor = TvMenuRule.Bounds(200f, 300f, 500f, 360f)
        assertEquals("Platz unten 1080 - 60 - 360 - 22", 638f, TvMenuRule.room(anchor, h, gap, margin), 0.01f)
        val p = place(anchor, 638f)
        assertTrue(p.below)
        assertEquals(382f, p.y, 0.01f)
        // Weiter unten ist oben mehr Platz: die Karte steht darueber, nie ueber dem oberen Rand
        val low = TvMenuRule.Bounds(200f, 700f, 500f, 760f)
        assertEquals(618f, TvMenuRule.room(low, h, gap, margin), 0.01f)
        val q = place(low, 618f)
        assertFalse(q.below)
        assertEquals(margin, q.y, 0.01f)
    }
}

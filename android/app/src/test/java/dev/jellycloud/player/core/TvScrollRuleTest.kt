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

    /**
     * Startseite mit Bildkopf (Plan-Apple-B118 TV2, Apple `HomeView+TV`): Bildkopf 1080 - 196 hoch, die Reihen stehen mit dem Fokus 180 unter dem oberen
     * Rand. Im Bildkopf an den Anfang, in die Reihen mindestens bis dorthin, in ihnen wie jede Seite.
     */
    @Test fun startseiteMitBildkopf() {
        val hero = page - 196f
        val inset = 180f
        fun home(offset: Float, size: Float, scroll: Float) = TvScrollRule.home(offset, size, page, scroll, hero, inset)
        assertEquals("Knopf im Bildkopf, Seite am Anfang", 0f, home(700f, 80f, 0f), 0.01f)
        assertEquals("aus den Reihen zurueck in den Bildkopf: ganz an den Anfang", -2000f, home(700f - 2000f, 80f, 2000f), 0.01f)
        // Erste Reihe: Karte 60 unter ihrem Anfang. Das Sechstel allein rollte nur 344 weit, die Reihen stuenden dann tiefer als am Fokusrand
        assertEquals("in die Reihen: der Anfang der Reihen 180 unter dem Rand", hero - inset, home(hero + 60f, 300f, 0f), 0.01f)
        val anchor = hero - inset
        assertEquals("naechste Reihe: wie jede Seite", 40f, home(hero + 400f + 60f - anchor, 300f, anchor), 0.01f)
        assertEquals("zurueck in die erste Reihe: steht schon", 0f, home(hero + 60f - (anchor + 40f), 300f, anchor + 40f), 0.01f)
        assertEquals("weiter unten zurueck: wie jede Seite", -236f, home(hero + 60f - 1000f, 300f, 1000f), 0.01f)
        assertEquals("halb hinaufgerollt: weiter bis zum Anfang der Reihen", anchor - 300f, home(hero + 60f - 300f, 300f, 300f), 0.01f)
        assertEquals("ohne Bildkopf wie jede Seite", TvScrollRule.distance(600f, 400f, page, edge), TvScrollRule.home(600f, 400f, page, 0f, 0f, inset), 0.01f)
    }

    /**
     * Detailseite mit Bildkopf (Plan-Apple-B118 TV2b, Apple `DetailView`, `HeaderStaysPut`): der Bildkopf ist so hoch wie die Seite (1080). Darin steht
     * die Seite am Anfang, auch zurueck aus den Abschnitten darunter; darunter wie jede Seite.
     */
    @Test fun detailseiteMitBildkopf() {
        fun detail(offset: Float, size: Float, scroll: Float?) = TvScrollRule.detail(offset, size, page, scroll)
        assertEquals("Knoepfe unten im Bildkopf: die Seite bleibt stehen (das Sechstel wollte 66 rollen)", 0f, detail(900f, 66f, 0f), 0.01f)
        assertEquals("zurueck aus den Abschnitten auf Abspielen: ganz an den Anfang", -500f, detail(900f - 500f, 66f, 500f), 0.01f)
        assertEquals("Logo der Serie oben im Bildkopf", -300f, detail(200f - 300f, 110f, 300f), 0.01f)
        assertEquals("in die Spuren gleich unter dem Bild: das Fehlende bis zum Sechstel", 284f, detail(page + 24f, 80f, 0f), 0.01f)
        assertEquals("weiter unten wie jede Seite", 100f, detail(600f, 400f, 1000f), 0.01f)
        assertEquals("Bildkopf ganz hinausgerollt: wie jede Seite", TvScrollRule.distance(600f, 400f, page, edge), detail(600f, 400f, null), 0.01f)
    }
}

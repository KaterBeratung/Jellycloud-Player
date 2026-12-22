package dev.jellycloud.player.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auftritt der Plakatraster (Plan-Apple-B118 R6, Apple 117.4–117.4c; Faelle wie `RiseRuleTests.gridRisesRowByRow` der Apple-App). */
class RiseRuleTest {
    /** Zeilenweise von oben nach unten: die Karten einer Zeile zusammen, je Zeile ein Schritt (bis 1.2.80 je Karte, von links nach rechts). */
    @Test fun zeileFuerZeile() {
        val columns = 4
        val rows = RiseRule.gridRows(row = 291f, screen = 1180f)
        val delays = (0 until 12).map { RiseRule.delayMs(RiseRule.gridRow(it, columns), RiseRule.GRID_STEP_MS, rows) }
        assertEquals(listOf(0, 0, 0, 0, 50, 50, 50, 50, 100, 100, 100, 100), delays)
    }

    /** Alle Zeilen des ersten Bildes treten auf, nicht nur drei (sonst stand die vierte vor den oberen da); was tiefer liegt, steht sofort da. */
    @Test fun alleZeilenDesErstenBildes() {
        val columns = 4
        val rows = RiseRule.gridRows(row = 291f, screen = 1180f)
        assertEquals("aufgerundet und eine dazu", 6, rows)
        assertTrue("die fuenfte Zeile tritt auf", RiseRule.rises(RiseRule.gridRow(16, columns), rows))
        assertTrue("die sechste (angeschnitten) auch", RiseRule.rises(RiseRule.gridRow(20, columns), rows))
        assertFalse("die siebte steht sofort da", RiseRule.rises(RiseRule.gridRow(24, columns), rows))
    }

    @Test fun ohneMasseDreiZeilen() {
        assertEquals(3, RiseRule.gridRows(row = 291f, screen = 0f))
        assertEquals(3, RiseRule.gridRows(row = 0f, screen = 800f))
        assertEquals("ohne Spalten zaehlt jede Karte als Zeile", 3, RiseRule.gridRow(3, 0))
    }

    /** Kommt eine Zeile ins Bild, werden die Plakate der naechsten drei Zeilen vorab geladen, nie ueber das Ende hinaus. */
    @Test fun vorabLaden() {
        assertEquals(3..11, RiseRule.preload(0, 3, 100))
        assertEquals("von jeder Karte der Zeile aus dieselben", 6..14, RiseRule.preload(5, 3, 100))
        assertEquals("am Ende gekuerzt", 93..94, RiseRule.preload(90, 3, 95))
        assertTrue("letzte Zeile: nichts mehr", RiseRule.preload(99, 3, 100).isEmpty())
    }

    /** Waagerechte Reihe (Apple 147.1, `RiseRuleTests.smallScreensKeepTheirPace`): 35 ms je Karte, solange hoechstens acht im Bild stehen. */
    @Test fun reiheSchmalBehaeltIhrTempo() {
        assertEquals("Handy", 8, RiseRule.rowCards(card = 118f, gap = 12f, pad = 16f, screen = 393f))
        assertEquals("Fernseher", 8, RiseRule.rowCards(card = 115f, gap = 14f, pad = 48f, screen = 960f))
        assertEquals("Tablet hochkant", 8, RiseRule.rowCards(card = 150f, gap = 12f, pad = 28f, screen = 800f))
        assertEquals(35, RiseRule.rowStepMs(8))
        assertEquals(35, RiseRule.rowStepMs(3))
        assertEquals("ohne Masse die Vorgabe", 8, RiseRule.rowCards(0f, 0f, 0f, 1000f))
    }

    /** Eine breite Reihe braucht nicht laenger (`everyCardOfARowRises`): 280 ms geteilt durch die Karten im Bild; jede Karte tritt auf. */
    @Test fun reiheBreitBrauchtNichtLaenger() {
        assertEquals("Tablet quer, ab rund 1330 dp mehr als acht", 9, RiseRule.rowCards(card = 150f, gap = 12f, pad = 28f, screen = 1330f))
        val wide = RiseRule.rowCards(card = 150f, gap = 12f, pad = 28f, screen = 1973f)
        assertEquals(13, wide)
        assertEquals(22, RiseRule.rowStepMs(wide))
        for (cards in 9..24) assertTrue("$cards Karten: hoechstens 0,3 s bis zur letzten", RiseRule.rowStepMs(cards) * (cards - 1) <= 300)
        assertTrue("ohne Grenze tritt auch die zwanzigste Karte auf", RiseRule.rises(19, Int.MAX_VALUE))
        assertEquals(19 * 22, RiseRule.delayMs(19, 22, Int.MAX_VALUE))
    }
}

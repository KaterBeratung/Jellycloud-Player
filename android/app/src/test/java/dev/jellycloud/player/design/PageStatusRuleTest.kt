package dev.jellycloud.player.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lage des Hinweises einer ganzen Seite (Apple 147.19/147.25): in der Mitte des freien Bereichs, der Knopf darunter; im niedrigen Fenster endet
 * der Knopf ueber dem, was den Bereich unten verdeckt (Reiterleiste, stehende Kapsel, Tastatur). Masse in Bildpunkten wie im Baustein.
 */
class PageStatusRuleTest {
    private fun place(area: Int, covered: Int, notice: Int = 130, action: Int = 48, hint: Int = 64) =
        PageStatusRule.place(area, covered, notice, action, gap = 18, margin = 8, hint = hint)

    /** Hohes Fenster: der Hinweis in der Mitte des Freien, der Knopf zaehlt nicht mit; nichts rollt. */
    @Test fun mitteDesFreienBereichs() {
        val at = place(area = 700, covered = 88)
        assertEquals((700 - 88 - 130) / 2, at.top)
        assertEquals("nichts rollt", 700, at.height)
        assertEquals("ohne Knopf dieselbe Mitte (beim Laden und beim Fehler)", at.top, place(700, 88, action = 0).top)
    }

    /** Wird es eng, rueckt beides nach oben: erst bleibt der Platz der Kapsel unter dem Knopf frei, dann nur noch der Abstand zur Leiste. */
    @Test fun knopfEndetUeberDemVerdeckten() {
        // Mitte waere 71, der Knopf endete bei 267 und laege im Platz der Kapsel (ab 208)
        val withHint = place(area = 360, covered = 88)
        assertEquals(272 - 64 - 196, withHint.top)
        assertEquals("Knopf endet am Platz der Kapsel", 272 - 64, withHint.top + 196)
        // Fuer die Kapsel reicht es nicht mehr (196 + 64 > 232): der Knopf endet 8 ueber dem Verdeckten
        val tight = place(area = 320, covered = 88)
        assertEquals(232 - 8 - 196, tight.top)
        assertEquals("nichts rollt", 320, tight.height)
        // Ohne Kapsel (Fernseher, Hinweis ohne erneuten Versuch) gilt gleich der Abstand
        assertEquals(272 - 8 - 196, place(area = 360, covered = 88, hint = 0).top)
    }

    /** Hoeher als das Freie: der Hinweis beginnt oben, die Seite rollt so weit, dass der Knopf ueber dem Verdeckten endet. */
    @Test fun zuHochRollt() {
        val at = place(area = 280, covered = 88)
        assertEquals(0, at.top)
        assertEquals(196 + 8 + 88, at.height)
        assertTrue("rollt", at.height > 280)
        // Am Ende des Rollwegs: Knopf endet bei (Hoehe - Rollweg) = Bereich - Verdecktes - Abstand
        assertEquals(280 - 88 - 8, 196 - (at.height - 280))
    }

    /** Die Tastatur verdeckt mehr als die Reiterleiste: der Hinweis steht in der Mitte darueber (Suche: "Keine Ergebnisse"). */
    @Test fun tastatur() {
        val open = place(area = 700, covered = 320, action = 0)
        assertEquals((700 - 320 - 130) / 2, open.top)
        assertTrue("ganz ueber der Tastatur", open.top + 130 <= 700 - 320)
        // Ganz verdeckt: nichts wird negativ
        val gone = place(area = 300, covered = 400)
        assertEquals(0, gone.top)
    }
}

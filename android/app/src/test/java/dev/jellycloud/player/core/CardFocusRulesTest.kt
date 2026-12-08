package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fokus einer Reihe, deren Karte mit dem Fokus verschwindet (Plan-Apple-B115 N6, Apple 115.6; Faelle wie die zu `CardFocusDefault` in `MenuPresenceTests` der Apple-App). */
class CardFocusRulesTest {
    @Test fun dieGemerkteBleibt() {
        assertEquals("b", CardFocusRules.target("b", listOf("a", "b", "c"), 1))
        assertEquals("gerueckt: sie bleibt, auch an anderem Platz", "b", CardFocusRules.target("b", listOf("x", "a", "b", "c"), 1))
        assertFalse(CardFocusRules.vanished("b", listOf("a", "b")))
    }

    @Test fun verschwundenDieAnIhremPlatz() {
        assertTrue(CardFocusRules.vanished("b", listOf("a", "c")))
        assertEquals("die nachgerueckte", "c", CardFocusRules.target("b", listOf("a", "c", "d"), 1))
        assertEquals("die erste war es: die neue erste", "b", CardFocusRules.target("a", listOf("b", "c"), 0))
        assertEquals("die letzte war es: die davor", "b", CardFocusRules.target("c", listOf("a", "b"), 2))
        assertEquals("mehrere fort: die letzte, die es noch gibt", "a", CardFocusRules.target("d", listOf("a"), 3))
    }

    @Test fun ohneGemerkteOderPlatzKeine() {
        assertNull(CardFocusRules.target(null, listOf("a"), 0))
        assertNull(CardFocusRules.target("b", listOf("a"), null))
        assertNull("die Reihe ist leer", CardFocusRules.target("b", emptyList(), 0))
        assertFalse(CardFocusRules.vanished(null, listOf("a")))
    }

    /** Von aussen hinein (Plan-Apple-B118 TV1 a; Faelle wie `CardFocusDefaultTests` der Apple-App): Gedaechtnis, sonst die erste Karte. */
    @Test fun hineinwandern() {
        assertEquals("die gemerkte", "c", CardFocusRules.entry("c", listOf("a", "b", "c"), 2))
        assertEquals("zum ersten Mal: die erste", "a", CardFocusRules.entry(null, listOf("a", "b"), null))
        assertEquals("ohne Platz und fort: die erste", "a", CardFocusRules.entry("z", listOf("a", "b"), null))
        assertEquals("fort: die an ihrem Platz", "b", CardFocusRules.entry("z", listOf("a", "b", "c"), 1))
        assertNull("leer: keine", CardFocusRules.entry("a", emptyList<String>(), 0))
        assertEquals("ein Platz ohne gemerkte Karte zaehlt nicht", "a", CardFocusRules.entry(null, listOf("a", "b"), 1))
    }

    @Test fun derPlatzWandertMit() {
        assertEquals(2, CardFocusRules.place("b", listOf("x", "a", "b"), 1))
        assertEquals("fehlt sie, bleibt der alte", 1, CardFocusRules.place("b", listOf("a", "c"), 1))
        assertNull(CardFocusRules.place(null, listOf("a"), null))
    }
}

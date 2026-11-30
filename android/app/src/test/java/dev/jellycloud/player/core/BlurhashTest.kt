package dev.jellycloud.player.core

import dev.jellycloud.player.design.Blurhash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Blurhash: Beispiel aus der Beschreibung des Formats; ungueltige Texte ergeben nichts (dann Schimmer statt Bild). */
class BlurhashTest {
    @Test fun entschluesselt() {
        val px = Blurhash.pixels("LEHV6nWB2yk8pyo0adR*.7kCMdnj", 32, 32)
        assertNotNull(px)
        assertEquals(32 * 32, px!!.size)
        assertTrue(px.all { (it ushr 24) == 0xff })
        // Mittelwert nahe der Grundfarbe (DC) des Beispiels, kein Schwarz oder Weiss
        val avg = px.map { (((it shr 16) and 255) + ((it shr 8) and 255) + (it and 255)) / 3.0 }.average()
        assertTrue(avg in 20.0..235.0)
    }

    @Test fun ungueltig() {
        assertNull(Blurhash.pixels("LEHV6nWB2yk8", 8, 8))
        assertNull(Blurhash.pixels("L!!!!!!!!!!!!!!!!!!!!!!!!!!!", 8, 8))
        assertNull(Blurhash.decode(null))
        assertNull(Blurhash.decode("abc"))
    }
}

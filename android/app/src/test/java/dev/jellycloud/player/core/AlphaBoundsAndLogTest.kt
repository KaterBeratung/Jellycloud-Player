package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Logos auf ihre sichtbaren Pixel zuschneiden (Apple Build 113) und Aufbewahrung des Wiedergabe-Protokolls (Apple Build 111), wie unter Windows. */
class AlphaBoundsAndLogTest {
    @get:Rule val temp = TemporaryFolder()

    private fun canvas(w: Int, h: Int) = IntArray(w * h)
    private fun IntArray.fill(w: Int, x: Int, y: Int, alpha: Int = 255) { this[y * w + x] = (alpha shl 24) or 0xffffff }

    @Test fun sichtbarerBereich() {
        val px = canvas(10, 6)
        px.fill(10, 2, 1)
        px.fill(10, 6, 4)
        assertEquals(AlphaBounds.Box(2, 1, 5, 4), AlphaBounds.box(px, 10, 6))
        // Schwacher Schatten unter der Schwelle zaehlt nicht, an der Schwelle schon
        px.fill(10, 9, 5, AlphaBounds.THRESHOLD - 1)
        assertEquals(AlphaBounds.Box(2, 1, 5, 4), AlphaBounds.box(px, 10, 6))
        px.fill(10, 9, 5, AlphaBounds.THRESHOLD)
        assertEquals(AlphaBounds.Box(2, 1, 8, 5), AlphaBounds.box(px, 10, 6))
        assertTrue(AlphaBounds.trims(AlphaBounds.box(px, 10, 6), 10, 6))
        // Nichts sichtbar, leer, zu kurz: kein Bereich; ohne Rand: kein Zuschnitt
        assertNull(AlphaBounds.box(canvas(4, 4), 4, 4))
        assertNull(AlphaBounds.box(IntArray(0), 0, 0))
        assertNull(AlphaBounds.box(IntArray(3), 2, 2))
        val full = IntArray(6) { -1 }
        assertFalse(AlphaBounds.trims(AlphaBounds.box(full, 3, 2), 3, 2))
        assertFalse(AlphaBounds.trims(null, 3, 2))
    }

    @Test fun protokollAufbewahrung() {
        assertEquals(listOf(1, 7, 14, 30), AppPrefs.LOG_RETENTION_CHOICES)
        assertEquals(7, AppPrefs().logRetentionDays)
        assertEquals(7, AppPrefs.logRetentionDays(3))
        assertEquals("1 Tag", AppPrefs.logRetentionLabel(1))
        assertEquals("14 Tage", AppPrefs.logRetentionLabel(14))

        val dir = temp.newFolder("logs")
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        fun file(n: String) = File(dir, n)
        fun age(n: String, days: Int) { file(n).setLastModified(now - days * day) }
        var days = 7
        val log = PlaybackLog(dir, days = { days })
        log.prune() // ohne Dateien: nichts
        log.flush()
        file("wiedergabe.log").writeText("neu")
        file("wiedergabe-vorher.log").writeText("alt")
        file("fremd.txt").writeText("bleibt")
        age("wiedergabe-vorher.log", 8)
        age("wiedergabe.log", 6)
        age("fremd.txt", 100)
        log.prune()
        log.flush()
        assertFalse("8 Tage alt bei 7 Tagen Frist", file("wiedergabe-vorher.log").exists())
        assertTrue(file("wiedergabe.log").exists())
        assertTrue("nur die eigenen Protokolle", file("fremd.txt").exists())
        // Kuerzere Frist: die laufende Wiedergabe bleibt, die abgeloeste (6 Tage alt) faellt weg
        log.begin("Art Movie")
        log.flush()
        assertTrue(file("wiedergabe-vorher.log").exists())
        days = 1
        age("wiedergabe.log", 2)
        log.prune()
        log.flush()
        assertTrue("laufende Wiedergabe", file("wiedergabe.log").exists())
        assertFalse(file("wiedergabe-vorher.log").exists())
        // Neue Wiedergabe: ein abgelaufenes Protokoll wird nicht erst zu "vorher"
        age("wiedergabe.log", 3)
        log.begin("Art Episode")
        log.flush()
        assertFalse(file("wiedergabe-vorher.log").exists())
        assertTrue(file("wiedergabe.log").readText().contains("Wiedergabe-Protokoll, begonnen"))
        // Ausdruecklich genannte Frist (Start der App, bevor die Einstellungen geladen sind) gilt vor der gemerkten
        age("wiedergabe.log", 20)
        PlaybackLog(dir, days = { 1 }).apply { prune(30); flush() }
        assertTrue(file("wiedergabe.log").exists())
        PlaybackLog(null).prune() // ohne Ordner: nichts
    }
}

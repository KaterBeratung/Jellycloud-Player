package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Verbindungsprotokoll (Apple 115.9, E4), wie test/connection-log.test.js der Windows-App: Zeilen mit Zeitstempel, neue Datei ab 256 KB, Aufbewahrung. */
class ConnectionLogTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun zeilenMitZeitstempel() {
        val dir = temp.newFolder("logs")
        val log = ConnectionLog(dir, now = { 1_765_000_000_000L })
        log.note("Adressprüfung: https://192.0.2.10:8920 – Verbindung abgelehnt (Code ECONNREFUSED)")
        log.note("zwei\nZeilen\r werden eine")
        log.flush()
        val lines = File(dir, ConnectionLog.FILE).readLines()
        assertEquals(2, lines.size)
        assertEquals("${Dates.isoUtc(1_765_000_000_000L)} Adressprüfung: https://192.0.2.10:8920 – Verbindung abgelehnt (Code ECONNREFUSED)", lines[0])
        assertTrue(lines[1].endsWith(" zwei Zeilen  werden eine"))
        ConnectionLog(null).apply { note("ohne Ordner: nichts"); flush(); prune() }
    }

    @Test fun neueDateiAbDerGrenze() {
        val dir = temp.newFolder("logs")
        val log = ConnectionLog(dir)
        File(dir, ConnectionLog.FILE).writeText("x".repeat(ConnectionLog.MAX_BYTES.toInt()))
        File(dir, ConnectionLog.PREVIOUS).writeText("ganz alt")
        log.note("neu")
        log.flush()
        assertEquals(ConnectionLog.MAX_BYTES, File(dir, ConnectionLog.PREVIOUS).length())
        assertTrue(File(dir, ConnectionLog.FILE).readText().trimEnd().endsWith(" neu"))
        assertEquals(1, File(dir, ConnectionLog.FILE).readLines().size)
    }

    @Test fun aufbewahrungWieDasWiedergabeProtokoll() {
        val dir = temp.newFolder("logs")
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        fun file(n: String) = File(dir, n)
        file(ConnectionLog.FILE).writeText("neu")
        file(ConnectionLog.PREVIOUS).writeText("alt")
        file("wiedergabe.log").writeText("fremd")
        file(ConnectionLog.PREVIOUS).setLastModified(now - 8 * day)
        file(ConnectionLog.FILE).setLastModified(now - 6 * day)
        file("wiedergabe.log").setLastModified(now - 100 * day)
        val log = ConnectionLog(dir, days = { 7 })
        log.prune()
        log.flush()
        assertFalse("8 Tage alt bei 7 Tagen Frist", file(ConnectionLog.PREVIOUS).exists())
        assertTrue(file(ConnectionLog.FILE).exists())
        assertTrue("nur die eigenen Dateien", file("wiedergabe.log").exists())
        // Ausdruecklich genannte Frist gilt vor der gemerkten
        log.prune(1)
        log.flush()
        assertFalse(file(ConnectionLog.FILE).exists())
    }
}

package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.TimeZone

/**
 * Tage und Zeitangaben ohne java.time (minSdk 24, Entscheidung A15): dieselben Ergebnisse wie java.time (hier im Test als Vergleich), und im Code der App
 * kommt java.time nicht mehr vor (auf Android 7 stuerzte jede solche Stelle ab).
 */
class DatesTest {
    @Test fun gleicheZeitpunkteWieJavaTime() {
        for (s in listOf("2026-11-14T20:45:04Z", "2026-11-14T20:45:04.425658Z", "2026-11-14T21:45:04+01:00", "2026-11-14T15:45:04.1-05:00",
            "1918-04-06T23:00:00Z", "2000-02-29T00:00:00.999Z", "1969-12-31T23:59:59Z", "2026-03-29T02:30:00+02:00")) {
            assertEquals(s, OffsetDateTime.parse(s).toInstant().toEpochMilli(), Dates.parseIso(s))
        }
        assertEquals(Instant.parse("2026-11-14T20:45:04Z").toEpochMilli(), Dates.parseIso("2026-11-14T21:45:04+0100"))
        assertEquals("ohne Zone: UTC", Instant.parse("2026-11-14T20:45:04Z").toEpochMilli(), Dates.parseIso("2026-11-14T20:45:04"))
        for (bad in listOf(null, "", "kein Datum", "2026-02-30T10:00:00Z", "2026-13-01T10:00:00Z", "2026-11-14T24:00:00Z", "2026-11-14")) assertNull(bad, Dates.parseIso(bad))
    }

    @Test fun tageWieLocalDate() {
        for ((y, m, d) in listOf(Triple(1918, 4, 7), Triple(2000, 2, 29), Triple(1970, 1, 1), Triple(1600, 3, 1), Triple(2399, 12, 31))) {
            val day = Dates.Day.of(y, m, d)!!
            assertEquals(LocalDate.of(y, m, d).toString(), day.toString())
            assertEquals(LocalDate.of(y, m, d).toEpochDay(), Dates.epochDay(y, m, d))
        }
        assertNull(Dates.Day.of(2026, 2, 29))
        assertNull(Dates.Day.of(1900, 2, 29))
        assertEquals("2024-02-29", Dates.Day.of(2024, 2, 29).toString())
        assertNull(Dates.Day.parse("2026-1-01"))
        // Tag eines Zeitpunkts in einer Zeitzone (auch an der Datumsgrenze und mit Sommerzeit)
        val berlin = TimeZone.getTimeZone("Europe/Berlin")
        for (s in listOf("2026-11-14T23:30:00Z", "2026-06-30T22:30:00Z", "2026-03-29T00:59:00Z", "1918-04-06T23:00:00Z")) {
            val ms = Instant.parse(s).toEpochMilli()
            assertEquals(s, Instant.ofEpochMilli(ms).atZone(ZoneId.of("Europe/Berlin")).toLocalDate().toString(), Dates.Day.ofEpochMillis(ms, berlin).toString())
        }
        assertTrue(Dates.Day.of(2026, 1, 2)!! > Dates.Day.of(2025, 12, 31)!!)
    }

    @Test fun schreibweise() {
        assertEquals("7. April 1918", Dates.format(Dates.Day.of(1918, 4, 7)!!))
        assertEquals("April 7, 1918", Dates.format(Dates.Day.of(1918, 4, 7)!!, english = true))
        assertEquals("12. März 2021", Dates.format(Dates.Day.of(2021, 3, 12)!!))
        assertEquals("2026-12-01T10:00:00.123Z", Dates.isoUtc(Instant.parse("2026-12-01T10:00:00.123Z").toEpochMilli()))
        assertEquals("1969-12-31T23:59:59.000Z", Dates.isoUtc(-1000))
    }

    @Test fun keinJavaTimeImCodeDerApp() {
        val main = File("src/main/java")
        assertTrue("Quellen nicht gefunden: ${main.absolutePath}", main.isDirectory)
        val hits = main.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { f -> f.readLines().any { "java.time" in it && !it.trimStart().startsWith("//") && !it.trimStart().startsWith("*") } }
            .map { it.name }.toList()
        assertEquals("java.time gibt es erst ab Android 8 (minSdk 24)", emptyList<String>(), hits)
    }
}

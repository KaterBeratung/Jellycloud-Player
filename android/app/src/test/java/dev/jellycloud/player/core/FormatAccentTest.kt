package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Faelle aus test/format.test.js und test/accent.test.js der Windows-App. */
class FormatAccentTest {
    @Test fun laufzeit() {
        assertEquals("45 Min.", Format.runtime(45.0 * 60))
        assertEquals("2 Std. 10 Min.", Format.runtime(130.0 * 60))
        assertEquals("2 Std. 28 Min.", Format.runtime(148.0 * 60))
        assertNull(Format.runtime(0.0))
        assertNull(Format.runtime(null))
        assertNull(Format.runtime(-60.0))
        assertNull(Format.runtime(Double.NaN))
        assertEquals("2 Std.", Format.runtime(120.0 * 60))
        assertEquals("1 Min.", Format.runtime(20.0))
        assertEquals("1 Std.", Format.runtime(59.6 * 60))
        assertEquals("2 h 10 min", Format.runtime(130.0 * 60, "en"))
        assertEquals("45 min", Format.runtime(45.0 * 60, "en-US"))
    }

    @Test fun staffelnUndBewertung() {
        assertEquals("1 Staffel", Format.seasonCount(1))
        assertEquals("4 Staffeln", Format.seasonCount(4))
        assertEquals("1 season", Format.seasonCount(1, "en"))
        assertEquals("8 seasons", Format.seasonCount(8, "en"))
        assertEquals("", Format.seasonCount(0))
        assertEquals("", Format.seasonCount(null))
        assertEquals("★ 8.1", Format.rating(8.06))
        assertEquals("★ 7.0", Format.rating(7.0))
        assertEquals("", Format.rating(0.0))
        assertEquals("", Format.rating(null))
        assertEquals("7.3", Format.score(7.25))
    }

    @Test fun folge() {
        val ep = BaseItem(id = "e", name = "Der Anfang", type = "Episode", parentIndexNumber = 2, indexNumber = 5)
        assertEquals("S2 · E5", Format.episodeNumbers(ep))
        assertEquals("S2 · E5 · Der Anfang", Format.episodeLabel(ep))
        assertEquals("S2 · E5", Format.episodeLabel(ep.copy(name = null)))
        assertEquals("E1 · Hinter den Kulissen", Format.episodeLabel(BaseItem(id = "x", name = "Hinter den Kulissen", type = "Episode", indexNumber = 1)))
        assertEquals("Nur Name", Format.episodeLabel(BaseItem(id = "x", name = "Nur Name", type = "Episode")))
        assertEquals("S0 · E3", Format.episodeNumbers(BaseItem(id = "x", parentIndexNumber = 0, indexNumber = 3)))
        assertEquals("", Format.episodeLabel(null))
    }

    @Test fun angefragteStaffeln() {
        assertEquals("Staffel 3", Format.seasonList(listOf(3)))
        assertEquals("Staffeln 1, 2", Format.seasonList(listOf(2, 1)))
        assertEquals("Staffeln 1–20", Format.seasonList((1..20).toList()))
        assertEquals("Staffeln 1–3, 5, 7–9", Format.seasonList(listOf(9, 1, 2, 3, 5, 7, 8, 3)))
        assertEquals("Staffeln 1, 2, 4, 5", Format.seasonList(listOf(1, 2, 4, 5)))
        assertEquals("", Format.seasonList(emptyList()))
        assertEquals("Staffel 1", Format.seasonList(listOf(1, null, -2)))
        assertEquals("Seasons 1–3", Format.seasonList(listOf(1, 2, 3), "en"))
    }

    @Test fun uhrzeit() {
        assertEquals("1:05", Format.clock(65.0))
        assertEquals("1:02:05", Format.clock(3725.0))
        assertEquals("0:00", Format.clock(0.0))
        assertEquals("0:00", Format.clock(-5.0))
        assertEquals("0:00", Format.clock(null))
        assertEquals("0:59", Format.clock(59.9))
    }

    @Test fun abspielen() {
        fun at(sec: Long) = UserData(playbackPositionTicks = sec * 10_000_000)
        val movie = BaseItem(id = "m", type = "Movie", name = "Film")
        val series = BaseItem(id = "s", type = "Series", name = "Serie")
        val ep = BaseItem(id = "e", type = "Episode", name = "Folge", parentIndexNumber = 1, indexNumber = 3)
        assertEquals("Abspielen", Format.playLabel(null, movie))
        assertEquals("Abspielen", Format.playLabel(movie, movie))
        assertEquals("Fortsetzen ab 12:40", Format.playLabel(movie.copy(userData = at(760)), movie))
        assertEquals("Fortsetzen ab 1:02:05", Format.playLabel(movie.copy(userData = at(3725)), movie))
        assertEquals("S1 E3 Fortsetzen ab 12:40", Format.playLabel(ep.copy(userData = at(760)), series))
        assertEquals("S1 E3 Abspielen", Format.playLabel(ep, series))
        assertEquals("S1 E1 Abspielen", Format.playLabel(BaseItem(id = "x", type = "Episode"), series))
        assertEquals("Fortsetzen ab 12:40", Format.playLabel(ep.copy(userData = at(760)), ep))
        assertEquals("Abspielen", Format.playLabel(movie.copy(userData = at(0)), movie))
        assertEquals("Fortsetzen: Teil 2", Format.playLabel(movie.copy(name = "Teil 2", userData = at(10)), BaseItem(id = "b", type = "BoxSet")))
        assertEquals("Abspielen: Teil 1", Format.playLabel(movie.copy(name = "Teil 1"), BaseItem(id = "b", type = "BoxSet")))
        // Englisch mit eigener Wortstellung (Apple 104.1; bis 1.2.52 "S1 E3 Resume from 12:40" und "S1 E1 Play")
        assertEquals("Resume S1 E3 from 12:40", Format.playLabel(ep.copy(userData = at(760)), series, "en"))
        assertEquals("Play S1 E3", Format.playLabel(ep, series, "en"))
        assertEquals("Resume from 12:40", Format.playLabel(movie.copy(userData = at(760)), movie, "en"))
        assertEquals("Play", Format.playLabel(null, movie, "en"))
    }

    /** Bildkopf der Startseite auf dem Fernseher (Apple `TVHomeHero.playTitle`, Plan-Apple-B118 TV2): ohne die Stelle, bei Serien mit der Folge. */
    @Test fun abspielenImBildkopf() {
        fun at(sec: Long) = UserData(playbackPositionTicks = sec * 10_000_000)
        val movie = BaseItem(id = "m", type = "Movie", name = "Film")
        val series = BaseItem(id = "s", type = "Series", name = "Serie")
        val ep = BaseItem(id = "e", type = "Episode", name = "Folge", parentIndexNumber = 2, indexNumber = 5)
        assertEquals("Abspielen", Format.heroPlayLabel(movie, null))
        assertEquals("Fortsetzen", Format.heroPlayLabel(movie.copy(userData = at(760)), null))
        assertEquals("Fortsetzen", Format.heroPlayLabel(ep.copy(userData = at(60)), null))
        assertEquals("Folge der Serie noch unbekannt", "Abspielen", Format.heroPlayLabel(series, null))
        assertEquals("S2 E5 Abspielen", Format.heroPlayLabel(series, ep))
        assertEquals("S2 E5 Fortsetzen", Format.heroPlayLabel(series, ep.copy(userData = at(760))))
        assertEquals("Resume", Format.heroPlayLabel(movie.copy(userData = at(760)), null, "en"))
        assertEquals("Resume S2 E5", Format.heroPlayLabel(series, ep.copy(userData = at(760)), "en"))
        assertEquals("Play S2 E5", Format.heroPlayLabel(series, ep, "en"))
    }

    @Test fun artEinesEintrags() {
        assertEquals(listOf("Film", "Serie", "Folge", "Staffel", "Kollektion", "Film"),
            listOf("Movie", "Series", "Episode", "Season", "BoxSet", "Video").map { Format.kindName(it) })
        assertEquals("TV show", Format.kindName("Series", "en"))
    }

    /** Bildkopf einer Detailseite auf dem Fernseher (Apple TV `tvTail`, Plan-Apple-B118 TV2b): Art und hoechstens drei Genres, leere entfallen. */
    @Test fun artUndGenres() {
        assertEquals("Film · Action · Drama · Krimi", Format.kindAndGenres("Movie", listOf("Action", " ", "Drama", "Krimi", "Thriller")))
        assertEquals("Serie", Format.kindAndGenres("Series", null))
        assertEquals("TV show · Comedy", Format.kindAndGenres("Series", listOf(" Comedy "), "en"))
    }

    /** "In den Hauptrollen A, B und C" (Apple `formatted(.list(type: .and))`): englisch mit Komma vor "and". */
    @Test fun aufzaehlung() {
        assertEquals("", Format.andList(emptyList()))
        assertEquals("Anna", Format.andList(listOf("Anna")))
        assertEquals("Anna und Ben", Format.andList(listOf("Anna", "Ben")))
        assertEquals("Anna, Ben und Cem", Format.andList(listOf("Anna", "Ben", "Cem")))
        assertEquals("Anna and Ben", Format.andList(listOf("Anna", "Ben"), "en"))
        assertEquals("Anna, Ben, and Cem", Format.andList(listOf("Anna", "Ben", "Cem"), "en"))
    }

    // ---------- Akzentfarbe (test/accent.test.js) ----------

    private val dark = 0x08080a
    private val light = 0xf2f3f7

    @Test fun silberweissAufDunkel() {
        val c = Accent.resolve(Accent.DEFAULT_HEX, dark)
        assertEquals(Accent.rgb(245, 245, 247), c.accent)
        assertEquals(0x12131a, c.ink)
        assertTrue(Accent.luminance(c.tint) < 0.4 && Accent.luminance(c.tint) > 0.1)
        assertTrue(Accent.contrastOf(c.fg, dark) >= 4.5)
    }

    @Test fun neutralerAkzentPasstSichAn() {
        val day = Accent.resolve("#ffffff", light)
        assertEquals(Accent.rgb(29, 29, 31), day.accent)
        assertEquals(0xffffff, day.ink)
        assertTrue(Accent.contrastOf(day.fg, light) >= 4.5)
        assertEquals(Accent.rgb(245, 245, 247), Accent.resolve("#000000", dark).accent)
    }

    @Test fun farbigeAkzente() {
        val blue = Accent.resolve("#0b2dbf", dark)
        assertEquals(Accent.rgb(11, 45, 191), blue.accent)
        assertEquals(Accent.rgb(11, 45, 191), blue.tint)
        assertEquals(0xffffff, blue.ink)
        assertTrue(Accent.contrastOf(blue.fg, dark) >= 4.5)
        assertTrue(Accent.luminance(blue.fg) > Accent.luminance(blue.accent))
        val y = Accent.resolve("#f5c518", dark)
        assertEquals(0x12131a, y.ink)
        assertTrue(Accent.luminance(y.tint) < Accent.luminance(y.accent))
    }

    @Test fun farbfelder() {
        assertEquals(listOf("#f5f5f7", "#4169e1", "#8b5cf6", "#ec4899", "#ef4444", "#f59e0b", "#22c55e", "#14b8a6"), Accent.SWATCHES.map { it.hex })
        assertEquals(listOf("silver", "royalBlue", "violet", "pink", "red", "orange", "green", "teal"), Accent.SWATCHES.map { it.id })
        for (bg in listOf(0x08080a, 0x131314, 0x000000, 0x0c1426)) for (s in Accent.SWATCHES) {
            assertTrue("${s.id} auf $bg", Accent.contrastOf(Accent.resolve(s.hex, bg).fg, bg) >= 4.5)
        }
    }

    @Test fun ungueltigeEingaben() {
        assertEquals(Accent.rgb(245, 245, 247), Accent.resolve("kein-hex", dark).accent)
        assertEquals(Accent.rgb(245, 245, 247), Accent.resolve(null).accent)
        assertNull(Accent.parse("#12"))
    }
}

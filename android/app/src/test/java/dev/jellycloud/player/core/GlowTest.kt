package dev.jellycloud.player.core

import dev.jellycloud.player.core.Glow.Scope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ambient Glow: Faelle aus test/glow.test.js der Windows-App (dort aus GlowStyleTests.swift der Apple-App). Wie die Apple-App seit Build 93 gibt es
 * keine Schalter mehr: 0 % Intensitaet heisst aus (die Faelle zu "an/aus" pruefen das ueber die Intensitaet).
 */
class GlowTest {
    private val std = AppPrefs()

    @Test fun standardInJedemBereich() {
        for (scope in Scope.entries) {
            val s = Glow.resolve(std, scope)
            assertEquals(scope.id, listOf(true, 0x5e3abe, 0x264ebe, 100), listOf(s.enabled, s.rgb, s.rgb2, s.intensity))
        }
        assertTrue(Glow.isStandard(std))
        assertEquals(listOf("home", "movies", "series", "search", "requests", "libraries", "signIn", "settings"), Scope.entries.map { it.id })
    }

    @Test fun einzelfarbeUndVerlaufGetrenntGemerkt() {
        var p = Glow.setPreset(std, null, "ember")
        p = Glow.setColor(p, null, "teal")
        assertEquals("Einzelfarbe gilt", 0x148c8e to null, Glow.resolve(p, Scope.MOVIES).let { it.rgb to it.rgb2 })
        p = Glow.setGradient(p, null, true)
        assertEquals("der Verlauf ist noch da", 0xb02838 to 0xba6222, Glow.resolve(p, Scope.MOVIES).let { it.rgb to it.rgb2 })
        p = Glow.setGradient(p, null, false)
        assertEquals("die Einzelfarbe auch", "teal", Glow.presetColor(p, null))
        assertEquals("ember", Glow.presetGradient(p, null)?.id)
    }

    @Test fun tolerantesLesen() {
        val p = std.copy(glowIntensity = 140, glowColor = "pink", glowFirstHex = "nix", glowSecondHex = "#ABCDEF", glowAreas = mapOf(
            "series" to JsonObject(mapOf("own" to JsonPrimitive(true), "intensity" to JsonPrimitive(-5), "color" to JsonPrimitive("red"), "gradient" to JsonPrimitive(false))),
            "movies" to JsonObject(mapOf("own" to JsonPrimitive("ja"), "color" to JsonPrimitive("red"))),
            "mars" to JsonObject(mapOf("own" to JsonPrimitive(true))),
        ))
        val g = Glow.general(p)
        assertEquals("auf 0..100 begrenzt", 100, g.intensity)
        assertEquals("purple", g.color)
        assertEquals("#5e3abe", g.firstHex)
        assertEquals("#abcdef", g.secondHex)
        assertEquals(0, Glow.area(p, Scope.SERIES).intensity)
        assertEquals("aus: 0 %", false, Glow.resolve(p, Scope.SERIES).enabled)
        assertEquals(0xb02838, Glow.resolve(p, Scope.SERIES).rgb)
        assertFalse("ohne gueltige eigene Einstellung gilt die allgemeine", Glow.area(p, Scope.MOVIES).own)
    }

    @Test fun ohneEigeneFolgtJederBereichDerAllgemeinen() {
        var p = Glow.setAreaOwn(std, Scope.SERIES, true)
        assertEquals("eigene beginnt mit der allgemeinen", Glow.resolve(p, Scope.MOVIES).rgb, Glow.resolve(p, Scope.SERIES).rgb)
        p = Glow.setColor(p, Scope.SERIES, "red")
        p = Glow.setIntensity(p, Scope.SERIES, 40)
        p = Glow.setPreset(p, null, "tide")
        assertEquals(0xb02838 to 40, Glow.resolve(p, Scope.SERIES).let { it.rgb to it.intensity })
        assertEquals("Filme folgen der allgemeinen", 0x264ebe, Glow.resolve(p, Scope.MOVIES).rgb)
        p = Glow.setAreaOwn(p, Scope.SERIES, false)
        assertEquals("ausgeschaltet gilt wieder die allgemeine", 0x264ebe, Glow.resolve(p, Scope.SERIES).rgb)
        assertFalse("die eigene ist verworfen", "series" in p.glowAreas)
        assertEquals("ohne eigene laesst sich ein Bereich nicht aendern", p, Glow.setColor(p, Scope.SEARCH, "red"))
    }

    @Test fun eigeneEinstellungUebersteht() {
        var p = Glow.setAreaOwn(std, Scope.SEARCH, true)
        p = Glow.setColor(p, Scope.SEARCH, "teal")
        val again = AppPrefs.read(AppPrefs.write(p))
        assertTrue("gespeichert und gelesen: eigene Einstellung bleibt", Glow.area(again, Scope.SEARCH).own)
        assertEquals(0x148c8e, Glow.resolve(again, Scope.SEARCH).rgb)
    }

    @Test fun nullProzentHeisstAus() {
        var p = Glow.setAreaOwn(std, Scope.SEARCH, true)
        p = Glow.setIntensity(p, Scope.SEARCH, 0)
        assertFalse(Glow.resolve(p, Scope.SEARCH).enabled)
        assertTrue(Glow.resolve(p, Scope.HOME).enabled)
        p = Glow.setIntensity(p, null, 0)
        assertTrue(Scope.entries.none { Glow.resolve(p, it).enabled })
        p = Glow.setIntensity(p, null, 100)
        assertFalse("die Wahl des Bereichs ist geblieben", Glow.resolve(p, Scope.SEARCH).enabled)
    }

    @Test fun zuruecksetzen() {
        var p = Glow.setAreaOwn(std, Scope.HOME, true)
        p = Glow.setColor(p, Scope.HOME, "red")
        p = Glow.setAreaOwn(p, Scope.SEARCH, true)
        p = Glow.setIntensity(p, null, 30)
        p = Glow.setAreaOwn(p, Scope.HOME, false)
        assertTrue("home" !in p.glowAreas && "search" in p.glowAreas)
        assertFalse(Glow.isStandard(p))
        assertTrue(Glow.isStandard(Glow.reset(p)))
    }

    @Test fun eigeneFarbe() {
        for (v in listOf("#2C5A8F", "2c5a8f", " #2c5a8f ")) assertEquals("#2c5a8f", Glow.general(Glow.setCustomHex(std, null, v)).customHex)
        assertEquals("Unsinn wird nicht uebernommen", std, Glow.setCustomHex(std, null, "nicht"))
        var p = Glow.setCustomHex(std, null, "#2c5a8f")
        assertNull(Glow.presetColor(p, null))
        p = Glow.setColor(p, null, "blue")
        assertEquals("" to "blue", Glow.general(p).customHex to Glow.presetColor(p, null))
        assertEquals("teal", Glow.presetColor(Glow.setCustomHex(std, null, "#148c8e"), null))
    }

    @Test fun zuHelleFarbenWerdenAbgedunkelt() {
        for (hex in listOf("#ffffff", "#ffe600", "#00ff66", "#ff8a00", "#66ccff", "#ff66cc", "#c0c0c0")) {
            var p = Glow.setFirstHex(std, null, hex)
            p = Glow.setSecondHex(p, null, hex)
            val chosen = hex.drop(1).toInt(16)
            val s = Glow.resolve(p, Scope.MOVIES)
            for (used in listOf(s.rgb, s.rgb2!!)) {
                val onPage = Accent.rgb(Math.round(Accent.r(used) * Glow.peak(1.0)).toInt(), Math.round(Accent.g(used) * Glow.peak(1.0)).toInt(),
                    Math.round(Accent.b(used) * Glow.peak(1.0)).toInt())
                assertTrue("$hex -> ${Glow.hex(used)}", Accent.contrast(1.0, Accent.luminance(onPage)) >= 4.5)
                assertTrue(Accent.r(used) <= Accent.r(chosen) && Accent.g(used) <= Accent.g(chosen) && Accent.b(used) <= Accent.b(chosen))
            }
            assertEquals("gespeichert bleibt die gewaehlte Farbe", hex, Glow.general(p).firstHex)
        }
        assertEquals("dunkle eigene Farben bleiben", 0x2c5a8f, Glow.resolve(Glow.setCustomHex(std, null, "#2c5a8f"), Scope.MOVIES).rgb)
        for ((id, c) in Glow.COLORS) assertEquals(id, c, Glow.surface(c))
        for (pr in Glow.GRADIENTS) assertTrue(pr.id, Glow.surface(pr.from) == pr.from && Glow.surface(pr.to) == pr.to)
        assertEquals(14, Glow.GRADIENTS.map { it.id }.toSet().size)
    }

    @Test fun reichweite() {
        for (h in listOf(568f, 667f, 844f, 956f, 640f, 900f, 1080f, 1180f, 1366f)) {
            val reach = Glow.edgeReach(h)
            assertTrue(reach <= 760f && reach <= h * 0.58f + 0.001f)
            val middle = h / 2
            val share = if (middle < reach) Glow.bellShare(Math.round(middle / reach * 14), 15) else 0.0
            assertTrue("Hoehe $h", 2 * share <= 1.0 / 6)
        }
        assertEquals(600f, Glow.edgeReach(2000f, 600f))
        assertEquals(1.0, Glow.bellShare(0, 15), 1e-9)
        assertEquals(0.0, Glow.bellShare(14, 15), 1e-9)
        assertEquals(15, Glow.bellStops(0.85).size)
        assertEquals(0.85, Glow.peak(1.0), 1e-9)
        assertEquals("50 %: staerkste Stelle 0,425", 0.425, Glow.bellStops(Glow.peak(0.5))[0].first, 1e-9)
    }

    /** Die zwoelf weiteren Farben wie GlowColor.palette der Apple-App (Farbkreis in 30-Grad-Schritten, S 72 %, V 78 %). */
    @Test fun palette() {
        assertEquals(12, Glow.PALETTE.size)
        assertEquals(12, Glow.PALETTE_NAMES.size)
        assertEquals("Rot", 0xc73838, Glow.PALETTE[0])
        assertEquals("Gruen", 0x38c738, Glow.PALETTE[4])
        assertEquals("Blau", 0x3838c7, Glow.PALETTE[8])
        assertEquals(12, Glow.PALETTE.toSet().size)
        // Als eigene Farbe gespeichert und gelesen
        val p = Glow.setCustomHex(std, null, Glow.hex(Glow.PALETTE[6]))
        assertEquals(Glow.hex(Glow.PALETTE[6]), Glow.general(p).customHex)
    }

    /** Bis unter das Banner, das beim Rollen hinaufwandert; nie hoeher als auf den anderen Seiten. */
    @Test fun startseite() {
        val reach = Glow.edgeReach(956f, 600f)
        assertEquals(262f, Glow.homeReach(956f, 694f, reach))
        assertEquals(160f, Glow.homeReach(956f, 820f, reach))
        assertEquals(462f, Glow.homeReach(956f, 494f, reach))
        for (edge in listOf(300f, 0f, -400f)) assertEquals("Unterkante $edge", reach, Glow.homeReach(956f, edge, reach))
    }
}

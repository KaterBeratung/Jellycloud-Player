package dev.jellycloud.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.jellycloud.player.core.Accent
import dev.jellycloud.player.design.JcTheme
import dev.jellycloud.player.design.ThemeName
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrast der Schrift (K16, Bedienungshilfen) nach WCAG in allen vier Designs: Text mindestens 7:1, gedaempfte Schrift 4,5:1 (mit "Kontrast
 * erhoehen" 7:1), schwache Schrift (Hinweise, Symbole) 3:1, jeweils auf der Seite und den Flaechen, auf denen sie steht; Schrift auf Akzentknoepfen
 * 4,5:1 fuer jede Akzentfarbe der Auswahl (Schrift der Hauptknoepfe: `ink`).
 */
class ContrastTest {
    /**
     * Bekannte Ausnahmen (K16, dem Nutzer gemeldet): weisse Schrift auf kraeftigen Akzenten bleibt unter 4,5:1. Die Regel (helle Schrift bis zur
     * Leuchtdichte 0,42, wie Apple bei Knoepfen in Systemfarben) teilen alle Apps (accent.js, Theme.swift) und wird nur gemeinsam geaendert. Die Werte
     * hier sind die heutigen: wird es schlechter, scheitert der Test.
     */
    private val KNOWN_INK = mapOf("violet" to 4.2, "pink" to 3.5, "red" to 3.7, "green" to 2.25, "teal" to 2.45)

    private fun rgb(c: Color) = c.toArgb() and 0xffffff
    private fun ratio(a: Color, b: Color) = Accent.contrastOf(rgb(a), rgb(b))

    private fun check(what: String, a: Color, b: Color, min: Double, failures: MutableList<String>) {
        val r = ratio(a, b)
        if (r < min) failures += "$what: %.2f < %.1f".format(r, min)
    }

    @Test
    fun schriftInAllenDesigns() {
        val failures = mutableListOf<String>()
        for (name in ThemeName.entries) for (increased in listOf(false, true)) {
            val t = JcTheme.make(name, Accent.DEFAULT_HEX, increased)
            val tag = "${name.id}${if (increased) "+Kontrast" else ""}"
            for ((ground, color) in listOf("Seite" to t.bg, "Flaeche" to t.surface, "Flaeche2" to t.surface2)) {
                check("$tag Text/$ground", t.text, color, 7.0, failures)
                check("$tag gedaempft/$ground", t.muted, color, if (increased) 7.0 else 4.5, failures)
                // Schwache Schrift (Hinweise, Pfeile) steht nur auf der Seite und auf Flaechen der ersten Stufe
                if (ground != "Flaeche2") check("$tag schwach/$ground", t.faint, color, 3.0, failures)
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun schriftAufAkzentknoepfen() {
        val failures = mutableListOf<String>()
        for (name in ThemeName.entries) for (s in Accent.SWATCHES) {
            val t = JcTheme.make(name, s.hex)
            check("${name.id} ${s.name}", t.ink, t.accent, KNOWN_INK[s.id] ?: 4.5, failures)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}

package dev.jellycloud.player.core

import kotlin.math.pow
import kotlin.math.roundToInt

// Akzentfarbe und Farbrechnung. Port von src/shared/accent.js (Vorlage: ResolvedAccent in Theme.swift der Apple-App).
// Farben als RGB-Ganzzahl 0xRRGGBB, damit die Regeln ohne Android pruefbar sind.

object Accent {
    const val DEFAULT_HEX = "#f5f5f7"

    /** `name` in der Sprache der App. */
    data class Swatch(val id: String, private val de: String, private val en: String, val hex: String) {
        val name: String get() = UiLanguage.text(de, en)
    }

    /** Farbfelder (Einstellungen > Darstellung), dieselben acht wie Windows und Apple, Silber (Standard) zuerst. */
    val SWATCHES = listOf(
        Swatch("silver", "Silber", "Silver", DEFAULT_HEX), Swatch("royalBlue", "Königsblau", "Royal blue", "#4169e1"),
        Swatch("violet", "Violett", "Violet", "#8b5cf6"), Swatch("pink", "Rosa", "Pink", "#ec4899"), Swatch("red", "Rot", "Red", "#ef4444"),
        Swatch("orange", "Orange", "Orange", "#f59e0b"), Swatch("green", "Grün", "Green", "#22c55e"), Swatch("teal", "Türkis", "Turquoise", "#14b8a6"),
    )

    fun parse(hex: String?): Int? {
        val s = hex.orEmpty().trim().removePrefix("#")
        if (s.length != 6) return null
        return s.toIntOrNull(16)
    }

    fun r(c: Int) = (c shr 16) and 255
    fun g(c: Int) = (c shr 8) and 255
    fun b(c: Int) = c and 255
    fun rgb(r: Int, g: Int, b: Int) = (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    fun luminance(c: Int): Double {
        fun f(v: Int): Double {
            val x = v / 255.0
            return if (x <= 0.03928) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * f(r(c)) + 0.7152 * f(g(c)) + 0.0722 * f(b(c))
    }

    fun contrast(l1: Double, l2: Double): Double = (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    fun contrastOf(a: Int, b: Int): Double = contrast(luminance(a), luminance(b))

    /** Mischung zweier Farben (t = Anteil von b), auf ganze Kanaele gerundet. */
    fun mix(a: Int, b: Int, t: Double): Int = rgb(
        (r(a) * (1 - t) + r(b) * t).roundToInt(), (g(a) * (1 - t) + g(b) * t).roundToInt(), (b(a) * (1 - t) + b(b) * t).roundToInt(),
    )

    /** accent: Flaechen; tint: Tonungen und Leuchten; fg: Text in Akzentfarbe (>= 4,5:1 zum Hintergrund); ink: Schrift auf Akzent. */
    data class Resolved(val accent: Int, val tint: Int, val fg: Int, val ink: Int)

    fun resolve(hex: String?, bg: Int = 0x08080a): Resolved {
        val lb = luminance(bg)
        val light = lb > 0.5
        var accent = parse(hex) ?: parse(DEFAULT_HEX)!!
        val channels = listOf(r(accent), g(accent), b(accent))
        // Neutrale Akzente passen sich dem Design an, sonst waeren Knoepfe auf gleichfarbigem Grund unsichtbar
        if (channels.max() - channels.min() < 16) {
            val l = luminance(accent)
            if (light && l > 0.4) accent = rgb(29, 29, 31) else if (!light && l < 0.1) accent = rgb(245, 245, 247)
        }
        val lum = luminance(accent)
        val tint = if (lum > 0.5) rgb((r(accent) * 0.6).roundToInt(), (g(accent) * 0.6).roundToInt(), (b(accent) * 0.6).roundToInt()) else accent
        val toward = if (light) 0 else 255
        var fg: Int? = null
        for (i in 0..20) {
            if (fg != null) break
            val t = i / 20.0
            val c = rgb(
                (r(accent) + (toward - r(accent)) * t).roundToInt(), (g(accent) + (toward - g(accent)) * t).roundToInt(),
                (b(accent) + (toward - b(accent)) * t).roundToInt(),
            )
            if (contrast(luminance(c), lb) >= 4.5) fg = c
        }
        return Resolved(accent, tint, fg ?: rgb(toward, toward, toward), if (lum > 0.42) 0x12131a else 0xffffff)
    }
}

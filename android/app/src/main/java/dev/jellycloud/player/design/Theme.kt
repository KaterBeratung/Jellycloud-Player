package dev.jellycloud.player.design

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.content.ContextCompat
import dev.jellycloud.player.core.Accent

// Designs und Akzentfarbe wie in der Windows- und der Apple-App (app.css :root[data-theme=...], Theme.swift). Jellycloud ist ausschliesslich
// dunkel (Entscheidung des Nutzers, Apple Build 86): vier dunkle Designs, die sich nur in ihren Farben unterscheiden. Die App folgt nicht dem
// Hell/Dunkel-Wert des Systems.

enum class ThemeName(val id: String, val title: String) {
    MIDNIGHT("midnight", "Midnight"),
    GRAPHITE("graphite", "Graphite"),
    AMOLED("amoled", "AMOLED"),
    MIDNIGHT_BLUE("midnightBlue", "Midnight Blue");

    companion object {
        /** Gespeicherter Name, auch aus aelteren Fassungen: das helle "daylight" wurde Midnight Blue; Unbekanntes ist der Standard (AMOLED, Apple Build 112). */
        fun stored(raw: String?): ThemeName = if (raw == "daylight") MIDNIGHT_BLUE else entries.firstOrNull { it.id == raw } ?: AMOLED
    }
}

fun rgbColor(c: Int, alpha: Float = 1f): Color = Color(0xff000000.toInt() or c).copy(alpha = alpha)

@Immutable
data class JcTheme(
    val name: ThemeName,
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val surface3: Color,
    val text: Color,
    val muted: Color,
    val faint: Color,
    /** Feine Kanten (Trennlinien, Rand von Flaechen). */
    val line: Color,
    val line2: Color,
    /** Glas ueber Inhalt (Kopfleiste, Tab-Leiste, Menues): ohne Weichzeichner deckend genug fuer Lesbarkeit. */
    val glass: Color,
    val accent: Color,
    val accentTint: Color,
    val accentFg: Color,
    val ink: Color,
    /** Akzent fuer Balken auf Bildern: ein sehr dunkler Akzent waere dort kaum zu sehen, dann Weiss. */
    val accentOnImage: Color,
    val increasedContrast: Boolean,
) {
    companion object {
        /** Fehler und zerstoererische Aktionen, in allen Designs gleich. */
        val Danger = Color(0xffff6b86)
        /** Punkt fuer Ungelesenes: Systemrot. */
        val Badge = Color(0xffff4245)
        /** Schalter "an": nie die Akzentfarbe (Silberweiss waere vom weissen Knopf nicht zu unterscheiden). */
        val SwitchOn = Color(0xff34c759)
        /** Warnzeichen (nicht erreichbar, ausgeschaltet): Systemorange. */
        val Warning = Color(0xffff9f0a)

        const val CONTRAST_MUTED = 0.5
        const val CONTRAST_FAINT = 0.55

        /** Gedaempfte Schrift bei erhoehtem Kontrast: rueckt um `share` auf die Textfarbe zu. */
        fun raised(color: Int, toward: Int, share: Double): Int = Accent.mix(color, toward, share)

        fun edgeOpacity(usual: Float, increasedContrast: Boolean): Float = if (increasedContrast) minOf(1f, usual * 3) else usual

        fun make(name: ThemeName, accentHex: String?, increasedContrast: Boolean = false): JcTheme {
            data class P(val bg: Int, val s1: Int, val s2: Int, val s3: Int, val text: Int, val muted: Int, val faint: Int)
            val p = when (name) {
                ThemeName.MIDNIGHT -> P(0x08080a, 0x161618, 0x202024, 0x2d2d32, 0xf5f5f7, 0xa1a1a8, 0x6e6e76)
                ThemeName.GRAPHITE -> P(0x131314, 0x1e1e21, 0x28282c, 0x36363c, 0xececee, 0xa0a0a8, 0x6e6e78)
                ThemeName.AMOLED -> P(0x000000, 0x0e0e10, 0x17171a, 0x25252a, 0xf4f4f6, 0x9b9ba3, 0x66666e)
                ThemeName.MIDNIGHT_BLUE -> P(0x0c1426, 0x101b30, 0x1d2a40, 0x24334a, 0xf2f5fb, 0xa3aec4, 0x6f7b93)
            }
            val muted = if (increasedContrast) raised(p.muted, p.text, CONTRAST_MUTED) else p.muted
            val faint = if (increasedContrast) raised(p.faint, p.text, CONTRAST_FAINT) else p.faint
            val r = Accent.resolve(accentHex, p.bg)
            // --glass der Windows-App; dort mit Weichzeichner 0,72 deckend, hier ohne ihn etwas dichter, damit Text darueber lesbar bleibt
            val glassBase = when (name) {
                ThemeName.MIDNIGHT -> 0x121214
                ThemeName.GRAPHITE -> 0x141416
                ThemeName.AMOLED -> 0x000000
                ThemeName.MIDNIGHT_BLUE -> 0x0c1426
            }
            return JcTheme(
                name = name, bg = rgbColor(p.bg), surface = rgbColor(p.s1), surface2 = rgbColor(p.s2), surface3 = rgbColor(p.s3),
                text = rgbColor(p.text), muted = rgbColor(muted), faint = rgbColor(faint),
                line = Color.White.copy(alpha = edgeOpacity(0.08f, increasedContrast)),
                line2 = Color.White.copy(alpha = edgeOpacity(0.15f, increasedContrast)),
                glass = rgbColor(glassBase, 0.86f),
                accent = rgbColor(r.accent), accentTint = rgbColor(r.tint), accentFg = rgbColor(r.fg), ink = rgbColor(r.ink),
                accentOnImage = if (Accent.luminance(r.accent) < 0.12) Color.White else rgbColor(r.accent),
                increasedContrast = increasedContrast,
            )
        }
    }
}

val LocalTheme = staticCompositionLocalOf { JcTheme.make(ThemeName.MIDNIGHT, Accent.DEFAULT_HEX) }

/** "Kontrast erhöhen" des Systems: Android 14+ meldet die Kontraststufe; "Text mit hohem Kontrast" ist fuer Apps nicht lesbar. */
fun systemIncreasedContrast(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 34) return false
    val ui = context.getSystemService(UiModeManager::class.java) ?: return false
    return ui.contrast >= INCREASED_CONTRAST
}

/** Ab "mittel" (0,5) gilt der Kontrast als erhoeht; "hoch" ist 1. */
private const val INCREASED_CONTRAST = 0.5f

/**
 * Dieselbe Einstellung, laufend: das System startet die Aktivitaet beim Umstellen nicht neu, es meldet die neue Stufe nur dem, der zuhoert. Bis
 * 1.2.102 einmal je Aktivitaet gelesen: wer den Kontrast umstellte und zurueckkam, sah die alten Farben, bis die App neu startete.
 */
@Composable
fun rememberSystemIncreasedContrast(): Boolean {
    val context = LocalContext.current
    return produceState(systemIncreasedContrast(context), context) {
        val ui = if (Build.VERSION.SDK_INT >= 34) context.getSystemService(UiModeManager::class.java) else null
        if (Build.VERSION.SDK_INT >= 34 && ui != null) {
            val listener = UiModeManager.ContrastChangeListener { level -> value = level >= INCREASED_CONTRAST }
            ui.addContrastChangeListener(ContextCompat.getMainExecutor(context), listener)
            // Zwischen dem ersten Lesen und dem Anmelden kann sie sich geaendert haben
            value = systemIncreasedContrast(context)
            awaitDispose { ui.removeContrastChangeListener(listener) }
        }
    }.value
}

/**
 * Farbrollen von Material 3 aus einem Design: Primaerfarbe ist die Akzentfarbe, die tonalen Flaechen (Container) sind sie, auf den Hintergrund
 * gemischt; die Flaechenstufen sind die vier Flaechen des Designs. Damit tragen die Bedienelemente von Android (Knoepfe, Schalter, Menues, Dialoge,
 * Einstellungen) die Farben von Jellycloud (Plan 8, M1).
 */
fun materialColors(colors: JcTheme): androidx.compose.material3.ColorScheme {
    fun mix(a: Color, b: Color, share: Float) = androidx.compose.ui.graphics.lerp(a, b, share)
    fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }
    val white = Color.White
    // Primaerfarbe ist die Akzentschrift (mindestens 4,5:1 zum Hintergrund): Material nimmt sie auch als Schrift und Markierung auf dunklen Flaechen
    // (Textknoepfe, Auswahlpunkte, Feldrand); wie im dunklen Schema von Material ein heller Ton, Schrift darauf die besser lesbare von Dunkel und Weiss
    val primary = colors.accentFg
    val dark = Color(0xff12131a)
    val onPrimary = if (contrast(dark, primary) >= contrast(white, primary)) dark else white
    return darkColorScheme(
        primary = primary, onPrimary = onPrimary,
        // Tonale Flaechen: die Akzentfarbe tief in den Hintergrund gemischt, Schrift darauf ein heller Ton von ihr
        primaryContainer = mix(colors.accent, colors.bg, 0.62f), onPrimaryContainer = mix(colors.accent, white, 0.8f),
        secondary = colors.accentFg, onSecondary = colors.bg,
        secondaryContainer = mix(colors.accent, colors.surface2, 0.8f), onSecondaryContainer = colors.text,
        tertiary = colors.accentFg, onTertiary = colors.bg,
        tertiaryContainer = mix(colors.accent, colors.surface2, 0.7f), onTertiaryContainer = colors.text,
        background = colors.bg, onBackground = colors.text,
        surface = colors.bg, onSurface = colors.text, surfaceVariant = colors.surface2, onSurfaceVariant = colors.muted,
        surfaceTint = colors.accent, surfaceDim = colors.bg, surfaceBright = colors.surface3,
        surfaceContainerLowest = colors.bg, surfaceContainerLow = colors.surface, surfaceContainer = colors.surface,
        surfaceContainerHigh = colors.surface2, surfaceContainerHighest = colors.surface3,
        // Rand von Feldern und umrandeten Knoepfen: deutlich sichtbar (gedaempfte Schrift), feine Linien heller als der Grund
        outline = colors.faint, outlineVariant = colors.line2,
        error = JcTheme.Danger, onError = colors.bg, errorContainer = mix(JcTheme.Danger, colors.bg, 0.78f), onErrorContainer = mix(JcTheme.Danger, white, 0.55f),
        inverseSurface = colors.text, inverseOnSurface = colors.bg, inversePrimary = colors.accent, scrim = Color.Black,
    )
}

/**
 * Wurzel der Gestaltung: stellt das Design (`LocalTheme`), die Masse (`LocalLayout`), Bewegung (`LocalMotionReduced`) bereit und gibt den
 * Bausteinen von Material 3 (Knoepfe, Schalter, Felder, Menues, Dialoge) das Farbschema und die Schriftrollen von Android.
 */
@Composable
fun JellycloudTheme(
    theme: ThemeName = ThemeName.MIDNIGHT,
    accentHex: String? = Accent.DEFAULT_HEX,
    increasedContrast: Boolean? = null,
    motionReduced: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val contrast = increasedContrast ?: rememberSystemIncreasedContrast()
    val reduced = motionReduced ?: rememberSystemMotionReduced()
    val colors = remember(theme, accentHex, contrast) { JcTheme.make(theme, accentHex, contrast) }
    val layout = rememberLayout()
    val scheme = remember(colors) { materialColors(colors) }
    CompositionLocalProvider(LocalTheme provides colors, LocalLayout provides layout, LocalMotionReduced provides reduced) {
        MaterialTheme(colorScheme = scheme, typography = JcType.material) {
            if (layout.isTV) TvBase(content) else content()
        }
    }
}

/**
 * Fernseher: Schrift wie Apple TV (`JcType.TV_TEXT_SCALE`, die Schriftgroesse des Systems wirkt weiter) und Scrollen zum Fokus wie tvOS
 * (`TvScroll.Page`; Reihen setzen ihren eigenen Rand, `TvRowScroll`).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TvBase(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val scaled = remember(density) { Density(density.density, density.fontScale * JcType.TV_TEXT_SCALE) }
    CompositionLocalProvider(LocalDensity provides scaled, androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides TvScroll.Page, content = content)
}

package dev.jellycloud.player.design

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

// Schrift und Textstile. Die Groessen sind die Rollen der Apple-App (TextStyles.swift: body 17, callout 16, subheadline 15, footnote 13,
// caption 12) in sp: sie wachsen mit der Schriftgroesse des Systems. Die Schrift ist die des Systems (Android-Gefuehl), wie die Windows-App
// Segoe UI und die Apple-App SF nimmt.

object JcType {
    val largeTitle = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em).balanced()
    val title = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.015).em).balanced()
    val title2 = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.01).em).balanced()
    /** Reihentitel wie `.row-head h2` / `RowTitle`: 20 fett, enger Zeichenabstand. */
    val rowTitle = TextStyle(fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.022).em)
    val headline = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(fontSize = 17.sp, lineHeight = 23.sp)
    val callout = TextStyle(fontSize = 16.sp, lineHeight = 21.sp)
    val subheadline = TextStyle(fontSize = 15.sp, lineHeight = 20.sp)
    val footnote = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    val caption2 = TextStyle(fontSize = 11.sp, lineHeight = 13.sp)
    /** Titel unter einer Karte (13 halbfett) und die Angabe darunter (11). */
    val cardTitle = TextStyle(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
    val cardDetail = TextStyle(fontSize = 11.sp, lineHeight = 14.sp)

    /**
     * Schriftrollen der Bausteine von Material 3 (Knoepfe, Menues, Dialoge, Felder, Listenzeilen der Einstellungen): die von Android, damit sie
     * sich wie die des Systems lesen (Plan 8, M1). Inhalte der App (Reihen, Karten, Detailseite) nehmen weiter die Rollen oben.
     */
    val material = Typography()

    /** Groesste Schriftstufe fuer Knopfbeschriftungen und Tags: darueber braechen sie mitten im Wort um (Apple: `controlLimit`). */
    const val CONTROL_FONT_LIMIT = 1.3f

    /**
     * Fernseher: alle Schrift mal 0,875 (in `JellycloudTheme`). Apple TV nimmt die Rollen oben mal 1,75 auf 1080 Punkten Hoehe; unser Fernseher hat
     * 540 dp, ohne den Faktor stand jede Rolle doppelt so gross da, 14 % groesser als bei Apple (Plan-Apple-B118 TV1 f).
     */
    const val TV_TEXT_SCALE = 0.875f

    /** Eine feste Schriftgroesse von Apple TV (Punkte auf 1920 x 1080) fuer den Fernseher: die Haelfte in sp, ohne den Faktor `TV_TEXT_SCALE`. */
    fun tvPoints(points: Float): TextUnit = (points / 2f / TV_TEXT_SCALE).sp
}

/**
 * Verteilt den Text gleichmaessig auf seine Zeilen: ein Titel, eine kurze Meldung oder mittig gesetzter Text laesst auf der letzten Zeile kein einzelnes
 * Wort uebrig (iOS bricht von selbst so um, Windows mit `text-wrap: balance`). Nicht fuer lange Absaetze: dort wuerden alle Zeilen kuerzer.
 */
fun TextStyle.balanced(): TextStyle = copy(lineBreak = LineBreak.Heading)

/** Inhalt waechst mit der Systemschrift hoechstens bis `limit` (Knoepfe, Tags, Kennzeichen). */
@Composable
fun CappedFontScale(limit: Float = JcType.CONTROL_FONT_LIMIT, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    if (density.fontScale <= limit) content()
    else CompositionLocalProvider(LocalDensity provides Density(density.density, limit)) { content() }
}

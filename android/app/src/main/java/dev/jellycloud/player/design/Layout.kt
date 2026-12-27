package dev.jellycloud.player.design

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlin.math.max

// Masse je Geraet (Vorlage: Layout.swift der Apple-App). Handys folgen der Handy-Ansicht (Poster 118), Tablets und aufgeklappte Klapphandys
// bekommen groessere Karten und mehr Rand (A10, ab 600 dp kleinster Breite bzw. ab 840 dp Fensterbreite), Fernseher sind grosszuegiger (K17).

@Immutable
data class JcLayout(
    val isTablet: Boolean,
    val isTV: Boolean,
    /** Fensterbreite in dp (bei geteiltem Bildschirm die Breite des Fensters). */
    val width: Dp,
    val height: Dp,
    /** Querformat: so breit sind Kamera oder Navigationsleiste an der Seite (die breitere von beiden). Der Rand waechst darum, Bilder reichen darunter. */
    val side: Dp = 0.dp,
) {
    // Fernseher: ein Bild in Full HD ist 960 x 540 dp gross (halb so viele Einheiten wie Punkte auf Apple TV); die Masse sind die von Apple TV
    // halbiert (Plakate 230 -> 115 dp, Raster ab 220 -> 110 dp, Abstand 28 -> 14 dp: 7 Spalten wie Apple TV, bis 1.2.68 waren es 6; Plan-Apple-B118
    // TV1 f). Nur der Rand bleibt mit 48 dp breiter als 80 / 2: er ist auch der Sicherheitsrand fuer Overscan, den Android-Fernseher verlangen
    val pad: Dp get() = side + if (isTV) 48.dp else if (isTablet) 28.dp else 16.dp
    /** Zwischen den Knoepfen rechts in einer Kopfzeile. Schmaler als 360 dp keiner: jeder bringt 48 dp Trefferflaeche mit, der Titel braucht den Platz. */
    val headerGap: Dp get() = if (width < 360.dp) 0.dp else 8.dp
    val posterWidth: Dp get() = if (isTV) 115.dp else if (isTablet) 150.dp else 118.dp
    val landscapeWidth: Dp get() = posterWidth * 1.9f
    val gridMin: Dp get() = if (isTV) 110.dp else if (isTablet) 150.dp else 96.dp
    val readable: Dp get() = if (isTV) 620.dp else 760.dp
    val gap: Dp get() = if (isTV) 14.dp else 12.dp

    data class Grid(val columns: Int, val cell: Dp)

    /** Spalten und Zellbreite eines Rasters in `width`. */
    fun grid(width: Dp = this.width): Grid {
        val columns = max(3, ((width - pad * 2 + gap) / (gridMin + gap)).toInt())
        return Grid(columns, (width - pad * 2 - gap * (columns - 1)) / columns)
    }
}

val LocalLayout = staticCompositionLocalOf { JcLayout(isTablet = false, isTV = false, width = 393.dp, height = 851.dp) }

fun isTelevision(context: Context): Boolean {
    val ui = context.getSystemService(UiModeManager::class.java)
    return ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION ||
        context.packageManager.hasSystemFeature("android.software.leanback_only")
}

@Composable
fun rememberLayout(): JcLayout {
    val config = LocalConfiguration.current
    val context = LocalContext.current
    val tv = remember(context) { isTelevision(context) }
    // Ohne die Tastatur (`WindowInsets.safeDrawing` zaehlt sie mit): deren Bewegung baute sonst bei jedem Bild alles neu auf
    val sides = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val direction = LocalLayoutDirection.current
    val side = if (tv) 0.dp else with(LocalDensity.current) { max(sides.getLeft(this, direction), sides.getRight(this, direction)).toDp() }
    return remember(config.screenWidthDp, config.screenHeightDp, config.smallestScreenWidthDp, tv, side) {
        JcLayout(
            isTablet = !tv && config.smallestScreenWidthDp >= 600,
            isTV = tv,
            width = config.screenWidthDp.dp,
            height = config.screenHeightDp.dp,
            side = side,
        )
    }
}

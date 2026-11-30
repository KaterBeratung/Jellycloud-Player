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
) {
    /** Seitenleiste statt Tab-Leiste unten: breite Fenster (Tablet quer, aufgeklapptes Klapphandy). */
    val usesRail: Boolean get() = isTV || width >= 840.dp
    val scale: Float get() = if (isTV) 1.75f else 1f
    val pad: Dp get() = if (isTV) 80.dp else if (isTablet) 28.dp else 16.dp
    val posterWidth: Dp get() = if (isTV) 230.dp else if (isTablet) 150.dp else 118.dp
    val landscapeWidth: Dp get() = posterWidth * 1.9f
    val gridMin: Dp get() = if (isTV) 220.dp else if (isTablet) 150.dp else 96.dp
    val readable: Dp get() = if (isTV) 1200.dp else 760.dp
    /** Spalte der Knopfreihe einer Detailseite auf Tablets; auf dem Handy die volle Breite. */
    val actionColumn: Dp get() = if (isTablet) 560.dp else Dp.Infinity
    val gap: Dp get() = if (isTV) 28.dp else 12.dp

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
        context.packageManager.hasSystemFeature("android.software.leanback_only")
}

@Composable
fun rememberLayout(): JcLayout {
    val config = LocalConfiguration.current
    val context = LocalContext.current
    val tv = remember(context) { isTelevision(context) }
    return remember(config.screenWidthDp, config.screenHeightDp, config.smallestScreenWidthDp, tv) {
        JcLayout(
            isTablet = !tv && config.smallestScreenWidthDp >= 600,
            isTV = tv,
            width = config.screenWidthDp.dp,
            height = config.screenHeightDp.dp,
        )
    }
}

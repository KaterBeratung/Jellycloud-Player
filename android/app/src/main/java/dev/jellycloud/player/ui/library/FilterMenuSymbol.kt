package dev.jellycloud.player.ui.library

import androidx.compose.ui.graphics.vector.ImageVector
import dev.jellycloud.player.core.Libraries
import dev.jellycloud.player.core.SeerrBrowse
import dev.jellycloud.player.design.JcIcons

/**
 * Symbole der Menues zum Sortieren und Filtern an einer Stelle (Apple 121.10, `FilterMenuSymbol`): Sortieren, Filter, "Bibliothek wechseln" und
 * "Liste und Filter" in Entdecken. Jeder Eintrag hat eines, die einzelnen Genres und Buchstaben nicht. "Alle" der Ansicht gibt es nur hier (Apple hat
 * dort Schalter ohne "Alle"). Dieselben Zeichen in Windows (icons.js, library.js, discover.js).
 */
internal object FilterMenuSymbol {
    val genre: ImageVector get() = JcIcons.Masks
    val letter: ImageVector get() = JcIcons.TextFormat
    val reset: ImageVector get() = JcIcons.Filter
    val missing: ImageVector get() = JcIcons.CircleDashed
    val discover: ImageVector get() = JcIcons.Sparkle

    fun sort(key: String): ImageVector = when (key) {
        "DateCreated" -> JcIcons.CalendarPlus
        "ProductionYear" -> JcIcons.Calendar
        "CommunityRating" -> JcIcons.StarLine
        else -> JcIcons.TextFormat
    }

    fun filter(f: Libraries.Filter): ImageVector = when (f) {
        Libraries.Filter.ALL -> JcIcons.Grid
        Libraries.Filter.UNPLAYED -> JcIcons.Circle
        Libraries.Filter.PLAYED -> JcIcons.CheckCircle
        Libraries.Filter.FAVORITES -> JcIcons.Heart
    }

    /** Symbol einer Bibliothek nach ihrer Art (`collectionType` des Servers). */
    fun library(collectionType: String?): ImageVector = when (collectionType) {
        "movies" -> JcIcons.Film
        "tvshows" -> JcIcons.Tv
        "boxsets" -> JcIcons.FilmStack
        else -> JcIcons.Folder
    }

    /** Listen von Entdecken (Apple `SeerrBrowseList.symbol`). */
    fun list(source: SeerrBrowse.Source): ImageVector = when (source) {
        SeerrBrowse.Source.POPULAR -> JcIcons.Flame
        SeerrBrowse.Source.TRENDING -> JcIcons.Trend
        SeerrBrowse.Source.UPCOMING -> JcIcons.CalendarClock
    }
}

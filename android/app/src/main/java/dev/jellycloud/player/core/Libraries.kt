package dev.jellycloud.player.core

import java.text.NumberFormat
import java.util.Locale

// Welche Bibliotheken des Servers in die Reiter "Filme" und "Serien" gehoeren und welche gewaehlt ist. Port von ownLibraries/pickLibrary in
// src/shared/nav.js (Vorlage: LibraryTab.own der Apple-App); Windows und Android behalten Heim- und Musikvideos unter Filme (E6).

object Libraries {
    enum class Tab { MOVIES, SHOWS }

    private fun type(v: BaseItem): String? = v.collectionType?.takeIf { it.isNotEmpty() }

    fun own(views: List<BaseItem>?, tab: Tab): List<BaseItem> {
        val all = views.orEmpty()
        if (tab == Tab.SHOWS) return all.filter { type(it) == "tvshows" || type(it) == "mixed" }
        val own = all.filter { type(it) == "movies" || type(it) == null || type(it) == "mixed" }
        val extra = all.filter { type(it) == "homevideos" || type(it) == "musicvideos" }
        return own + extra + all.filter { type(it) == "boxsets" }
    }

    fun pick(own: List<BaseItem>, remembered: String?): BaseItem? = own.firstOrNull { it.id == remembered } ?: own.firstOrNull()

    /** Was ein Raster zeigt: Filme, Serien oder Kollektionen. */
    fun includeTypes(kind: String?): String = when (kind) {
        "tvshows" -> "Series"
        "boxsets" -> "BoxSet"
        "homevideos", "musicvideos" -> "Video,MusicVideo,Movie"
        else -> "Movie"
    }

    /** "1.234 Titel": die Zahl einer Mediathek in ihrer Kopfzeile. */
    fun countLabel(total: Int): String = NumberFormat.getIntegerInstance(Locale.GERMANY).format(maxOf(0, total)) + " Titel"

    data class Sort(val key: String, val name: String, val descending: Boolean)
    val SORTS = listOf(Sort("SortName", "Name", false), Sort("DateCreated", "Hinzugefügt", true), Sort("ProductionYear", "Erscheinungsjahr", true),
        Sort("CommunityRating", "Bewertung", true))

    enum class Filter(val title: String, val apiFilter: String?) {
        ALL("Alle", null), UNPLAYED("Ungesehen", "IsUnplayed"), PLAYED("Gesehen", "IsPlayed"), FAVORITES("Favoriten", "IsFavorite")
    }

    data class Query(
        val parentId: String,
        val includeTypes: String,
        val sortBy: String = "SortName",
        val descending: Boolean = false,
        val genre: String? = null,
        val filter: Filter = Filter.ALL,
    ) {
        fun params(startIndex: Int, limit: Int): Map<String, String?> = mapOf(
            "parentId" to parentId, "includeItemTypes" to includeTypes, "recursive" to "true", "sortBy" to "$sortBy,SortName",
            "sortOrder" to if (descending) "Descending" else "Ascending", "genres" to genre, "filters" to filter.apiFilter,
            "startIndex" to "$startIndex", "limit" to "$limit", "enableTotalRecordCount" to "true",
        )
    }
}

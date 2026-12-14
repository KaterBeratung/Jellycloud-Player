package dev.jellycloud.player.core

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

    /**
     * "1.234 Titel" bzw. "1,234 titles", "1 title": die Zahl einer Mediathek in ihrer Kopfzeile, mit Einzahl/Mehrzahl und dem Tausendertrennzeichen
     * der Sprache (Apple Build 103.1).
     */
    fun countLabel(total: Int, lang: String? = null): String {
        val n = maxOf(0, total)
        val number = UiLanguage.count(n, lang)
        return if (UiLanguage.english(lang)) "$number ${if (n == 1) "title" else "titles"}" else "$number Titel"
    }

    /** `name` in der Sprache der App. */
    data class Sort(val key: String, private val de: String, private val en: String, val descending: Boolean) {
        val name: String get() = UiLanguage.text(de, en)
    }
    /** "Jahr" statt "Erscheinungsjahr" (Apple 121.10: mit Haken, Symbol und Pfeil einzeilig); der Schluessel bleibt, gemerkte Filter gelten weiter. */
    val SORTS = listOf(Sort("SortName", "Name", "Name", false), Sort("DateCreated", "Hinzugefügt", "Date added", true),
        Sort("ProductionYear", "Jahr", "Year", true), Sort("CommunityRating", "Bewertung", "Rating", true))

    enum class Filter(private val de: String, private val en: String, val apiFilter: String?) {
        ALL("Alle", "All", null), UNPLAYED("Ungesehen", "Unwatched", "IsUnplayed"), PLAYED("Gesehen", "Watched", "IsPlayed"),
        FAVORITES("Favoriten", "Favorites", "IsFavorite");

        val title: String get() = UiLanguage.text(de, en)
    }

    /** Die Auswahl eines Rasters. `letter` ("A" bis "Z" oder "#", `LibraryLetters`) filtert in der App ueber den Katalog der Abfrage ohne ihn. */
    data class Query(
        val parentId: String,
        val includeTypes: String,
        val sortBy: String = "SortName",
        val descending: Boolean = false,
        val genre: String? = null,
        val filter: Filter = Filter.ALL,
        val letter: String? = null,
    ) {
        /** Dieselbe Abfrage ohne Buchstaben: zu ihr gehoert ein Katalog. */
        val withoutLetter: Query get() = if (letter == null) this else copy(letter = null)

        private fun base(): Map<String, String?> = mapOf(
            "parentId" to parentId, "includeItemTypes" to includeTypes, "recursive" to "true", "sortBy" to "$sortBy,SortName",
            "sortOrder" to if (descending) "Descending" else "Ascending", "genres" to genre, "filters" to filter.apiFilter,
        )

        fun params(startIndex: Int, limit: Int): Map<String, String?> =
            base() + mapOf("startIndex" to "$startIndex", "limit" to "$limit", "enableTotalRecordCount" to "true")

        /**
         * Sortiernamen aller Titel mit denselben Filtern und derselben Sortierung, ohne Grenze (je Titel nur Kennung, Name, Sortiername; wie die
         * Apple-App: `fields=SortName`, keine Bilder, kein Stand, keine Gesamtzahl).
         */
        fun catalogParams(): Map<String, String?> = base() + mapOf(
            "fields" to "SortName", "enableImages" to "false", "enableImageTypes" to null, "imageTypeLimit" to null, "enableUserData" to "false",
            "enableTotalRecordCount" to "false",
        )
    }
}

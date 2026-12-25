package dev.jellycloud.player.core

import kotlin.math.roundToInt

// Anpassung der Startseite: Reihen haben Kennungen ("latest:<Bibliothek>", "continue", "nextUp", "favorites", Seerr-Reihen ...). Gespeichert werden
// nur die Wuensche des Nutzers (Reihenfolge, ausgeblendet) je Profil. Port von src/shared/home-rows.js (Vorlage: HomeRows.swift der Apple-App).

object HomeRows {
    val HERO_SLIDES = 3..10
    private const val MAX_LIST = 100

    const val CONTINUE = "continue"
    const val NEXT_UP = "nextUp"
    const val FAVORITES = "favorites"
    const val TRENDING = "trending"
    const val TOP_MOVIES = "top10Movies"
    const val TOP_SERIES = "top10Series"
    val RANKING_ROWS = listOf(TOP_MOVIES, TOP_SERIES)
    const val MY_REQUESTS = "myRequests"
    const val MY_REQUESTS_LIMIT = 10
    const val WATCHLIST = "seerrWatchlist"
    const val WATCHLIST_LIMIT = 20

    data class Discover(val path: String, val mediaType: String, val browse: Boolean, private val de: String, private val en: String) {
        /** Titel der Reihe in der Sprache der App. */
        val title: String get() = UiLanguage.text(de, en)
    }
    val DISCOVER: Map<String, Discover> = linkedMapOf(
        "seerrPopularMovies" to Discover("/discover/movies", "movie", true, "Beliebte Filme", "Popular movies"),
        "seerrPopularSeries" to Discover("/discover/tv", "tv", true, "Beliebte Serien", "Popular TV shows"),
        "seerrUpcomingMovies" to Discover("/discover/movies/upcoming", "movie", false, "Demnächst: Filme", "Upcoming movies"),
        "seerrUpcomingSeries" to Discover("/discover/tv/upcoming", "tv", false, "Demnächst: Serien", "Upcoming TV shows"),
    )
    /**
     * "Entdecken" (Apple 116.14, `SeerrDiscoverRow.mixed`): beliebte Filme und Serien im Wechsel (`interleaved`), aus denselben beiden Listen wie
     * "Beliebte Filme" und "Beliebte Serien", also ohne eigene Abfrage; in der Standardreihenfolge vor ihnen.
     */
    const val DISCOVER_MIXED = "seerrDiscover"
    /** So viele Titel zeigt eine Entdecken-Reihe hoechstens (die erste Seite von Seerr hat 20). */
    const val DISCOVER_LIMIT = 20
    val DISCOVER_ROWS = listOf(DISCOVER_MIXED) + DISCOVER.keys
    val STATIC_ROWS = listOf(CONTINUE, NEXT_UP, MY_REQUESTS, WATCHLIST, TOP_MOVIES, TOP_SERIES, FAVORITES, TRENDING) + DISCOVER_ROWS
    val TOP_ROWS = listOf(CONTINUE, NEXT_UP)
    val SEERR_ROWS = listOf(TRENDING, MY_REQUESTS, WATCHLIST) + RANKING_ROWS + DISCOVER_ROWS

    fun latest(libraryId: String) = "latest:$libraryId"

    /** "Neu in Filme" bzw. "New in Movies": Reihe der neuesten Titel einer Bibliothek (auch eine Folie des Banners). */
    fun newIn(libraryName: String?, lang: String? = null): String {
        val name = libraryName ?: UiLanguage.text("Bibliothek", "Library", lang)
        return UiLanguage.text("Neu in $name", "New in $name", lang)
    }

    /** Name einer Reihe der Startseite (dieselben Namen in Einstellungen > Startseite). Bibliotheken: `newIn` mit ihrem Namen. */
    fun title(id: String, libraryName: String? = null, lang: String? = null): String {
        fun t(de: String, en: String) = UiLanguage.text(de, en, lang)
        return when (id) {
            CONTINUE -> t("Weiterschauen", "Continue watching")
            NEXT_UP -> t("Als Nächstes", "Up next")
            FAVORITES -> t("Favoriten", "Favorites")
            TRENDING -> t("Filme im Trend", "Trending movies")
            MY_REQUESTS -> t("Meine Anfragen", "My requests")
            TOP_MOVIES -> t("Top 10 Filme", "Top 10 movies")
            TOP_SERIES -> t("Top 10 Serien", "Top 10 TV shows")
            DISCOVER_MIXED -> t("Entdecken", "Discover")
            else -> DISCOVER[id]?.title ?: if (id.startsWith("latest:")) newIn(libraryName, lang) else id
        }
    }

    /** Filme und Serien im Wechsel, beginnend mit einem Film; ist eine Liste zu Ende, folgt der Rest der anderen; hoechstens `limit`. */
    fun <T> interleaved(movies: List<T>, series: List<T>, limit: Int = DISCOVER_LIMIT): List<T> {
        val out = ArrayList<T>(movies.size + series.size)
        for (i in 0 until maxOf(movies.size, series.size)) {
            if (i < movies.size) out += movies[i]
            if (i < series.size) out += series[i]
        }
        return out.take(limit.coerceAtLeast(0))
    }

    /**
     * Neues in einer Serie nennt Jellyfin nicht immer als Serie: kam genau eine Staffel dazu, steht in "Neueste" die Staffel, kam eine einzelne Folge dazu,
     * die Folge (belegt an Jellyfin 12.4). Beide haben weder Jahr, Freigabe, Genre und Bewertung noch die Beschreibung und das Hintergrundbild der Serie;
     * bis 1.2.121 fehlte die Serie deshalb im Banner ganz. Das Banner zeigt an ihrer Stelle die Serie.
     */
    private fun isPartOfSeries(item: BaseItem) = item.isSeason || item.isEpisode

    /** Kennungen der Serien, die `bannerItems` zu diesen Neuzugaengen braucht (jede einmal). */
    fun bannerSeriesIds(items: List<BaseItem>): List<String> = items.filter(::isPartOfSeries).mapNotNull { it.seriesId }.distinct()

    /** Was das Banner von den Neuzugaengen zeigt, in ihrer Reihenfolge und jeden Titel einmal; Teile einer Serie, die in `series` fehlt, fallen weg. */
    fun bannerItems(items: List<BaseItem>, series: Map<String, BaseItem>): List<BaseItem> =
        items.mapNotNull { if (isPartOfSeries(it)) series[it.seriesId] else it }.distinctBy { it.id }

    fun clampSlides(v: Number?): Int {
        val d = v?.toDouble()
        if (d == null || !d.isFinite()) return 6
        return d.roundToInt().coerceIn(HERO_SLIDES)
    }

    fun cleanList(v: List<Any?>?): List<String> {
        val out = mutableListOf<String>()
        for (x in v.orEmpty()) {
            if (x is String && x.isNotEmpty() && x.length <= 80 && x !in out) out += x
            if (out.size >= MAX_LIST) break
        }
        return out
    }

    /** Standardreihenfolge: Weiterschauen, Als Naechstes, Anfragen, Merkliste, Top 10, Neu je Bibliothek, Favoriten, Trend, Entdecken. */
    fun defaultOrder(libraryIds: List<String>?): List<String> {
        val first = TOP_ROWS + MY_REQUESTS + WATCHLIST + RANKING_ROWS
        return first + libraryIds.orEmpty().map(::latest) + STATIC_ROWS.filter { it !in first }
    }

    /**
     * Alle vorhandenen Reihen in der Reihenfolge des Nutzers (auch ausgeblendete). Eine Reihe, die in seiner Reihenfolge fehlt (neue Bibliothek),
     * steht hinter der Reihe, hinter der sie in der Standardreihenfolge stuende; ohne eine solche ganz vorn.
     */
    fun arrangeAll(present: List<String>, order: List<String>): List<String> {
        val have = present.toSet()
        val out = mutableListOf<String>()
        for (id in cleanList(order)) if (id in have && id !in out) out += id
        present.forEachIndexed { index, id ->
            if (id in out) return@forEachIndexed
            var anchor: String? = null
            for (i in index - 1 downTo 0) if (present[i] in out) { anchor = present[i]; break }
            out.add(if (anchor == null) 0 else out.indexOf(anchor) + 1, id)
        }
        return out
    }

    fun arrangeRows(present: List<String>, order: List<String>, hidden: List<String>): List<String> {
        val off = cleanList(hidden).toSet()
        return arrangeAll(present, order).filter { it !in off }
    }

    /**
     * Verschiebt eine Reihe um einen Platz unter den gezeigten (`shown`). Was gerade nicht in der Liste steht (Seerr-Reihen ohne Verbindung, eine noch nicht
     * geladene Bibliothek), behaelt seinen Platz in `all`; bis 1.2.127 fiel es dabei aus der gespeicherten Reihenfolge und stand danach wieder am
     * Standardplatz.
     */
    fun moveRow(all: List<String>, shown: List<String>, id: String, delta: Int): List<String> {
        val i = shown.indexOf(id)
        if (i < 0) return all
        val neighbour = shown[(i + delta).coerceIn(0, shown.lastIndex)]
        if (neighbour == id) return all
        val out = (all - id).toMutableList()
        out.add(out.indexOf(neighbour) + if (delta > 0) 1 else 0, id)
        return out
    }

    /** Die Bibliotheken mit einer Reihe "Neu in ...": Filme, Serien und gemischte (auch ohne Art); Kollektionen und Heimvideos haben keine. */
    fun rowLibraries(views: List<BaseItem>): List<BaseItem> = views.filter { it.collectionType in listOf("movies", "tvshows", "mixed", null) }

    /** Hat eine ausgeblendete Reihe Inhalt? Dann ist eine leere Startseite die Wahl des Nutzers, nicht ein leerer Server. */
    fun hiddenRowsHaveContent(all: List<String>, setup: HomeRowSetup, hasContent: (String) -> Boolean): Boolean =
        all.any { it in setup.hidden && hasContent(it) }
}

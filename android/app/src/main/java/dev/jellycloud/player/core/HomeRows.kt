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

    data class Discover(val path: String, val mediaType: String, val browse: Boolean, val title: String)
    val DISCOVER: Map<String, Discover> = linkedMapOf(
        "seerrPopularMovies" to Discover("/discover/movies", "movie", true, "Beliebte Filme"),
        "seerrPopularSeries" to Discover("/discover/tv", "tv", true, "Beliebte Serien"),
        "seerrUpcomingMovies" to Discover("/discover/movies/upcoming", "movie", false, "Demnächst im Kino"),
        "seerrUpcomingSeries" to Discover("/discover/tv/upcoming", "tv", false, "Demnächst als Serie"),
    )
    val DISCOVER_ROWS = DISCOVER.keys.toList()
    val STATIC_ROWS = listOf(CONTINUE, NEXT_UP, MY_REQUESTS, WATCHLIST, TOP_MOVIES, TOP_SERIES, FAVORITES, TRENDING) + DISCOVER_ROWS
    val TOP_ROWS = listOf(CONTINUE, NEXT_UP)
    val SEERR_ROWS = listOf(TRENDING, MY_REQUESTS, WATCHLIST) + RANKING_ROWS + DISCOVER_ROWS

    fun latest(libraryId: String) = "latest:$libraryId"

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

    fun moveRow(list: List<String>, id: String, delta: Int): List<String> {
        val i = list.indexOf(id)
        if (i < 0) return list.toList()
        val j = (i + delta).coerceIn(0, list.size - 1)
        val out = list.toMutableList()
        out.removeAt(i)
        out.add(j, id)
        return out
    }

    /** Hat eine ausgeblendete Reihe Inhalt? Dann ist eine leere Startseite die Wahl des Nutzers, nicht ein leerer Server. */
    fun hiddenRowsHaveContent(all: List<String>, setup: HomeRowSetup, hasContent: (String) -> Boolean): Boolean =
        all.any { it in setup.hidden && hasContent(it) }
}

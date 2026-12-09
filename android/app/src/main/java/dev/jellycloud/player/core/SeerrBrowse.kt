package dev.jellycloud.player.core

/**
 * "Entdecken" unter Filme und Serien (Apple 116.13, `SeerrBrowseList` und `SeerrBrowsePage` in SeerrDiscover.swift; Windows: src/shared/home-rows.js
 * `browse*`): die Listen von Seerr fuer die Art des Reiters, seitenweise, mit Genre (nur "Beliebt") und "Nur Fehlende".
 */
object SeerrBrowse {
    /** Die Listen: was bei Seerr beliebt ist, im Trend liegt oder demnaechst erscheint. */
    enum class Source {
        POPULAR, TRENDING, UPCOMING;

        /** Nur die beliebten Titel lassen sich bei Seerr auf ein Genre beschraenken. */
        val hasGenres: Boolean get() = this == POPULAR

        /** Pfad bei Seerr; die Trendliste mischt Filme und Serien (die Art waehlt `mediaType`, `SeerrClient.discover` siebt zusaetzlich selbst). */
        fun path(movies: Boolean): String = when (this) {
            POPULAR -> if (movies) "/discover/movies" else "/discover/tv"
            TRENDING -> "/discover/trending"
            UPCOMING -> if (movies) "/discover/movies/upcoming" else "/discover/tv/upcoming"
        }
    }

    /**
     * Was zu sehen ist: mit "Nur Fehlende" ohne die Titel, die ganz in der Mediathek sind (Stand 5 bei Seerr). Teilweise vorhandene Serien bleiben, ihnen
     * fehlen Staffeln, die sich anfragen lassen.
     */
    fun visible(titles: List<SeerrResult>, onlyMissing: Boolean): List<SeerrResult> =
        if (onlyMissing) titles.filter { it.status != SeerrState.Media.AVAILABLE } else titles

    /**
     * Eine weitere Seite an die bekannten Titel: jeder einmal (TMDB wiederholt Titel ueber Seitengrenzen), ohne gesperrte. `fresh`: wie viele neu sind;
     * eine Seite ohne neue Titel beendet die Liste, auch wenn Seerr mehr verspricht (sonst fragte das Nachladen endlos weiter).
     */
    fun merged(known: List<SeerrResult>, next: List<SeerrResult>): Merge {
        val seen = known.mapTo(HashSet()) { it.key }
        val fresh = next.filter { !SeerrState.isBlocklisted(it.status) && seen.add(it.key) }
        return Merge(known + fresh, fresh.size)
    }

    data class Merge(val titles: List<SeerrResult>, val fresh: Int)
}

/** Ein Genre bei Seerr (GET /genres/movie, /genres/tv). */
data class SeerrGenre(val id: Int, val name: String)

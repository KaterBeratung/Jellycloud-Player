package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** "Entdecken" unter Filme und Serien (Apple 116.13): dieselben Faelle wie test/home-rows.test.js (browse*) der Windows-App. */
class SeerrBrowseTest {
    private fun r(id: Int, status: Int = 0, type: String = "movie") = SeerrResult(type, id, "T$id", null, status = status)

    @Test fun listenPfadeUndGenre() {
        assertEquals(listOf("POPULAR", "TRENDING", "UPCOMING"), SeerrBrowse.Source.entries.map { it.name })
        assertEquals("/discover/movies", SeerrBrowse.Source.POPULAR.path(movies = true))
        assertEquals("/discover/tv", SeerrBrowse.Source.POPULAR.path(movies = false))
        assertEquals("/discover/trending", SeerrBrowse.Source.TRENDING.path(movies = true))
        assertEquals("/discover/trending", SeerrBrowse.Source.TRENDING.path(movies = false))
        assertEquals("/discover/movies/upcoming", SeerrBrowse.Source.UPCOMING.path(movies = true))
        assertEquals("/discover/tv/upcoming", SeerrBrowse.Source.UPCOMING.path(movies = false))
        assertEquals(listOf(SeerrBrowse.Source.POPULAR), SeerrBrowse.Source.entries.filter { it.hasGenres })
    }

    @Test fun nurFehlendeBlendetNurGanzVorhandenesAus() {
        val titles = listOf(r(1, 0), r(2, 2), r(3, 3), r(4, 4), r(5, 5), r(6, 1))
        assertEquals(listOf(1, 2, 3, 4, 6), SeerrBrowse.visible(titles, onlyMissing = true).map { it.id })
        assertSame(titles, SeerrBrowse.visible(titles, onlyMissing = false))
        assertEquals(emptyList<SeerrResult>(), SeerrBrowse.visible(emptyList(), onlyMissing = true))
    }

    @Test fun weitereSeiteJederTitelEinmalOhneGesperrte() {
        val first = SeerrBrowse.merged(emptyList(), listOf(r(1), r(2), r(2), r(3, 6)))
        assertEquals(listOf(1, 2), first.titles.map { it.id })
        assertEquals(2, first.fresh)
        // Gleiche Nummer, andere Art: ein anderer Titel
        val next = SeerrBrowse.merged(first.titles, listOf(r(2), r(4), r(2, type = "tv")))
        assertEquals(listOf("movie-1", "movie-2", "movie-4", "tv-2"), next.titles.map { it.key })
        assertEquals(2, next.fresh)
        // Nur Bekanntes: nichts Neues (die Liste endet)
        assertEquals(0, SeerrBrowse.merged(next.titles, listOf(r(1), r(4))).fresh)
    }
}

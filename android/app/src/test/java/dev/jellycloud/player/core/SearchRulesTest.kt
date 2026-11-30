package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Faelle aus test/search.test.js der Windows-App (darin SearchStatusTests der Apple-App und der Abgleich mit Seerr). */
class SearchRulesTest {
    private fun resolve(term: String, answered: String?, searching: Boolean, error: String?) = SearchStatus.resolve(term, answered, searching, error)

    @Test fun leeresFeld() {
        assertEquals(SearchStatus.Status.Prompt, resolve("", null, false, null))
        // auch wenn noch eine Antwort zum vorigen Text dasteht oder eine Suche auslaeuft
        assertEquals(SearchStatus.Status.Prompt, resolve("", "orbit", true, "HTTP 500"))
    }

    @Test fun vorDemBeginnLaden() = assertEquals(SearchStatus.Status.Loading, resolve("zzqq", null, false, null))

    @Test fun waehrendDerSucheLaden() {
        assertEquals(SearchStatus.Status.Loading, resolve("zzqq", null, true, null))
        assertEquals(SearchStatus.Status.Loading, resolve("zzqq", "zzqq", true, null))
    }

    @Test fun beantwortetOhneTreffer() = assertEquals(SearchStatus.Status.NoResults("zzqq"), resolve("zzqq", "zzqq", false, null))

    @Test fun beantwortetMitFehler() = assertEquals(SearchStatus.Status.Failed("HTTP 500"), resolve("zzqq", "zzqq", false, "HTTP 500"))

    @Test fun weitergetipptLaden() {
        assertEquals(SearchStatus.Status.Loading, resolve("zzqqx", "zzqq", false, null))
        assertEquals(SearchStatus.Status.Loading, resolve("zzqqx", "zzqq", false, "HTTP 500"))
    }

    private data class Hit(override val mediaType: String, override val tmdbId: Int, override val mediaStatus: Int = 0, val title: String = "x") : SearchStatus.SeerrHit
    private fun movie(tmdb: Any?, name: String = "x", key: String = "Tmdb") =
        BaseItem(id = "m", name = name, type = "Movie", providerIds = if (tmdb == null) emptyMap() else mapOf(key to tmdb.toString()))
    private fun series(tmdb: Int) = BaseItem(id = "s", name = "x", type = "Series", providerIds = mapOf("Tmdb" to "$tmdb"))

    @Test fun vorhandenerTitelNichtDoppelt() {
        assertEquals(emptyList<Hit>(), SearchStatus.requestable(listOf(Hit("movie", 5501)), listOf(movie(5501))))
        assertEquals(listOf(5501), SearchStatus.requestable(listOf(Hit("movie", 5501)), emptyList()).map { it.tmdbId })
        assertEquals(emptyList<Hit>(), SearchStatus.requestable(listOf(Hit("tv", 1399)), listOf(series(1399))))
    }

    @Test fun abgleichUeberNummerUndArt() {
        assertEquals(listOf("tv-5501"), SearchStatus.requestable(listOf(Hit("movie", 5501), Hit("tv", 5501)), listOf(movie(5501))).map { "${it.mediaType}-${it.tmdbId}" })
    }

    @Test fun nieUeberDenTitel() {
        assertEquals(listOf(7), SearchStatus.requestable(listOf(Hit("movie", 7, title = "Paper Moons")), listOf(movie(8, "Paper Moons"), movie(null, "Paper Moons"))).map { it.tmdbId })
    }

    @Test fun teilweiseVorhandeneSerieBleibt() {
        assertEquals(listOf(5502), SearchStatus.requestable(listOf(Hit("tv", 5502, SeerrState.Media.PARTIALLY_AVAILABLE)), listOf(series(5502))).map { it.tmdbId })
    }

    @Test fun beiSeerrVorhandenNichtAnfragbar() {
        val hits = listOf(Hit("movie", 4242, SeerrState.Media.AVAILABLE), Hit("movie", 5151, SeerrState.Media.PENDING), Hit("movie", 7004, SeerrState.Media.BLOCKLISTED))
        assertEquals(listOf(5151, 7004), SearchStatus.requestable(hits, emptyList()).map { it.tmdbId })
    }

    @Test fun nurFilmeUndSerienGleichenAb() {
        val episode = BaseItem(id = "e", type = "Episode", providerIds = mapOf("Tmdb" to "9"))
        val boxset = BaseItem(id = "b", type = "BoxSet", providerIds = mapOf("Tmdb" to "10"))
        assertEquals(listOf(9, 10), SearchStatus.requestable(listOf(Hit("tv", 9), Hit("movie", 10)), listOf(episode, boxset)).map { it.tmdbId })
        assertEquals(emptyList<Hit>(), SearchStatus.requestable(listOf(Hit("movie", 11)), listOf(movie(11, key = "tmdb"))))
        assertNull(SearchStatus.libraryKey(movie("tt123")))
        assertEquals(emptyList<Hit>(), SearchStatus.requestable<Hit>(null, null))
        assertEquals(listOf(1), SearchStatus.requestable(listOf(null, Hit("movie", 1)), listOf(null)).map { it.tmdbId })
    }

    @Test fun ruheVorDerSuche() = assertEquals(350L, SearchStatus.QUIET_MS)
}

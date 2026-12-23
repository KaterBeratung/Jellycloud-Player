package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Links zu IMDb und TMDB, Abgleich Seerr -> Mediathek: Faelle aus test/external-links.test.js der Windows-App. */
class ExternalLinksTest {
    @Test fun linksNurAusGueltigenKennungen() {
        val movie = BaseItem(id = "m", type = "Movie", providerIds = mapOf("Imdb" to "tt0111161", "Tmdb" to "278"))
        assertEquals(listOf(
            ExternalLinks.Link("imdb", "IMDb", "https://www.imdb.com/title/tt0111161/"),
            ExternalLinks.Link("tmdb", "TMDB", "https://www.themoviedb.org/movie/278"),
        ), ExternalLinks.forItem(movie))
        assertEquals("Serie: tv", "https://www.themoviedb.org/tv/1399", ExternalLinks.forItem(BaseItem(id = "s", type = "Series", providerIds = mapOf("Tmdb" to "1399")))[0].url)
        assertEquals("Folge: nur IMDb", listOf("imdb"), ExternalLinks.forItem(BaseItem(id = "e", type = "Episode", providerIds = mapOf("Imdb" to "tt1480055", "Tmdb" to "63056"))).map { it.site })
        assertEquals("Kollektion: keine", emptyList<ExternalLinks.Link>(), ExternalLinks.forItem(BaseItem(id = "b", type = "BoxSet", providerIds = mapOf("Tmdb" to "10"))))
        assertEquals("klein geschrieben; TMDB nur Ziffern", listOf("imdb"), ExternalLinks.forItem(BaseItem(id = "m", type = "Movie", providerIds = mapOf("imdb" to "tt12", "tmdb" to "abc"))).map { it.site })
        assertEquals("IMDb nur in der Form tt1234", emptyList<ExternalLinks.Link>(), ExternalLinks.forItem(BaseItem(id = "m", type = "Movie", providerIds = mapOf("Imdb" to "12345", "Tmdb" to ""))))
        assertEquals(emptyList<ExternalLinks.Link>(), ExternalLinks.forItem(BaseItem(id = "m", type = "Movie")))
        assertEquals(emptyList<ExternalLinks.Link>(), ExternalLinks.forItem(null))
        assertEquals(listOf("https://www.imdb.com/title/tt0944947/", "https://www.themoviedb.org/tv/1399"), ExternalLinks.forSeerr("tv", 1399, "tt0944947").map { it.url })
        assertEquals(emptyList<ExternalLinks.Link>(), ExternalLinks.forSeerr("movie", 0))
    }

    @Test fun seiteBeiSeerr() {
        assertEquals("https://seerr.example.com/movie/278", ExternalLinks.seerrPage("https://seerr.example.com", "movie", 278))
        assertEquals("Serie: tv, mit Port", "http://192.168.1.10:5055/tv/1399", ExternalLinks.seerrPage("http://192.168.1.10:5055", "tv", 1399))
        assertEquals("Unterpfad bleibt", "https://example.com/seerr/tv/1399", ExternalLinks.seerrPage("https://example.com/seerr", "tv", 1399))
        assertEquals("Schraegstrich am Ende", "https://example.com/seerr/movie/278", ExternalLinks.seerrPage(" https://example.com/seerr// ", "movie", 278))
        assertEquals("https://example.com/movie/278", ExternalLinks.seerrPage("https://example.com/", "movie", 278))
        assertEquals("nie Zugangsdaten oder Zusaetze", "https://example.com/movie/278", ExternalLinks.seerrPage("https://demo:geheim@example.com/?sid=1#x", "movie", 278))
        for (id in listOf(null, 0, -5)) assertNull("Nummer $id", ExternalLinks.seerrPage("https://example.com", "movie", id))
        for (base in listOf(null, "", "seerr.example.com", "ftp://example.com", "file:///c:/x", "javascript:alert(1)")) assertNull("Adresse $base", ExternalLinks.seerrPage(base, "movie", 278))
        assertNull("nur Filme und Serien", ExternalLinks.seerrPage("https://example.com", "person", 278))
    }

    @Test fun reihenfolgeDerWege() {
        val steps = LibraryMatch.steps(1399, "Game of Thrones", 2011, LibraryMatch.Ids(jellyfinId = "abc", tvdb = 121361, imdb = "tt0944947"))
        assertEquals(listOf(
            LibraryMatch.Step.JellyfinId("abc"),
            LibraryMatch.Step.Provider("tmdb", "1399"),
            LibraryMatch.Step.Provider("tvdb", "121361"),
            LibraryMatch.Step.Provider("imdb", "tt0944947"),
            LibraryMatch.Step.Title("Game of Thrones", 2011),
        ), steps)
        assertEquals("ohne Einzelheiten: TMDB, Name", listOf(LibraryMatch.Step.Provider("tmdb", "1399"), LibraryMatch.Step.Title("Game of Thrones", 2011)),
            LibraryMatch.steps(1399, "Game of Thrones", 2011, null))
        assertEquals(listOf(LibraryMatch.Step.Provider("tmdb", "1399")), LibraryMatch.quick(1399))
        assertEquals("die uebrigen ohne TMDB", listOf(LibraryMatch.Step.Provider("tvdb", "5"), LibraryMatch.Step.Title("Game of Thrones", 2011)),
            LibraryMatch.remaining(1399, "Game of Thrones", 2011, LibraryMatch.Ids(tvdb = 5)))
    }

    @Test fun jedeAntwortWirdNachgeprueft() {
        val got = BaseItem(id = "s1", type = "Series", name = "Game of Thrones", productionYear = 2011, providerIds = mapOf("Tvdb" to "121361"))
        val pick = { step: LibraryMatch.Step, items: List<BaseItem> -> LibraryMatch.pick(step, items, movie = false, tmdbId = 1399) }
        assertSame("falsche Art faellt weg", got, pick(LibraryMatch.Step.Provider("tvdb", "121361"), listOf(BaseItem(id = "m", type = "Movie", providerIds = mapOf("Tvdb" to "121361")), got)))
        assertNull("Server ohne Filter: Kennung passt nicht", pick(LibraryMatch.Step.Provider("tvdb", "1"), listOf(got)))
        assertSame(got, pick(LibraryMatch.Step.JellyfinId("s1"), listOf(got)))
        assertNull(pick(LibraryMatch.Step.JellyfinId("s1"), listOf(got.copy(type = "Movie"))))
        val byName = LibraryMatch.Step.Title("game of thrones ", 2012)
        assertSame("Gross/klein, Rand, Jahr um eins", got, pick(byName, listOf(got)))
        assertNull("zwei gleichnamige: kein sicherer Treffer", pick(byName, listOf(got, got.copy(id = "s2"))))
        assertNull("andere TMDB-Nummer: anderer Titel", pick(byName, listOf(got.copy(providerIds = mapOf("Tmdb" to "999")))))
        assertNull("Jahr weiter weg", pick(byName.copy(year = 2014), listOf(got)))
        assertTrue("Akzente; ohne Jahr nur der Name", LibraryMatch.titleMatches(BaseItem(id = "a", name = "Amélie"), "amelie", null))
        assertFalse("Jahr bei Seerr, keins am Eintrag", LibraryMatch.titleMatches(BaseItem(id = "a", name = "Amélie"), "amelie", 2001))
        assertEquals("TVDB-Nummer", LibraryMatch.logText(LibraryMatch.Step.Provider("tvdb", "1")))
    }
}

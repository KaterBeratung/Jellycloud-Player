package dev.jellycloud.player.core

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Der Seerr-Client gegen den Seerr-Nachbau des Testservers (tools/mock-server.js, Konto demo/demo). */
class SeerrClientTest {
    private val mock = System.getProperty("jc.mock").orEmpty().trimEnd('/')

    @Before fun needsServer() {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        debug("reset?seerr=1")
    }

    private fun debug(command: String) =
        OkHttpClient().newCall(Request.Builder().url("$mock/__debug/$command").post("".toRequestBody()).build()).execute().close()

    private suspend fun signedIn(): SeerrClient {
        val base = SeerrClient.probe(mock)
        return SeerrClient(base, SeerrClient.loginWithJellyfin(base, "demo", "demo"))
    }

    @Test fun anmeldenUndBenutzer() = runBlocking {
        val base = SeerrClient.probe(mock)
        assertEquals(mock, base)
        val e = runCatching { SeerrClient.loginWithJellyfin(base, "demo", "falsch") }.exceptionOrNull()
        assertTrue("$e", e is SeerrError && e.status == 401)
        val c = signedIn()
        val me = c.me()
        assertEquals("Demo", me.displayName)
        assertTrue(me.jellyfinUserId.isNotEmpty())
        // Ohne Sitzung kein Zugang
        val anonymous = runCatching { SeerrClient(base, null).me() }.exceptionOrNull()
        assertTrue("$anonymous", anonymous is SeerrError)
    }

    @Test fun sucheUndAbgleich() = runBlocking {
        val c = signedIn()
        val found = c.search("glass")
        assertEquals(setOf("movie-5501", "tv-5501"), found.map { it.key }.toSet())
        val jf = JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "seerr-test").let { c0 ->
            val auth = c0.authenticateByName("demo", "demo"); c0.withSession(auth.accessToken, auth.user.id)
        }
        val lib = jf.search("glass", 60)
        assertEquals(listOf("The Glass Garden: Die Serie"), SearchStatus.requestable(found, lib).map { it.title })
        assertNotNull(jf.itemByTmdb(5501, movie = true))
        assertEquals(null, jf.itemByTmdb(5501, movie = false))
    }

    /** Seite eines Seerr-Titels (P3, Apple 109.4): den Titel in der Mediathek finden, ueber die TMDB-Nummer und ueber Name und Jahr; Informationen. */
    @Test fun abgleichUndInformationen() = runBlocking {
        val jf = JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "seerr-test").let { c0 ->
            val auth = c0.authenticateByName("demo", "demo"); c0.withSession(auth.accessToken, auth.user.id)
        }
        // Starfall Station hat im Testserver die TMDB-Nummer 1399
        val quick = jf.libraryItem(LibraryMatch.quick(1399), movie = false, tmdbId = 1399)
        assertEquals("Starfall Station", quick?.first?.name)
        assertTrue("${quick?.second}", quick?.second is LibraryMatch.Step.Provider)
        // Als Film gesucht: kein Treffer (die Art muss stimmen)
        assertEquals(null, jf.libraryItem(LibraryMatch.quick(1399), movie = true, tmdbId = 1399))
        // Die uebrigen Wege (ohne TMDB-Nummer als Weg) finden ihn ueber den Namen; die Nummer am Eintrag muss der von Seerr nicht widersprechen
        val byTitle = jf.libraryItem(LibraryMatch.remaining(1399, "Starfall Station", null, LibraryMatch.Ids()), movie = false, tmdbId = 1399)
        assertEquals(quick?.first?.id, byTitle?.first?.id)
        assertTrue("${byTitle?.second}", byTitle?.second is LibraryMatch.Step.Title)
        assertEquals(null, jf.libraryItem(LibraryMatch.remaining(999, "Starfall Station", null, LibraryMatch.Ids()), movie = false, tmdbId = 999))

        val d = signedIn().details("tv", 2001)
        val groups = SeerrFacts.informationGroups(d)
        val general = groups.first { it.title == "Allgemein" }.rows.associate { it.label to it.value }
        assertTrue("$general", general["Umfang"].orEmpty().startsWith("3 Staffeln"))
        assertTrue("$general", general.containsKey("Erstausstrahlung"))
        assertEquals(listOf("2025"), SeerrFacts.metaParts(d).take(1))
        assertEquals("Wird fortgesetzt", SeerrFacts.statusLabel("Returning Series"))
        assertEquals("Etwas Neues", SeerrFacts.statusLabel("Etwas Neues"))
        assertEquals(null, SeerrFacts.statusLabel(" "))
    }

    @Test fun staffelnAnfragenUndVerwalten() = runBlocking {
        val c = signedIn()
        val d = c.details("tv", 2001)
        assertTrue(d.seasonList.size >= 2)
        val open = SeerrRequests.openSeasons(d.seasonList).map { it.number }
        assertTrue(open.isNotEmpty())
        c.requestMedia("tv", 2001, listOf(open.first()))
        val after = c.details("tv", 2001)
        assertTrue(SeerrState.isTaken(after.seasonList.first { it.number == open.first() }.status))
        val page = c.requestPage(c.me().id)
        val mine = page.requests.first { it.tmdbId == 2001 }
        assertEquals(listOf(open.first()), mine.seasons)
        c.requestAction(mine.id, "remove")
        assertTrue(c.requestPage(null).requests.none { it.id == mine.id })
    }

    @Test fun problemMeldenMitEigenerNummer() = runBlocking {
        // Melden und die eigenen Meldungen sehen: Recht "Probleme melden" dazu
        debug("permissions?set=${1072 + 4194304}")
        val c = signedIn()
        val id = c.reportIssue("movie", 4242, 1, "", "Gemeldet über Jellycloud")
        assertNotNull(id)
        val (issues, _) = c.issues(open = true)
        val issue = issues.first { it.id == id }
        assertEquals("Gemeldet über Jellycloud", issue.comments.first().message)
        val unknown = runCatching { c.reportIssue("movie", 603, 1, "x", "y") }.exceptionOrNull()
        assertTrue("$unknown", unknown is SeerrError && unknown.message!!.contains("Synchronisiere"))
    }

    /**
     * Ohne gueltige Sitzung antwortet Seerr genauso wie ohne das Recht dazu (403), und eine fremde Anfrage zurueckzuziehen lehnt es mit 401 ab. In der App
     * heisst 401 trotzdem immer "abgelaufen" und 403 immer "nicht erlaubt".
     */
    @Test fun abgelaufenOderNichtErlaubt() = runBlocking {
        debug("permissions?set=32") // nur anfragen
        debug("requests?count=1&open=1&by=3")
        val c = signedIn()
        suspend fun status(work: suspend () -> Unit) = (runCatching { work() }.exceptionOrNull() as? SeerrError)?.status
        assertEquals("fremde Anfrage genehmigen", 403, status { c.requestAction(1, "approve") })
        assertEquals("fremde Anfrage zurueckziehen", 403, status { c.requestAction(1, "withdraw") })
        debug("mode?set=expired")
        assertEquals("Aktion mit abgelaufener Sitzung", 401, status { c.requestAction(1, "approve") })
        assertEquals("Abfrage mit abgelaufener Sitzung", 401, status { c.search("glass") })
        assertEquals("die Pruefung selbst", 401, status { c.me() })
    }

    @Test fun personUndFilmografie() = runBlocking {
        val c = signedIn()
        val p = c.person(9202)
        assertEquals("Mara Ellison", p.name)
        val f = c.filmography(9202)
        assertEquals(listOf(603, 4242, 7003), f.movies.map { it.id })
        assertEquals(listOf(1399, 2001), f.series.map { it.id })
        assertEquals(listOf(PersonRules.Role(key = "director"), PersonRules.Role(key = "writer")), f.crew.first().roles)
    }

    /** "Entdecken" unter Filme und Serien (Apple 116.13): Listen mit Genre, "Im Trend" je Art, Genres; ohne Gesperrte, ohne andere Art. */
    @Test fun entdeckenListenUndGenres() = runBlocking {
        val c = signedIn()
        val (popular, more) = c.discover("/discover/movies")
        assertTrue(popular.isNotEmpty() && popular.all { it.isMovie } && popular.none { it.status == SeerrState.Media.BLOCKLISTED })
        assertTrue(popular.any { it.id == 4242 && it.status == SeerrState.Media.AVAILABLE })
        assertEquals(false, more)
        // Genre 28 (Action): im Testserver die geraden Nummern
        val (action, _) = c.discover("/discover/movies", genre = 28)
        assertTrue("$action", action.isNotEmpty() && action.all { it.id % 2 == 0 })
        // Die kommenden kennen kein Genre: dasselbe Ergebnis mit und ohne
        assertEquals(c.discover("/discover/movies/upcoming").first.map { it.id }, c.discover("/discover/movies/upcoming", genre = 28).first.map { it.id })
        val (trendMovies, _) = c.discover("/discover/trending", mediaType = "movie")
        assertTrue("$trendMovies", trendMovies.any { it.title == "Top Film 1" } && trendMovies.all { it.isMovie } && trendMovies.none { it.id == 7004 })
        val (trendShows, _) = c.discover("/discover/trending", mediaType = "tv")
        assertTrue("$trendShows", trendShows.isNotEmpty() && trendShows.all { it.mediaType == "tv" })
        val noKind = runCatching { c.discover("/discover/trending") }.exceptionOrNull()
        assertTrue("$noKind", noKind is SeerrError)
        assertEquals(listOf(SeerrGenre(28, "Action"), SeerrGenre(18, "Drama")), c.genres("movie"))
        assertTrue(runCatching { c.genres("person") }.exceptionOrNull() is SeerrError)
    }
}

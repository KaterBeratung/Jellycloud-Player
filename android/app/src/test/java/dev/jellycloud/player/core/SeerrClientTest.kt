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
        OkHttpClient().newCall(Request.Builder().url("$mock/__debug/reset?seerr=1").post("".toRequestBody()).build()).execute().close()
    }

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
        OkHttpClient().newCall(Request.Builder().url("$mock/__debug/permissions?set=${1072 + 4194304}").post("".toRequestBody()).build()).execute().close()
        val c = signedIn()
        val id = c.reportIssue("movie", 4242, 1, "", "Gemeldet über Jellycloud")
        assertNotNull(id)
        val (issues, _) = c.issues(open = true)
        val issue = issues.first { it.id == id }
        assertEquals("Gemeldet über Jellycloud", issue.comments.first().message)
        val unknown = runCatching { c.reportIssue("movie", 603, 1, "x", "y") }.exceptionOrNull()
        assertTrue("$unknown", unknown is SeerrError && unknown.message!!.contains("Synchronisiere"))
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
}

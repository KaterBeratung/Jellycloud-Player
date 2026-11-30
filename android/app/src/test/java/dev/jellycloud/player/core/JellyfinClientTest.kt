package dev.jellycloud.player.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Der Jellyfin-Client: gegen den Testserver der Windows-App (tools/mock-server.js, demo/demo; ohne ihn uebersprungen) und gegen einen Server im Test
 * (MockWebServer) fuer Fehler, Weiterleitungen, Fristen und Rueckfaelle.
 */
class JellyfinClientTest {
    private val mock = System.getProperty("jc.mock").orEmpty()
    private val web = MockWebServer()

    @After fun stop() = web.shutdown()

    private fun signedIn(): JellyfinClient = runBlocking {
        val probe = JellyfinClient.probe(mock)
        val c = JellyfinClient(probe.url, deviceId = "test-device", clientVersion = "0.2.0", deviceName = "Pixel Testgerät")
        val auth = c.authenticateByName("demo", "demo")
        c.withSession(auth.accessToken, auth.user.id)
    }

    @Test fun gegenDenTestserver() = runBlocking {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        val probe = JellyfinClient.probe(mock)
        assertEquals("Mock Jellyfin", probe.name)
        val c = signedIn()
        assertTrue(c.authHeader.contains("Device=\"Pixel Testger?t\""))
        val views = c.getViews()
        assertTrue(views.size >= 2)
        val movies = c.getItems(mapOf("parentId" to views.first { it.collectionType == "movies" }.id, "recursive" to "true", "includeItemTypes" to "Movie", "limit" to "10")).items
        assertTrue(movies.isNotEmpty())
        val latest = c.getLatest(views.first().id, 10)
        assertTrue(latest.isNotEmpty())
        c.getResume()
        c.getNextUp()
        val movie = c.getItem(movies.first().id)
        assertNotNull(movie.mediaSources)
        val shows = c.getItems(mapOf("recursive" to "true", "includeItemTypes" to "Series", "limit" to "5")).items
        val seasons = c.getSeasons(shows.first().id)
        assertTrue(seasons.isNotEmpty())
        assertTrue(c.getEpisodes(shows.first().id, seasons.first().id).isNotEmpty())
        assertTrue(c.search(movies.first().name!!.take(4)).isNotEmpty())
        c.setFavorite(movie.id, true)
        assertEquals(true, c.getItem(movie.id).userData?.isFavorite)
        c.setFavorite(movie.id, false)
        c.setPlayed(movie.id, true)
        assertEquals(true, c.getItem(movie.id).userData?.played)
        c.setPlayed(movie.id, false)
        // Adresse 127.0.0.1: dem Namen nach Heimnetz, ohne weitere Proben und ohne Grenze
        val limits = c.getStreamingLimits(viaLocalInterface = true)
        assertTrue(limits.home)
        assertEquals(0L, limits.limitBps)
        // Ueber Mobilfunk ist auch eine private Adresse nie Heimnetz (nur per VPN erreichbar)
        assertFalse(c.getStreamingLimits(viaLocalInterface = false).home)
    }

    @Test fun quickConnectGegenDenTestserver() = runBlocking {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        val anon = JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "qc-device")
        assertTrue(anon.quickConnectEnabled())
        val state = anon.quickConnectInitiate()
        assertTrue(state.code.isNotEmpty() && state.secret.isNotEmpty())
        assertFalse(anon.quickConnectCheck(state.secret).authenticated == true)
        // Ein angemeldetes Geraet bestaetigt den Code
        assertTrue(signedIn().quickConnectAuthorize(state.code))
        assertTrue(anon.quickConnectCheck(state.secret).authenticated == true)
        val auth = anon.authenticateWithQuickConnect(state.secret)
        assertTrue(auth.accessToken.isNotEmpty())
    }

    @Test fun falschesPasswort() = runBlocking {
        assumeTrue("Testserver fehlt", mock.isNotEmpty())
        val c = JellyfinClient(JellyfinClient.probe(mock).url, deviceId = "d")
        val e = runCatching { c.authenticateByName("demo", "falsch") }.exceptionOrNull() as JellyfinError
        assertTrue(e.isUnauthorized)
        assertEquals("Nicht angemeldet", e.message)
    }

    @Test fun weiterleitungWirdNichtGefolgt() = runBlocking {
        web.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "https://fremd.example/Users/AuthenticateByName"))
        web.start()
        val c = JellyfinClient(web.url("/").toString(), deviceId = "d")
        val e = runCatching { c.authenticateByName("demo", "geheim") }.exceptionOrNull() as JellyfinError
        assertEquals(302, e.status)
        assertEquals(1, web.requestCount)
    }

    @Test fun rueckfallAufAeltereEndpunkte() = runBlocking {
        web.enqueue(MockResponse().setResponseCode(404))
        web.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Items":[{"Id":"abcdef0123456789","Name":"Filme","CollectionType":"movies"}]}"""))
        web.start()
        val c = JellyfinClient(web.url("/jf").toString(), token = "t", userId = "0123456789abcdef", deviceId = "d")
        val views = c.getViews()
        assertEquals("Filme", views.single().name)
        assertEquals("/jf/UserViews?userId=0123456789abcdef", web.takeRequest().path)
        val second = web.takeRequest()
        assertEquals("/jf/Users/0123456789abcdef/Views?userId=0123456789abcdef", second.path)
        assertTrue(second.getHeader("Authorization")!!.contains("Token=\"t\""))
    }

    @Test fun fristUndNetz() = runBlocking {
        web.enqueue(MockResponse().setHeadersDelay(3, TimeUnit.SECONDS).setBody("{}"))
        web.start()
        val c = JellyfinClient(web.url("/").toString(), deviceId = "d")
        val e = runCatching { c.request("GET", "/System/Endpoint", timeoutMs = 200) }.exceptionOrNull() as JellyfinError
        assertEquals(JellyfinError.Code.TIMEOUT, e.code)
        assertNull("ohne Antwort: keine Einstufung", c.getEndpoint())
        val offline = JellyfinClient("http://127.0.0.1:9", deviceId = "d")
        val o = runCatching { offline.getMe() }.exceptionOrNull() as JellyfinError
        assertEquals(JellyfinError.Code.OFFLINE, o.code)
    }

    @Test fun einstufungDesServers() = runBlocking {
        web.start()
        val c = JellyfinClient(web.url("/").toString(), token = "t", deviceId = "d")
        fun answer(body: String) = web.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
        answer("""{"IsLocal":true,"IsInNetwork":false}""")
        assertEquals(JellyfinClient.Endpoint(false), c.getEndpoint())
        answer("""{"IsInNetwork":true}""")
        assertEquals(JellyfinClient.Endpoint(true), c.getEndpoint())
        answer("{}")
        assertEquals(JellyfinClient.Endpoint(null), c.getEndpoint())
        web.enqueue(MockResponse().setResponseCode(404))
        assertNull(c.getEndpoint())
    }

    @Test fun heimadresseOhneToken() = runBlocking {
        val home = MockWebServer()
        home.start()
        try {
            web.start()
            val c = JellyfinClient(web.url("/").toString().trimEnd('/'), token = "geheim", deviceId = "d")
            web.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Id":"srv","LocalAddress":"${home.url("/").toString().trimEnd('/')}"}"""))
            home.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Id":"srv"}"""))
            assertTrue(c.homeAddressAnswers())
            assertNull("ohne Token an die Heimadresse", home.takeRequest().getHeader("Authorization"))
            web.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Id":"srv","LocalAddress":"${home.url("/").toString().trimEnd('/')}"}"""))
            home.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Id":"fremd"}"""))
            assertFalse("ein anderer Server", c.homeAddressAnswers())
            web.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Id":"srv","LocalAddress":"${web.url("/")}"}"""))
            assertFalse("dieselbe Adresse hilft nicht weiter", c.homeAddressAnswers())
        } finally {
            home.shutdown()
        }
    }

    @Test fun kopfNurAscii() {
        assertEquals("Pixel ?'x'", JellyfinClient.asciiOnly("Pixel é\"x\""))
        assertEquals(null, JellyfinClient("http://a.test", token = "t", deviceId = "d").authorization("http://b.test/Items/1/Images/Primary"))
        assertNotNull(JellyfinClient("http://a.test", token = "t", deviceId = "d").authorization("http://a.test/Items/1/Images/Primary"))
        try { JellyfinClient.checkId("../System"); error("kein Fehler") } catch (e: JellyfinError) { assertEquals(400, e.status) }
    }
}

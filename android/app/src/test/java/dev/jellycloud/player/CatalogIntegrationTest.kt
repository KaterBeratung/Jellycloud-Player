package dev.jellycloud.player

import okhttp3.mockwebserver.*
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

class CatalogIntegrationTest {
    private lateinit var server: MockWebServer
    private lateinit var base: String
    private val calls = CopyOnWriteArrayList<String>()
    private val film = """{"Id":"film1","Type":"Movie","Name":"Polarlicht","ImageTags":{"Primary":"art"},"RunTimeTicks":600000000,"UserData":{"PlaybackPositionTicks":120000000}}"""
    private val envelope get() = """{"Items":[$film]}"""

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
          override fun dispatch(e: RecordedRequest): MockResponse {
            val uri = e.requestUrl!!
            val path = uri.encodedPath.removePrefix("/jellyfin/")
            val query = URLDecoder.decode(uri.encodedQuery.orEmpty(), "UTF-8")
            calls += "$path?$query"
            val auth = e.getHeader("Authorization").orEmpty()
            return when {
                !uri.encodedPath.startsWith("/jellyfin/") -> reply(404)
                path == "Users/AuthenticateByName" && e.method == "POST" -> {
                    val body = JSONObject(e.body.readUtf8())
                    when (body.getString("Pw")) {
                        "demo" -> reply(200, """{"AccessToken":"exampleToken","User":{"Id":"user1","Name":"Demo"}}""")
                        "redirect" -> reply(307).setHeader("Location", "/jellyfin/unexpected")
                        else -> reply(401)
                    }
                }
                !auth.contains("Token=\"exampleToken\"") -> reply(401)
                path == "UserItems/Resume" -> reply(404)
                path == "Users/user1/Items/Resume" -> reply(200, envelope)
                path == "Items/Latest" -> reply(200, "[$film]")
                path == "Items" && query.contains("ids=missing") -> reply(200, """{"Items":[]}""")
                path == "Items" || path == "Shows/show1/Seasons" -> reply(200, envelope)
                path == "Items/film1/Images/Primary" -> reply(200, "poster")
                path == "Sessions/Logout" && e.method == "POST" -> reply(204)
                else -> reply(404)
            }
          }
        }
        server.start()
        base = server.url("/jellyfin").toString()
    }

    @After fun stop() = server.shutdown()

    @Test fun existingServerWithPathPrefixAndResumeFallback() {
        val session = Catalog.login("$base/web/index.html", "Demo", "demo", "device")
        assertEquals(base, session.base)
        assertFalse(session.toString().contains("exampleToken"))
        val title = Catalog.resume(session).single()
        assertEquals(12000L, title.positionMs)
        assertEquals(60000L, title.durationMs)
        assertEquals("Polarlicht", Catalog.latest(session).single().name)
        assertEquals(title, Catalog.detail(session, "film1"))
        assertEquals("poster", Catalog.image(session, title, 320)!!.decodeToString())
        Catalog.logout(session)
        assertTrue(calls.any { it.startsWith("Sessions/Logout?") })
    }

    @Test fun browseFiltersAndPaginationTravelOnWire() {
        val session = Catalog.login(base, "Demo", "demo", "device")
        Catalog.browse(session, "Movie", 24, 24)
        assertTrue(calls.last().contains("startIndex=24") && calls.last().contains("includeItemTypes=Movie"))
        Catalog.search(session, "Sommer & Winter")
        assertTrue(calls.last().contains("searchTerm=Sommer & Winter"))
        Catalog.children(session, "show1", "Series")
        assertTrue(calls.last().startsWith("Shows/show1/Seasons?"))
        Catalog.children(session, "season1", "Season")
        assertTrue(calls.last().contains("parentId=season1"))
        Catalog.favorites(session)
        assertTrue(calls.last().contains("IsFavorite"))
        assertEquals(404, assertThrows(CatalogError::class.java) { Catalog.detail(session, "missing") }.status)
    }

    @Test fun loginErrorsAndRedirectsDontForwardCredentials() {
        assertEquals(401, assertThrows(CatalogError::class.java) { Catalog.login(base, "Demo", "wrong", "device") }.status)
        assertEquals(307, assertThrows(CatalogError::class.java) { Catalog.login(base, "Demo", "redirect", "device") }.status)
        assertEquals(2, calls.size)
    }

    private fun reply(status: Int, text: String = "") = MockResponse().setResponseCode(status).setBody(text)
}

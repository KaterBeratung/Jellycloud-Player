package dev.jellycloud.player.core

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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

    /**
     * Seite einer Person: eine Serie mit Hunderten Folgen (alle neuer) verdraengt weder ihre Filme noch ihre Serien. Der Server im Test sortiert und
     * begrenzt wie Jellyfin. Bis 1.2.128 war es eine Abfrage mit hoechstens 300 Titeln: es kamen nur Folgen, der Film fehlte.
     */
    @Test fun folgenVerdraengenKeinenFilmDerPerson() = runBlocking {
        val library = (1..400).map { """{"Id":"e$it","Name":"Folge $it","Type":"Episode","SeriesId":"s1"}""" to "Episode" } +
            ("""{"Id":"m1","Name":"Der Film","Type":"Movie"}""" to "Movie") + ("""{"Id":"s1","Name":"Die Serie","Type":"Series"}""" to "Series")
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val types = url.queryParameter("includeItemTypes").orEmpty().split(',')
                val found = library.filter { it.second in types }.take(url.queryParameter("limit")?.toInt() ?: Int.MAX_VALUE)
                return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Items":[${found.joinToString(",") { it.first }}]}""")
            }
        }
        web.start()
        val c = JellyfinClient(web.url("/").toString(), token = "t", userId = "0123456789abcdef0123456789abcdef", deviceId = "d")
        val items = c.getPersonItems("a".repeat(32))
        assertEquals("Film und Serie", setOf("m1", "s1"), items.filter { it.type != "Episode" }.map { it.id }.toSet())
        assertEquals("die Folgen bleiben begrenzt", 300, items.count { it.isEpisode })
    }

    /** Viele Kennungen in Bloecken (eine Adresse ueber 8 KB lehnt der Server ab): alle Eintraege kommen, in ihrer Folge. Bis 1.2.128 waren es hoechstens 50. */
    @Test fun eintraegeZuVielenKennungen() = runBlocking {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val ids = request.requestUrl!!.queryParameter("ids")!!.split(',').sorted()
                return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Items":[${ids.joinToString(",") { """{"Id":"$it"}""" }}]}""")
            }
        }
        web.start()
        val c = JellyfinClient(web.url("/").toString(), token = "t", userId = "0123456789abcdef0123456789abcdef", deviceId = "d")
        val ids = (130 downTo 1).map { "%032x".format(it) }
        assertEquals(ids, c.itemsInOrder(ids).map { it.id })
        assertTrue(c.itemsInOrder(emptyList()).isEmpty())
        assertEquals(3, web.requestCount)
    }

    /** Die Kollektionen eines Titels und ihre Titel: hoechstens so viele wie gefragt, in der Folge der Seite einer Kollektion; ein aelterer Server antwortet 404. */
    @Test fun kollektionenEinesTitels() = runBlocking {
        val movie = "a".repeat(32)
        val set = "b".repeat(32)
        var known = true
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = if (!known) MockResponse().setResponseCode(404) else
                MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Items":[{"Id":"c1"},{"Id":"c2"},{"Id":"c3"}]}""")
        }
        web.start()
        val c = JellyfinClient(web.url("/").toString(), token = "t", userId = "0123456789abcdef0123456789abcdef", deviceId = "d")
        assertEquals(listOf("c1", "c2", "c3"), c.getCollections(movie, 3).map { it.id })
        val sets = web.takeRequest().requestUrl!!
        assertEquals("/Items/$movie/Collections", sets.encodedPath)
        assertEquals("0123456789abcdef0123456789abcdef", sets.queryParameter("userId"))
        assertEquals("3", sets.queryParameter("limit"))
        c.getCollectionItems(set, 21)
        c.getCollectionItems(set)
        val (row, page) = List(2) { web.takeRequest().requestUrl!! }
        for (url in listOf(row, page)) {
            assertEquals(set, url.queryParameter("parentId"))
            assertEquals("ProductionYear,PremiereDate,SortName", url.queryParameter("sortBy"))
            assertEquals("Ascending", url.queryParameter("sortOrder"))
        }
        assertEquals("21", row.queryParameter("limit"))
        assertNull("die Seite der Kollektion zeigt alle", page.queryParameter("limit"))
        known = false
        assertEquals(404, (runCatching { c.getCollections(movie, 3) }.exceptionOrNull() as JellyfinError).status)
    }

    /**
     * Ab Jellyfin 12 ist jede Fassung ein eigener Eintrag: `?ids=` kennt die Kennung einer Nebenfassung nicht, und steht vorn eine andere Fassung als der
     * gefragte Eintrag (sie lief zuletzt), stehen ihre Stelle und ihre Spuren nur an ihrem eigenen.
     */
    @Test fun eintragDerFassungDieLief() = runBlocking {
        val main = "a".repeat(32)
        val second = "b".repeat(32)
        var original = ""","IsOriginal":false"""
        var missing = false
        val asked = mutableListOf<String>()
        fun source(id: String, audio: Int, subtitle: Int) = """{"Id":"$id","DefaultAudioStreamIndex":$audio,"DefaultSubtitleStreamIndex":$subtitle,
            "MediaStreams":[{"Index":0,"Type":"Video"$original},{"Index":1,"Type":"Audio"$original},{"Index":2,"Type":"Audio"$original}]}"""
        fun item(id: String, seconds: Int, sources: String) = """{"Id":"$id","Type":"Movie","UserData":{"PlaybackPositionTicks":${seconds}0000000,
            "PlayedPercentage":$seconds,"IsFavorite":${id == main}},"MediaSources":[$sources]}"""
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                asked += url.encodedPath
                val json = when {
                    url.queryParameter("ids") == main -> """{"Items":[${item(main, 0, source(second, 1, 9) + "," + source(main, 1, 7))}]}"""
                    url.queryParameter("ids") != null -> """{"Items":[]}"""
                    url.encodedPath == "/Users/${"c".repeat(32)}/Items/$second" && !missing -> item(second, 40, source(second, 2, -1) + "," + source(main, 1, 7))
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setHeader("Content-Type", "application/json").setBody(json)
            }
        }
        web.start()
        val c = JellyfinClient(web.url("/").toString(), token = "t", userId = "c".repeat(32), deviceId = "d")
        fun BaseItem.known() = listOf(id, resumeSeconds, userData?.playedPercentage) + mediaSources!!.map { "${it.id!!.first()} ${it.defaultAudioStreamIndex}/${it.defaultSubtitleStreamIndex}" }

        assertEquals("die Nebenfassung selbst", listOf(second, 40.0, 40.0, "b 2/-1", "a 1/7"), c.getItem(second).known())
        assertEquals("der Titel mit dem Stand der Fassung, die lief", listOf(main, 40.0, 40.0, "b 2/-1", "a 1/7"), c.getItem(main).known())
        assertEquals("sonst bleibt er, wie er ist", true, c.getItem(main).userData?.isFavorite)
        assertEquals(JellyfinClient.HandoffItem(400_000_000, true), c.handoffItem(main))
        assertEquals(JellyfinClient.HandoffItem(400_000_000, true), c.handoffItem(second))

        // Kommt die zweite Antwort nicht, bleibt es bei der ersten; ein Eintrag, den es nicht gibt, ist weiter keiner
        missing = true
        assertEquals(listOf(main, null, 0.0, "b 1/9", "a 1/7"), c.getItem(main).known())
        val gone = runCatching { c.getItem(second) }.exceptionOrNull() as JellyfinError
        assertEquals(404 to "Eintrag nicht gefunden", gone.status to gone.message)

        // Aeltere Server: jede Fassung hat denselben Stand, keine zweite Anfrage
        original = ""
        asked.clear()
        c.getItem(main)
        assertEquals(listOf("/Items"), asked)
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

    /**
     * Anmeldeseite eines WLANs (Apple 121.1): statt der Schnittstelle antwortet eine Webseite. Das ist keine Antwort des Servers, sondern fehlende
     * Verbindung; eine Aenderung gilt nicht still als gelungen. Gegenprobe: die Pruefung auf "text/html" in `request` streichen: `json` gibt null
     * zurueck, die Erwartung scheitert.
     */
    @Test fun anmeldeseiteDesNetzes() = runBlocking {
        web.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody("<html><body>Bitte anmelden</body></html>"))
        web.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html></html>"))
        web.start()
        val c = JellyfinClient(web.url("/").toString(), token = "t", userId = "0123456789abcdef", deviceId = "d")
        val e = runCatching { c.json("POST", "/Users/0123456789abcdef/FavoriteItems/abc") }.exceptionOrNull() as JellyfinError
        assertEquals(JellyfinError.Code.NOT_JELLYFIN, e.code)
        assertTrue(e.isNetworkProblem)
        assertTrue(ConnectionTrouble.isConnectionError(e))
        val me = runCatching { c.getMe() }.exceptionOrNull() as JellyfinError
        assertEquals(JellyfinError.Code.NOT_JELLYFIN, me.code)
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

    /** "Romeo + Juliet", "LGBTQ+": ein "+" kommt als "+" an, nicht als Leerzeichen (Apple Build 149). */
    @Test fun pluszeichenInSucheUndGenre() = runBlocking {
        repeat(2) { web.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Items":[]}""")) }
        web.start()
        val c = JellyfinClient(web.url("/").toString(), token = "t", userId = "0123456789abcdef", deviceId = "d")
        c.search("Romeo + Juliet")
        c.getItems(mapOf("genres" to "LGBTQ+"))
        assertEquals("Romeo + Juliet", web.takeRequest().requestUrl!!.queryParameter("searchTerm"))
        assertEquals("LGBTQ+", web.takeRequest().requestUrl!!.queryParameter("genres"))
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

    /**
     * Erreicht eine Anfrage den Server nicht, meldet es die Verbindung, auch wenn die Seite den Fehler verschweigt. Was er selbst antwortet, ist kein Ausfall.
     * Die eigene Pruefung der Verbindung meldet nichts, sonst loeste jede die naechste aus, und sie wartet laenger auf ihre Antwort.
     */
    @Test fun ausfallWirdGemeldet() = runBlocking {
        web.start()
        var reports = 0
        val c = JellyfinClient(web.url("/").toString(), token = "t", userId = "0123456789abcdef", deviceId = "d", onTrouble = { reports++ })
        suspend fun ask(answer: MockResponse, by: JellyfinClient = c): Pair<Int, Boolean> {
            reports = 0
            web.enqueue(answer)
            val answered = runCatching { by.request("GET", "/x", timeoutMs = 300) }.isSuccess
            return reports to answered
        }
        fun slow() = MockResponse().setHeadersDelay(1, TimeUnit.SECONDS).setHeader("Content-Type", "application/json").setBody("{}")
        val page = MockResponse().setHeader("Content-Type", "text/html").setBody("<html></html>")
        for (code in listOf(401, 404, 500)) assertEquals("$code", 0 to false, ask(MockResponse().setResponseCode(code)))
        for (code in listOf(502, 503, 522)) assertEquals("$code", 1 to false, ask(MockResponse().setResponseCode(code)))
        assertEquals("Webseite", 1 to false, ask(page))
        assertEquals("Umleitung", 1 to false, ask(MockResponse().setResponseCode(302).addHeader("Location", "/anderswo")))
        assertEquals("die Pruefung", 0 to false, ask(MockResponse().setResponseCode(502), c.checking))
        assertEquals("die Pruefung wartet laenger", 0 to true, ask(slow(), c.checking))
        assertEquals("die Frist", 1 to false, ask(slow()))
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

    // ---------- Uebertragen auf einen Chromecast ----------

    @Test fun wannSichEinGeraetZuletztMeldete() = runBlocking {
        web.start()
        val c = JellyfinClient(web.url("/").toString(), token = "t", userId = "0123456789abcdef", deviceId = "d")
        fun answer(body: String) = web.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
        answer("""[{"LastActivityDate":"2026-12-27T10:00:00Z"},{"LastActivityDate":"2026-12-27T10:00:05Z"},{}]""")
        assertEquals("2026-12-27T10:00:05Z", c.lastSeen("S3VlY2hl"))
        assertEquals("S3VlY2hl", web.takeRequest().requestUrl!!.queryParameter("deviceId"))
        answer("[]")
        assertNull(c.lastSeen("S3VlY2hl"))
    }

    /** Das Ende im Namen des Chromecast: der Server kennt die Wiedergabe unter dessen Angaben, das Token ist das eigene. */
    @Test fun endeImNamenDesChromecast() = runBlocking {
        repeat(2) { web.enqueue(MockResponse().setResponseCode(204)) }
        web.start()
        val c = JellyfinClient(web.url("/").toString(), token = "t", userId = "0123456789abcdef", deviceId = "handy")
        c.reportStopped("""{"ItemId":"film","PositionTicks":13}""", CastRules.identity("Küche"))
        val theirs = web.takeRequest()
        assertEquals("/Sessions/Playing/Stopped", theirs.path)
        assertEquals("""{"ItemId":"film","PositionTicks":13}""", theirs.body.readUtf8())
        val who = theirs.getHeader("Authorization")!!
        for (part in listOf("Client=\"Chromecast\"", "Device=\"Kueche\"", "DeviceId=\"S3VlY2hl\"", "Token=\"t\"")) assertTrue("$part in $who", part in who)
        c.reportStopped("{}")
        assertEquals("sonst im eigenen", c.authHeader, web.takeRequest().getHeader("Authorization"))
    }

    @Test fun welcherServerAntwortet() = runBlocking {
        web.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Id":"srv"}"""))
        web.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "https://fremd.example/"))
        web.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html></html>"))
        web.start()
        val url = web.url("/jf").toString()
        assertEquals(CastRules.Found("srv"), JellyfinClient.serverAt(url))
        val asked = web.takeRequest()
        assertEquals(listOf("/jf/System/Info/Public", null), listOf(asked.path, asked.getHeader("Authorization")))
        assertNull("eine Umleitung", JellyfinClient.serverAt(url))
        assertNull("eine Webseite", JellyfinClient.serverAt(url))
        assertNull("niemand", JellyfinClient.serverAt("http://127.0.0.1:9"))
        assertNull("keine Adresse", JellyfinClient.serverAt("unsinn"))
    }

    // ---------- Apple 115.9: Gruende der Adresspruefung, Protokoll ----------

    @Test fun gruendeDerAdresspruefung() {
        val net = JellyfinError.Code.OFFLINE
        fun offline(cause: Throwable) = JellyfinError("Server nicht erreichbar", code = net, cause = cause)
        val refused = JellyfinClient.probeReason(offline(java.net.ConnectException("failed to connect: ECONNREFUSED (Connection refused)")))
        assertEquals(0, refused.rank)
        assertEquals("ECONNREFUSED", refused.code)
        assertEquals("Verbindung abgelehnt", refused.de)
        // Die JVM der Tests nennt keine Fehlernummer: dann die Art des Fehlers
        assertEquals("ConnectException", JellyfinClient.probeReason(offline(java.net.ConnectException("Connection refused"))).code)
        val timeout = JellyfinClient.probeReason(JellyfinError("Zeitüberschreitung", code = JellyfinError.Code.TIMEOUT))
        assertEquals(2, timeout.rank)
        assertTrue(timeout.timedOut)
        assertEquals("Name des Servers unbekannt", JellyfinClient.probeReason(offline(java.net.UnknownHostException("jf.invalid"))).de)
        assertEquals(2, JellyfinClient.probeReason(offline(java.net.UnknownHostException("jf.invalid"))).rank)
        val tls = JellyfinClient.probeReason(offline(javax.net.ssl.SSLHandshakeException("Unrecognized SSL message")))
        assertEquals(1, tls.rank)
        assertEquals("Sichere Verbindung gescheitert", tls.de)
        assertEquals("Netz nicht erreichbar", JellyfinClient.probeReason(offline(java.net.SocketException("connect failed: ENETUNREACH (Network is unreachable)"))).de)
        assertEquals("Netz nicht erreichbar", JellyfinClient.probeReason(offline(java.net.NoRouteToHostException("No route"))).de)
        // Er antwortet, ist aber kein Jellyfin: sagt am meisten
        val other = JellyfinClient.probeReason(JellyfinError("Serverfehler", status = 500))
        assertEquals(3, other.rank)
        assertEquals("500", other.code)
    }

    @Test fun adresseImProtokollOhneZugangsdaten() {
        assertEquals("https://jf.example.org/jellyfin", JellyfinClient.traced("https://nutzer:geheim@jf.example.org:443/jellyfin?api_key=x#a"))
        assertEquals("http://192.0.2.10:8096", JellyfinClient.traced("http://192.0.2.10:8096/"))
        assertEquals("http://[::1]:8096", JellyfinClient.traced("http://[::1]:8096"))
        assertEquals("?", JellyfinClient.traced("kein url"))
    }

    @Test fun pruefungNenntDenGrundMitDerMeistenAussage() = runBlocking {
        // Port ohne Server: beide Versuche (https, http) abgelehnt; jeder steht im Protokoll
        val closed = java.net.ServerSocket(0).use { it.localPort }
        val lines = mutableListOf<String>()
        val e = runCatching { JellyfinClient.probe("127.0.0.1:$closed", log = { lines += it }) }.exceptionOrNull() as JellyfinError
        assertEquals("Server nicht erreichbar: Verbindung abgelehnt", e.message)
        assertEquals(JellyfinError.Code.OFFLINE, e.code)
        assertTrue(lines.toString(), lines.size >= 2 && lines.all { it.startsWith("Adressprüfung: ") && it.contains("127.0.0.1:$closed – Verbindung abgelehnt") })
        assertTrue(lines.toString(), lines.any { it.startsWith("Adressprüfung: https://") } && lines.any { it.startsWith("Adressprüfung: http://") })

        // https bekommt vom Server, der nur http spricht, keine Antwort (Frist, Rang 2), http antwortet ohne Jellyfin (Rang 3): die Meldung nennt den
        // zweiten, gleich in welcher Reihenfolge sie kamen (bis 1.2.61 galt der letzte Fehler)
        web.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = MockResponse().setResponseCode(500)
        }
        web.start()
        lines.clear()
        val bad = runCatching { JellyfinClient.probe("127.0.0.1:${web.port}", log = { lines += it }) }.exceptionOrNull() as JellyfinError
        assertTrue(bad.message, bad.message!!.startsWith("Unter dieser Adresse antwortet kein Jellyfin-Server ("))
        assertTrue(lines.toString(), lines.any { it.startsWith("Adressprüfung: https://127.0.0.1:${web.port} – ") } && lines.any { it.contains("(Code 500)") })
        assertFalse(lines.toString(), lines.any { it.contains("geheim") })
    }

    /**
     * Leitet die Adresse schon die Frage nach dem Server um (http auf https, umgezogen, auch unter einen Pfad), gilt die, zu der sie fuehrt. Bis 1.2.128 half
     * nur eine Umleitung der Startseite auf /web. Ohne Anmeldung gefragt: der andere sieht kein Token.
     */
    @Test fun pruefungFolgtDerUmleitung() = runBlocking {
        MockWebServer().use { moved ->
            moved.start()
            web.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) =
                    if (request.path == "/") MockResponse().setResponseCode(401)
                    else MockResponse().setResponseCode(308).addHeader("Location", moved.url("/jf${request.path}"))
            }
            web.start()
            repeat(2) { moved.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"Id":"srv","ServerName":"Heim"}""")) }
            val found = JellyfinClient.probe(web.url("/").toString())
            assertEquals(listOf(moved.url("/jf").toString(), "srv"), listOf(found.url, found.id))
            assertTrue(List(moved.requestCount) { moved.takeRequest() }.none { it.headers.toMultimap().toString().contains("Token") })
        }
    }

    /** Was Kennwort, Token oder die Sitzung von Seerr traegt, folgt keiner Umleitung, auch nicht von https auf http: am Ziel kommt nichts an. */
    @Test fun angemeldetesFolgtKeinerUmleitung() = runBlocking {
        MockWebServer().use { target ->
            target.start()
            web.start()
            val base = web.url("/").toString().trimEnd('/')
            val jellyfin = JellyfinClient(base, token = "geheim", userId = "u", deviceId = "d")
            val asks: List<suspend () -> Any?> = listOf(
                { jellyfin.authenticateByName("demo", "kennwort") }, { jellyfin.getViews() },
                { SeerrClient.loginWithJellyfin(base, "demo", "kennwort") }, { SeerrClient(base, "sitzung").me() },
            )
            for (code in listOf(301, 302, 303, 307, 308)) for ((i, ask) in asks.withIndex()) {
                web.enqueue(MockResponse().setResponseCode(code).addHeader("Location", target.url("/x")))
                val status = when (val e = runCatching { ask() }.exceptionOrNull()) { is JellyfinError -> e.status; is SeerrError -> e.status; else -> e }
                assertEquals("Anfrage $i", code, status)
            }
            assertEquals(asks.size * 5, web.requestCount)
            assertEquals(0, target.requestCount)
        }
    }

    @Test fun kopfNurAscii() {
        assertEquals("Pixel ?'x'", JellyfinClient.asciiOnly("Pixel é\"x\""))

        try { JellyfinClient.checkId("../System"); error("kein Fehler") } catch (e: JellyfinError) { assertEquals(400, e.status) }
    }
}

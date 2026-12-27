package dev.jellycloud.player.core

import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Faelle aus test/seerr.test.js, test/seerr-requests.test.js und test/person.test.js (Seerr-Teil) der Windows-App. */
class SeerrRulesTest {
    private fun obj(json: String) = JellyJson.parseToJsonElement(json).jsonObject

    // ---------- Adressen ----------

    @Test fun adressen() {
        assertEquals("https://seerr.example", SeerrClient.normalizeUrl("https://seerr.example/api/v1/"))
        assertEquals("http://h:5055/seerr", SeerrClient.normalizeUrl("http://h:5055/seerr/api"))
        assertEquals(listOf("https://seerr.local", "http://seerr.local", "http://seerr.local:5055"), SeerrClient.candidateUrls("seerr.local"))
        assertEquals(listOf("https://h:8080", "http://h:8080"), SeerrClient.candidateUrls("h:8080"))
        assertEquals(listOf("http://h"), SeerrClient.candidateUrls("http://h"))
        assertEquals("IPv6 behaelt seine Klammern", "http://[fd00::5]:5055/seerr", SeerrClient.normalizeUrl("HTTP://[FD00::5]:5055/seerr/"))
        assertEquals(listOf("https://[fd00::5]", "http://[fd00::5]", "http://[fd00::5]:5055"), SeerrClient.candidateUrls("[fd00::5]"))
        assertThrows(SeerrError::class.java) { SeerrClient.candidateUrls(" ") }
    }

    @Test fun bilderNurBekannteGroessenUndHarmloseNamen() {
        assertEquals("https://image.tmdb.org/t/p/w342/abcdefgh.jpg", SeerrClient.imageUrl("w342", "/abcdefgh.jpg"))
        assertNull(SeerrClient.imageUrl("original", "/abcdefgh.jpg"))
        assertNull(SeerrClient.imageUrl("w342", "/../../etc/passwd"))
        assertNull(SeerrClient.imageUrl("w342", "https://boese.example/x.jpg"))
        assertNull(SeerrClient.imageUrl("w342", null))
    }

    // ---------- Lesen ----------

    @Test fun suchergebnisse() {
        val m = SeerrClient.parseResult(obj("""{"id":603,"mediaType":"movie","title":"Mock","releaseDate":"2021-12-16","posterPath":"/mockposter0001.jpg","mediaInfo":{"status":5}}"""))!!
        assertEquals(SeerrResult("movie", 603, "Mock", 2021, "", "/mockposter0001.jpg", 5), m)
        val tv = SeerrClient.parseResult(obj("""{"id":"1399","mediaType":"tv","name":"Serie","firstAirDate":"2011-04-17","posterPath":"../boese"}"""))!!
        assertEquals("Serie", tv.title)
        assertEquals(2011, tv.year)
        assertNull(tv.posterPath)
        assertNull(SeerrClient.parseResult(obj("""{"id":777,"mediaType":"person","name":"Person"}""")))
        assertNull(SeerrClient.parseResult(obj("""{"mediaType":"movie","title":"Ohne Nummer"}""")))
        assertNull(SeerrClient.parseResult(obj("""{"id":1,"mediaType":"movie"}""")))
    }

    @Test fun detailsMitStaffelnBesetzungUndTrailer() {
        val d = SeerrClient.parseDetails("tv", obj("""{"id":2001,"name":"Wintersignale","originalName":"Winter Signals","firstAirDate":"2025-10-01","numberOfSeasons":3,
            "episodeRunTime":[45],"voteAverage":7.46,"genres":[{"name":"Drama"}],"createdBy":[{"id":5,"name":"Ida Idee"}],
            "credits":{"cast":[{"id":11,"name":"Mara Ellison","character":"Reyes"}],"crew":[{"id":12,"name":"Ines Berger","job":"Director"},{"id":12,"name":"Ines Berger","job":"Writer"},{"id":13,"name":"Pro Duzent","job":"Producer"}]},
            "seasons":[{"seasonNumber":0,"name":"Extras"},{"seasonNumber":2,"name":"Staffel 2","episodeCount":8},{"seasonNumber":1,"name":"Staffel 1","episodeCount":10},{"seasonNumber":3,"episodeCount":6}],
            "mediaInfo":{"id":77,"status":4,"seasons":[{"seasonNumber":1,"status":5}],"requests":[{"id":1,"status":1,"seasons":[{"seasonNumber":2}]},{"id":2,"status":3,"seasons":[{"seasonNumber":3}]}]},
            "relatedVideos":[{"site":"YouTube","type":"Teaser","key":"aaaaaaaaaaa"},{"site":"YouTube","type":"Trailer","key":"bbbbbbbbbbb"},{"site":"Vimeo","type":"Trailer","key":"x"}]}"""))!!
        assertEquals("Winter Signals", d.originalTitle)
        assertEquals(45, d.runtime)
        assertEquals(7.5, d.rating)
        assertEquals(listOf(1, 2, 3), d.seasonList.map { it.number })
        // Staffel 1 da, 2 angefragt (nur in den Anfragen), 3 abgelehnt: offen
        assertEquals(listOf(5, SeerrState.Media.PENDING, 0), d.seasonList.map { it.status })
        assertEquals("bbbbbbbbbbb", d.trailerKey)
        assertEquals(77, d.seerrMediaId)
        // vorn die Idee, Regie und Drehbuch zusammengefasst; Produktion dahinter
        assertEquals(listOf("Ida Idee" to listOf("creator"), "Ines Berger" to listOf("director", "writer")), d.crew.map { it.name to it.roles })
        assertEquals(listOf("Pro Duzent"), d.furtherCrew.map { it.name })
        // Stand der neuesten allgemeinen Anfrage (hoechste Nummer): die abgelehnte
        assertEquals(3, d.latestRequest)
        assertNull(SeerrClient.parseDetails("person", obj("""{"id":1,"name":"x"}""")))
        assertNull(SeerrClient.parseDetails("movie", obj("""{"id":1}""")))
    }

    @Test fun benutzerUndRechte() {
        val u = SeerrClient.parseUser(obj("""{"id":3,"displayName":"","jellyfinUsername":"anna","permissions":48,"jellyfinUserId":"ab-cd"}"""))!!
        assertEquals("anna", u.displayName)
        assertEquals(48L, u.permissions)
        assertTrue(u.belongsTo("ABCD"))
        assertFalse(u.belongsTo("other"))
        assertEquals(0L, SeerrClient.parseUser(obj("""{"id":3,"permissions":"x"}"""))!!.permissions)
        assertNull(SeerrClient.parseUser(obj("""{"displayName":"ohne"}""")))
    }

    // ---------- Personen ----------

    @Test fun aufgabenImStab() {
        fun label(job: String, dept: String) = SeerrClient.crewRole(job, dept)?.let { PersonRules.roleLabel(listOf(it)) }
        assertEquals("Regie", label("Director", "Directing"))
        assertEquals("Drehbuch", label("Screenplay", "Writing"))
        assertEquals("Produktion", label("Executive Producer", "Production"))
        assertEquals("Musik", label("Original Music Composer", "Sound"))
        assertEquals("Stunt Coordinator", label("Stunt Coordinator", "Crew"))
        assertEquals("Kamera", label("", "Camera"))
        assertNull(SeerrClient.crewRole("", ""))
        assertEquals(PersonRules.Role(text = "constructor"), SeerrClient.crewRole("constructor", ""))
    }

    @Test fun filmografie() {
        fun movie(id: Int, title: String, votes: Int, status: Int? = null, extra: String = "") =
            """{"id":$id,"mediaType":"movie","title":"$title","releaseDate":"2020-05-01","voteCount":$votes,"posterPath":"/abcdefgh.jpg"${status?.let { ",\"mediaInfo\":{\"status\":$it}" } ?: ""}$extra}"""
        val f = SeerrClient.parseFilmography(obj("""{"id":11,"cast":[${movie(1, "Wenig bekannt", 10, extra = ",\"character\":\"Wirtin\"")},
            ${movie(2, "Sehr bekannt", 900, 5, ",\"character\":\"Captain Reyes\"")},${movie(2, "Sehr bekannt", 900, 5, ",\"character\":\"Erzählerin\"")},
            {"id":7,"mediaType":"tv","name":"Eine Serie","firstAirDate":"2019-01-01","voteCount":50,"character":"Ärztin","mediaInfo":{"status":4}},{"id":8,"name":"Ohne Art","character":"?"}],
            "crew":[${movie(3, "Selbst gedreht", 40, 2, ",\"job\":\"Director\",\"department\":\"Directing\"")},${movie(3, "Selbst gedreht", 40, 2, ",\"job\":\"Screenplay\",\"department\":\"Writing\"")}]}"""))
        assertEquals(listOf("Sehr bekannt", "Wenig bekannt"), f.movies.map { it.title })
        assertEquals("Captain Reyes, Erzählerin", PersonRules.roleLabel(f.movies[0].roles))
        assertEquals(5, f.movies[0].status)
        assertEquals(listOf("Eine Serie"), f.series.map { it.title })
        assertEquals(4, f.series[0].status)
        assertEquals(listOf("Selbst gedreht"), f.crew.map { it.title })
        assertEquals("Regie, Drehbuch", PersonRules.roleLabel(f.crew[0].roles))
        assertEquals(2, f.crew[0].status)
    }

    // ---------- Anfragen (seerr-requests.test.js) ----------

    private fun req(id: Int, status: Int? = 1, requester: Int = 3, mediaType: String = "movie", mediaStatus: Int = 2, seasons: List<Int> = emptyList(),
                    ready: Int = 0, seerrMediaId: Int? = null) =
        SeerrRequest(id, status, false, null, mediaType, id, mediaStatus, seasons, ready, requester, "Ben", null, "", null, seerrMediaId)
    private fun page(ids: List<Int>, total: Int?, asked: Int = 50) = SeerrRequestPage(ids.map { req(it) }, ids.size, asked, total)
    private fun range(a: Int, b: Int) = (b downTo a).toList()

    /** Was die Karte einer Anfrage oeffnet: der gemerkte Titel mit dem Stand der Anfrage; eine 4K-Fassung, die fehlt, macht einen vorhandenen nicht fehlend. */
    @Test fun titelEinerAnfrage() {
        val (pending, there) = SeerrState.Media.PENDING to SeerrState.Media.AVAILABLE
        val known = SeerrResult("movie", 7, "Nordlicht", 2024, status = pending)
        assertEquals("inzwischen da", known.copy(status = there), SeerrRequests.title(req(7, 5, mediaStatus = there), known))
        assertEquals("wieder fort", known, SeerrRequests.title(req(7, 1, mediaStatus = pending), known.copy(status = there)))
        assertEquals("nur 4K fehlt noch", there, SeerrRequests.title(req(7, 1, mediaStatus = pending).copy(is4k = true), known.copy(status = there)).status)
        assertEquals("in 4K da", there, SeerrRequests.title(req(7, 5, mediaStatus = there).copy(is4k = true), known).status)
        assertEquals("noch nicht geladen", SeerrResult("movie", 7, "", null, status = there), SeerrRequests.title(req(7, 5, mediaStatus = there), null))
    }

    @Test fun blaettern() {
        val p = SeerrRequests.Paging()
        assertFalse(p.hasMore)
        p.start(page(range(81, 130), 130))
        assertEquals(50, p.requests.size)
        assertTrue(p.hasMore)
        p.append(page(range(31, 80), 130))
        assertEquals(100, p.received)
        p.append(page(range(1, 30), 130))
        assertEquals(range(1, 130), p.requests.map { it.id })
        assertFalse(p.hasMore)
    }

    @Test fun keineDoppeltenOhneGesamtzahlUndNeuladen() {
        val p = SeerrRequests.Paging()
        p.start(page(listOf(5, 4, 3), 6, 3))
        p.append(page(listOf(3, 2, 1), 7, 3))
        assertEquals(listOf(5, 4, 3, 2, 1), p.requests.map { it.id })
        assertTrue(p.hasMore)
        p.append(page(listOf(0), 7, 3))
        assertFalse(p.hasMore)
        val old = SeerrRequests.Paging()
        old.start(page(listOf(6, 5, 4), null, 3))
        assertTrue(old.hasMore)
        old.append(page(listOf(3, 2), null, 3))
        assertFalse(old.hasMore)
        val wrong = SeerrRequests.Paging()
        wrong.start(page(listOf(2, 1), 99, 2))
        wrong.append(page(emptyList(), 99, 2))
        assertFalse(wrong.hasMore)
        val same = SeerrRequests.Paging()
        same.start(page(listOf(3, 2, 1), null, 3))
        same.append(page(listOf(3, 2, 1), null, 3))
        assertFalse(same.hasMore)
        val r = SeerrRequests.Paging()
        assertEquals(50, r.reloadSize)
        r.start(page(range(81, 130), 130))
        r.append(page(range(31, 80), 130))
        assertEquals(100, r.reloadSize)
    }

    @Test fun anfrageLesen() {
        val r = SeerrClient.parseRequest(obj("""{"id":12,"status":2,"is4k":false,"createdAt":"2026-11-16T12:00:00.000Z","type":"tv",
            "media":{"tmdbId":1399,"mediaType":"tv","status":4,"status4k":1},"seasons":[{"seasonNumber":3,"status":5},{"seasonNumber":1,"status":5},{"seasonNumber":2,"status":2},{"x":1}],
            "requestedBy":{"id":3,"displayName":"Ben","email":"geheim@example.com"},"modifiedBy":{"id":1}}"""))!!
        assertEquals(listOf(1, 2, 3), r.seasons)
        assertEquals(2, r.readySeasons)
        assertEquals(4, r.mediaStatus)
        assertEquals(3 to "Ben", r.requesterId to r.requesterName)
        assertEquals(1, r.modifierId)
        assertEquals(3, SeerrClient.parseRequest(obj("""{"id":1,"is4k":true,"media":{"tmdbId":5,"mediaType":"movie","status":5,"status4k":3}}"""))!!.mediaStatus)
        assertNull(SeerrClient.parseRequest(obj("""{"id":1,"status":9,"media":{"tmdbId":5,"mediaType":"movie"}}"""))!!.status)
        for (bad in listOf("{}", """{"id":0,"media":{"tmdbId":1,"mediaType":"movie"}}""", """{"id":1}""", """{"id":1,"media":{"mediaType":"movie"}}""",
            """{"id":1,"media":{"tmdbId":1,"mediaType":"person"}}""")) assertNull(bad, SeerrClient.parseRequest(obj(bad)))
    }

    @Test fun offenUndAbgeschlossen() {
        val open = SeerrRequests.Filter.OPEN
        val closed = SeerrRequests.Filter.CLOSED
        assertTrue(SeerrRequests.matches(req(1, 1, mediaStatus = 2), open))
        assertTrue(SeerrRequests.matches(req(1, 4, mediaStatus = 3), open))
        assertTrue(SeerrRequests.matches(req(1, 2, mediaStatus = 3), open))
        assertTrue(SeerrRequests.matches(req(1, 2, mediaStatus = 5), closed))
        assertTrue(SeerrRequests.matches(req(1, 3, mediaStatus = 1), closed))
        assertTrue(SeerrRequests.matches(req(1, 5, mediaStatus = 5), closed))
        assertTrue(SeerrRequests.matches(req(1, 2, mediaType = "tv", mediaStatus = 4, seasons = listOf(1, 2), ready = 2), closed))
        assertTrue(SeerrRequests.matches(req(1, 2, mediaType = "tv", mediaStatus = 4, seasons = listOf(1, 2), ready = 1), open))
    }

    private fun names(list: List<SeerrRequests.Action>) = list.map { it.name.lowercase() }

    @Test fun aktionenNormalerBenutzer() {
        assertEquals(listOf("withdraw"), names(SeerrRequests.actionsFor(req(1, 1, requester = 7), 32, 7)))
        assertEquals(emptyList<String>(), names(SeerrRequests.actionsFor(req(1, 2, requester = 7), 32, 7)))
        assertEquals(emptyList<String>(), names(SeerrRequests.actionsFor(req(1, 4, requester = 7), 32, 7)))
        assertEquals(emptyList<String>(), names(SeerrRequests.actionsFor(req(1, 1, requester = 8), 32, 7)))
        assertEquals(emptyList<String>(), names(SeerrRequests.actionsFor(req(1, 1, requester = 7), 32, null)))
    }

    @Test fun aktionenVerwalter() {
        for (perms in listOf(16L, 2L, 48L)) {
            assertEquals(listOf("approve", "decline", "edit", "remove"), names(SeerrRequests.actionsFor(req(1, 1, requester = 3), perms, 1)))
            assertEquals(listOf("retry", "remove"), names(SeerrRequests.actionsFor(req(1, 4, requester = 3), perms, 1)))
            assertEquals(listOf("remove"), names(SeerrRequests.actionsFor(req(1, 2, requester = 3), perms, 1)))
            assertEquals(listOf("approve", "decline", "edit", "remove"), names(SeerrRequests.actionsFor(req(1, 1, requester = 1), perms, 1)))
        }
        assertEquals(emptyList<String>(), names(SeerrRequests.actionsFor(req(1, 1, requester = 3), 16384, 1)))
        assertEquals(setOf("decline", "remove", "withdraw"), SeerrRequests.Action.entries.filter { it.destructive }.map { it.name.lowercase() }.toSet())
    }

    @Test fun aktionenStaffelnZielVerfuegbar() {
        fun tv(status: Int, requester: Int = 3, mediaStatus: Int = 2, media: Int? = 77) = req(1, status, requester, "tv", mediaStatus, seerrMediaId = media)
        assertEquals(listOf("approve", "decline", "seasons", "edit", "remove"), names(SeerrRequests.actionsFor(tv(1), 16, 1)))
        assertEquals(listOf("seasons", "withdraw"), names(SeerrRequests.actionsFor(tv(1, requester = 1), 32, 1)))
        assertEquals(listOf("seasons", "edit", "withdraw"), names(SeerrRequests.actionsFor(tv(1, requester = 1), 32 or 8192, 1)))
        assertEquals(emptyList<String>(), names(SeerrRequests.actionsFor(tv(1), 32 or 8192, 1)))
        for (s in listOf(2, 4, 5)) assertTrue(SeerrRequests.Action.AVAILABLE in SeerrRequests.actionsFor(tv(s), 16, 1))
        assertFalse(SeerrRequests.Action.AVAILABLE in SeerrRequests.actionsFor(tv(2, mediaStatus = 5), 16, 1))
        assertFalse(SeerrRequests.Action.AVAILABLE in SeerrRequests.actionsFor(tv(2, media = null), 16, 1))
        assertFalse(SeerrRequests.Action.AVAILABLE in SeerrRequests.actionsFor(tv(3), 16, 1))
        assertFalse(SeerrRequests.Action.AVAILABLE in SeerrRequests.actionsFor(tv(2), 32, 3))
    }

    @Test fun einzelheitenUndAngabeUnterDemPlakat() {
        val r = req(1, 2).copy(created = "2026-11-16T12:00:00.000Z", modifierId = 1, modifierName = "Demo")
        assertEquals(listOf("Angefragt von Ben am 16. November 2026", "Genehmigt von Demo"), SeerrRequests.detailLines(r, 9))
        assertEquals(listOf("Angefragt von Ben am 16. November 2026", "Genehmigt von dir"), SeerrRequests.detailLines(r, 1))
        assertEquals(listOf("Angefragt von dir am 16. November 2026", "Abgelehnt von Demo"), SeerrRequests.detailLines(r.copy(status = 3), 3))
        assertEquals(listOf("Angefragt von Ben am 16. November 2026"), SeerrRequests.detailLines(r.copy(modifierId = 3), 9))
        assertEquals(listOf("Angefragt von Ben am 16. November 2026"), SeerrRequests.detailLines(r.copy(status = 1), 9))
        assertEquals(listOf("Angefragt", "Genehmigt von Demo"), SeerrRequests.detailLines(r.copy(created = null, requesterName = ""), 9))
        assertEquals("2021 · Film", SeerrRequests.detailLine(req(1), 2021, false))
        assertEquals("2011 · Staffeln 1–3, 5 · 4K · von Ben", SeerrRequests.detailLine(req(1, mediaType = "tv", seasons = listOf(1, 2, 3, 5)).copy(is4k = true), 2011, true))
        assertEquals("Serie", SeerrRequests.detailLine(req(1, mediaType = "tv").copy(requesterName = ""), null, true))
    }

    @Test fun anfragenAufDerSeiteEinesTitels() {
        fun season(n: Int, status: Int) = SeerrSeason(n, "", 0, status, 0, null, null)
        val list = listOf(season(1, 5), season(2, 0), season(3, 2))
        assertEquals(listOf(2), SeerrRequests.openSeasons(list).map { it.number })
        assertTrue(SeerrRequests.canRequestMore("tv", 4, list, 32))
        assertFalse(SeerrRequests.canRequestMore("tv", 4, listOf(season(1, 5)), 32))
        assertTrue(SeerrRequests.canRequestMore("movie", 0, null, 32))
        assertFalse(SeerrRequests.canRequestMore("movie", 2, null, 32))
        assertTrue(SeerrRequests.canRequestMore("movie", 7, null, 32))
        assertFalse(SeerrRequests.canRequestMore("movie", 6, null, 32))
        assertFalse(SeerrRequests.canRequestMore("movie", 0, null, 0))
        assertTrue(SeerrRequests.canRequestMore("movie", 0, null, SeerrState.Permission.REQUEST_MOVIE))
        assertFalse(SeerrRequests.canRequestMore("tv", 0, null, SeerrState.Permission.REQUEST_MOVIE))
        assertEquals("Film anfragen", SeerrRequests.requestLabel("movie", 0, null))
        assertEquals("Serie anfragen", SeerrRequests.requestLabel("tv", 0, listOf(season(1, 0))))
        assertEquals("Weitere Staffeln anfragen", SeerrRequests.requestLabel("tv", 4, list))
        assertTrue(SeerrRequests.quotaExhausted(SeerrQuota(3, 0, 7, false)))
        assertTrue(SeerrRequests.quotaExhausted(SeerrQuota(3, 2, 7, true)))
        assertFalse(SeerrRequests.quotaExhausted(SeerrQuota(null, null, null, false)))
        assertFalse(SeerrRequests.quotaExhausted(null))
        assertEquals(2, SeerrRequests.seasonsLeft(SeerrQuota(3, 2, 7, false)))
        assertEquals(0, SeerrRequests.seasonsLeft(SeerrQuota(3, 0, 7, true)))
        assertNull("ohne Grenze", SeerrRequests.seasonsLeft(SeerrQuota(null, 2, 7, false)))
        assertNull("Rest nicht bekannt", SeerrRequests.seasonsLeft(SeerrQuota(3, null, 7, false)))
        assertNull(SeerrRequests.seasonsLeft(null))
        assertTrue(SeerrRequests.arrived(listOf(2), listOf(season(2, 2)), 4, 4))
        assertFalse(SeerrRequests.arrived(listOf(2), listOf(season(2, 0)), 4, 4))
        assertTrue(SeerrRequests.arrived(null, null, 0, 2))
        assertFalse(SeerrRequests.arrived(null, null, 0, 0))
    }

    /** Der Satz unter den Knoepfen eines Titels (seerr-title.js requestNote). */
    @Test fun hinweisUnterDenKnoepfen() {
        val request = SeerrState.Permission.REQUEST
        val open = SeerrState.Media.UNKNOWN
        fun note(quota: SeerrQuota?, status: Int = open, permissions: Long? = request, lang: String = "de") = SeerrRequests.note("movie", status, null, permissions, quota, lang)
        assertEquals("Noch 3 von 10 Anfragen in 7 Tagen.", note(SeerrQuota(10, 3, 7, false)))
        assertEquals("Noch 1 von 2 Anfragen am Tag.", note(SeerrQuota(2, 1, 1, false)))
        assertEquals("Dein Kontingent ist erschöpft (3 in 7 Tagen).", note(SeerrQuota(3, 0, 7, false)))
        assertEquals("You’ve reached your request limit (3 in 7 days).", note(SeerrQuota(3, 0, 7, false), lang = "en"))
        assertEquals("Dein Kontingent ist erschöpft.", note(SeerrQuota(null, null, null, true)))
        assertNull("ohne Grenze gibt es nichts zu sagen", note(SeerrQuota(null, null, null, false)))
        assertEquals("Dieser Titel ist bei Seerr gesperrt und lässt sich nicht anfragen.", note(null, status = SeerrState.Media.BLOCKLISTED))
        assertEquals("Dein Seerr-Konto darf keine Filme anfragen.", note(null, permissions = 0))
        assertNull("Rechte noch nicht bekannt: kein Wort darueber", note(null, permissions = null))
        assertNull("schon da: nichts anzufragen", note(SeerrQuota(10, 3, 7, false), status = SeerrState.Media.AVAILABLE))
        // Bei Serien zaehlt Seerr Staffeln, nicht Anfragen
        fun series(lang: String) = SeerrRequests.note("tv", open, null, request, SeerrQuota(10, 3, 7, false), lang)
        assertEquals("Noch 3 von 10 Staffeln in 7 Tagen.", series("de"))
        assertEquals("3 of 10 seasons left in 7 days.", series("en"))
    }

    /** Eine verweigerte Aktion (403) ist keine abgelaufene Anmeldung (401): der Client trennt beides. */
    @Test fun verweigerteAktion() {
        fun de(status: Int, issue: Boolean = false) = SeerrRequests.refusal(SeerrError("HTTP $status", status), issue, "de")
        assertEquals("Das ist mit deinem Seerr-Konto nicht möglich, oder die Anfrage hat sich inzwischen geändert.", de(403))
        assertEquals("Das ist mit deinem Seerr-Konto nicht möglich.", de(403, issue = true))
        assertEquals("abgelaufen: der Satz des Clients", "HTTP 401", de(401))
        assertEquals("Diese Anfrage gibt es nicht mehr.", de(404))
        assertEquals("Diese Meldung gibt es nicht mehr.", de(404, issue = true))
        assertTrue(de(409).startsWith("Die Anfrage wartet nicht mehr"))
        assertEquals("sonst der Grund, den Seerr nennt", "HTTP 500", de(500))
        assertEquals("ohne Verbindung der gemeinsame Satz", ConnectionTrouble.NO_ANSWER.message, SeerrRequests.refusal(SeerrError("timeout", code = SeerrError.TIMEOUT), lang = "de"))
    }

    @Test fun gemeldeteProbleme() {
        val i = SeerrClient.parseIssue(obj("""{"id":5,"issueType":1,"status":1,"problemSeason":2,"problemEpisode":5,"createdBy":{"id":3,"displayName":"Ben"},
            "media":{"tmdbId":1399,"mediaType":"tv"},"comments":[{"id":2,"message":"Antwort","user":{"id":1,"displayName":"Demo"}},{"id":1,"message":"Ruckelt","user":{"id":3}}]}"""))!!
        assertTrue(i.open)
        assertEquals("Video · Staffel 2, Folge 5", SeerrRequests.Issues.subject(i))
        assertEquals(listOf("Ruckelt", "Antwort"), i.comments.map { it.message })
        assertTrue(SeerrRequests.Issues.canAnswer(i, 3, SeerrState.Permission.CREATE_ISSUES))
        assertFalse(SeerrRequests.Issues.canAnswer(i, 4, SeerrState.Permission.CREATE_ISSUES))
        assertTrue(SeerrRequests.Issues.canAnswer(i, 4, SeerrState.Permission.MANAGE_ISSUES))
        assertFalse(SeerrRequests.Issues.canDelete(i, 3, SeerrState.Permission.CREATE_ISSUES), "mit Antwort darf der Meldende nicht mehr loeschen")
        assertTrue(SeerrRequests.Issues.canDelete(i.copy(comments = i.comments.take(1)), 3, SeerrState.Permission.CREATE_ISSUES))
        assertEquals("Ton", SeerrRequests.Issues.subject(i.copy(type = 2, mediaType = "movie")))
        assertNull(SeerrRequests.Issues.comment("   "))
        assertEquals(2000, SeerrRequests.Issues.comment("x".repeat(3000))!!.length)
        assertTrue(SeerrRequests.Issues.shows(SeerrState.Permission.VIEW_ISSUES))
        assertFalse(SeerrRequests.Issues.shows(32))
        // Wer nur melden darf, sieht die Seite, aber von Seerr nur die eigenen Meldungen
        assertTrue(SeerrRequests.Issues.shows(SeerrState.Permission.CREATE_ISSUES))
        assertFalse(SeerrRequests.Issues.seesAll(SeerrState.Permission.CREATE_ISSUES))
        assertTrue(SeerrRequests.Issues.seesAll(SeerrState.Permission.MANAGE_ISSUES))
    }

    private fun assertFalse(value: Boolean, message: String) = org.junit.Assert.assertFalse(message, value)
}

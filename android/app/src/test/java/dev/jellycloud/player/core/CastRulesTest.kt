package dev.jellycloud.player.core

import dev.jellycloud.player.core.CastRules.Phase
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Regeln der Uebertragung auf einen Chromecast (`CastRules`): Name und Kennung des Geraets, Nachrichten an den Empfaenger, der Medienstand, die eigene
 * Uebertragung in "Läuft gerade" und unter welchen Adressen der Chromecast den Server versuchen soll. Dieselben Faelle wie unter Windows
 * (test/google-cast.test.js).
 */
class CastRulesTest {
    private val sec = Handoff.TICKS_PER_SECOND
    private fun json(text: String) = JellyJson.parseToJsonElement(text) as JsonObject
    private fun base64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())

    // ---------- Nachrichten ----------

    @Test fun kennungDesEmpfaengers() {
        fun of(id: String?) = CastRules.receiverId(UserDto("u", configuration = UserConfiguration(castReceiverId = id)))
        assertEquals("F007D354", CastRules.receiverId(null))
        assertEquals("F007D354", CastRules.receiverId(UserDto("u")))
        assertEquals("die des Kontos", "6F511C87", of("6f511c87"))
        for (bad in listOf("", "F007D35", "zz07d354", null)) assertEquals("F007D354", of(bad))
    }

    @Test fun nameDesGeraets() {
        val names = mapOf("Küche" to "Kueche", "Wohnzimmer-TV (oben)" to "WohnzimmerTV oben", "Ku\u0308che  2" to "Kueche 2", "Größe" to "Groesse",
            "Café Ñandú" to "Cafe Nandu", "リビング" to "Chromecast", "" to "Chromecast", " " to "Chromecast", null to "Chromecast")
        for ((name, expected) in names) assertEquals(name, expected, CastRules.receiverName(name))
        // So bildet der Empfaenger daraus die Kennung, unter der der Server ihn kennt
        assertEquals(base64("Kueche"), CastRules.serverDeviceId("Kueche"))
        assertEquals("eine andere App schickte den Namen, wie er ist", base64("Kche"), CastRules.serverDeviceId("Küche"))
    }

    @Test fun nachricht() {
        val who = CastRules.Who("https://jf.example/base", "u1", "handy", "geheim", "s1", "12.4.0", "Küche", 8_000_000)
        assertEquals(json("""{"command":"Pause","options":{},"userId":"u1","deviceId":"handy","accessToken":"geheim","serverAddress":"https://jf.example/base",
            "serverId":"s1","serverVersion":"12.4.0","receiverName":"Kueche","maxBitrate":8000000}"""), CastRules.message("Pause", JsonObject(emptyMap()), who))
        assertEquals("http://192.168.1.5", (CastRules.message("Stop", JsonObject(emptyMap()), who.at("http://192.168.1.5"))["serverAddress"] as JsonPrimitive).content)
        assertFalse("nie im Protokoll", who.toString().contains("geheim"))
    }

    @Test fun abspielen() {
        val none = """{"Id":"${"f".repeat(32)}"}"""
        assertEquals("Eintraege ohne Type, zuletzt einer, den es nicht gibt", json("""{"items":[{"Id":"a"},{"Id":"b"},$none],"startIndex":0,"startPositionTicks":13,
            "mediaSourceId":"v","audioStreamIndex":2,"subtitleStreamIndex":-1}"""), CastRules.playOptions(listOf("a", "b"), 13, "v", 2, -1))
        assertEquals("immer alle Felder", json("""{"items":[{"Id":"a"},$none],"startIndex":0,"startPositionTicks":0,"mediaSourceId":"a","audioStreamIndex":null,
            "subtitleStreamIndex":null}"""), CastRules.playOptions(listOf("a")))
    }

    // ---------- Medienstand ----------

    private val tracks = """[{"trackId":3,"type":"TEXT"},{"trackId":4,"type":"TEXT"},{"trackId":5,"type":"VIDEO"}]"""
    private fun custom(item: String = "film", audio: Int? = 1, sub: Int? = null, clientSeek: Boolean = true, runtime: Long = 100 * sec) =
        """{"itemId":"$item","mediaSourceId":"v1","playSessionId":"p1","audioStreamIndex":$audio,"subtitleStreamIndex":$sub,"runtimeTicks":$runtime,
        "startPositionTicks":${30 * sec},"canClientSeek":$clientSeek,"canSeek":true}"""
    private fun media(custom: String = custom()) = """{"duration":100,"metadata":{"title":"Harbor"},"tracks":$tracks,"customData":$custom}"""

    /** Ein Eintrag aus MEDIA_STATUS; null laesst ein Feld weg. */
    private fun status(id: Int = 4, state: String = "PLAYING", at: Double = 40.0, active: List<Int>? = emptyList(), media: String? = media(), more: String = "") = json(
        """{"mediaSessionId":$id,"playerState":"$state","playbackRate":1,"currentTime":$at${active?.let { ""","activeTrackIds":$it""" }.orEmpty()}
        ${media?.let { ""","media":$it""" }.orEmpty()}$more}""")
    private fun read(raw: JsonObject?, before: CastRules.Media? = null, now: Long = 0) = CastRules.mediaOf(raw, before, now)

    @Test fun medienstand() {
        val m = read(status(), now = 1000)!!
        assertEquals(listOf(4, Phase.PLAYING, null, "film", "v1", "p1", 1, -1, emptyList<Int>(), listOf(3, 4), -1, null),
            listOf(m.id, m.phase, m.ended, m.itemId, m.mediaSourceId, m.playSessionId, m.audioIndex, m.subtitleIndex, m.active, m.texts, m.text, m.burned))
        assertEquals(listOf<Any>(40 * sec, 1.0, 100 * sec, true, true, 1000L), listOf(m.positionTicks, m.rate, m.runTimeTicks, m.canSeek, m.clientSeek, m.at))
        // Was sich nicht aendert, steht im Stand davor
        val short = read(status(state = "PAUSED", at = 41.0, media = null), m)!!
        assertEquals(listOf("film", Phase.PAUSED, 41 * sec), listOf(short.itemId, short.phase, short.positionTicks))
        assertNull("neu geladen: der alte Titel gilt nicht mehr", read(status(id = 5, media = null), m)!!.itemId)
        assertNull(read(null, m))
        val done = read(status(state = "IDLE", more = ""","idleReason":"FINISHED""""), m)!!
        assertEquals(listOf(Phase.IDLE, "FINISHED", true), listOf(done.phase, done.ended, done.isIdle))
        assertFalse("nie im Protokoll", m.toString().contains("film"))
    }

    @Test fun stelle() {
        // Ein umgewandelter Strom zaehlt ab seinem Anfang; dort springt nur der Empfaenger selbst
        val m = read(status(at = 10.0, media = media(custom(clientSeek = false))))!!
        assertEquals(listOf<Any>(40 * sec, false, true), listOf(m.positionTicks, m.clientSeek, m.canSeek))
        assertEquals(45 * sec, CastRules.positionAt(m, 5_000))
        assertEquals("nie hinter dem Ende", 100 * sec, CastRules.positionAt(m, 500_000))
        assertEquals("nach einem Sprung", 72 * sec, CastRules.positionAt(m, 9_000, 70 * sec, 7_000))
        val paused = read(status(state = "PAUSED", at = 10.0))!!
        assertEquals(10 * sec, CastRules.positionAt(paused, 5_000))
        val fast = read(json(status().toString().replace("\"playbackRate\":1", "\"playbackRate\":2")))!!
        assertEquals(50 * sec, CastRules.positionAt(fast, 5_000))
    }

    /** So sagt es das Geraet; Googles Bibliothek legt extendedStatus schon darueber (`GoogleCastTest`). */
    @Test fun derNaechsteTitelLaedt() {
        val next = """{"mediaSessionId":5,"playerState":"LOADING","media":{"duration":60,"customData":${custom("zwei", runtime = 60 * sec)}}}"""
        val own = read(status(state = "IDLE", more = ""","idleReason":"INTERRUPTED","extendedStatus":$next"""))!!
        val google = read(status(id = 5, state = "LOADING", media = media(custom("zwei"))))!!
        for (m in listOf(own, google)) assertEquals(listOf(5, Phase.LOADING, null, "zwei", 0L), listOf(m.id, m.phase, m.ended, m.itemId, m.positionTicks))
    }

    @Test fun untertitel() {
        fun shown(active: List<Int>?, sub: Int? = null, before: CastRules.Media? = null, id: Int = 4, media: String? = media(custom(sub = sub))) =
            read(status(id = id, active = active, media = media), before)!!.let { listOf(it.text, it.burned, it.subtitleIndex) }
        assertEquals("was der Titel nennt, ist nur die erste Wahl; 5 ist das Bild", listOf(4, null, 4), shown(listOf(5, 4), 3))
        assertEquals("beides zugleich", listOf(4, 7, 7), shown(listOf(4), 7))
        assertEquals(listOf(-1, null, -1), shown(emptyList(), -1))
        assertEquals("das Geraet sagt es erst, wenn es laeuft", listOf(null, null, null), shown(null))
        val before = read(status(active = listOf(4)))
        assertEquals("steht im Stand davor", listOf(4, null, 4), shown(null, before = before, media = null))
        assertEquals("neu geladen", listOf(null, null, null), shown(null, before = before, id = 5))
        val loads = ""","extendedStatus":{"mediaSessionId":5,"playerState":"LOADING","media":${media()}}"""
        assertNull(read(status(state = "IDLE", active = listOf(4), more = loads))!!.text)
    }

    @Test fun neuLaden() {
        val m = read(status())!!
        fun reload(media: CastRules.Media = m, source: String = "v1", audio: Int = 1, sub: Int = -1) = CastRules.needsReload(media, source, audio, sub)
        assertEquals("nur, was beide Seiten nennen", listOf(false, false, false), listOf(reload(), reload(sub = 3), CastRules.needsReload(m)))
        assertEquals("Fassung, Ton und Untertitel im Bild", listOf(true, true, true), listOf(reload(source = "v2"), reload(audio = 2), reload(sub = 7)))
        val burned = read(status(active = listOf(3), media = media(custom(sub = 7))))!!
        assertEquals("aus dem Bild gehen sie nur mit neuem Laden", listOf(false, true, true), listOf(reload(burned, sub = 7), reload(burned, sub = 3), reload(burned)))
        assertEquals(listOf(-1, 4, -1), listOf(CastRules.textOf(burned, 7), CastRules.textOf(m, 4), CastRules.textOf(m, -1)))
        assertEquals("die Bildspur bleibt", listOf(5, 4), CastRules.textTracks(read(status(active = listOf(5, 3)))!!, 4))
        assertEquals(emptyList<Int>(), CastRules.textTracks(burned, -1))
    }

    @Test fun werGeladenHat() {
        fun by(address: String?) = CastRules.isOwn(read(status(media = """{"customData":${custom()}${address?.let { ""","contentId":"$it"""" }.orEmpty()}}"""))!!, "abc123")
        assertTrue(by("http://s/Videos/1/stream.mp4?Static=true&ApiKey=abc123") && by("http://s/videos/1/master.m3u8?api_key=abc123&x=1"))
        assertFalse(by("http://s/Videos/1/stream.mp4?ApiKey=anderes") || by("http://s/videos/1/master.m3u8?api_key=anderes"))
        assertTrue("ohne Zugang darin entscheidet die Adresse nichts", by("http://anderswo/film.mp4") && by(null))
    }

    // ---------- Der Server ----------

    @Test fun endeAmServer() {
        assertEquals(listOf(true, false, false), listOf(CastRules.isRefused(121170000.00000001), CastRules.isRefused(121170000.0), CastRules.isRefused(null)))
        assertEquals(json("""{"ItemId":"film","MediaSourceId":"v1","PlaySessionId":"p1","PositionTicks":13}"""), json(CastRules.stopped(read(status())!!, 13)))
        assertEquals(CastRules.Identity("Chromecast", "Kueche", base64("Kueche")), CastRules.identity("Küche"))
    }

    @Test fun eigeneSitzung() {
        val item = BaseItem("e2", name = "Zwei", type = "Episode", seriesName = "Harbor Lights", parentIndexNumber = 1, indexNumber = 2, runTimeTicks = 60 * sec)
        val session = CastRules.sessionOf("Küche", "u1", item, 5 * sec, isPaused = true, now = 77)
        assertEquals(listOf("gcast", "Küche", "Chromecast", true, 5 * sec, 77L, "Harbor Lights"),
            listOf(session.id, session.deviceName, session.client, session.isPaused, session.positionTicks, session.lastActivity, session.nowPlaying?.seriesName))
        assertEquals(Handoff.titleLine(session), CastRules.titleOf(item))
        assertNull(CastRules.titleOf(null))
        assertNull(CastRules.sessionOf("x", "u", null, 0, isPaused = false).nowPlaying)
        fun onServer(name: String) = CastRules.isOwnCast(session.copy(deviceId = base64(name)), "Küche")
        assertTrue(onServer("Kueche"))
        assertTrue("von jellyfin-web gestartet", onServer("Kche"))
        assertFalse(onServer("Wohnzimmer"))
        assertFalse(CastRules.isOwnCast(session.copy(deviceId = base64("Kueche")), null))
    }

    @Test fun fremderTitel() {
        val item = CastRules.itemOf(read(status(media = """{"duration":60,"metadata":{"metadataType":2,"title":"Zwei","seriesTitle":"Harbor Lights","season":1,"episode":2},
            "customData":${custom()}}""")))!!
        assertEquals(listOf("Episode", "Zwei", "Harbor Lights", 2), listOf(item.type, item.name, item.seriesName, item.indexNumber))
        assertNull(CastRules.itemOf(read(status(media = "{}"))))
    }

    // ---------- Adressen ----------

    private val lan = "http://192.168.1.5:8096"

    /** at: Adresse -> Id des Servers dort, "-" mit einem Zertifikat, dem niemand traut; dns: Name -> IP-Adressen; probed: sammelt, wo gefragt wurde. */
    private fun addresses(
        used: String, other: String? = null, home: String? = null, worked: String? = null, plainAllowed: Boolean = false, local: String? = "192.168.1.20",
        at: Map<String, String> = emptyMap(), dns: Map<String, List<String>> = emptyMap(), take: Int = 9, probed: MutableList<String> = mutableListOf(),
    ): List<String> = runBlocking {
        CastRules.addresses(CastRules.From(used, other, home, "S-1", local, worked, plainAllowed), { dns[it].orEmpty() }) { url ->
            probed += url
            at[url]?.let { if (it == "-") CastRules.Found(null, untrusted = true) else CastRules.Found(it) }
        }.take(take).toList().map { if (it.plain) "${it.url} (unverschluesselt)" else it.url }
    }

    @Test fun adressenBleiben() {
        val dns = mapOf("jf.example" to listOf("203.0.113.7"))
        assertEquals(listOf("https://jf.example/base"), addresses("https://jf.example/base", dns = dns))
        assertEquals(listOf(lan), addresses(lan))
        assertEquals(listOf("http://jf.example:8096"), addresses("http://jf.example:8096", dns = dns))
    }

    @Test fun localhost() {
        for (host in listOf("localhost", "127.0.0.1", "[::1]"))
            assertEquals(host, listOf("http://192.168.1.20:8096/jf"), addresses("http://$host:8096/jf", at = mapOf("http://192.168.1.20:8096/jf" to "s1")))
        assertEquals("nur an dieses Geraet gebunden", emptyList<String>(), addresses("http://localhost:8096"))
        assertEquals("das Handy ist kein Server", emptyList<String>(), addresses("http://localhost:8096", local = null))
    }

    @Test fun nameNurImHeimnetz() {
        val dns = mapOf("nas.fritz.box" to listOf("192.168.1.5"), "nas" to listOf("172.17.0.1", "192.168.1.5"), "pc" to listOf("172.20.0.1", "192.168.1.6"))
        assertEquals(listOf(lan), addresses("http://nas.fritz.box:8096", dns = dns, at = mapOf(lan to "S1")))
        assertEquals("ein anderer Server: unveraendert", listOf("http://nas.fritz.box:8096"), addresses("http://nas.fritz.box:8096", dns = dns, at = mapOf(lan to "anderer")))
        assertEquals("ein Proxy, der den Namen braucht: unveraendert", listOf("http://nas.fritz.box"), addresses("http://nas.fritz.box", dns = dns, take = 1))
        // Mehrere Netze: die, die von hier antworten, eine nach der anderen
        assertEquals(listOf(lan), addresses("http://nas:8096", dns = dns, at = mapOf(lan to "S1")))
        assertEquals(listOf("http://172.20.0.1:8096", "http://192.168.1.6:8096"),
            addresses("http://pc:8096", dns = dns, at = mapOf("http://172.20.0.1:8096" to "S1", "http://192.168.1.6:8096" to "S1")))
    }

    @Test fun danachDieZweiteUndDasHeimnetz() {
        val at = mapOf("https://jf.example" to "S1", lan to "S1")
        assertEquals(listOf(lan, "https://jf.example"), addresses(lan, "https://jf.example", lan, at = at))
        val probed = mutableListOf<String>()
        addresses(lan, "https://jf.example", lan, at = at, take = 1, probed = probed)
        assertEquals("geht die erste, fragt niemand nach der zweiten", emptyList<String>(), probed)
        assertEquals(listOf(lan), addresses(lan, "https://jf.example", lan))
    }

    @Test fun vonHttpsAufHttpNurMitZustimmung() {
        val dns = mapOf("jf.example" to listOf("203.0.113.7"))
        val both = listOf("https://jf.example", "$lan (unverschluesselt)")
        assertEquals(both, addresses("https://jf.example", home = lan, dns = dns, at = mapOf(lan to "S1")))
        assertEquals("nur zum selben Server", listOf("https://jf.example"), addresses("https://jf.example", home = lan, dns = dns, at = mapOf(lan to "anderer")))
        assertEquals("im Container: die IP des Namens am ueblichen Port", both,
            addresses("https://jf.example", home = "http://172.18.0.2:8096", dns = mapOf("jf.example" to listOf("192.168.1.5")), at = mapOf(lan to "S1")))
        assertEquals(listOf("https://jf.example"), addresses("https://jf.example", home = "http://127.0.0.1:8096", dns = dns))
        assertEquals("auch die zweite Adresse nur mit Zustimmung", both, addresses("https://jf.example", lan, dns = dns, at = mapOf(lan to "S1")))
    }

    @Test fun unverschluesseltNurInsEigeneNetz() {
        val dns = mapOf("jf.example.org" to listOf("203.0.113.7"), "halb.example" to listOf("192.168.1.5", "203.0.113.7"))
        for (other in listOf("http://jf.example.org:8096", "http://203.0.113.7:8096", "http://halb.example:8096", "http://unbekannt.example:8096"))
            assertEquals(other, listOf("https://jf.example"), addresses("https://jf.example", other, other, other, plainAllowed = true, dns = dns, at = mapOf(other to "S1")))
    }

    @Test fun zertifikatOhneVertrauen() {
        val at = mapOf("https://jf.example" to "-", lan to "S1")
        assertEquals(listOf("$lan (unverschluesselt)"), addresses("https://jf.example", home = lan, at = at))
        assertEquals(listOf(lan), addresses(lan, "https://jf.example", at = at))
    }

    @Test fun tailscaleZuletzt() {
        assertEquals(listOf(lan, "http://100.90.1.2:8096"), addresses("http://100.90.1.2:8096", home = lan, at = mapOf(lan to "S1")))
        assertEquals(listOf("http://nas.tail.ts.net:8096"), addresses("http://nas.tail.ts.net:8096", dns = mapOf("nas.tail.ts.net" to listOf("100.90.1.2"))))
        assertEquals("nicht mehr Tailscale", listOf("http://100.128.1.2:8096"), addresses("http://100.128.1.2:8096"))
    }

    @Test fun wasZuletztGing() {
        val at = mapOf(lan to "S1")
        val plain = "$lan (unverschluesselt)"
        assertEquals(listOf(plain, "https://jf.example"), addresses("https://jf.example", home = lan, worked = lan, plainAllowed = true, at = at))
        assertEquals("der Server antwortet dort nicht mehr", listOf("https://jf.example"), addresses("https://jf.example", home = lan, worked = lan, plainAllowed = true))
        assertEquals("ohne Zustimmung erst nach https", listOf("https://jf.example", plain), addresses("https://jf.example", worked = lan, at = at))
        assertEquals("ohne https braucht es keine", listOf(lan, "http://jf.example"), addresses("http://jf.example", worked = lan, at = at))
    }
}

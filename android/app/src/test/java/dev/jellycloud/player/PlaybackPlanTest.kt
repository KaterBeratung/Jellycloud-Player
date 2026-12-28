package dev.jellycloud.player

import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Bitrate
import dev.jellycloud.player.core.JellyJson
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.Media
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.core.PlaybackPlanner
import dev.jellycloud.player.core.PlaybackProblem
import dev.jellycloud.player.core.PlaybackRules
import dev.jellycloud.player.core.SeasonChoice
import dev.jellycloud.player.core.TrackWish
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * Der Planer gegen einen nachgebauten Server: was er anfragt (Obergrenze, Spuren, Rueckfall, Aufloesung beim Neukodieren) und was der Player bekommt
 * (Stelle, Adresse ohne Token, Kennung der Wiedergabe). Uebernimmt die Faelle der frueheren PlaybackPlanTest der Testfassung. Dazu, was neben dem Plan
 * kommt (Abschnitte, naechste Folge, Teile), und dass ein Aussetzer dabei nicht als Antwort gilt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class PlaybackPlanTest {
    private lateinit var server: MockWebServer
    private lateinit var client: JellyfinClient
    private val id = "0123456789abcdef0123456789abcdef"

    @Before fun start() {
        server = MockWebServer()
        server.start()
        client = JellyfinClient(server.url("/jellyfin").toString(), "demo", "u1", "device1")
    }

    @After fun stop() = server.shutdown()

    private fun respond(json: String) = server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(json))
    private fun item(sources: String, positionTicks: Long = 0) =
        respond("""{"Items":[{"Id":"$id","Name":"Polarlicht","Type":"Movie","RunTimeTicks":54000000000,"UserData":{"PlaybackPositionTicks":$positionTicks},"MediaSources":$sources}]}""")

    /** Die Anfragen an PlaybackInfo (die erste Anfrage holt den Eintrag). */
    private fun playbackInfoBodies(n: Int): List<JsonObject> {
        server.takeRequest() // Eintrag
        return (1..n).map { JellyJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject }
    }

    private fun plan(
        request: PlaybackPlanner.Request, force: Boolean = false, network: Bitrate.Network? = null, prefs: AppPrefs = AppPrefs(),
        quality: Int? = null, known: BaseItem? = null,
    ) = runBlocking {
        PlaybackPlanner.plan(client, request, prefs, PlaybackPlanner.Device(), "de", network = { network }, forceTranscode = force, quality = quality, known = known)
    }

    @Test fun directPlayAnDerGemerktenStelle() {
        item("""[{"Id":"source1","Bitrate":12000000,"SupportsDirectPlay":true,"MediaStreams":[]}]""", positionTicks = 210_000_000)
        respond("""{"PlaySessionId":"report-1","MediaSources":[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":[]}]}""")
        val p = plan(PlaybackPlanner.Request(id))
        assertEquals("DirectPlay", p.method)
        assertEquals(21_000L, p.startMs)
        assertEquals("report-1", p.resolved.playSessionId)
        assertTrue(p.resolved.url, p.resolved.url.contains("/jellyfin/Videos/$id/stream?"))
        val body = playbackInfoBodies(1).single()
        assertEquals("true", body["EnableDirectPlay"]!!.jsonPrimitive.content)
        // Immer eine Obergrenze, nie unter der Datei: ohne Angabe nimmt Jellyfin 8 Mbit/s
        assertTrue(body["MaxStreamingBitrate"]!!.jsonPrimitive.long >= Bitrate.UNLIMITED_FLOOR)
        assertEquals(0L, body["StartTimeTicks"]!!.jsonPrimitive.long)
        assertEquals("source1", body["MediaSourceId"]!!.jsonPrimitive.content)
        // "Von vorn"
        item("""[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":[]}]""", positionTicks = 210_000_000)
        respond("""{"MediaSources":[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":[]}]}""")
        assertEquals(0L, plan(PlaybackPlanner.Request(id, resume = false)).startMs)
    }

    @Test fun rueckfallBehaeltStelleUndSpur() {
        item("""[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":[{"Index":1,"Type":"Audio"},{"Index":2,"Type":"Audio"}]}]""")
        respond("""{"PlaySessionId":"report-2","MediaSources":[{"Id":"source1","SupportsDirectPlay":false,"TranscodingUrl":"/Videos/$id/master.m3u8?api_key=demo","MediaStreams":[]}]}""")
        val p = plan(PlaybackPlanner.Request(id, TrackWish.Choice("source1"), playing = Media.StreamChoice(2, -1), startMs = 37_000), force = true)
        assertEquals("Transcode", p.method)
        assertTrue(p.hls)
        assertEquals(37_000L, p.startMs)
        assertFalse(p.resolved.url, p.resolved.url.contains("api_key"))
        val body = playbackInfoBodies(1).single()
        assertEquals("false", body["EnableDirectPlay"]!!.jsonPrimitive.content)
        assertEquals(2, body["AudioStreamIndex"]!!.jsonPrimitive.content.toInt())
        assertEquals(-1, body["SubtitleStreamIndex"]!!.jsonPrimitive.content.toInt())
        // Rueckfall nach einem Fehler des Decoders: nur H.264 und AAC
        val hls = body["DeviceProfile"]!!.jsonObject["TranscodingProfiles"]!!.jsonArray[0].jsonObject
        assertEquals("h264", hls["VideoCodec"]!!.jsonPrimitive.content)
        assertEquals("aac", hls["AudioCodec"]!!.jsonPrimitive.content)
    }

    /**
     * Das Konto darf nicht umwandeln lassen, dann nennt der Server fuer die Tondatei neben dem Film nichts zum Abspielen: noch einmal mit den Spuren der Datei
     * fragen. Bis 1.2.128 startete der Titel nicht. Waehlt jemand die Tondatei, waehrend er laeuft, gilt die Antwort (`PlaybackHost.plan` bleibt beim Alten).
     */
    @Test fun ohneRechtZumUmwandelnLaufenDieSpurenDerDatei() {
        val streams = """[{"Index":0,"Type":"Audio","Language":"spa","IsExternal":true},{"Index":2,"Type":"Audio","Language":"eng"},{"Index":3,"Type":"Audio","Language":"ger","IsDefault":true}]"""
        fun film() = item("""[{"Id":"source1","DefaultAudioStreamIndex":2,"MediaStreams":$streams}]""")
        fun answer(direct: Boolean) = respond("""{"MediaSources":[{"Id":"source1","SupportsDirectPlay":$direct,"SupportsDirectStream":$direct,"MediaStreams":$streams}]}""")
        fun askedAudio(n: Int) = playbackInfoBodies(n).map { it["AudioStreamIndex"]!!.jsonPrimitive.content.toInt() }
        film()
        answer(direct = false)
        answer(direct = true)
        val p = plan(PlaybackPlanner.Request(id), prefs = AppPrefs(audioLanguage = "es"))
        assertEquals("DirectPlay", p.method)
        assertEquals(2, p.audio?.index)
        assertEquals("im naechsten Titel stand Spanisch hier nicht zur Wahl", listOf(2, 3), p.source.audios.map { it.index })
        assertEquals(listOf(0, 2), askedAudio(2))

        film()
        answer(direct = false)
        val switched = PlaybackPlanner.Request(id, TrackWish.Choice("source1", audioIndex = 0), playing = Media.StreamChoice(0, -1), startMs = 5_000)
        assertThrows(PlaybackProblem::class.java) { plan(switched) }
        assertEquals(listOf(0), askedAudio(1))
    }

    /**
     * Seit der Wahl kam am Server eine Untertiteldatei dazu, und dieselbe Fassung zaehlt anders: verlangt werden dieselben Spuren, gewaehlte (Detailseite, Menue
     * des Players) wie laufende (andere Qualitaet, Rueckfall). Bis 1.2.137 galt die alte Nummer: statt Deutsch lief Englisch.
     */
    @Test fun eineNeueDateiDanebenVerschiebtKeineSpur() {
        val own = """{"Index":%d,"Type":"Audio","Language":"eng"},{"Index":%d,"Type":"Audio","Language":"ger"},{"Index":%d,"Type":"Subtitle","Language":"eng"},{"Index":%d,"Type":"Subtitle","Language":"ger"}"""
        fun streams(vararg beside: String, first: Int) = "[" + (beside.toList() + own.format(first, first + 1, first + 2, first + 3)).joinToString() + "]"
        fun list(json: String) = JellyJson.decodeFromString<List<MediaStream>>(json)
        val arabic = """{"Index":0,"Type":"Subtitle","Language":"ara","IsExternal":true,"IsTextSubtitleStream":true}"""
        val before = list(streams(first = 1))
        val after = streams(arabic, first = 2)
        for (request in listOf(
            PlaybackPlanner.Request(id, TrackWish.Choice("source1", 2, 4, streams = before)),
            PlaybackPlanner.Request(id, TrackWish.Choice("source1", streams = before), playing = Media.StreamChoice(2, 4), startMs = 5_000),
        )) {
            item("""[{"Id":"source1","DefaultAudioStreamIndex":2,"MediaStreams":$after}]""")
            respond("""{"MediaSources":[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":$after}]}""")
            val p = plan(request)
            assertEquals(3 to 5, p.audio?.index to p.subtitle?.index)
            assertEquals(listOf("3", "5"), playbackInfoBodies(1).single().let { b -> listOf("AudioStreamIndex", "SubtitleStreamIndex").map { b[it]!!.jsonPrimitive.content } })
        }

        // Verlangt war die deutsche Tondatei daneben, und das Konto darf nicht umwandeln lassen: es entscheidet die Vorgabe, nicht die naechstliegende Spur
        fun dub(index: Int) = """{"Index":$index,"Type":"Audio","Language":"ger","IsExternal":true}"""
        val moved = streams(arabic, dub(1), first = 3)
        item("""[{"Id":"source1","DefaultAudioStreamIndex":3,"MediaStreams":$moved}]""")
        for (direct in listOf(false, true)) {
            respond("""{"MediaSources":[{"Id":"source1","SupportsDirectPlay":$direct,"SupportsDirectStream":$direct,"MediaStreams":$moved}]}""")
        }
        plan(PlaybackPlanner.Request(id, TrackWish.Choice("source1", 0, streams = list(streams(dub(0), first = 2)))))
        assertEquals(listOf(1, 3), playbackInfoBodies(2).map { it["AudioStreamIndex"]!!.jsonPrimitive.content.toInt() })
    }

    @Test fun grenzeDesServersUeberDasInternet() {
        item("""[{"Id":"source1","Bitrate":52000000,"SupportsDirectPlay":true,"MediaStreams":[]}]""")
        respond("""{"MediaSources":[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":[]}]}""")
        val p = plan(PlaybackPlanner.Request(id), network = Bitrate.Network(home = false, limitBps = 15_000_000))
        assertEquals(15_000_000L, p.bitrate.ceiling)
        assertFalse(p.home)
        assertEquals(15_000_000L, playbackInfoBodies(1).single()["MaxStreamingBitrate"]!!.jsonPrimitive.long)
    }

    /** Apple-App 122.1: die Wahl im Player gilt vor der Einstellung; ueber der Grenze des Servers gilt jede Wahl als "Automatisch" (genau die Grenze). */
    @Test fun qualitaetAusDemPlayerGiltVorDerEinstellung() {
        val remote = Bitrate.Network(home = false, limitBps = 15_000_000)
        fun ask(prefs: AppPrefs = AppPrefs(), quality: Int? = null): PlaybackPlanner.Plan {
            item("""[{"Id":"source1","Bitrate":52000000,"SupportsDirectPlay":true,"MediaStreams":[]}]""")
            respond("""{"MediaSources":[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":[]}]}""")
            return plan(PlaybackPlanner.Request(id), network = remote, prefs = prefs, quality = quality)
        }
        val chosen = ask(quality = 8)
        assertEquals(8_000_000L to 8, chosen.bitrate.ceiling to chosen.qualityMbps)
        assertEquals(8_000_000L, playbackInfoBodies(1).single()["MaxStreamingBitrate"]!!.jsonPrimitive.long)
        // "Automatisch" im Player hebt eine niedrige Einstellung fuer diese Wiedergabe auf
        val auto = ask(prefs = AppPrefs(maxBitrateMbps = 5), quality = 0)
        assertEquals(15_000_000L to 0, auto.bitrate.ceiling to auto.qualityMbps)
        // Ohne Wahl im Player gilt die Einstellung; liegt sie ueber der Grenze, bleibt es bei der Grenze
        assertEquals(5_000_000L, ask(prefs = AppPrefs(maxBitrateMbps = 5)).bitrate.ceiling)
        val above = ask(prefs = AppPrefs(maxBitrateMbps = 40))
        assertEquals(15_000_000L to 40, above.bitrate.ceiling to above.qualityMbps)
        assertEquals(15_000_000L, above.bitrate.serverLimit)
    }

    /** Apple-App 122.2: liegt der Eintrag schon mit seinen Mediendateien vor (Start einer Serie), fragt der Plan nicht noch einmal nach ihm. */
    @Test fun bekannterEintragOhneZweiteAnfrage() {
        val known = JellyJson.decodeFromString(BaseItem.serializer(),
            """{"Id":"$id","Name":"Folge","Type":"Episode","UserData":{"PlaybackPositionTicks":90000000},"MediaSources":[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":[]}]}""")
        val info = """{"PlaySessionId":"p9","MediaSources":[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":[]}]}"""
        respond(info)
        val p = plan(PlaybackPlanner.Request(id), known = known)
        assertEquals(1, server.requestCount)
        assertTrue(server.takeRequest().path.orEmpty().contains("/PlaybackInfo"))
        assertEquals("p9" to 9_000L, p.resolved.playSessionId to p.startMs)
        // Ohne Mediendateien oder fuer einen anderen Eintrag wird er wie immer geholt
        for (other in listOf(known.copy(mediaSources = emptyList()), known.copy(id = "fedcba9876543210fedcba9876543210"))) {
            val before = server.requestCount
            item("""[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":[]}]""")
            respond(info)
            plan(PlaybackPlanner.Request(id), known = other)
            assertEquals(before + 2, server.requestCount)
            playbackInfoBodies(1)
        }
    }

    @Test fun neukodierenWegenDerDatenrateFragtPassendeAufloesung() {
        val video = """{"Index":0,"Type":"Video","Codec":"hevc","Width":3840,"Height":2160,"RealFrameRate":60,"BitRate":62960000}"""
        item("""[{"Id":"source1","Bitrate":63000000,"SupportsDirectPlay":true,"MediaStreams":[$video]}]""")
        respond("""{"PlaySessionId":"p3","MediaSources":[{"Id":"source1","SupportsDirectPlay":false,"MediaStreams":[$video],
            "TranscodingUrl":"/videos/$id/master.m3u8?VideoCodec=hevc,h264&VideoBitrate=7360000&MaxHeight=1080&MaxFramerate=30&TranscodeReasons=ContainerBitrateExceedsLimit"}]}""")
        val p = plan(PlaybackPlanner.Request(id), network = Bitrate.Network(home = false, limitBps = 8_000_000))
        assertEquals(1080, p.limits?.height)
        assertEquals(30, p.limits?.framerate)
        assertEquals("p3", p.resolved.playSessionId)
        val ask = playbackInfoBodies(1).single() // eine Anfrage reicht: das Bild allein liegt ueber der Grenze
        fun general(b: JsonObject) = b["DeviceProfile"]!!.jsonObject["CodecProfiles"]!!.jsonArray.map { it.jsonObject }.lastOrNull { it["Codec"] == null }
        val conds = general(ask)!!["Conditions"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Height" to "1080", "VideoFramerate" to "30"), conds.map { it["Property"]!!.jsonPrimitive.content to it["Value"]!!.jsonPrimitive.content })
        assertEquals("Transcoding · Datenrate auf 7 Mbit/s", p.outlook.label)
    }

    /** Nur der Ton sprengt die Grenze (die Datei des Nutzers): Antworten des Servers der Reihe nach; dazu, was der Planer jeweils begrenzte. */
    private fun heavySound(vararg answers: String, video: Int = 10_500_000, force: Boolean = false, container: String = "mkv"): Pair<PlaybackPlanner.Plan, List<String>> {
        val streams = """[{"Index":0,"Type":"Video","Codec":"hevc","Width":3840,"Height":1608,"RealFrameRate":24,"BitRate":$video,"VideoRangeType":"DOVIWithHDR10"},
            {"Index":1,"Type":"Audio","Codec":"truehd","Channels":8,"IsDefault":true}]"""
        item("""[{"Id":"source1","Bitrate":18512000,"SupportsDirectPlay":true,"MediaStreams":$streams}]""")
        answers.forEachIndexed { i, query ->
            respond("""{"PlaySessionId":"p${i + 1}","MediaSources":[{"Id":"source1","Container":"$container","SupportsDirectPlay":false,"MediaStreams":$streams,
                "TranscodingUrl":"/videos/$id/master.m3u8?VideoCodec=hevc,h264&AudioCodec=aac&$query&TranscodeReasons=AudioCodecNotSupported,ContainerBitrateExceedsLimit"}]}""")
        }
        val p = runBlocking {
            PlaybackPlanner.plan(client, PlaybackPlanner.Request(id), AppPrefs(), PlaybackPlanner.Device(outputChannels = 8), "de",
                network = { Bitrate.Network(home = false, limitBps = 11_000_000) }, forceTranscode = force)
        }
        fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
        val asked = playbackInfoBodies(answers.size).map { b ->
            assertEquals(11_000_000L, b["MaxStreamingBitrate"]!!.jsonPrimitive.long)
            val profile = b["DeviceProfile"]!!.jsonObject
            val limits = profile["CodecProfiles"]!!.jsonArray.map { it.jsonObject }.filter { it["Codec"] == null }
                .flatMap { c -> c["Conditions"]!!.jsonArray.map { it.jsonObject }.map { "${it.s("Property")}<=${it.s("Value")}" } }
            (limits + "${profile["TranscodingProfiles"]!!.jsonArray[0].jsonObject.s("MaxAudioChannels")} Kanäle").joinToString(", ")
        }
        return p to asked
    }

    @Test fun wenigerTonHaeltDasBild() {
        val (p, asked) = heavySound("VideoBitrate=10552000&AudioBitrate=448000")
        assertEquals(listOf("AudioBitrate<=448000, 6 Kanäle"), asked)
        assertEquals(PlaybackRules.Limits(audioBitrate = 448_000, audioChannels = 6), p.limits)
        assertEquals("p1", p.resolved.playSessionId)
        assertTrue(p.resolved.url, p.resolved.url.contains("VideoBitrate=10552000&AudioBitrate=448000"))
        // Stuecklaenge: 3 s bei kopiertem Bild aus MKV, laenger bei MP4
        assertTrue(p.resolved.url, p.resolved.url.endsWith("&SegmentLength=3"))
        assertTrue(heavySound("VideoBitrate=10552000&AudioBitrate=448000", container = "mov").first.resolved.url.endsWith("&SegmentLength=12"))
        assertEquals("Direct Stream · Tonformat", p.outlook.label)
        // Zu wenig Platz fuer Mehrkanal: Stereo
        val (narrow, stereo) = heavySound("VideoBitrate=10744000&AudioBitrate=256000", video = 10_700_000)
        assertEquals(listOf("AudioBitrate<=256000, 2 Kanäle"), stereo)
        assertEquals("Direct Stream · Tonformat", narrow.outlook.label)
    }

    @Test fun ohneWirkungDiePassendeAufloesung() {
        val same = "VideoBitrate=10360000&AudioBitrate=640000"
        val (p, asked) = heavySound(same, "$same&MaxHeight=1440")
        assertEquals(listOf("AudioBitrate<=448000, 6 Kanäle", "Height<=1440, 8 Kanäle"), asked)
        assertEquals(PlaybackRules.Limits(height = 1440), p.limits)
        assertEquals("p2", p.resolved.playSessionId)
        assertFalse("neu kodiert: die Laenge des Servers", "SegmentLength" in p.resolved.url)
        assertEquals("Transcoding · Datenrate auf 11 Mbit/s", p.outlook.label)
        // Rueckfall nach einem Fehler: gleich die passende Aufloesung
        assertEquals(listOf("8 Kanäle", "Height<=1440, 8 Kanäle"), heavySound(same, "$same&MaxHeight=1440", force = true).second)
    }

    @Test fun stereoAusgabeWaehltDieStereoSpur() {
        val streams = """[{"Index":0,"Type":"Video","Codec":"h264"},
            {"Index":1,"Type":"Audio","Codec":"truehd","Channels":8,"Language":"ger","IsDefault":true},
            {"Index":2,"Type":"Audio","Codec":"aac","Channels":2,"Language":"ger"}]"""
        item("""[{"Id":"source1","SupportsDirectPlay":true,"DefaultAudioStreamIndex":1,"MediaStreams":$streams}]""")
        respond("""{"MediaSources":[{"Id":"source1","SupportsDirectPlay":true,"MediaStreams":$streams}]}""")
        val p = plan(PlaybackPlanner.Request(id), prefs = AppPrefs(audioLanguage = "de"))
        assertEquals(2, p.audio?.index)
        assertEquals(2, playbackInfoBodies(1).single()["AudioStreamIndex"]!!.jsonPrimitive.content.toInt())
    }

    // ---------- Was neben dem Plan kommt: Abschnitte, naechste Folge, Teile ----------

    private val series = "a".repeat(32)
    private val episode = JellyJson.decodeFromString(BaseItem.serializer(), """{"Id":"$id","Name":"Folge","Type":"Episode","SeriesId":"$series"}""")

    /** Nur die laufende Folge und die danach, ohne die fehlenden (Konto mit "Fehlende Episoden anzeigen"): sie haben keine Datei. */
    @Test fun naechsteFolgeIstEineVorhandene() {
        val next = "b".repeat(32)
        respond("""{"Items":[{"Id":"$id","Type":"Episode"},{"Id":"$next","Type":"Episode"}]}""")
        assertEquals(next, runBlocking { PlaybackPlanner.nextEpisode(client, episode) }?.id)
        val asked = server.takeRequest().requestUrl!!
        assertEquals("/jellyfin/Shows/$series/Episodes", asked.encodedPath)
        assertEquals(listOf(id, "2", "false"), listOf("startItemId", "limit", "isMissing").map(asked::queryParameter))
        // Die Detailseite, die Suche und die Seite einer Person nennen sie auch nicht: sie liessen sich dort antippen
        // (Person: zwei Abfragen, Filme und Serien getrennt von den Folgen)
        for ((count, ask) in listOf<Pair<Int, suspend () -> Any>>(1 to { client.getEpisodes(series, null) }, 1 to { client.getSeasons(series) },
            1 to { client.search("Folge") }, 2 to { client.getPersonItems(series) })) {
            repeat(count) { respond("""{"Items":[]}""") }
            runBlocking { ask() }
            repeat(count) {
                val url = server.takeRequest().requestUrl!!
                assertEquals(url.encodedPath, "false", url.queryParameter("isMissing"))
            }
        }
        // Nach der letzten Folge kommt keine
        respond("""{"Items":[{"Id":"$id","Type":"Episode"}]}""")
        assertNull(runBlocking { PlaybackPlanner.nextEpisode(client, episode) })
        // Auch "Abspielen" einer noch nicht angefangenen Serie startet die erste vorhandene
        server.takeRequest()
        respond("""{"Items":[]}""")
        respond("""{"Items":[{"Id":"$next","Type":"Season","IndexNumber":1}]}""")
        respond("""{"Items":[{"Id":"$id","Type":"Episode"}]}""")
        assertEquals(id, runBlocking { SeasonChoice.seriesTarget(client, series, full = true) }.episode?.id)
        repeat(2) { server.takeRequest() }
        val first = server.takeRequest().requestUrl!!
        assertEquals(listOf(next, "1", "false"), listOf("seasonId", "limit", "isMissing").map(first::queryParameter))
    }

    /** Jellyfin 12: es laeuft die Nebenfassung einer Folge (eigene Kennung), die Liste beginnt mit ihrer Folge. Danach kommt die naechste, nicht dieselbe. */
    @Test fun naechsteFolgeEinerNebenfassung() {
        val next = "b".repeat(32)
        respond("""{"Items":[{"Id":"${"c".repeat(32)}","Type":"Episode"},{"Id":"$next","Type":"Episode"}]}""")
        assertEquals(next, runBlocking { PlaybackPlanner.nextEpisode(client, episode) }?.id)
        respond("""{"Items":[]}""")
        assertNull("aeltere Server kennen sie nicht", runBlocking { PlaybackPlanner.nextEpisode(client, episode) })
    }

    /** Ein Fehler des Servers ist keine leere Antwort: bis 1.2.127 fehlte danach bis zum Ende des Titels, was gerade nicht kam. */
    @Test fun einFehlerIstKeineLeereAntwort() = runBlocking {
        val asks = listOf<suspend () -> Any?>({ PlaybackPlanner.segments(client, id) }, { PlaybackPlanner.nextEpisode(client, episode) }, { client.additionalParts(id) })
        for (ask in asks) {
            server.enqueue(MockResponse().setResponseCode(503))
            assertEquals(503, (runCatching { ask() }.exceptionOrNull() as? JellyfinError)?.status)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun nebenDemFilmFragtErBisZurAntwort() = runTest {
        fun status(code: Int) = JellyfinError("HTTP $code", code)
        val failures = ArrayDeque(listOf(JellyfinError("kein Netz", code = JellyfinError.Code.OFFLINE), status(503), status(500), IOException("abgerissen"), status(502)))
        val asked = mutableListOf<Long>()
        val answer = PlaybackPlanner.untilAnswered {
            asked += currentTime / 1000
            failures.removeFirstOrNull()?.let { throw it }
            "da"
        }
        assertEquals("da", answer)
        assertEquals("nach 3, 10 und 30 s, dann jede Minute", listOf(0L, 3L, 13L, 43L, 103L, 163L), asked)
        // Jede andere Ablehnung gilt: 404 heisst bei /MediaSegments, dass der Server keine Abschnitte kennt
        for (e in listOf(status(404), status(401), JellyfinError("nicht lesbar"))) {
            var tries = 0
            assertNull(PlaybackPlanner.untilAnswered<String> { tries++; throw e })
            assertEquals("$e", 1, tries)
        }
        // Ein anderer Eintrag oder Player zu: es fragt nicht weiter
        var tries = 0
        val job = launch { PlaybackPlanner.untilAnswered<String> { tries++; throw status(503) } }
        advanceTimeBy(5_000)
        assertEquals(2, tries)
        job.cancel()
        advanceTimeBy(300_000)
        assertEquals(2, tries)
    }
}

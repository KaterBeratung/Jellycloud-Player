package dev.jellycloud.player.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wiedergabe-Regeln. Geraeteprofil: die Faelle aus test/android-profile.test.js. Bild kopieren oder neu kodieren und "Wiedergabe" aus dem Plan:
 * BitrateRulesTests und MediaTagTests der Apple-App. Adressen: die Faelle der frueheren PlaybackTransportTest der Testfassung.
 */
class PlaybackRulesTest {
    // ---------- Geraeteprofil (test/android-profile.test.js) ----------

    private val phone = DeviceProfile.Caps(
        video = mapOf(
            "h264" to DeviceProfile.VideoCaps(4096, 2304, tenBit = false, hardware = true),
            "hevc" to DeviceProfile.VideoCaps(4096, 2304, tenBit = true, hardware = true),
            "vp9" to DeviceProfile.VideoCaps(4096, 2304, tenBit = true, hardware = true),
            "vp8" to DeviceProfile.VideoCaps(1920, 1080, tenBit = false, hardware = false),
            "av1" to DeviceProfile.VideoCaps(2048, 2048, tenBit = true, hardware = false),
        ),
        audio = setOf("ac3", "eac3"),
    )

    private fun direct(p: JsonObject) = p["DirectPlayProfiles"]!!.jsonArray[0].jsonObject
    private fun hls(p: JsonObject) = p["TranscodingProfiles"]!!.jsonArray[0].jsonObject
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun codec(p: JsonObject, c: String) = p["CodecProfiles"]!!.jsonArray.map { it.jsonObject }.firstOrNull { it["Codec"]?.jsonPrimitive?.content == c }
    private fun cond(cp: JsonObject?, prop: String) = cp?.get("Conditions")?.jsonArray?.map { it.jsonObject }?.firstOrNull { it.s("Property") == prop }

    @Test fun umwandelnHevcZuerst() {
        val p = DeviceProfile.build(400_000_000, 6, phone)
        assertEquals("hevc,h264", hls(p).s("VideoCodec"))
        assertEquals("ts", hls(p).s("Container"))
        assertEquals("6", hls(p).s("MaxAudioChannels"))
        assertEquals("aac,mp3,ac3,eac3", hls(p).s("AudioCodec"))
    }

    @Test fun ohneHevcNurH264() {
        val p = DeviceProfile.build(400_000_000, caps = phone.copy(video = mapOf("h264" to phone.video.getValue("h264"))))
        assertEquals("h264", hls(p).s("VideoCodec"))
        assertEquals("h264", direct(p).s("VideoCodec"))
    }

    @Test fun directPlayTon() {
        assertEquals("aac,mp3,opus,flac,vorbis,ac3,eac3", direct(DeviceProfile.build(400_000_000, caps = phone)).s("AudioCodec"))
        val tv = DeviceProfile.build(400_000_000, caps = phone.copy(audio = emptySet(), passthrough = setOf("ac3", "eac3", "dts", "truehd")))
        assertEquals("aac,mp3,opus,flac,vorbis,ac3,eac3,dts,truehd", direct(tv).s("AudioCodec"))
        val plain = DeviceProfile.build(400_000_000, caps = phone.copy(audio = emptySet()))
        assertEquals("aac,mp3,opus,flac,vorbis", direct(plain).s("AudioCodec"))
        assertEquals("aac,mp3", hls(plain).s("AudioCodec"))
    }

    @Test fun containerUndAv1() {
        val p = DeviceProfile.build(400_000_000, caps = phone)
        assertEquals("mp4,m4v,mov,mkv,webm,ts,mpegts,avi", direct(p).s("Container"))
        assertEquals("h264,hevc,vp9,vp8", direct(p).s("VideoCodec"))
        val hw = DeviceProfile.build(400_000_000, caps = phone.copy(video = phone.video + ("av1" to phone.video.getValue("av1").copy(hardware = true))))
        assertTrue("av1" in direct(hw).s("VideoCodec").split(','))
    }

    @Test fun grenzenDesDecoders() {
        val p = DeviceProfile.build(400_000_000, caps = phone)
        assertEquals("4096", cond(codec(p, "hevc"), "Width")!!.s("Value"))
        assertEquals("2304", cond(codec(p, "hevc"), "Height")!!.s("Value"))
        assertNull(cond(codec(p, "hevc"), "VideoBitDepth"))
        assertEquals("8", cond(codec(p, "h264"), "VideoBitDepth")!!.s("Value"))
        val old = DeviceProfile.build(400_000_000, caps = phone.copy(video = phone.video + ("hevc" to phone.video.getValue("hevc").copy(tenBit = false))))
        assertEquals("8", cond(codec(old, "hevc"), "VideoBitDepth")!!.s("Value"))
        for (cp in p["CodecProfiles"]!!.jsonArray) for (c in cp.jsonObject["Conditions"]!!.jsonArray) assertEquals("false", c.jsonObject.s("IsRequired"))
    }

    @Test fun dolbyVisionProfil5() {
        val p = DeviceProfile.build(400_000_000, caps = phone)
        assertEquals("NotEquals", cond(codec(p, "hevc"), "VideoRangeType")!!.s("Condition"))
        assertEquals("DOVI", cond(codec(p, "hevc"), "VideoRangeType")!!.s("Value"))
        assertNull(cond(codec(DeviceProfile.build(400_000_000, caps = phone.copy(dolbyVision = true)), "hevc"), "VideoRangeType"))
    }

    @Test fun ohneAngabenDesGeraets() {
        val raws = listOf(null, JsonObject(emptyMap()), JsonObject(mapOf("video" to JsonObject(emptyMap()))), JsonPrimitive("x"))
        for (raw in raws) {
            val p = DeviceProfile.build(400_000_000, caps = DeviceProfile.caps(raw))
            assertEquals("h264,hevc,vp9,vp8", direct(p).s("VideoCodec"))
            assertEquals("aac,mp3,opus,flac,vorbis", direct(p).s("AudioCodec"))
            assertEquals("hevc,h264", hls(p).s("VideoCodec"))
            assertNull(cond(codec(p, "hevc"), "VideoBitDepth"))
        }
        // Antwort des Geraets: nur echte Wahrheitswerte zaehlen, Zahlen werden gerundet
        val read = DeviceProfile.caps(JellyJson.parseToJsonElement(
            """{"video":{"h264":{"maxWidth":1920.4,"maxHeight":1080},"hevc":{"tenBit":true},"av1":{"hardware":false}},"audio":{"ac3":true,"dts":"true"},"passthrough":{"truehd":true},"dolbyVision":true}"""
        ))
        assertEquals(1920, read.video.getValue("h264").maxWidth)
        assertEquals(setOf("ac3"), read.audio)
        assertEquals(setOf("truehd"), read.passthrough)
        assertTrue(read.dolbyVision)
        assertFalse(read.video.getValue("av1").hardware)
    }

    @Test fun rueckfallNurH264UndAac() {
        val p = DeviceProfile.build(400_000_000, caps = phone, fallback = true)
        assertEquals("h264", hls(p).s("VideoCodec"))
        assertEquals("aac", hls(p).s("AudioCodec"))
    }

    @Test fun bitratenUndUntertitel() {
        val p = DeviceProfile.build(20_000_000, caps = phone, staticFloor = 400_000_000)
        assertEquals("20000000", p.s("MaxStreamingBitrate"))
        assertEquals("400000000", p.s("MaxStaticBitrate"))
        val subs = p["SubtitleProfiles"]!!.jsonArray.map { it.jsonObject }
        val embed = subs.filter { it.s("Method") == "Embed" }.map { it.s("Format") }
        for (f in listOf("pgssub", "dvdsub", "dvbsub", "ass", "srt", "mov_text")) assertTrue(f, f in embed)
        assertEquals(listOf("srt", "subrip", "vtt", "webvtt", "ass", "ssa"), subs.filter { it.s("Method") == "External" }.map { it.s("Format") })
    }

    @Test fun grenzenBeimNeukodieren() {
        val p = DeviceProfile.build(8_000_000, caps = phone, maxHeight = 1080, maxFramerate = 30)
        val all = p["CodecProfiles"]!!.jsonArray.map { it.jsonObject }.last { it["Codec"] == null }
        val conds = all["Conditions"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Height" to "1080", "VideoFramerate" to "30"), conds.map { it.s("Property") to it.s("Value") })
        assertTrue(conds.all { it.s("IsRequired") == "true" })
        assertTrue(DeviceProfile.build(8_000_000, caps = phone)["CodecProfiles"]!!.jsonArray.all { it.jsonObject["Codec"] != null })
    }

    // ---------- Adressen (fruehere PlaybackTransportTest) ----------

    @Test fun adressenHintermProxyBehaltenIhrenPfadEinmal() {
        val expected = "https://demo.invalid/jellyfin/Videos/1/index.m3u8?track=2"
        for (path in listOf("Videos/1", "/Videos/1", "/jellyfin/Videos/1", "https://demo.invalid/jellyfin/Videos/1")) {
            assertEquals(expected, PlaybackRules.absolute("https://demo.invalid/jellyfin", "$path/index.m3u8?api_key=example&track=2"))
        }
        assertEquals("http://h:8096/videos/x/master.m3u8?a=1", PlaybackRules.absolute("http://h:8096", "/videos/x/master.m3u8?ApiKey=t&a=1"))
    }

    @Test fun andererRechnerBekommtKeinToken() {
        for (url in listOf("//other.invalid/a", "http://demo.invalid/a", "https://demo.invalid:444/a", "https://x@demo.invalid/a")) {
            assertThrows(url, PlaybackProblem::class.java) { PlaybackRules.absolute("https://demo.invalid/jellyfin", url) }
        }
    }

    // ---------- Auswahl aus PlaybackInfo ----------

    private fun info(json: String) = JellyJson.decodeFromString(PlaybackInfoResponse.serializer(), json)

    @Test fun directPlayMitKennungenDerDatei() {
        val r = PlaybackRules.resolve(info("""{"PlaySessionId":"p1","MediaSources":[{"Id":"s1","SupportsDirectPlay":true,"ETag":"e1","MediaStreams":[]}]}"""),
            "https://demo.invalid/jellyfin", "film1", null, "dev1", false)
        assertTrue(r.direct)
        assertFalse(r.hls)
        assertEquals("https://demo.invalid/jellyfin/Videos/film1/stream?static=true&mediaSourceId=s1&deviceId=dev1&playSessionId=p1&tag=e1", r.url)
        assertEquals(PlaybackRules.Kind.DIRECT_PLAY, PlaybackRules.outlook(r).kind)
    }

    @Test fun hlsOhneTokenMitUntertitelAlsDatei() {
        val r = PlaybackRules.resolve(info("""{"PlaySessionId":"p2","MediaSources":[{"Id":"s1","SupportsDirectPlay":true,"SupportsDirectStream":true,
            "TranscodingUrl":"/videos/film1/master.m3u8?ApiKey=geheim&VideoCodec=hevc","MediaStreams":[
            {"Index":0,"Type":"Video","Codec":"hevc"},{"Index":3,"Type":"Subtitle","Codec":"subrip","Language":"ger","DeliveryMethod":"External","DeliveryUrl":"/Videos/film1/s1/Subtitles/3/0/Stream.vtt?api_key=geheim"},
            {"Index":4,"Type":"Subtitle","Codec":"pgssub","DeliveryMethod":"Encode"}]}]}"""),
            "https://demo.invalid", "film1", "s1", "dev1", forceTranscode = true)
        assertTrue(r.hls)
        assertFalse(r.direct)
        assertFalse(r.url, Regex("api_?key", RegexOption.IGNORE_CASE).containsMatchIn(r.url))
        assertEquals(1, r.external.size)
        assertEquals("https://demo.invalid/Videos/film1/s1/Subtitles/3/0/Stream.vtt", r.external[0].url)
        assertEquals("text/vtt", r.external[0].mime)
        // Ein gewaehlter Untertitel, der nicht als Datei kommt, steht im Bild
        assertEquals("Untertitel im Bild", PlaybackRules.outlook(r, subtitleBurnedIn = true).reason)
    }

    @Test fun ohneQuelleDerGrundDesServers() {
        val e = assertThrows(PlaybackProblem::class.java) { PlaybackRules.resolve(info("""{"MediaSources":[],"ErrorCode":"NotAllowed"}"""), "https://d.invalid", "f", null, "d", false) }
        assertEquals("Für diesen Titel fehlt die Wiedergabeberechtigung.", e.message)
        assertEquals("Der Server lässt zurzeit keinen weiteren Stream zu.", PlaybackRules.errorText("RateLimitExceeded"))
    }

    // ---------- Bild kopieren oder neu kodieren (BitrateRulesTests der Apple-App) ----------

    private fun answered(videoKbps: Int?, height: Int = 2160, fps: Double = 24.0, targetKbps: Int, reasons: String): MediaSource {
        val video = """{"Index":0,"Type":"Video","Codec":"hevc","Width":${height * 16 / 9},"Height":$height,"RealFrameRate":$fps${videoKbps?.let { ",\"BitRate\":${it * 1000}" } ?: ""}}"""
        val url = "/videos/x/master.m3u8?VideoCodec=hevc,h264&AudioCodec=aac&VideoBitrate=${targetKbps * 1000}&AudioBitrate=640000&TranscodeReasons=$reasons"
        return JellyJson.decodeFromString(MediaSource.serializer(),
            """{"Id":"s","Container":"mkv","MediaStreams":[$video,{"Index":1,"Type":"Audio","Codec":"truehd","Channels":6}],"TranscodingUrl":"$url"}""")
    }

    @Test fun schwererTonErzwingtKeinNeukodieren() {
        val source = answered(10_930, targetKbps = 14_360, reasons = "AudioCodecNotSupported,ContainerBitrateExceedsLimit")
        assertNull(PlaybackRules.fittingLimits(source))
        assertTrue(PlaybackRules.copiesVideo(source, listOf("AudioCodecNotSupported", "ContainerBitrateExceedsLimit"), 14_360_000.0))
    }

    @Test fun bildUeberDemZielBekommtPassendeAufloesung() {
        assertEquals(1440, PlaybackRules.fittingLimits(answered(62_960, targetKbps = 14_360, reasons = "AudioCodecNotSupported,ContainerBitrateExceedsLimit"))?.height)
        val low = PlaybackRules.fittingLimits(answered(62_960, fps = 60.0, targetKbps = 7_360, reasons = "ContainerBitrateExceedsLimit"))
        assertEquals(1080, low?.height)
        assertEquals(30, low?.framerate)
        assertEquals(1440, PlaybackRules.fittingLimits(answered(null, targetKbps = 14_360, reasons = "ContainerBitrateExceedsLimit"))?.height)
        assertEquals(1440, PlaybackRules.fittingLimits(answered(10_930, targetKbps = 14_360, reasons = "VideoCodecNotSupported,ContainerBitrateExceedsLimit"))?.height)
        // Ohne Grund "Datenrate" keine Grenzen
        assertNull(PlaybackRules.fittingLimits(answered(62_960, targetKbps = 14_360, reasons = "AudioCodecNotSupported")))
    }

    // ---------- "Wiedergabe" aus dem Plan (MediaTagTests der Apple-App) ----------

    private fun film(audio: String, channels: Int = 6) = JellyJson.decodeFromString(MediaSource.serializer(),
        """{"Id":"s","Container":"mkv","MediaStreams":[{"Index":0,"Type":"Video","Codec":"hevc","Width":3840,"Height":2160,"BitRate":30000000},
           {"Index":1,"Type":"Audio","Codec":"$audio","Channels":$channels,"IsDefault":true}]}""")

    private fun planned(source: MediaSource, query: String) =
        PlaybackRules.Resolved("http://server/videos/1/master.m3u8?$query", direct = false, hls = true, source = source, playSessionId = null, mediaSourceId = "s", external = emptyList())

    @Test fun wiedergabeAusDenGruendenDesServers() {
        val cases = listOf(
            "TranscodeReasons=ContainerNotSupported" to PlaybackRules.Kind.DIRECT_STREAM,
            "TranscodeReasons=AudioCodecNotSupported" to PlaybackRules.Kind.DIRECT_STREAM,
            "TranscodeReasons=ContainerNotSupported,AudioCodecNotSupported" to PlaybackRules.Kind.DIRECT_STREAM,
            "TranscodeReasons=VideoCodecNotSupported" to PlaybackRules.Kind.TRANSCODE,
            "TranscodeReasons=VideoRangeTypeNotSupported,AudioCodecNotSupported" to PlaybackRules.Kind.TRANSCODE,
            "TranscodeReasons=SubtitleCodecNotSupported" to PlaybackRules.Kind.TRANSCODE,
            "TranscodeReasons=ContainerBitrateExceedsLimit&VideoBitrate=7616000&AudioBitrate=384000" to PlaybackRules.Kind.TRANSCODE,
            "TranscodeReasons=ContainerBitrateExceedsLimit&VideoBitrate=40000000&AudioBitrate=384000" to PlaybackRules.Kind.DIRECT_STREAM,
            "TranscodeReasons=AudioCodecNotSupported&VideoBitrate=20000000" to PlaybackRules.Kind.TRANSCODE,
            "TranscodeReasons=ContainerNotSupported&VideoBitrate=20000000" to PlaybackRules.Kind.TRANSCODE,
        )
        val source = film("truehd", 8)
        for ((query, kind) in cases) {
            assertEquals(query, kind, PlaybackRules.outlook(planned(source, "VideoCodec=hevc,h264&AudioCodec=aac,ac3,eac3&$query")).kind)
        }
        assertEquals("Transcoding · Datenrate auf 8 Mbit/s",
            PlaybackRules.outlook(planned(source, "TranscodeReasons=ContainerBitrateExceedsLimit&VideoBitrate=7616000&AudioBitrate=384000")).label)
    }

    @Test fun wiedergabeOhneGenanntenGrund() {
        val source = film("eac3")
        val base = "AudioCodec=aac,ac3,eac3"
        assertEquals(PlaybackRules.Kind.DIRECT_STREAM, PlaybackRules.outlook(planned(source, "VideoCodec=hevc,h264&$base")).kind)
        assertEquals(PlaybackRules.Kind.TRANSCODE, PlaybackRules.outlook(planned(source, "VideoCodec=h264&$base")).kind)
        assertEquals(PlaybackRules.Kind.TRANSCODE, PlaybackRules.outlook(planned(source, "VideoCodec=hevc,h264&AllowVideoStreamCopy=false&$base")).kind)
        assertEquals(PlaybackRules.Kind.TRANSCODE, PlaybackRules.outlook(planned(source, "VideoCodec=hevc,h264&VideoBitrate=8000000&$base")).kind)
        assertEquals(PlaybackRules.Kind.TRANSCODE, PlaybackRules.outlook(planned(source, base)).kind)
        val direct = planned(source, "").copy(url = "http://server/Videos/1/stream?static=true", direct = true, hls = false)
        assertEquals(PlaybackRules.Kind.DIRECT_PLAY, PlaybackRules.outlook(direct).kind)
    }

    // ---------- Stueckelaenge ----------

    @Test fun keinWinzigerRestAmEnde() {
        val url = "https://s/videos/1/master.m3u8?VideoCodec=h264"
        // 30,016 s: bei 3 s und 6 s bliebe ein Rest von 16 ms
        assertEquals("$url&SegmentLength=4", PlaybackRules.avoidingTinyLastSegment(url, 30.016))
        assertEquals(url, PlaybackRules.avoidingTinyLastSegment(url, 30.0))
        assertEquals(url, PlaybackRules.avoidingTinyLastSegment(url, 31.5))
        assertEquals(url, PlaybackRules.avoidingTinyLastSegment("$url&SegmentLength=6", 30.016).removeSuffix("&SegmentLength=6"))
        assertEquals("https://s/videos/1/stream?static=true", PlaybackRules.avoidingTinyLastSegment("https://s/videos/1/stream?static=true", 30.016))
        assertEquals(url, PlaybackRules.avoidingTinyLastSegment(url, null))
    }

    // ---------- Angaben fuer den Player ----------

    @Test fun ueberspringenNachDenEinstellungen() {
        val json = JellyJson.parseToJsonElement(PlaybackRules.skipJson(AppPrefs(skipIntro = "auto", skipRecap = "button", skipPreview = "auto", skipDelay = 7))).jsonObject
        assertEquals("auto", json.s("intro"))
        assertEquals("button", json.s("outro"))
        // Rueckblick hat keinen Knopf: unbekannt faellt auf "Aus"
        assertEquals("off", json.s("recap"))
        assertEquals("auto", json.s("preview"))
        assertEquals("5", json.s("delay"))
        assertEquals("5", json.s("countdown"))
        assertEquals("10", json.s("creditsCountdown"))
        assertEquals("auto", PlaybackRules.videoFormat("quer"))
        assertEquals("fill", PlaybackRules.videoFormat("fill"))
    }

    @Test fun naechsteFolgeMitSpoilerschutz() {
        val next = BaseItem(id = "e2", name = "Zwei", type = "Episode", parentIndexNumber = 1, indexNumber = 2, overview = "Handlung",
            imageTags = ImageTags(primary = "tag1"))
        val open = JellyJson.parseToJsonElement(PlaybackRules.nextJson(next, "https://s/", false)!!).jsonObject
        assertEquals("S1 · E2", open.s("label"))
        assertEquals("https://s/Items/e2/Images/Primary?maxWidth=960&quality=85&tag=tag1", open.s("imageUrl"))
        val hidden = JellyJson.parseToJsonElement(PlaybackRules.nextJson(next, "https://s", true)!!).jsonObject
        assertEquals("", hidden.s("overview"))
        assertEquals("", hidden.s("imageUrl"))
        assertNull(PlaybackRules.nextJson(null, "https://s", false))
        assertEquals("Serie · S1:E2", PlaybackRules.subtitleLine(next.copy(seriesName = "Serie")))
        assertEquals("", PlaybackRules.subtitleLine(BaseItem(id = "m", name = "Film", type = "Movie")))
    }

    @Test fun tagsMitFertigenFarben() {
        val tags = listOf(MediaTag(MediaTag.Kind.DOLBY_VISION, "Dolby Vision"), MediaTag(MediaTag.Kind.NEUTRAL, "HEVC"))
        val json = JellyJson.parseToJsonElement(PlaybackRules.tagsJson(tags)) as JsonArray
        val dv = json[0].jsonObject
        assertEquals("true", dv.s("highlighted"))
        assertTrue(Regex("^#[0-9a-f]{6}$").matches(dv["fill"]!!.jsonArray[0].jsonPrimitive.content))
        assertEquals("false", json[1].jsonObject.s("highlighted"))
        assertNull(json[1].jsonObject["fill"])
    }

    @Test fun teileUndFassungenFuerDenPlayer() {
        val min = 60L * Ticks.PER_SECOND
        val first = BaseItem(id = "a", type = "Movie", runTimeTicks = 50 * min, partCount = 2, userData = UserData(played = true))
        val parts = MovieParts.create(first, listOf(BaseItem(id = "b", type = "Movie", runTimeTicks = 40 * min), BaseItem(id = "c", type = "Movie", runTimeTicks = 30 * min)))
        val list = JellyJson.parseToJsonElement(PlaybackRules.partsJson(parts, "b")!!) as JsonArray
        assertEquals(listOf("Teil 1", "Teil 2", "Teil 3"), list.map { it.jsonObject.s("label") })
        assertEquals(listOf("Gesehen", "Läuft", Format.runtime(30 * 60.0)), list.map { it.jsonObject.s("detail") })
        assertEquals(listOf("false", "true", "false"), list.map { it.jsonObject.s("current") })
        assertEquals("c", PlaybackRules.nextPartId(parts, "b"))
        assertNull("nach dem letzten Teil kommt keiner", PlaybackRules.nextPartId(parts, "c"))
        assertNull("ein fremder Eintrag hat keine Teile", PlaybackRules.partsJson(parts, "x"))
        assertNull(PlaybackRules.nextPartId(parts, "x"))
        assertNull(PlaybackRules.partsJson(null, "a"))

        fun video(w: Int, h: Int, codec: String, range: String? = null) = MediaStream(index = 0, type = "Video", codec = codec, width = w, height = h, videoRangeType = range)
        val movie = BaseItem(id = "m", type = "Movie", mediaSources = listOf(
            MediaSource(id = "s1", name = "4K", mediaStreams = listOf(video(3840, 2160, "hevc", "HDR10"))),
            MediaSource(id = "s2", name = "", mediaStreams = listOf(video(1920, 1080, "h264"))),
        ))
        val v = JellyJson.parseToJsonElement(PlaybackRules.versionsJson(movie, "s2")!!).jsonObject
        assertEquals("s2", v.s("current"))
        val rows = v["list"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("4K", "2"), rows.map { it.s("name") })
        assertEquals(listOf("4K · HDR10 · HEVC", "1080p · H.264"), rows.map { it.s("detail") })
        assertEquals("unbekannte Fassung: die erste", "s1", JellyJson.parseToJsonElement(PlaybackRules.versionsJson(movie, "zz")!!).jsonObject.s("current"))
        assertNull("eine Fassung: kein Knopf", PlaybackRules.versionsJson(movie.copy(mediaSources = movie.mediaSources!!.take(1)), "s1"))
    }

    /** Abschnitt "Qualitaet" im Menue des Players (Apple-App 122.1): "Automatisch" nennt die Grenze des Servers, darunter nur Stufen bis zu ihr. */
    @Test fun qualitaetFuerDenPlayer() {
        fun rows(json: String?) = JellyJson.parseToJsonElement(json!!).jsonObject["choices"]!!.jsonArray.map { it.jsonObject }
        fun current(json: String?) = JellyJson.parseToJsonElement(json!!).jsonObject.s("current")
        try {
            val open = PlaybackRules.qualityJson(0, 0, null, allowTranscode = true)
            assertEquals("0", current(open))
            assertEquals(listOf("Automatisch", "4K", "1080p hoch", "1080p", "720p", "480p"), rows(open).map { it.s("label") })
            assertEquals(listOf("", "40 Mbit/s", "20 Mbit/s", "8 Mbit/s", "4 Mbit/s", "2 Mbit/s"), rows(open).map { it.s("detail") })
            assertEquals(listOf("0", "40", "20", "8", "4", "2"), rows(open).map { it.s("mbps") })

            val limited = PlaybackRules.qualityJson(0, 0, 11_500_000, allowTranscode = true)
            assertEquals(listOf("Automatisch", "1080p", "720p", "480p"), rows(limited).map { it.s("label") })
            assertEquals("bis 11,5 Mbit/s", rows(limited)[0].s("detail"))
            assertEquals("bis 15 Mbit/s", rows(PlaybackRules.qualityJson(0, 0, 15_000_000, allowTranscode = true))[0].s("detail"))
            assertEquals("eine Grenze, die sich auf 0 rundet, wird nicht genannt", "", rows(PlaybackRules.qualityJson(0, 0, 40_000, allowTranscode = true))[0].s("detail"))

            // Eine Einstellung ausserhalb der Stufen steht als eigene Zeile da; ueber der Grenze gilt sie als "Automatisch"
            val setting = PlaybackRules.qualityJson(10, 10, 15_000_000, allowTranscode = true)
            assertEquals("10", current(setting))
            assertEquals("10 Mbit/s" to "Einstellung", rows(setting)[1].let { it.s("label") to it.s("detail") })
            val above = PlaybackRules.qualityJson(40, 40, 15_000_000, allowTranscode = true)
            assertEquals("0", current(above))
            assertEquals(listOf("0", "8", "4", "2"), rows(above).map { it.s("mbps") })

            // Im Player etwas anderes gewaehlt: die Zeile der Einstellung bleibt, der Weg zurueck fuehrt ueber sie
            val picked = PlaybackRules.qualityJson(4, 10, 15_000_000, allowTranscode = true)
            assertEquals("4", current(picked))
            assertEquals(listOf("0", "10", "8", "4", "2"), rows(picked).map { it.s("mbps") })
            assertEquals("Einstellung", rows(picked)[1].s("detail"))
            assertEquals("eine negative Einstellung gilt als Automatisch", listOf("0", "8", "4", "2"), rows(PlaybackRules.qualityJson(0, -1, 15_000_000, allowTranscode = true)).map { it.s("mbps") })

            assertNull("der Server darf nicht umwandeln: nichts zu waehlen", PlaybackRules.qualityJson(0, 0, 15_000_000, allowTranscode = false))

            UiLanguage.code = "en"
            val en = rows(PlaybackRules.qualityJson(10, 10, 11_500_000, allowTranscode = true))
            assertEquals(listOf("Automatic", "10 Mbit/s", "1080p", "720p", "480p"), en.map { it.s("label") })
            assertEquals(listOf("up to 11.5 Mbit/s", "Setting", "8 Mbit/s", "4 Mbit/s", "2 Mbit/s"), en.map { it.s("detail") })
            assertEquals("1080p high", rows(PlaybackRules.qualityJson(0, 0, null, allowTranscode = true))[2].s("label"))
        } finally {
            UiLanguage.code = "de"
        }
    }

    /** Direct Play: die Nummern der Spuren in der Datei fuer den Player, ohne die Untertitel aus Dateien daneben (FileTracks im Player-Modul). */
    @Test fun spurenDerDateiFuerDenPlayer() {
        val streams = listOf(
            MediaStream(index = 0, type = "Subtitle", isExternal = true),
            MediaStream(index = 1, type = "Video"),
            MediaStream(index = 3, type = "Audio"),
            MediaStream(index = 2, type = "Audio"),
            MediaStream(index = 4, type = "Subtitle"),
            MediaStream(index = 5, type = "Subtitle", isExternal = false),
        )
        assertEquals("""{"audio":[2,3],"subtitles":[4,5]}""", PlaybackRules.fileTracksJson(streams))
        assertEquals("""{"audio":[],"subtitles":[]}""", PlaybackRules.fileTracksJson(emptyList()))
    }

    @Test fun protokollOhneAdressenUndZugangsdaten() {
        val text = PlaybackLog.redact("GET https://media.example.org:8920/videos/1/master.m3u8?api_key=abc&x=1 Token=\"geheim\"")
        assertFalse(text, "media.example.org" in text)
        assertFalse(text, "abc" in text)
        assertFalse(text, "geheim" in text)
        assertTrue(text, "<server>" in text)
    }
}

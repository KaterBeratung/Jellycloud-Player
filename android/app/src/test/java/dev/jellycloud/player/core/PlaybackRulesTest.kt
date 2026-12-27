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
import java.nio.file.Files

/**
 * Wiedergabe-Regeln. Geraeteprofil: die Faelle aus test/android-profile.test.js. Bild kopieren oder neu kodieren und "Wiedergabe" aus dem Plan:
 * BitrateRulesTests und MediaTagTests der Apple-App. Adressen: die Faelle der frueheren PlaybackTransportTest der Testfassung.
 */
class PlaybackRulesTest {
    private companion object { const val HEAVY_SOUND = "AudioCodecNotSupported,ContainerBitrateExceedsLimit" }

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
        val p = DeviceProfile.build(8_000_000, caps = phone, limits = PlaybackRules.Limits(height = 1080, framerate = 30))
        val all = p["CodecProfiles"]!!.jsonArray.map { it.jsonObject }.last { it["Codec"] == null }
        val conds = all["Conditions"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Height" to "1080", "VideoFramerate" to "30"), conds.map { it.s("Property") to it.s("Value") })
        assertTrue(conds.all { it.s("IsRequired") == "true" })
        assertTrue(DeviceProfile.build(8_000_000, caps = phone)["CodecProfiles"]!!.jsonArray.all { it.jsonObject["Codec"] != null })
    }

    @Test fun grenzenFuerDenTon() {
        fun general(p: JsonObject) = p["CodecProfiles"]!!.jsonArray.map { it.jsonObject }.single { it["Codec"] == null }.toString()
        val limit = { bps: Int -> """{"Type":"VideoAudio","Conditions":[{"Condition":"LessThanEqual","Property":"AudioBitrate","Value":"$bps","IsRequired":true}]}""" }
        val less = DeviceProfile.build(11_000_000, 8, phone, limits = PlaybackRules.Limits(audioBitrate = 448_000))
        assertEquals(limit(448_000) to "8", general(less) to hls(less).s("MaxAudioChannels"))
        val stereo = DeviceProfile.build(11_000_000, 8, phone, limits = PlaybackRules.Limits(audioBitrate = 320_000, audioChannels = 2))
        assertEquals(limit(320_000) to "2", general(stereo) to hls(stereo).s("MaxAudioChannels"))
    }

    // ---------- Adressen (fruehere PlaybackTransportTest) ----------

    @Test fun adressenHintermProxyBehaltenIhrenPfadEinmal() {
        val expected = "https://demo.invalid/jellyfin/Videos/1/index.m3u8?track=2"
        for (path in listOf("Videos/1", "/Videos/1", "/jellyfin/Videos/1", "https://demo.invalid/jellyfin/Videos/1")) {
            assertEquals(expected, PlaybackRules.absolute("https://demo.invalid/jellyfin", "$path/index.m3u8?api_key=example&track=2"))
        }
        assertEquals("http://h:8096/videos/x/master.m3u8?a=1", PlaybackRules.absolute("http://h:8096", "/videos/x/master.m3u8?ApiKey=t&a=1"))
        assertEquals("http://[fd00::5]:8096/jf/videos/x", PlaybackRules.absolute("http://[fd00::5]:8096/jf", "/jf/videos/x"))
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

    /** Jellyfin benennt die Datei nach dem Codec: WebVTT heisst dort webvtt. Als SRT gelesen erschien davon nichts. */
    @Test fun artDerUntertiteldateiNachIhrerEndung() {
        val names = listOf("Stream.vtt", "Stream.webvtt", "Stream.WebVTT?ApiKey=x", "Stream.ass", "Stream.ssa", "Stream.srt", "Stream.subrip")
        assertEquals(listOf("text/vtt", "text/vtt", "text/vtt", "text/x-ssa", "text/x-ssa", "application/x-subrip", "application/x-subrip"),
            names.map { PlaybackRules.subtitleMime("https://demo.invalid/Videos/f/s/Subtitles/3/0/$it") })
    }

    @Test fun ohneQuelleDerGrundDesServers() {
        val e = assertThrows(PlaybackProblem::class.java) { PlaybackRules.resolve(info("""{"MediaSources":[],"ErrorCode":"NotAllowed"}"""), "https://d.invalid", "f", null, "d", false) }
        assertEquals("Für diesen Titel fehlt die Wiedergabeberechtigung.", e.message)
        assertEquals("Der Server lässt zurzeit keinen weiteren Stream zu.", PlaybackRules.errorText("RateLimitExceeded"))
    }

    // ---------- Bild kopieren oder neu kodieren (BitrateRulesTests der Apple-App) ----------

    /** Antwort des Servers fuer eine 4K-Datei; more: weitere Angaben der Adresse. */
    private fun answered(videoKbps: Int?, height: Int = 2160, fps: Double = 24.0, targetKbps: Int, reasons: String, more: String = ""): MediaSource {
        val video = """{"Index":0,"Type":"Video","Codec":"hevc","Width":${height * 16 / 9},"Height":$height,"RealFrameRate":$fps,"BitDepth":10,"VideoRangeType":"HDR10"${videoKbps?.let { ",\"BitRate\":${it * 1000}" } ?: ""}}"""
        val url = "/videos/x/master.m3u8?VideoCodec=hevc,h264&AudioCodec=aac&VideoBitrate=${targetKbps * 1000}&AudioBitrate=640000&TranscodeReasons=$reasons$more"
        return JellyJson.decodeFromString(MediaSource.serializer(),
            """{"Id":"s","Container":"mkv","MediaStreams":[$video,{"Index":1,"Type":"Audio","Codec":"truehd","Channels":6}],"TranscodingUrl":"$url"}""")
    }

    /** Dieselbe Datei an einer Grenze von 11 Mbit/s: das Bild (bit/s) und der Ton, dem Jellyfin zuerst seinen Teil gibt; channels: Tonspur, out: Ausgabe. */
    private fun split(video: Int, audio: Int = 640_000, channels: Int = 8, out: Int = 8): MediaSource {
        val url = "/videos/x/master.m3u8?VideoCodec=hevc,h264&AudioCodec=aac&AudioStreamIndex=1&VideoBitrate=${11_000_000 - audio}&AudioBitrate=$audio" +
            "&TranscodingMaxAudioChannels=$out&SubtitleMethod=Encode&TranscodeReasons=$HEAVY_SOUND"
        return JellyJson.decodeFromString(MediaSource.serializer(), """{"Id":"s","MediaStreams":[
            {"Index":0,"Type":"Video","Codec":"hevc","Width":3840,"Height":1608,"RealFrameRate":24,"BitRate":$video},
            {"Index":1,"Type":"Audio","Codec":"truehd","Channels":$channels}],"TranscodingUrl":"$url"}""")
    }

    @Test fun schwererTonErzwingtKeinNeukodieren() {
        val source = answered(10_930, targetKbps = 14_360, reasons = "AudioCodecNotSupported,ContainerBitrateExceedsLimit")
        assertNull(PlaybackRules.fittingLimits(source))
        assertTrue(PlaybackRules.copiesVideo(source))
        assertEquals(emptyList<PlaybackRules.Limits>(), PlaybackRules.alternatives(source))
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

    /** Dieselben Faelle wie test/transcode-rules.test.js: Datei 18,5 Mbit/s, Grenze 11; die Grenzen aufs Bit. */
    @Test fun nurDerTonSprengtDieGrenze() {
        fun asked(source: MediaSource) = PlaybackRules.alternatives(source).firstOrNull { it.audioBitrate != null }?.let { it.audioBitrate!! / 1000 to it.audioChannels }
        assertEquals(448 to 6, asked(split(10_500_000))) // der Fall des Nutzers: Ziel des Bildes 10360
        assertEquals(448 to null, asked(split(10_500_000, channels = 6)))
        assertEquals(448 to null, asked(split(10_500_000, audio = 768_000, channels = 6))) // E-AC3 5.1, das der Server uebernaehme
        // 7.1 ab 512 kbit/s, 5.1 ab 384, darunter Stereo ab 192, sonst ein kleineres Bild
        assertEquals(512 to null, asked(split(10_488_000)))
        assertEquals(448 to 6, asked(split(10_488_001)))
        assertEquals(384 to 6, asked(split(10_616_000)))
        assertEquals(320 to 2, asked(split(10_616_001)))
        assertEquals(192 to 2, asked(split(10_808_000)))
        assertNull(asked(split(10_808_001)))
        assertNull(asked(split(16_000_000))) // die Bildspur allein liegt ueber der Grenze
        // Ausgabe oder Spur in Stereo: nichts herunterzumischen
        assertNull(asked(split(10_500_000, audio = 384_000, out = 2))) // das Bild passt von sich aus
        assertEquals(256 to null, asked(split(10_700_000, audio = 384_000, out = 2)))
        assertEquals(320 to null, asked(split(10_616_001, channels = 2)))
    }

    @Test fun wenigerTonNurWennDerServerDasBildSonstKopierte() {
        val picture = PlaybackRules.Limits(height = 1440)
        val audio = PlaybackRules.Limits(audioBitrate = 448_000)
        val heavy = answered(10_500, targetKbps = 10_360, reasons = HEAVY_SOUND)
        assertEquals(listOf(audio, picture), PlaybackRules.alternatives(heavy))
        // Rueckfall nach einem Fehler: gerade dieses Bild liess sich nicht abspielen
        assertEquals(listOf(picture), PlaybackRules.alternatives(heavy, keepPicture = false))
        assertEquals(listOf(picture), PlaybackRules.alternatives(answered(null, targetKbps = 10_360, reasons = HEAVY_SOUND)))
        assertEquals(listOf(picture), PlaybackRules.alternatives(answered(10_500, targetKbps = 10_360, reasons = "VideoRangeTypeNotSupported,$HEAVY_SOUND")))
        assertEquals(emptyList<PlaybackRules.Limits>(), PlaybackRules.alternatives(answered(10_500, targetKbps = 10_360, reasons = "AudioCodecNotSupported")))
        // Ein Untertitel kommt ins Bild: der Server kodiert es neu, auch wenn die Datenrate passte, und nennt das nicht als Grund
        for (rate in listOf(9_000, 10_500)) {
            val burned = answered(rate, targetKbps = 10_360, reasons = HEAVY_SOUND, more = "&SubtitleStreamIndex=5&SubtitleMethod=Encode")
            assertFalse(PlaybackRules.copiesVideo(burned))
            assertEquals(listOf(picture), PlaybackRules.alternatives(burned))
        }
        // Weniger Ton zaehlt nur, wenn das Bild danach wirklich kopiert wird
        assertTrue(PlaybackRules.delivers(audio, answered(10_500, targetKbps = 10_552, reasons = HEAVY_SOUND)))
        assertFalse(PlaybackRules.delivers(audio, heavy))
        assertFalse(PlaybackRules.delivers(audio, null))
        assertTrue(PlaybackRules.delivers(picture, heavy))
        assertEquals(listOf("Ton bis 448 kbit/s", "Ton bis 448 kbit/s in 5.1", "Ton bis 320 kbit/s in Stereo", "Bild bis 1080p 30 fps"),
            listOf(audio, audio.copy(audioChannels = 6), PlaybackRules.Limits(audioBitrate = 320_000, audioChannels = 2), PlaybackRules.Limits(1080, 30)).map { it.label })
    }

    // ---------- Eine Anfrage statt zwei (1.2.120), dieselben Faelle wie test/transcode-rules.test.js ----------

    private fun foreseen(video: Int? = 10_500_000, codec: String = "truehd", channels: Int = 8, audio: Int = 4_500_000, total: Int? = 18_512_000, height: Int = 1608,
        fps: Int = 24, ceiling: Long = 11_000_000, out: Int = 8, copied: List<String> = listOf("aac", "mp3", "ac3", "eac3")): PlaybackRules.Limits? {
        val source = JellyJson.decodeFromString(MediaSource.serializer(), """{"Id":"s","Bitrate":$total,"MediaStreams":[
            {"Index":0,"Type":"Video","Codec":"hevc","Width":3840,"Height":$height,"RealFrameRate":$fps,"BitRate":$video},
            {"Index":1,"Type":"Audio","Codec":"$codec","Channels":$channels,"BitRate":$audio}]}""")
        return PlaybackRules.foreseen(source, ceiling, out, copied, 1)
    }

    @Test fun vorDerErstenAnfrageWasFeststeht() {
        fun sound(kbps: Int, channels: Int? = null) = PlaybackRules.Limits(audioBitrate = kbps * 1000, audioChannels = channels)
        assertEquals(sound(448, 6), foreseen())
        assertEquals(sound(448), foreseen(channels = 6))
        assertEquals(sound(256, 2), foreseen(10_700_000))
        assertEquals(sound(448), foreseen(codec = "eac3", channels = 6, audio = 768_000)) // die Spur passt nicht: kleiner als AAC
        assertEquals(PlaybackRules.Limits(height = 1440), foreseen(11_000_001, height = 2160))
        assertEquals(PlaybackRules.Limits(1080, 30), foreseen(50_000_000, height = 2160, fps = 60, ceiling = 8_000_000))
        assertNull(foreseen(12_000_000, height = 1080, ceiling = 8_000_000)) // schon klein genug
    }

    @Test fun vorDerErstenAnfrageNichtsAufVerdacht() {
        assertNull(foreseen(total = 11_000_000)) // die Datei liegt nicht ueber der Grenze
        assertNull(foreseen(10_360_000)) // passt neben 640 kbit/s Ton
        assertNull(foreseen(out = 2)) // passt neben 384 kbit/s in Stereo
        // AC-3 mit 320 kbit/s passt, wie es ist; wandelt der Server es um (kein Decoder dafuer), braucht es Stereo
        assertNull(foreseen(10_650_000, "ac3", 6, 320_000))
        assertEquals(PlaybackRules.Limits(audioBitrate = 320_000, audioChannels = 2), foreseen(10_650_000, "ac3", 6, 320_000, copied = listOf("aac", "mp3")))
        assertNull(foreseen(10_860_000, "dts", 1)) // zu wenig fuer guten Ton, aber das Bild kopierte der Server womoeglich trotzdem
        assertNull(foreseen(null))
        assertNull(foreseen(total = null))
    }

    @Test fun nachDerAntwortNurWasNochFehlt() {
        val picture = PlaybackRules.Limits(height = 1440)
        val less = PlaybackRules.Limits(audioBitrate = 448_000, audioChannels = 6)
        val copied = answered(10_500, targetKbps = 10_552, reasons = HEAVY_SOUND)
        assertEquals(emptyList<PlaybackRules.Limits?>(), PlaybackRules.followUps(less, copied))
        // Umsonst weniger Ton (Untertitel im Bild): die passende Aufloesung, zuletzt ohne Grenzen
        val burned = "&SubtitleStreamIndex=5&SubtitleMethod=Encode"
        assertEquals(listOf(picture, null), PlaybackRules.followUps(less, answered(10_500, targetKbps = 10_552, reasons = HEAVY_SOUND, more = burned)))
        assertEquals(listOf(null), PlaybackRules.followUps(less, answered(10_500, height = 1080, targetKbps = 10_552, reasons = HEAVY_SOUND, more = burned)))
        // Der Server laesst weniger zu, als die App weiss: noch weniger Ton, nie wieder mehr Kanaele
        fun strict(limit: Int, audio: Int, out: Int) = split(10_500_000, audio, out = out).let { it.copy(transcodingUrl = it.transcodingUrl!!.replace("VideoBitrate=${11_000_000 - audio}", "VideoBitrate=${limit - audio}")) }
        assertEquals(PlaybackRules.Limits(audioBitrate = 384_000, audioChannels = 6), PlaybackRules.followUps(less, strict(10_900_000, 448_000, 6)).first())
        val stereo = PlaybackRules.Limits(audioBitrate = 320_000, audioChannels = 2)
        assertEquals(PlaybackRules.Limits(audioBitrate = 256_000, audioChannels = 2), PlaybackRules.followUps(stereo, strict(10_760_000, 320_000, 2)).first())
        // Dieselbe Grenze noch einmal hilft nicht (der Server beachtet sie nicht); eine Aufloesung, die er schon einhaelt, auch nicht
        assertTrue(PlaybackRules.followUps(less, split(10_500_000)).none { it == less })
        assertEquals(emptyList<PlaybackRules.Limits?>(), PlaybackRules.followUps(picture, answered(16_000, targetKbps = 10_360, reasons = HEAVY_SOUND, more = "&MaxHeight=1440")))
        val slow = PlaybackRules.Limits(1080, 30)
        assertEquals(emptyList<PlaybackRules.Limits?>(), PlaybackRules.followUps(slow, answered(50_000, fps = 60.0, targetKbps = 7_360, reasons = HEAVY_SOUND, more = "&MaxHeight=1080&MaxFramerate=30")))
    }

    /**
     * Haelt das Bild eine Bedingung des Geraeteprofils nicht ein und liegt die Datei zugleich ueber der Datenrate, nennt Jellyfin 12.4 nur die Datenrate als
     * Grund; die Bedingung steht allein in der Adresse, und er kodiert neu (so gemessen: Handy ohne 10 Bit, Handy bis 1080p).
     */
    @Test fun bedingungDesGeraetsStehtNurInDerAdresse() {
        val all = "Unknown,SDR,HDR10,HLG,DOVIWithHDR10,HDR10Plus"
        val fine = "&MaxFramerate=23.976025&MaxWidth=4096&MaxHeight=2304&RequireAvc=false&SubtitleMethod=Encode&hevc-level=150&hevc-videobitdepth=10&hevc-rangetype=$all&h264-videobitdepth=8"
        assertTrue(PlaybackRules.copiesVideo(answered(10_500, targetKbps = 14_360, reasons = HEAVY_SOUND, more = fine)))
        for ((broken, height) in listOf("&MaxWidth=1920&MaxHeight=1088" to null, "&hevc-videobitdepth=8" to 1440, "&hevc-rangetype=Unknown,SDR" to 1440)) {
            val source = answered(10_500, targetKbps = 14_360, reasons = HEAVY_SOUND, more = broken)
            assertFalse(broken, PlaybackRules.copiesVideo(source))
            // Am Decoder bis 1080p liefert der Server ohnehin hoechstens 1080p: keine zweite Anfrage
            assertEquals(broken, listOfNotNull(height?.let { PlaybackRules.Limits(height = it) }), PlaybackRules.alternatives(source))
            assertEquals(broken, "Transcoding · Datenrate auf 15 Mbit/s", PlaybackRules.outlook(planned(source, source.transcodingUrl!!.substringAfter('?'))).label)
            // Weniger Ton hilft hier nicht
            assertTrue(broken, PlaybackRules.alternatives(answered(10_500, targetKbps = 10_360, reasons = HEAVY_SOUND, more = broken)).none { it.audioBitrate != null })
        }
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
        // Ein Untertitel, den der Server ins Bild bringt, auch ohne Angabe des Planers; der Grund ist er, nicht die Datenrate
        val burned = "SubtitleStreamIndex=5&SubtitleMethod=Encode&VideoBitrate=40000000&TranscodeReasons=ContainerBitrateExceedsLimit"
        assertEquals("Transcoding · Untertitel im Bild", PlaybackRules.outlook(planned(source, "VideoCodec=hevc,h264&$burned&$base")).label)
        val direct = planned(source, "").copy(url = "http://server/Videos/1/stream?static=true", direct = true, hls = false)
        assertEquals(PlaybackRules.Kind.DIRECT_PLAY, PlaybackRules.outlook(direct).kind)
    }

    // ---------- Stuecklaenge, dieselben Faelle wie test/transcode-rules.test.js ----------

    /** Eine Datei, deren Bild der Server kopiert, in diesem Behaelter (MP4 nennt Jellyfin `mov`). */
    private fun copied(container: String) = answered(10_930, targetKbps = 14_360, reasons = HEAVY_SOUND).copy(container = container)
    private val converted get() = answered(62_960, targetKbps = 7_360, reasons = "ContainerBitrateExceedsLimit")

    @Test fun stuecklaengeBeimNeukodieren() {
        assertEquals(4, PlaybackRules.pieceLength(converted, 30.016)) // bei 3 s und 6 s bliebe ein Rest von 16 ms
        for (runtime in listOf(30.0, 31.5, null, 0.0)) assertNull("$runtime s", PlaybackRules.pieceLength(converted, runtime))
        assertNull(PlaybackRules.pieceLength(answered(null, targetKbps = 14_360, reasons = "AudioCodecNotSupported"), 7200.0)) // Kopie unbekannt
    }

    @Test fun stuecklaengeBeiKopiertemBild() {
        for ((runtime, length) in listOf(7200.0 to 3, 901.52 to 3, null to 3, 7201.5 to 3, 30.016 to 4, 60.1 to 3)) assertEquals("MKV, $runtime s", length, PlaybackRules.pieceLength(copied("mkv"), runtime))
        for ((runtime, length) in listOf(7200.0 to 12, 7199.0 to 12, 901.52 to 21, 5400.5 to 14, 8.0 to 12, null to 12)) assertEquals("MP4, $runtime s", length, PlaybackRules.pieceLength(copied("mov"), runtime))
        // Von mehreren passenden Laengen die, bei der bis zur Startstelle am wenigsten zu laden ist: bei 901,52 s gehen 21, 22 und 24 s
        for ((start, length) in listOf(0.0 to 21, 395.0 to 24, 441.0 to 21, 440.0 to 22, 480.0 to 24)) assertEquals("ab $start s", length, PlaybackRules.pieceLength(copied("mov"), 901.52, start))
        assertEquals("MKV: gleich, wo es beginnt", 3, PlaybackRules.pieceLength(copied("mkv"), 901.52, 395.0))
        for (i in 0 until 1228) {
            val runtime = 25 + i * 7.31
            val length = PlaybackRules.pieceLength(copied("ts"), runtime)!!
            val rest = runtime % length
            assertTrue("$runtime s: Stuecke von $length s, Rest $rest s", length in 12..24 && (rest < 0.001 || rest >= 8.5))
        }
    }

    @Test fun stuecklaengeStehtInDerAdresse() {
        val url = "https://s/videos/1/master.m3u8?VideoCodec=h264"
        assertEquals("$url&SegmentLength=3", PlaybackRules.withPieceLength(url, copied("mkv"), 7200.0))
        assertEquals("https://s/videos/1/master.m3u8?SegmentLength=12", PlaybackRules.withPieceLength("https://s/videos/1/master.m3u8", copied("mov"), 7200.0))
        assertEquals("$url&SegmentLength=3#t=1", PlaybackRules.withPieceLength("$url#t=1", copied("mkv"), 7200.0))
        assertEquals("$url&SegmentLength=6", PlaybackRules.withPieceLength("$url&SegmentLength=6", copied("mkv"), 7200.0)) // eine Vorgabe des Servers bleibt
        assertEquals(url, PlaybackRules.withPieceLength(url, converted, 7200.0))
        assertEquals("https://s/videos/1/stream?static=true", PlaybackRules.withPieceLength("https://s/videos/1/stream?static=true", copied("mkv"), 7200.0))
    }

    /** Nur dann nimmt der Player die Zeit aus dem Strom statt aus der Liste (FilmTimeHls). */
    @Test fun ungefaehreStuecke() {
        assertTrue(PlaybackRules.loosePieces(copied("mov")))
        assertTrue(PlaybackRules.loosePieces(copied("avi")))
        assertFalse("MKV: die Liste stimmt", PlaybackRules.loosePieces(copied("mkv")))
        assertFalse("neu kodiert: die Liste stimmt", PlaybackRules.loosePieces(converted.copy(container = "mov")))
        for (own in listOf("ts", "m2ts", "MPEG")) assertFalse("$own: eigene Uhr", PlaybackRules.loosePieces(copied(own)))
    }
    // ---------- Spurwahl nach Sprache, dieselben Faelle wie test/profile.test.js und test/audio-output.test.js ----------

    private fun track(index: Int, type: String, language: String, channels: Int? = null, title: String? = null, default: Boolean = false, forced: Boolean = false, sdh: Boolean = false) =
        MediaStream(index = index, type = type, language = language, channels = channels, title = title, isDefault = default, isForced = forced, isHearingImpaired = sdh)

    private fun pick(source: MediaSource, audio: String? = null, mode: String? = null, subtitle: String? = null, ui: String = "de", out: Int? = null) =
        Media.pickStreams(source, Media.StreamPrefs(audio, mode, subtitle), ui, out)

    @Test fun spurwahlNachSprache() {
        val s = MediaSource(id = "s", defaultAudioStreamIndex = 1, defaultSubtitleStreamIndex = -1, mediaStreams = listOf(
            track(1, "Audio", "eng", 8, default = true), track(2, "Audio", "ger", 6), track(3, "Audio", "ger", 2),
            track(4, "Subtitle", "eng"), track(5, "Subtitle", "ger"), track(6, "Subtitle", "ger", forced = true),
        ))
        assertEquals("ohne Vorgaben gilt der Server", Media.StreamChoice(1, -1), pick(s, "server", "server"))
        assertEquals("bei mehreren die mit mehr Kanaelen", 2, pick(s, "de").audioIndex)
        assertEquals("ohne passende Spur bleibt die Vorgabe", 1, pick(s, "fr").audioIndex)
        assertEquals("Stereo-Ausgabe: die Stereo-Spur derselben Sprache", 3, pick(s, "de", out = 2).audioIndex)
        assertEquals(-1, pick(s, mode = "off").subtitleIndex)
        assertEquals(6, pick(s, mode = "forced", subtitle = "de").subtitleIndex)
        assertEquals("volle vor erzwungenen", 5, pick(s, mode = "always", subtitle = "de").subtitleIndex)
        assertEquals("Ton ist Englisch: volle", 5, pick(s, mode = "smart", subtitle = "de").subtitleIndex)
        assertEquals("Ton ist schon Deutsch: nur erzwungene", 6, pick(s, "de", "smart", "de").subtitleIndex)
        assertEquals("keine passende Sprache", -1, pick(s, mode = "always", subtitle = "fr").subtitleIndex)
    }

    @Test fun zusatzspurenStehenHintenAn() {
        val s = MediaSource(id = "s", defaultAudioStreamIndex = 1, mediaStreams = listOf(
            track(1, "Audio", "eng", 6, default = true), track(2, "Audio", "ger", 6, title = "Hörfilmfassung"), track(3, "Audio", "ger", 6, title = "Regiekommentar"),
            track(4, "Audio", "ger", 2), track(5, "Subtitle", "ger", sdh = true), track(6, "Subtitle", "ger", title = "Deutsch (SDH)"), track(7, "Subtitle", "ger"),
        ))
        assertEquals("die Hauptspur, auch mit weniger Kanaelen", 4, pick(s, "de").audioIndex)
        assertEquals("volle Untertitel vor denen fuer Hoergeschaedigte", 7, pick(s, mode = "always").subtitleIndex)
        val only = s.copy(mediaStreams = s.mediaStreams!!.filter { it.index != 4 && it.index != 7 })
        assertEquals("gibt es nichts anderes in der Sprache, bleibt sie", Media.StreamChoice(2, 5), pick(only, "de", "always"))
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
        assertEquals("Serie · S1 · E2", PlaybackRules.subtitleLine(next.copy(seriesName = "Serie")))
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
        fun rows(json: String) = JellyJson.parseToJsonElement(json).jsonObject["choices"]!!.jsonArray.map { it.jsonObject }
        fun current(json: String) = JellyJson.parseToJsonElement(json).jsonObject.s("current")
        try {
            val open = PlaybackRules.qualityJson(0, 0, null)
            assertEquals("0", current(open))
            assertEquals(listOf("Automatisch", "4K", "1080p hoch", "1080p", "720p", "480p"), rows(open).map { it.s("label") })
            assertEquals(listOf("", "40 Mbit/s", "20 Mbit/s", "8 Mbit/s", "4 Mbit/s", "2 Mbit/s"), rows(open).map { it.s("detail") })
            assertEquals(listOf("0", "40", "20", "8", "4", "2"), rows(open).map { it.s("mbps") })

            val limited = PlaybackRules.qualityJson(0, 0, 11_500_000)
            assertEquals(listOf("Automatisch", "1080p", "720p", "480p"), rows(limited).map { it.s("label") })
            assertEquals("bis 11,5 Mbit/s", rows(limited)[0].s("detail"))
            assertEquals("bis 15 Mbit/s", rows(PlaybackRules.qualityJson(0, 0, 15_000_000))[0].s("detail"))
            assertEquals("eine Grenze, die sich auf 0 rundet, wird nicht genannt", "", rows(PlaybackRules.qualityJson(0, 0, 40_000))[0].s("detail"))

            // Eine Einstellung ausserhalb der Stufen steht als eigene Zeile da; ueber der Grenze gilt sie als "Automatisch"
            val setting = PlaybackRules.qualityJson(10, 10, 15_000_000)
            assertEquals("10", current(setting))
            assertEquals("10 Mbit/s" to "Einstellung", rows(setting)[1].let { it.s("label") to it.s("detail") })
            val above = PlaybackRules.qualityJson(40, 40, 15_000_000)
            assertEquals("0", current(above))
            assertEquals(listOf("0", "8", "4", "2"), rows(above).map { it.s("mbps") })

            // Im Player etwas anderes gewaehlt: die Zeile der Einstellung bleibt, der Weg zurueck fuehrt ueber sie
            val picked = PlaybackRules.qualityJson(4, 10, 15_000_000)
            assertEquals("4", current(picked))
            assertEquals(listOf("0", "10", "8", "4", "2"), rows(picked).map { it.s("mbps") })
            assertEquals("Einstellung", rows(picked)[1].s("detail"))
            assertEquals("eine negative Einstellung gilt als Automatisch", listOf("0", "8", "4", "2"), rows(PlaybackRules.qualityJson(0, -1, 15_000_000)).map { it.s("mbps") })

            UiLanguage.code = "en"
            val en = rows(PlaybackRules.qualityJson(10, 10, 11_500_000))
            assertEquals(listOf("Automatic", "10 Mbit/s", "1080p", "720p", "480p"), en.map { it.s("label") })
            assertEquals(listOf("up to 11.5 Mbit/s", "Setting", "8 Mbit/s", "4 Mbit/s", "2 Mbit/s"), en.map { it.s("detail") })
            assertEquals("1080p high", rows(PlaybackRules.qualityJson(0, 0, null))[2].s("label"))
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
        val file = JellyJson.parseToJsonElement(PlaybackRules.fileTracksJson(streams)).jsonObject
        assertEquals("[2,3]", file["audio"].toString())
        assertEquals("[4,5]", file["subtitles"].toString())
        assertEquals("""{"audio":[],"subtitles":[],"names":{"audio":[],"subtitles":[]}}""", PlaybackRules.fileTracksJson(emptyList()))
        // Namen aller Spuren fuer das Menue, auch der Untertitel aus Dateien daneben
        assertEquals(listOf("audio" to listOf("3", "2"), "subtitles" to listOf("0", "4", "5")),
            file["names"]!!.jsonObject.map { (kind, rows) -> kind to rows.jsonArray.map { it.jsonObject["index"].toString() } })
    }

    /** Blendet die Bibliothek eingebettete Untertitel aus, fehlt ihre Nummer: ein Platzhalter haelt ihre Stelle, sonst passte keine Spur mehr zu ihrer Nummer. */
    @Test fun platzhalterFuerAusgeblendeteUntertitel() {
        fun numbers(vararg streams: MediaStream) = JellyJson.parseToJsonElement(PlaybackRules.fileTracksJson(streams.toList())).jsonObject["subtitles"].toString()
        fun sub(index: Int, external: Boolean = false) = MediaStream(index = index, type = "Subtitle", isExternal = external)
        val film = arrayOf(MediaStream(index = 1, type = "Video"), MediaStream(index = 2, type = "Audio"))
        assertEquals("[3,null,5]", numbers(*film, sub(3), sub(5)))
        assertEquals("[null,4]", numbers(*film, sub(4)))
        assertEquals("eine Datei daneben ist keine Luecke, vor und nach dem Film", "[3,4]", numbers(sub(0, external = true), *film, sub(3), sub(4), sub(6, external = true)))
    }

    /** Die Zeilen im Menue heissen wie auf der Detailseite: die Sprache der Oberflaeche, darunter Format und Besonderheiten, nie der englische Text des Servers. */
    @Test fun spurnamenImMenueDesPlayers() {
        val streams = listOf(
            MediaStream(index = 1, type = "Audio", language = "ger", codec = "eac3", channels = 6, displayTitle = "German - Dolby Digital+ - 5.1 - Default", isDefault = true),
            MediaStream(index = 2, type = "Audio", codec = "aac", channels = 2, displayTitle = "AAC - Stereo"),
            MediaStream(index = 3, type = "Subtitle", language = "eng", codec = "subrip", displayTitle = "English - SUBRIP", isForced = true),
        )
        val server = JellyJson.parseToJsonElement(PlaybackRules.tracksJson(streams)).jsonObject
        fun rows(list: String) = server[list]!!.jsonArray.map { r -> r.jsonObject.let { "${it["index"]}: ${it.s("label")} / ${it.s("detail")}" } }
        assertEquals(listOf("1: Deutsch / Dolby Digital Plus · 5.1 · Standard", "2: Ton 2 / AAC · Stereo"), rows("audio"))
        assertEquals(listOf("3: Englisch / SRT · Erzwungen"), rows("subtitles"))
        val names = JellyJson.parseToJsonElement(PlaybackRules.fileTracksJson(streams)).jsonObject["names"]
        assertEquals("Direct Play zeigt dieselben Zeilen", server, names)
    }

    @Test fun protokollOhneAdressenUndZugangsdaten() {
        val text = PlaybackLog.redact("GET https://media.example.org:8920/videos/1/master.m3u8?api_key=abc&x=1 Token=\"geheim\"")
        assertFalse(text, "media.example.org" in text)
        assertFalse(text, "abc" in text)
        assertFalse(text, "geheim" in text)
        assertTrue(text, "<server>" in text)
        // Fehlermeldungen nennen den Server auch ohne "https://" davor
        val hosts = listOf("media.example.org")
        assertEquals("Unable to resolve host \"<server>\"", PlaybackLog.redact("Unable to resolve host \"Media.example.org\"", hosts))
        assertEquals("Failed to connect to <server>", PlaybackLog.redact("Failed to connect to media.example.org/192.168.1.5:8096", hosts).replace("<server>/<server>", "<server>"))
        assertEquals("<server>, <server>, <server>", PlaybackLog.redact("[2001:db8::1]:8096, fd00::5, 2001:db8:0:1:1:1:1:1"))
        val harmless = "SSL routines::certificate verify failed, media3 1.11.1, bei 34 von 5400 s, 00:12:34.5"
        assertEquals(harmless, PlaybackLog.redact(harmless, hosts))
    }

    @Test fun protokollOhneNamenDesServersAuchNachDemWechselDerAdresse() {
        val dir = Files.createTempDirectory("jc-log").toFile()
        try {
            var server: String? = "https://aussen.example.org"
            val log = PlaybackLog(dir, server = { server })
            log.begin("Art Movie")
            log.note("fehler", "Unable to resolve host \"aussen.example.org\"")
            server = "http://kiste:8096/jellyfin"
            log.note("fehler", "Failed to connect to kiste")
            log.note("fehler", "timeout aussen.example.org")
            log.flush()
            val all = log.file!!.readText()
            assertFalse(all, "example.org" in all || "kiste" in all)
            assertEquals(all, 3, Regex("<server>").findAll(all).count())
        } finally {
            dir.deleteRecursively()
        }
    }
}

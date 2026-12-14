package dev.jellycloud.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Faelle aus test/media-tags.test.js der Windows-App (dort aus MediaTagTests.swift der Apple-App): Windows und Android rechnen gleich. */
class MediaTagsTest {
    private fun a(codec: String, channels: Int = 6, profile: String? = null, spatial: String? = null, title: String? = null, display: String? = null,
                  index: Int = 1, isDefault: Boolean = true) =
        MediaStream(index = index, type = "Audio", codec = codec, channels = channels, profile = profile, audioSpatialFormat = spatial, title = title,
            displayTitle = display, isDefault = isDefault)

    private fun v(w: Int = 3840, h: Int = 2160, codec: String = "hevc", range: String? = null, rangeType: String? = null) =
        MediaStream(index = 0, type = "Video", codec = codec, width = w, height = h, videoRange = range, videoRangeType = rangeType)

    private fun kind(s: MediaStream) = Media.premiumAudio(s)?.kind
    private fun src(vararg streams: MediaStream) = MediaSource(id = "s", mediaStreams = streams.toList())
    private fun texts(list: List<MediaTag>) = list.map { it.text }

    @Test fun atmosNurMitNachweis() {
        assertEquals(Media.PremiumAudioKind.TRUEHD, kind(a("truehd", 8)))
        assertNull(kind(a("eac3")))
        assertEquals(Media.PremiumAudioKind.ATMOS, kind(a("truehd", 8, spatial = "DolbyAtmos")))
        assertEquals(Media.PremiumAudioKind.ATMOS, kind(a("eac3", spatial = "DolbyAtmos")))
        assertEquals(Media.PremiumAudioKind.ATMOS, kind(a("truehd", 8, profile = "Dolby TrueHD + Dolby Atmos")))
        assertEquals(Media.PremiumAudioKind.ATMOS, kind(a("eac3", profile = "Dolby Digital Plus + Dolby Atmos")))
    }

    @Test fun nameIstKeinNachweis() {
        assertNull(kind(a("eac3", title = "Atmos Mix", display = "Deutsch - Atmos Mix - 5.1")))
        assertEquals(Media.PremiumAudioKind.TRUEHD, kind(a("truehd", 8, title = "TrueHD Atmos 7.1", display = "TrueHD Atmos 7.1")))
        assertEquals(Media.PremiumAudioKind.DTSHDMA, kind(a("dts", profile = "DTS-HD MA", title = "DTS:X", display = "DTS:X")))
        assertFalse(Media.audioLabel(a("eac3", display = "Deutsch - Atmos Mix - 5.1"))!!.atmos)
        assertFalse(Media.audioLabel(a("dts", profile = "DTS-HD MA", display = "DTS:X"))!!.dtsx)
    }

    @Test fun atmosNurAufPassendemCodec() {
        assertNull(kind(a("aac", spatial = "DolbyAtmos")))
        assertNull(kind(a("ac3", profile = "Dolby Atmos")))
    }

    @Test fun dtsXNurMitNachweis() {
        assertEquals(Media.PremiumAudioKind.DTSHDMA, kind(a("dts", 8, profile = "DTS-HD MA")))
        assertEquals(Media.PremiumAudioKind.DTSX, kind(a("dts", 8, profile = "DTS-HD MA", spatial = "DTSX")))
        assertEquals(Media.PremiumAudioKind.DTSX, kind(a("dts", 8, profile = "DTS-HD MA + DTS:X")))
    }

    @Test fun verlustfreiUndGewoehnlich() {
        for (p in listOf("DTS", "DTS-HD HRA", "DTS-ES", null)) assertNull("DTS $p", kind(a("dts", profile = p)))
        assertNull("Matrix ist kein Master Audio", kind(a("dts", profile = "DTS-ES Matrix")))
        assertEquals(Media.PremiumAudioKind.DTSHDMA, kind(a("dts", profile = "DTS-HD Master Audio")))
        assertEquals(Media.PremiumAudio(Media.PremiumAudioKind.FLAC, "FLAC"), Media.premiumAudio(a("flac", 2)))
        assertEquals(Media.PremiumAudio(Media.PremiumAudioKind.LPCM, "LPCM"), Media.premiumAudio(a("pcm_s24le", 2)))
        assertEquals(Media.PremiumAudio(Media.PremiumAudioKind.LPCM, "LPCM"), Media.premiumAudio(a("pcm_bluray")))
        assertNull(kind(a("pcm_mulaw", 1)))
        assertNull(kind(a("pcm_alaw", 1)))
        assertEquals("ALAC", Media.premiumAudio(a("alac", 2))?.text)
        for (plain in listOf("aac", "ac3", "eac3", "mp3", "opus", "vorbis")) assertNull(plain, kind(a(plain)))
        assertFalse(Media.audioLabel(a("dts", profile = "DTS-ES Matrix"))!!.lossless)
        assertTrue(Media.audioLabel(a("pcm_s16le"))!!.lossless)
        assertFalse(Media.audioLabel(a("pcm_mulaw"))!!.lossless)
    }

    @Test fun dolbyVisionInvalid() {
        fun vr(t: String, r: String) = MediaStream(index = 0, type = "Video", videoRangeType = t, videoRange = r, width = 3840, height = 2160)
        assertEquals("HDR", Media.hdrLabel(vr("DOVIInvalid", "HDR"))?.label)
        assertNull(Media.hdrLabel(vr("DOVIInvalid", "SDR")))
        assertEquals("Dolby Vision", Media.hdrLabel(vr("DOVIWithSDR", "SDR"))?.label)
        assertEquals("Dolby Vision", Media.hdrLabel(vr("DOVIWithEL", "HDR"))?.label)
        assertEquals("Dolby Vision", Media.hdrLabel(vr("DOVIWithHDR10", "HDR"))?.label)
    }

    @Test fun aufloesung() {
        for ((w, h, text, premium) in listOf(
            listOf(3840, 2160, "4K", true), listOf(3840, 1600, "4K", true), listOf(1920, 1080, "HD", false), listOf(1920, 800, "HD", false),
            listOf(2560, 1440, "1440p", false), listOf(1280, 720, "720p", false), listOf(720, 576, "SD", false),
        )) {
            val t = MediaTags.resolution(w as Int, h as Int)!!
            assertEquals(text, t.text)
            assertEquals("${w}x$h", premium, t.highlighted)
            assertEquals(premium, t.kind == MediaTag.Kind.UHD)
        }
        assertNull(MediaTags.resolution(null, null))
    }

    @Test fun genauEinHdrFormat() {
        for ((rangeType, kind, text) in listOf(
            Triple("DOVI", MediaTag.Kind.DOLBY_VISION, "Dolby Vision"), Triple("DOVIWithHDR10", MediaTag.Kind.DOLBY_VISION, "Dolby Vision"),
            Triple("DOVIWithHDR10Plus", MediaTag.Kind.DOLBY_VISION, "Dolby Vision"), Triple("DOVIWithHLG", MediaTag.Kind.DOLBY_VISION, "Dolby Vision"),
            Triple("HDR10Plus", MediaTag.Kind.HDR10_PLUS, "HDR10+"), Triple("HDR10", MediaTag.Kind.HDR10, "HDR10"), Triple("HLG", MediaTag.Kind.HLG, "HLG"),
            Triple(null, MediaTag.Kind.HDR, "HDR"),
        )) {
            val hdr = MediaTags.source(src(v(range = "HDR", rangeType = rangeType))).filter { it.group == MediaTag.Group.PREMIUM_VIDEO && it.kind != MediaTag.Kind.UHD }
            assertEquals(rangeType.toString(), listOf(kind to text), hdr.map { it.kind to it.text })
        }
        val sdr = MediaTags.source(src(v(1920, 1080, "h264", "SDR", "SDR"), a("aac", 2)))
        assertEquals(listOf("HD", "H.264", "AAC", "Stereo"), texts(sdr))
        assertTrue(sdr.none { it.highlighted })
    }

    @Test fun detailseiteReihenfolge() {
        val film = src(v(range = "HDR", rangeType = "DOVIWithHDR10"), a("truehd", 8, spatial = "DolbyAtmos"))
        val tags = MediaTags.source(film)
        assertEquals(listOf("4K", "Dolby Vision", "Dolby Atmos", "HEVC", "7.1"), texts(tags))
        assertEquals(listOf(MediaTag.Kind.UHD, MediaTag.Kind.DOLBY_VISION, MediaTag.Kind.ATMOS, MediaTag.Kind.NEUTRAL, MediaTag.Kind.NEUTRAL), tags.map { it.kind })
        for (no in listOf("UHD", "HDR", "HDR10", "TrueHD", "Dolby TrueHD")) assertFalse(no, texts(tags).contains(no))
    }

    @Test fun wiedergabeUndGewaehlteSpur() {
        val film = src(v(range = "HDR", rangeType = "HDR10"), a("dts", 6, profile = "DTS-HD MA"))
        assertEquals(listOf("4K", "HDR10", "DTS-HD MA", "Direct Stream", "HEVC", "5.1"), texts(MediaTags.source(film, playback = "DirectStream")))
        val plain = src(v(1920, 1080, "h264"), a("ac3"))
        assertEquals(listOf("Direct Play", "HD", "H.264", "AC3", "5.1"), texts(MediaTags.source(plain, playback = "DirectPlay")))
        assertEquals(MediaTag.Kind.TRANSCODE, MediaTags.source(plain, playback = "Transcode")[0].kind)
        val multi = src(v(), a("truehd", 8, spatial = "DolbyAtmos"), a("eac3", index = 2, isDefault = false), a("aac", 2, index = 3, isDefault = false))
        val tracks = multi.audios
        assertEquals(listOf("4K", "Dolby Atmos", "HEVC", "7.1"), texts(MediaTags.source(multi)))
        assertEquals(listOf("4K", "HEVC", "EAC3", "5.1"), texts(MediaTags.source(multi, audio = tracks[1])))
        assertEquals(listOf("4K", "HEVC", "AAC", "Stereo"), texts(MediaTags.source(multi, audio = tracks[2])))
        assertEquals(listOf("AAC", "3 channels"), texts(MediaTags.technical(src(a("aac", 3)), null, "en")))
    }

    @Test fun hervorgehobeneVorGewoehnlichen() {
        for (streams in listOf(
            listOf(v(range = "HDR", rangeType = "HLG"), a("flac", 2)),
            listOf(v(1920, 1080, range = "HDR", rangeType = "HDR10Plus"), a("pcm_s16le", 2)),
            listOf(v(1280, 720, "av1"), a("dts", 8, profile = "DTS-HD MA", spatial = "DTSX")),
        )) {
            val tags = MediaTags.source(MediaSource(mediaStreams = streams))
            val first = tags.indexOfFirst { !it.highlighted }
            assertTrue(texts(tags).joinToString(), first < 0 || tags.drop(first).none { it.highlighted })
            assertTrue(tags.count { it.group == MediaTag.Group.PREMIUM_VIDEO } <= 2)
            assertTrue(tags.count { it.group == MediaTag.Group.PREMIUM_AUDIO } <= 1)
        }
    }

    /** Karten (Apple 119.22, MediaTagTests.cardTags): nur die Aufloesung, 4K oder HD; die Detailseite bleibt, wie sie ist. */
    @Test fun karten() {
        val uhd = listOf(v(range = "HDR", rangeType = "DOVIWithHDR10"), a("truehd", 8, spatial = "DolbyAtmos"))
        assertEquals(listOf("4K"), texts(MediaTags.card(uhd)))
        assertEquals(MediaTag.Kind.UHD, MediaTags.card(uhd).single().kind)
        assertEquals(listOf("HD"), texts(MediaTags.card(listOf(v(1920, 1080, "h264"), a("truehd", 6)))))
        assertEquals(listOf("HD"), texts(MediaTags.card(listOf(v(1920, 1080, "h264"), a("aac", 2)))))
        assertEquals(emptyList<MediaTag>(), MediaTags.card(listOf(v(1280, 720, "h264"), a("aac", 2))))
        assertEquals(emptyList<MediaTag>(), MediaTags.card(listOf(v(2560, 1440, "hevc"), a("aac", 2))))
        assertEquals(emptyList<MediaTag>(), MediaTags.card(listOf(a("truehd", 8, spatial = "DolbyAtmos"))))
        assertEquals(emptyList<MediaTag>(), MediaTags.card(null))
        assertEquals(emptyList<MediaTag>(), MediaTags.card(emptyList()))
        assertEquals(listOf("4K", "Dolby Vision", "Dolby Atmos"), texts(MediaTags.source(src(*uhd.toTypedArray()))).take(3))
        val alac = MediaTags.premiumAudio(a("alac", 2))!!
        assertEquals(MediaTag.Kind.FLAC to "ALAC", alac.kind to alac.text)
    }

    @Test fun farbenFestUndLesbar() {
        assertEquals(MediaTags.Style(0xffae00, 0xffd700, 0xfff0a3, 1.3), MediaTags.STYLES[MediaTag.Kind.UHD])
        assertNull(MediaTags.paint(MediaTag.Kind.NEUTRAL))
        for (kind in MediaTags.STYLES.keys) {
            val p = MediaTags.paint(kind)!!
            assertTrue("$kind links", abs(Accent.luminance(p.fillStart) - 0.018) < 0.002)
            assertTrue("$kind rechts", abs(Accent.luminance(p.fillEnd) - 0.066) < 0.003)
            if (kind != MediaTag.Kind.UHD) assertTrue("$kind Schrift", abs(Accent.luminance(p.ink) - 0.86) < 0.01)
            for (bg in listOf(0x000000, 0x08080a, 0x0c1426)) assertTrue("$kind auf $bg", Accent.contrastOf(p.ink, MediaTags.surfaceOver(kind, bg)) >= 7)
            assertTrue("$kind auf Weiss", Accent.contrastOf(p.ink, MediaTags.surfaceOver(kind, 0xffffff)) >= 4.5)
        }
        assertEquals(0xfff0a3, MediaTags.paint(MediaTag.Kind.UHD)!!.ink)
        assertEquals(Accent.mix(0xffae00, 0xffffff, 0.14), MediaTags.paint(MediaTag.Kind.UHD)!!.outlineStart)
    }

    @Test fun staerke() {
        assertEquals(MediaTags.Emphasis(0.6, 0.95), MediaTags.emphasis(MediaTag.Kind.DOLBY_VISION, TagSurface.IMAGE))
        assertEquals(MediaTags.Emphasis(0.6, 0.95), MediaTags.emphasis(MediaTag.Kind.DIRECT_PLAY, TagSurface.DARK))
        val calm = MediaTags.emphasis(MediaTag.Kind.DIRECT_PLAY, TagSurface.PAGE)
        assertTrue(abs(calm.glow - 0.27) < 1e-9 && calm.outline == 0.7)
        assertEquals(MediaTags.Emphasis(0.6, 0.95), MediaTags.emphasis(MediaTag.Kind.HDR10, TagSurface.PAGE))
        assertTrue(abs(MediaTags.emphasis(MediaTag.Kind.UHD, TagSurface.IMAGE).glow - 0.78) < 1e-9)
    }

    @Test fun seerrOhneEigenePalette() {
        val formats = MediaTag.Kind.entries.filter { it.group != MediaTag.Group.STATUS }.mapNotNull { MediaTags.styleOf(it) }.map { it.start to it.end }.toSet()
        val status = MediaTag.Kind.entries.filter { it.group == MediaTag.Group.STATUS }
        assertEquals(7, status.size)
        for (k in status) {
            val s = MediaTags.styleOf(k)!!
            assertTrue(k.name, (s.start to s.end) in formats)
            assertTrue(MediaTags.paint(k) != null)
        }
        for (s in SeerrState.State.entries) assertTrue(MediaTags.seerr(s).highlighted)
        assertEquals("Verfügbar", MediaTags.seerrAvailability(5)?.text)
        assertNull(MediaTags.seerrAvailability(1))
        assertEquals(MediaTags.emphasis(MediaTag.Kind.DOLBY_VISION, TagSurface.PAGE), MediaTags.emphasis(MediaTag.Kind.SEERR_AVAILABLE, TagSurface.PAGE))
    }

    @Test fun formateVerschieden() {
        val kinds = MediaTag.Kind.entries.filter { it != MediaTag.Kind.NEUTRAL && it != MediaTag.Kind.HDR && it.group != MediaTag.Group.STATUS }
        assertEquals(kinds.size, kinds.map { MediaTags.styleOf(it)!!.let { s -> s.start to s.end } }.toSet().size)
        assertEquals(MediaTags.styleOf(MediaTag.Kind.HDR), MediaTags.styleOf(MediaTag.Kind.HDR10))
    }

    @Test fun kopfDerDetailseite() {
        // Apple pageTagItems (Build 112.17): nur hervorgehobene Tags, die Wiedergabe vorn
        val film = src(pv(range = "HDR", rangeType = "DOVIWithHDR10"), pa("truehd", channels = 8, spatial = "DolbyAtmos"))
        assertEquals(listOf("Direct Play", "4K", "Dolby Vision", "Dolby Atmos"), texts(MediaTags.page(film, null, "DirectPlay")))
        val hd = src(pv(w = 1920, h = 1080), pa("ac3"))
        assertEquals("keine grauen Tags (HD, Codec, Kanaele)", emptyList<String>(), texts(MediaTags.page(hd)))
        assertEquals(listOf("Direct Stream"), texts(MediaTags.page(hd, null, "DirectStream")))
        // Links zu IMDb und TMDB (Block "Informationen"): eigene Farben, keine Wiedergabe
        val imdb = MediaTags.link("imdb", "IMDb")
        assertEquals(MediaTag.Kind.IMDB_LINK, imdb.kind)
        assertEquals(MediaTag.Kind.TMDB_LINK, MediaTags.link("tmdb", "TMDB").kind)
        assertTrue(imdb.highlighted && MediaTags.paint(imdb.kind) != null)
        assertEquals(MediaTags.Emphasis(0.6, 0.95), MediaTags.emphasis(MediaTag.Kind.TMDB_LINK, TagSurface.PAGE))
    }

    // ---------- Player (Faelle aus test/player-tags.test.js) ----------

    private fun pa(codec: String, channels: Int? = 6, spatial: String? = null, kbps: Int? = null, index: Int = 1) =
        MediaStream(index = index, type = "Audio", codec = codec, channels = channels, audioSpatialFormat = spatial, bitRate = kbps?.let { it * 1000 })

    private fun pv(w: Int = 3840, h: Int = 2160, codec: String = "hevc", range: String = "SDR", rangeType: String = "SDR") =
        MediaStream(index = 0, type = "Video", width = w, height = h, codec = codec, videoRange = range, videoRangeType = rangeType)

    private fun hls(q: String) = "http://server/videos/f/master.m3u8?$q"

    private fun ptags(film: MediaSource, method: String, query: String? = null, audioIndex: Int = 1, hdr: Boolean = true,
                      presented: MediaTags.Presented? = null, outputChannels: Int? = null) =
        MediaTags.player(film, film.audios.firstOrNull { it.index == audioIndex }, MediaTags.delivery(method, query?.let(::hls), outputChannels), hdr, presented)

    @Test fun playerDirectPlay() {
        val film = src(pv(range = "HDR", rangeType = "DOVIWithHDR10"), pa("eac3", spatial = "DolbyAtmos"))
        val t = ptags(film, "DirectPlay")
        assertEquals(listOf("Direct Play", "4K", "Dolby Vision", "Dolby Atmos", "5.1", "HEVC"), texts(t))
        assertEquals(MediaTag.Kind.DIRECT_PLAY, t[0].kind)
        val hdr10 = src(pv(range = "HDR", rangeType = "HDR10"), pa("ac3"))
        assertEquals(listOf("Direct Play", "4K", "HDR10", "AC3", "5.1", "HEVC"), texts(ptags(hdr10, "DirectPlay", hdr = true)))
        assertEquals(listOf("Direct Play", "4K", "AC3", "5.1", "HEVC"), texts(ptags(hdr10, "DirectPlay", hdr = false)))
    }

    @Test fun playerDirectStream() {
        val film = src(pv(range = "HDR", rangeType = "DOVIWithHDR10"), pa("truehd", 8, "DolbyAtmos", 4200))
        val t = ptags(film, "DirectStream", "VideoCodec=hevc,h264&AudioCodec=aac,ac3,eac3&TranscodingMaxAudioChannels=6&TranscodeReasons=AudioCodecNotSupported")
        assertEquals(listOf("Direct Stream", "4K", "Dolby Vision", "AAC", "5.1", "HEVC"), texts(t))
        assertTrue(t.none { it.group == MediaTag.Group.PREMIUM_AUDIO })
        val kept = src(pv(range = "HDR", rangeType = "HDR10"), pa("eac3", spatial = "DolbyAtmos", kbps = 768))
        assertEquals(listOf("Direct Stream", "4K", "HDR10", "Dolby Atmos", "5.1", "HEVC"),
            texts(ptags(kept, "DirectStream", "VideoCodec=hevc,h264&AudioCodec=aac,ac3,eac3&TranscodingMaxAudioChannels=6&AudioBitrate=768000&TranscodeReasons=ContainerNotSupported")))
    }

    @Test fun playerTonGrenzen() {
        val wide = pa("eac3", 8, "DolbyAtmos", 768)
        val heavy = pa("eac3", 6, "DolbyAtmos", 1536)
        val fine = pa("eac3", 6, "DolbyAtmos", 640)
        val d = MediaTags.delivery("DirectStream", hls("AudioCodec=aac,ac3,eac3&TranscodingMaxAudioChannels=6&AudioBitrate=768000"))
        assertEquals(listOf(false, false, true), listOf(MediaTags.keepsAudio(d, wide), MediaTags.keepsAudio(d, heavy), MediaTags.keepsAudio(d, fine)))
        assertFalse(MediaTags.keepsAudio(MediaTags.delivery("DirectStream", hls("AudioCodec=aac,ac3,eac3&TranscodeReasons=ContainerNotSupported,AudioChannelsNotSupported")), fine))
        assertFalse(MediaTags.keepsAudio(MediaTags.delivery("DirectStream", hls("TranscodeReasons=ContainerNotSupported")), fine))
        assertTrue(MediaTags.keepsAudio(MediaTags.delivery("DirectPlay"), wide))
        val unknown = pa("eac3", null, kbps = 640)
        assertFalse(MediaTags.keepsAudio(MediaTags.delivery("DirectStream", hls("AudioCodec=aac,ac3,eac3&TranscodingMaxAudioChannels=6")), unknown))
        assertTrue(MediaTags.keepsAudio(MediaTags.delivery("DirectStream", hls("AudioCodec=aac,ac3,eac3")), unknown))
    }

    @Test fun playerTranscoding() {
        val film = src(pv(range = "HDR", rangeType = "DOVIWithHDR10"), pa("truehd", 8, "DolbyAtmos"))
        val query = "VideoCodec=h264&AudioCodec=aac,ac3,eac3&TranscodingMaxAudioChannels=6&VideoBitrate=7616000&AudioBitrate=384000&TranscodeReasons=ContainerBitrateExceedsLimit"
        assertEquals(listOf("Transcoding", "AAC", "5.1", "H.264"), texts(ptags(film, "Transcode", query)))
        assertEquals(listOf("Transcoding", "HD", "AAC", "5.1", "H.264"), texts(ptags(film, "Transcode", query, presented = MediaTags.Presented(1920, 1080))))
        assertEquals(listOf("Transcoding", "4K", "AAC", "5.1", "H.264"), texts(ptags(film, "Transcode", query, presented = MediaTags.Presented(3840, 2160))))
        val open = query.replace("VideoCodec=h264", "VideoCodec=hevc,h264")
        assertEquals(listOf("Transcoding", "HD", "AAC", "5.1"), texts(ptags(film, "Transcode", open, presented = MediaTags.Presented(1920, 1080))))
    }

    @Test fun playerFlacUndBildgroesse() {
        val film = src(pv(1920, 1080), pa("truehd", 8, "DolbyAtmos"))
        val t = ptags(film, "DirectStream", "VideoCodec=hevc,h264&AudioCodec=flac,aac,ac3,eac3&TranscodingMaxAudioChannels=8&TranscodeReasons=AudioCodecNotSupported")
        assertEquals(listOf("Direct Stream", "HD", "FLAC", "7.1", "HEVC"), texts(t))
        assertTrue(t.none { it.kind == MediaTag.Kind.ATMOS || it.kind == MediaTag.Kind.TRUE_HD })
        val plain = src(pv(1920, 1080, "h264"), pa("aac", 2))
        assertEquals(listOf("Direct Play", "HD", "AAC", "Stereo", "H.264"), texts(ptags(plain, "DirectPlay")))
        assertEquals(listOf("Direct Play", "720p", "AAC", "Stereo", "H.264"), texts(ptags(plain, "DirectPlay", presented = MediaTags.Presented(1280, 720))))
    }

    @Test fun playerRangfolge() {
        val film = src(pv(range = "HDR", rangeType = "HLG"), pa("flac", 2))
        for (method in listOf("DirectPlay", "DirectStream", "Transcode")) {
            val t = ptags(film, method, if (method == "DirectPlay") null else "VideoCodec=hevc&AudioCodec=aac", presented = MediaTags.Presented(3840, 2160))
            assertEquals(method, MediaTag.Group.PLAYBACK, t[0].group)
            assertEquals(1, t.count { it.group == MediaTag.Group.PLAYBACK })
            assertEquals(method, "4K", t[1].text)
        }
        val plain = src(pv(1920, 1080, "h264"), pa("truehd", 6))
        assertEquals(listOf("Direct Play", "HD", "Dolby TrueHD", "5.1", "H.264"), texts(ptags(plain, "DirectPlay")))
    }

    @Test fun playerHdrOhneHdrAusgabe() {
        val film = src(pv(range = "HDR", rangeType = "DOVIWithHDR10"), pa("eac3", kbps = 640))
        val query = "VideoCodec=hevc,h264&AudioCodec=aac,ac3,eac3&TranscodingMaxAudioChannels=6&TranscodeReasons=ContainerNotSupported"
        assertEquals(listOf("Direct Stream", "4K", "Dolby Vision", "EAC3", "5.1", "HEVC"), texts(ptags(film, "DirectStream", query, hdr = true)))
        assertEquals(listOf("Transcoding", "4K", "EAC3", "5.1"), texts(ptags(film, "DirectStream", query, hdr = false, presented = MediaTags.Presented(3840, 2160))))
        val sdr = src(pv(1920, 1080), pa("eac3", kbps = 640))
        assertEquals(listOf("Direct Stream", "HD", "EAC3", "5.1", "HEVC"), texts(ptags(sdr, "DirectStream", query, hdr = false)))
        assertEquals(listOf("Direct Play", "4K", "EAC3", "5.1", "HEVC"), texts(ptags(film, "DirectPlay", hdr = false)))
    }

    @Test fun playerDolbyVisionProfil7() {
        val hdrKinds = setOf(MediaTag.Kind.DOLBY_VISION, MediaTag.Kind.HDR10_PLUS, MediaTag.Kind.HDR10, MediaTag.Kind.HDR, MediaTag.Kind.HLG)
        for ((rangeType, range, played) in listOf(
            Triple("DOVIWithEL", "HDR", "HDR10"), Triple("DOVIWithELHDR10Plus", "HDR", "HDR10"), Triple("DOVIWithHDR10", "HDR", "Dolby Vision"), Triple("DOVIInvalid", "SDR", ""),
        )) {
            val film = src(pv(range = range, rangeType = rangeType), pa("ac3"))
            assertEquals(rangeType, if (played.isEmpty()) emptyList() else listOf(played), texts(ptags(film, "DirectPlay").filter { it.kind in hdrKinds }))
        }
    }

    @Test fun playerGewaehlteSpurUndKanalgrenze() {
        val film = src(pv(range = "HDR", rangeType = "HDR10"), pa("truehd", 8, "DolbyAtmos"), pa("eac3", 6, kbps = 640, index = 2))
        assertEquals(listOf("Direct Play", "4K", "HDR10", "EAC3", "5.1", "HEVC"), texts(ptags(film, "DirectPlay", audioIndex = 2)))
        assertEquals(listOf("Direct Play", "4K", "HDR10", "Dolby Atmos", "7.1", "HEVC"), texts(ptags(film, "DirectPlay", audioIndex = 1)))
        val q = "VideoCodec=hevc,h264&AudioCodec=aac,ac3,eac3&TranscodeReasons=AudioCodecNotSupported"
        assertEquals(2, MediaTags.delivery("DirectStream", hls(q), 2).maxChannels)
        assertEquals(listOf("Direct Stream", "4K", "HDR10", "AAC", "Stereo", "HEVC"), texts(ptags(film, "DirectStream", q, outputChannels = 2)))
        assertEquals(6, MediaTags.delivery("Transcode", hls("VideoCodec=h264&TranscodingMaxAudioChannels=6"), 8).maxChannels)
    }
}

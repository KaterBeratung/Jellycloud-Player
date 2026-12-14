package dev.jellycloud.player.core

import java.net.URLDecoder

// Tags fuer Bildqualitaet, Tonformat, Technik, Wiedergabe und Stand bei Seerr: welche ein Titel bekommt, in welcher Reihenfolge, und die
// fest gerechneten Farben. Port von src/shared/media-tags.js (Vorlage: Core/MediaTags.swift, Design/MediaTagView.swift der Apple-App).
// Grundsaetze: nur zeigen, was der Server ausdruecklich nennt; nichts doppelt; feste Farben, unabhaengig von Akzent, Design und Einstellungen.

data class MediaTag(val kind: Kind, val text: String, val short: String = text) {
    enum class Group { PREMIUM_VIDEO, PREMIUM_AUDIO, PLAYBACK, STATUS, LINK, NEUTRAL }

    enum class Kind(val group: Group) {
        UHD(Group.PREMIUM_VIDEO), DOLBY_VISION(Group.PREMIUM_VIDEO), HDR10_PLUS(Group.PREMIUM_VIDEO), HDR10(Group.PREMIUM_VIDEO),
        HDR(Group.PREMIUM_VIDEO), HLG(Group.PREMIUM_VIDEO),
        ATMOS(Group.PREMIUM_AUDIO), DTS_X(Group.PREMIUM_AUDIO), TRUE_HD(Group.PREMIUM_AUDIO), DTS_HD_MA(Group.PREMIUM_AUDIO),
        FLAC(Group.PREMIUM_AUDIO), LPCM(Group.PREMIUM_AUDIO),
        DIRECT_PLAY(Group.PLAYBACK), DIRECT_STREAM(Group.PLAYBACK), TRANSCODE(Group.PLAYBACK),
        SEERR_AVAILABLE(Group.STATUS), SEERR_PARTIAL(Group.STATUS), SEERR_REQUESTED(Group.STATUS), SEERR_APPROVED(Group.STATUS),
        SEERR_PROCESSING(Group.STATUS), SEERR_DECLINED(Group.STATUS), SEERR_FAILED(Group.STATUS),
        IMDB_LINK(Group.LINK), TMDB_LINK(Group.LINK),
        NEUTRAL(Group.NEUTRAL),
    }

    val group: Group get() = kind.group
    val highlighted: Boolean get() = kind != Kind.NEUTRAL
}

/** Worauf ein Tag steht: Bild (Karten, Banner), dunkle Flaeche (Player), Seite (Detailseite). */
enum class TagSurface { IMAGE, DARK, PAGE }

object MediaTags {
    // ---------- Farben ----------

    data class Style(val start: Int, val end: Int, val fixedInk: Int? = null, val glowBoost: Double = 1.0)

    val STYLES: Map<MediaTag.Kind, Style> = mapOf(
        MediaTag.Kind.UHD to Style(0xffae00, 0xffd700, fixedInk = 0xfff0a3, glowBoost = 1.3),
        MediaTag.Kind.DOLBY_VISION to Style(0x8b5cf6, 0x4f46e5),
        MediaTag.Kind.HDR10_PLUS to Style(0xff8a3d, 0xef4444),
        MediaTag.Kind.HDR10 to Style(0xffc233, 0xff9a1f),
        MediaTag.Kind.HDR to Style(0xffc233, 0xff9a1f),
        MediaTag.Kind.HLG to Style(0x2dd4bf, 0x3b82f6),
        MediaTag.Kind.ATMOS to Style(0xa5d8ff, 0x6366f1),
        MediaTag.Kind.DTS_X to Style(0xa855f7, 0xec4899),
        MediaTag.Kind.TRUE_HD to Style(0x14b8a6, 0x22d3ee),
        MediaTag.Kind.DTS_HD_MA to Style(0xd7dbe2, 0xebd9b0),
        MediaTag.Kind.FLAC to Style(0x86efac, 0x22c55e),
        MediaTag.Kind.LPCM to Style(0xd1d5db, 0xa5d8ff),
        MediaTag.Kind.DIRECT_PLAY to Style(0x0ea371, 0x6ee7c5),
        MediaTag.Kind.DIRECT_STREAM to Style(0x1d4ed8, 0x60a5fa),
        MediaTag.Kind.TRANSCODE to Style(0xffb020, 0xf25c05),
        // Links zu IMDb und TMDB im Block "Informationen" (Apple-App 112.9c), in den Farben der Anbieter; Schrift statt Logo
        MediaTag.Kind.IMDB_LINK to Style(0xf5c518, 0xf5c518),
        MediaTag.Kind.TMDB_LINK to Style(0x90cea1, 0x01b4e4),
    )

    /** Staende bei Seerr nehmen die Farbpaare der Wiedergabe- und HDR-Tags nach ihrer Bedeutung (keine eigene Palette). */
    val SEERR_STYLE: Map<MediaTag.Kind, MediaTag.Kind> = mapOf(
        MediaTag.Kind.SEERR_AVAILABLE to MediaTag.Kind.DIRECT_PLAY, MediaTag.Kind.SEERR_PARTIAL to MediaTag.Kind.HLG,
        MediaTag.Kind.SEERR_REQUESTED to MediaTag.Kind.DIRECT_STREAM, MediaTag.Kind.SEERR_APPROVED to MediaTag.Kind.DIRECT_STREAM,
        MediaTag.Kind.SEERR_PROCESSING to MediaTag.Kind.TRANSCODE, MediaTag.Kind.SEERR_DECLINED to MediaTag.Kind.HDR10_PLUS,
        MediaTag.Kind.SEERR_FAILED to MediaTag.Kind.HDR10_PLUS,
    )

    fun styleOf(kind: MediaTag.Kind): Style? = STYLES[kind] ?: SEERR_STYLE[kind]?.let { STYLES[it] }

    const val FILL_LUMINANCE_START = 0.018
    const val FILL_LUMINANCE_END = 0.066
    const val FILL_OPACITY = 0.96
    const val SHEEN_TOP = 0.06
    const val SHEEN_BOTTOM = 0.12
    const val INK_LUMINANCE = 0.86
    const val OUTLINE_LIFT = 0.14
    const val OUTLINE_OPACITY = 0.95
    const val GLOW_OPACITY = 0.6
    const val CALM_GLOW = 0.45
    const val CALM_OUTLINE = 0.7

    /** Die Farbe auf eine Leuchtdichte gebracht (zu Schwarz oder Weiss hin), der Farbton bleibt. */
    fun toned(color: Int, target: Double): Int {
        val toward = if (Accent.luminance(color) > target) 0x000000 else 0xffffff
        var low = 0.0
        var high = 1.0
        repeat(24) {
            val t = (low + high) / 2
            val l = Accent.luminance(Accent.mix(color, toward, t))
            val tooFar = if (toward == 0) l < target else l > target
            if (tooFar) high = t else low = t
        }
        return Accent.mix(color, toward, (low + high) / 2)
    }

    data class Paint(
        val fillStart: Int, val fillEnd: Int, val outlineStart: Int, val outlineEnd: Int, val ink: Int,
        val glowStart: Int, val glowEnd: Int, val glowBoost: Double,
    )

    private val paints: Map<MediaTag.Kind, Paint> = MediaTag.Kind.entries.mapNotNull { kind ->
        styleOf(kind)?.let { s ->
            kind to Paint(
                fillStart = toned(s.start, FILL_LUMINANCE_START), fillEnd = toned(s.end, FILL_LUMINANCE_END),
                outlineStart = Accent.mix(s.start, 0xffffff, OUTLINE_LIFT), outlineEnd = Accent.mix(s.end, 0xffffff, OUTLINE_LIFT),
                ink = s.fixedInk ?: toned(Accent.mix(s.start, s.end, 0.5), INK_LUMINANCE),
                glowStart = s.start, glowEnd = s.end, glowBoost = s.glowBoost,
            )
        }
    }.toMap()

    fun paint(kind: MediaTag.Kind): Paint? = paints[kind]

    data class Emphasis(val glow: Double, val outline: Double)

    /** Ueberall voll; nur Wiedergabe-Tags auf der Seite ruhiger. */
    fun emphasis(kind: MediaTag.Kind, surface: TagSurface): Emphasis {
        val calm = kind.group == MediaTag.Group.PLAYBACK && surface == TagSurface.PAGE
        val boost = paint(kind)?.glowBoost ?: 1.0
        return Emphasis(minOf(1.0, GLOW_OPACITY * boost * (if (calm) CALM_GLOW else 1.0)), if (calm) CALM_OUTLINE else OUTLINE_OPACITY)
    }

    /** Hellste Stelle der Flaeche unter der Schrift ueber einem Hintergrund (Pruefung der Lesbarkeit). */
    fun surfaceOver(kind: MediaTag.Kind, background: Int): Int =
        Accent.mix(Accent.mix(background, paint(kind)!!.fillEnd, FILL_OPACITY), 0xffffff, SHEEN_TOP / 2)

    // ---------- Tags ----------

    private fun tag(kind: MediaTag.Kind, text: String, short: String = text) = MediaTag(kind, text, short)
    private fun neutral(text: String) = tag(MediaTag.Kind.NEUTRAL, text)

    fun resolution(w: Int?, h: Int?): MediaTag? = when (val r = Media.resolutionLabel(w, h)) {
        "4K" -> tag(MediaTag.Kind.UHD, "4K")
        "1080p" -> neutral("HD")
        null -> null
        else -> neutral(r)
    }

    fun hdr(video: MediaStream?): MediaTag? {
        val info = Media.hdrLabel(video) ?: return null
        return when (info.label) {
            "Dolby Vision" -> tag(MediaTag.Kind.DOLBY_VISION, "Dolby Vision")
            "HDR10+" -> tag(MediaTag.Kind.HDR10_PLUS, "HDR10+")
            "HDR10" -> tag(MediaTag.Kind.HDR10, "HDR10")
            "HLG" -> tag(MediaTag.Kind.HLG, "HLG")
            else -> tag(MediaTag.Kind.HDR, "HDR")
        }
    }

    fun premiumAudio(audio: MediaStream?): MediaTag? = when (Media.premiumAudio(audio)?.kind) {
        Media.PremiumAudioKind.ATMOS -> tag(MediaTag.Kind.ATMOS, "Dolby Atmos", "Atmos")
        Media.PremiumAudioKind.DTSX -> tag(MediaTag.Kind.DTS_X, "DTS:X")
        Media.PremiumAudioKind.TRUEHD -> tag(MediaTag.Kind.TRUE_HD, "Dolby TrueHD", "TrueHD")
        Media.PremiumAudioKind.DTSHDMA -> tag(MediaTag.Kind.DTS_HD_MA, "DTS-HD MA")
        Media.PremiumAudioKind.FLAC -> tag(MediaTag.Kind.FLAC, "FLAC")
        Media.PremiumAudioKind.LPCM -> tag(MediaTag.Kind.LPCM, "LPCM")
        Media.PremiumAudioKind.ALAC -> tag(MediaTag.Kind.FLAC, "ALAC")
        null -> null
    }

    private val AUDIO_CODEC_NAMES = mapOf(
        "aac" to "AAC", "ac3" to "AC3", "eac3" to "EAC3", "dts" to "DTS", "truehd" to "TrueHD", "flac" to "FLAC", "alac" to "ALAC",
        "opus" to "Opus", "mp3" to "MP3", "vorbis" to "Vorbis",
    )

    fun audioCodecName(codec: String?): String? {
        val c = codec.orEmpty().lowercase()
        if (c.isEmpty()) return null
        return AUDIO_CODEC_NAMES[c] ?: if (c.startsWith("pcm")) "PCM" else c.uppercase()
    }

    fun channels(n: Int?, lang: String? = null): String? = when {
        n == 1 -> "Mono"
        n == 2 -> "Stereo"
        n == 6 -> "5.1"
        n == 8 -> "7.1"
        n != null && n > 0 -> if (UiLanguage.english(lang)) "$n channels" else "$n Kanäle"
        else -> null
    }

    fun premium(source: MediaSource?, audio: MediaStream? = null): List<MediaTag> {
        val video = source?.video
        val out = mutableListOf<MediaTag>()
        val res = video?.let { resolution(it.width, it.height) }
        if (res != null && res.highlighted) out += res
        hdr(video)?.let { out += it }
        premiumAudio(audio ?: source?.defaultAudio)?.let { out += it }
        return out
    }

    fun technical(source: MediaSource?, audio: MediaStream? = null, lang: String? = null): List<MediaTag> {
        val video = source?.video
        val a = audio ?: source?.defaultAudio
        val out = mutableListOf<MediaTag>()
        val res = video?.let { resolution(it.width, it.height) }
        if (res != null && !res.highlighted) out += res
        Media.VIDEO_CODEC_NAMES[video?.codec.orEmpty().lowercase()]?.let { out += neutral(it) }
        if (premiumAudio(a) == null) audioCodecName(a?.codec)?.let { out += neutral(it) }
        channels(a?.channels, lang)?.let { out += neutral(it) }
        return out
    }

    fun playback(method: String?): MediaTag? = when (method) {
        "DirectPlay" -> tag(MediaTag.Kind.DIRECT_PLAY, "Direct Play")
        "DirectStream" -> tag(MediaTag.Kind.DIRECT_STREAM, "Direct Stream")
        "Transcode" -> tag(MediaTag.Kind.TRANSCODE, "Transcoding")
        else -> null
    }

    /** Tags einer Datei in der Reihenfolge der Detailseite: Premium, (sobald ermittelt) Wiedergabe, Technik. */
    fun source(src: MediaSource?, audio: MediaStream? = null, playback: String? = null, lang: String? = null): List<MediaTag> =
        premium(src, audio) + listOfNotNull(playback(playback)) + technical(src, audio, lang)

    /**
     * Tags im Kopf der Detailseite (Apple `pageTagItems`, Build 112.17, auch auf dem Fernseher): nur die hervorgehobenen (Bild, Ton, Wiedergabe),
     * die grauen (Codec, Kanaele, gewoehnliche Aufloesung) nicht; die Wiedergabe vorn, dahinter Bild und Ton in ihrer Rangfolge (`source`).
     */
    fun page(src: MediaSource?, audio: MediaStream? = null, playback: String? = null): List<MediaTag> {
        val shown = source(src, audio, playback).filter { it.highlighted }
        return shown.filter { it.group == MediaTag.Group.PLAYBACK } + shown.filter { it.group != MediaTag.Group.PLAYBACK }
    }

    /** Link-Tag zu einer Seite (`ExternalLinks`): site "imdb" | "tmdb", Beschriftung wie dort ("IMDb", "TMDB"). */
    fun link(site: String, label: String): MediaTag = tag(if (site == "imdb") MediaTag.Kind.IMDB_LINK else MediaTag.Kind.TMDB_LINK, label)

    /**
     * Tags auf Karten und Top 10: nur die Aufloesung, "4K" (Premium, Gold) oder "HD" (1080p); 1440p, 720p und SD nichts, kein HDR-, Ton- oder
     * Wiedergabe-Tag (Apple 119.22, `MediaTags.card`). Bis 1.2.89: 4K, HDR-Format, Premium-Ton, danach "HD". Detailseite und Player bleiben, wie sie sind.
     */
    fun card(streams: List<MediaStream>?): List<MediaTag> {
        val video = streams?.firstOrNull { it.isVideo } ?: return emptyList()
        val res = resolution(video.width, video.height) ?: return emptyList()
        return if (res.highlighted || res.text == "HD") listOf(res) else emptyList()
    }

    /** Die Datenstroeme eines Eintrags fuer seine Karte (erste MediaSource oder MediaStreams des Eintrags). */
    fun streamsOfItem(item: BaseItem?): List<MediaStream> =
        item?.mediaSources?.firstOrNull()?.mediaStreams ?: item?.mediaStreams.orEmpty()

    fun cardTags(item: BaseItem): List<MediaTag> = card(streamsOfItem(item))

    // ---------- Player: was gerade laeuft ----------

    fun playedHDR(video: MediaStream?): MediaTag? {
        if (video?.videoRangeType.orEmpty().startsWith("DOVIWithEL", ignoreCase = true)) return tag(MediaTag.Kind.HDR10, "HDR10")
        return hdr(video)
    }

    data class Delivery(
        val kind: String, val videoCodecs: List<String> = emptyList(), val audioCodecs: List<String> = emptyList(),
        val audioRejected: Boolean = false, val maxChannels: Int? = null, val audioBitrate: Int? = null,
    )

    fun delivery(method: String?, url: String? = null, outputChannels: Int? = null): Delivery {
        val kind = if (method == "DirectPlay" || method == "DirectStream" || method == "Transcode") method else "Transcode"
        if (kind == "DirectPlay" || url.isNullOrEmpty()) return Delivery(kind)
        val query = url.substringAfter('?', "")
        val values = linkedMapOf<String, String>()
        for (part in query.split('&')) {
            val i = part.indexOf('=')
            val key = decode(if (i < 0) part else part.substring(0, i)).lowercase()
            if (key.isNotEmpty() && key !in values) values[key] = if (i < 0) "" else decode(part.substring(i + 1))
        }
        fun list(name: String) = values[name.lowercase()].orEmpty().lowercase().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        fun int(v: String?) = v?.trim()?.takeWhile { it.isDigit() || it == '-' }?.toIntOrNull()
        return Delivery(
            kind = kind, videoCodecs = list("VideoCodec"), audioCodecs = list("AudioCodec"),
            audioRejected = values["transcodereasons"].orEmpty().split(',').any { r -> r.trim().let { it.startsWith("Audio") || it.startsWith("SecondaryAudio") } },
            maxChannels = int(values["transcodingmaxaudiochannels"]).takeIf { it != 0 } ?: int(values["maxaudiochannels"]).takeIf { it != 0 }
                ?: int(values["audiochannels"]).takeIf { it != 0 } ?: outputChannels?.takeIf { it > 0 },
            audioBitrate = int(values["audiobitrate"]).takeIf { it != 0 },
        )
    }

    private fun decode(s: String): String = try { URLDecoder.decode(s, "UTF-8") } catch (_: IllegalArgumentException) { s }

    fun keepsAudio(d: Delivery, audio: MediaStream?): Boolean {
        if (d.kind == "DirectPlay") return true
        val codec = audio?.codec.orEmpty().lowercase()
        if (codec.isEmpty() || codec !in d.audioCodecs || d.audioRejected) return false
        val ch = audio?.channels ?: 0
        if (d.maxChannels != null && !(ch > 0 && ch <= d.maxChannels)) return false
        if (d.audioBitrate != null && (audio?.bitRate ?: 0) > d.audioBitrate) return false
        return true
    }

    data class Presented(val width: Int, val height: Int)

    /** Tags des Players: Lieferung, ankommende Aufloesung, ausgegebenes HDR, ankommender Ton mit Kanaelen, Bildcodec. */
    fun player(
        source: MediaSource?, audio: MediaStream? = null, delivery: Delivery? = null, hdrOutput: Boolean = false,
        presented: Presented? = null, lang: String? = null,
    ): List<MediaTag> {
        val d = delivery ?: delivery("DirectPlay")
        val video = source?.video
        val a = audio ?: source?.defaultAudio
        val toneMapped = d.kind == "DirectStream" && !hdrOutput && hdr(video) != null
        val kind = if (toneMapped) "Transcode" else d.kind
        val videoKept = kind != "Transcode"
        val out = mutableListOf<MediaTag?>(playback(kind))
        val res = when {
            presented != null -> resolution(presented.width, presented.height)
            videoKept && video != null -> resolution(video.width, video.height)
            else -> null
        }
        res?.let { out += it }
        if (videoKept && hdrOutput) playedHDR(video)?.let { out += it }
        var count = a?.channels
        if (keepsAudio(d, a)) {
            val p = premiumAudio(a)
            val name = audioCodecName(a?.codec)
            if (p != null) out += p else if (name != null) out += neutral(name)
        } else {
            val target = d.audioCodecs.firstOrNull()
            if (target == "flac") out += tag(MediaTag.Kind.FLAC, "FLAC") else audioCodecName(target)?.let { out += neutral(it) }
            if (d.maxChannels != null && (count ?: 0) > d.maxChannels) count = d.maxChannels
        }
        channels(count, lang)?.let { out += neutral(it) }
        val vcodec = if (videoKept) video?.codec.orEmpty().lowercase() else if (!toneMapped && d.videoCodecs.size == 1) d.videoCodecs[0] else ""
        Media.VIDEO_CODEC_NAMES[vcodec]?.let { out += neutral(it) }
        return out.filterNotNull()
    }

    // ---------- Staende bei Seerr ----------

    fun seerr(state: SeerrState.State): MediaTag = tag(state.tagKind, state.label, state.short)

    fun seerrAvailability(mediaStatus: Int?, request: Int? = null): MediaTag? = SeerrState.titleState(mediaStatus, request)?.let(::seerr)

    fun seerrRequest(r: SeerrState.RequestFacts?): MediaTag {
        SeerrState.requestOf(r)?.let { return seerr(it) }
        return neutral(if (r?.status == SeerrState.Request.COMPLETED) SeerrState.LABEL_COMPLETED else SeerrState.LABEL_UNKNOWN)
    }
}

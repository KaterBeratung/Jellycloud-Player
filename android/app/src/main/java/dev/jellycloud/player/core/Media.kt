package dev.jellycloud.player.core

// Regeln zu Bild, Ton und Spuren. Port von src/shared/media.js der Windows-App (Vorlage: MediaInfo.swift der Apple-App); die Testfaelle
// stehen in MediaTest (aus test/media-tags.test.js und weiteren JS-Tests), damit Windows und Android gleich rechnen.

object Media {
    fun resolutionLabel(width: Int?, height: Int?): String? {
        val w = width ?: 0
        val h = height ?: 0
        return when {
            h >= 2000 || w >= 3600 -> "4K"
            h >= 1300 || w >= 2500 -> "1440p"
            h >= 1000 || w >= 1800 -> "1080p"
            h >= 700 || w >= 1200 -> "720p"
            w > 0 && h > 0 -> "SD"
            else -> null
        }
    }

    data class Hdr(val label: String, val detail: String, val dolbyVision: Boolean)

    fun hdrLabel(video: MediaStream?): Hdr? {
        if (video == null) return null
        val t = video.videoRangeType.orEmpty()
        // "DOVIInvalid": Dolby-Vision-Angaben ohne gueltiges Profil, das ist kein Dolby Vision
        if (t.startsWith("DOVI", ignoreCase = true) && !t.contains("Invalid", ignoreCase = true)) {
            val sub = when {
                t.contains("HDR10Plus", ignoreCase = true) -> " + HDR10+"
                t.contains("HDR10", ignoreCase = true) -> " + HDR10"
                t.contains("HLG", ignoreCase = true) -> " + HLG"
                else -> ""
            }
            val profile = video.dvProfile?.takeIf { it != 0 }?.let { " (P$it)" }.orEmpty()
            return Hdr("Dolby Vision", "Dolby Vision$profile$sub", true)
        }
        if (t.contains("HDR10Plus", ignoreCase = true)) return Hdr("HDR10+", "HDR10+", false)
        if (t.contains("HDR10", ignoreCase = true)) return Hdr("HDR10", "HDR10", false)
        if (t.contains("HLG", ignoreCase = true)) return Hdr("HLG", "HLG", false)
        if (video.videoRange.orEmpty().uppercase() == "HDR") return Hdr("HDR", "HDR", false)
        return null
    }

    val VIDEO_CODEC_NAMES = mapOf(
        "hevc" to "HEVC", "h265" to "HEVC", "h264" to "H.264", "avc" to "H.264", "av1" to "AV1", "vp9" to "VP9",
        "mpeg2video" to "MPEG-2", "vc1" to "VC-1", "mpeg4" to "MPEG-4",
    )

    /** DTS-HD Master Audio im Profil: "MA" als eigenes Wort (nicht "Matrix"). */
    private val DTS_MA = Regex("\\bMA\\b|master audio", RegexOption.IGNORE_CASE)
    private val DTS_X = Regex("dts[:\\- ]?x\\b", RegexOption.IGNORE_CASE)

    enum class PremiumAudioKind { ATMOS, DTSX, TRUEHD, DTSHDMA, FLAC, LPCM, ALAC }
    data class PremiumAudio(val kind: PremiumAudioKind, val text: String)

    /**
     * Das Premium-Tonformat einer Spur (Atmos und DTS:X nur mit Nachweis: raeumliches Format oder Profil der Analyse, nie der frei
     * vergebene Name; Atmos nur auf TrueHD oder E-AC-3).
     */
    fun premiumAudio(a: MediaStream?): PremiumAudio? {
        if (a == null) return null
        val codec = a.codec.orEmpty().lowercase()
        val profile = a.profile.orEmpty()
        if ((codec == "truehd" || codec == "eac3") && (a.audioSpatialFormat == "DolbyAtmos" || profile.contains("atmos", ignoreCase = true)))
            return PremiumAudio(PremiumAudioKind.ATMOS, "Dolby Atmos")
        if (codec == "dts" && (a.audioSpatialFormat == "DTSX" || DTS_X.containsMatchIn(profile))) return PremiumAudio(PremiumAudioKind.DTSX, "DTS:X")
        if (codec == "truehd") return PremiumAudio(PremiumAudioKind.TRUEHD, "Dolby TrueHD")
        if (codec == "dts" && DTS_MA.containsMatchIn(profile)) return PremiumAudio(PremiumAudioKind.DTSHDMA, "DTS-HD MA")
        if (codec == "flac") return PremiumAudio(PremiumAudioKind.FLAC, "FLAC")
        if (codec.startsWith("pcm") && !codec.contains("law")) return PremiumAudio(PremiumAudioKind.LPCM, "LPCM")
        if (codec == "alac") return PremiumAudio(PremiumAudioKind.ALAC, "ALAC")
        return null
    }

    data class AudioLabel(val name: String?, val channels: String?, val atmos: Boolean, val dtsx: Boolean, val lossless: Boolean, val premium: String?)

    fun audioLabel(a: MediaStream?): AudioLabel? {
        if (a == null) return null
        val codec = a.codec.orEmpty().lowercase()
        val profile = a.profile.orEmpty()
        val premium = premiumAudio(a)
        val name = when {
            codec == "truehd" -> "Dolby TrueHD"
            codec == "eac3" -> "Dolby Digital Plus"
            codec == "ac3" -> "Dolby Digital"
            codec == "dts" -> if (DTS_MA.containsMatchIn(profile)) "DTS-HD MA" else if (Regex("hra|high res", RegexOption.IGNORE_CASE).containsMatchIn(profile)) "DTS-HD HRA" else "DTS"
            codec == "flac" -> "FLAC"
            codec == "opus" -> "Opus"
            codec == "aac" -> "AAC"
            codec.startsWith("pcm") -> "PCM"
            codec.isNotEmpty() -> codec.uppercase()
            else -> null
        }
        val ch = a.channels
        val channels = when (ch) { 8 -> "7.1"; 6 -> "5.1"; 2 -> "2.0"; 1 -> "1.0"; null, 0 -> null; else -> "${ch}ch" }
        val lossless = codec == "truehd" || (codec == "dts" && DTS_MA.containsMatchIn(profile)) ||
            (premium != null && premium.kind in setOf(PremiumAudioKind.FLAC, PremiumAudioKind.LPCM, PremiumAudioKind.ALAC))
        return AudioLabel(name, channels, premium?.kind == PremiumAudioKind.ATMOS, premium?.kind == PremiumAudioKind.DTSX, lossless, premium?.text)
    }

    /** Jellyfin liefert Sprachen als ISO-639-2 (ger, eng ...); die Einstellungen nennen ISO-639-1 (de, en ...). */
    val LANG_ALIASES: Map<String, List<String>> = linkedMapOf(
        "de" to listOf("ger", "deu", "de"), "en" to listOf("eng", "en"), "fr" to listOf("fre", "fra", "fr"), "es" to listOf("spa", "es"),
        "it" to listOf("ita", "it"), "pt" to listOf("por", "pt"), "nl" to listOf("dut", "nld", "nl"), "pl" to listOf("pol", "pl"),
        "ru" to listOf("rus", "ru"), "tr" to listOf("tur", "tr"), "ja" to listOf("jpn", "ja"), "ko" to listOf("kor", "ko"),
        "zh" to listOf("chi", "zho", "zh"), "sv" to listOf("swe", "sv"), "da" to listOf("dan", "da"), "no" to listOf("nor", "nob", "no"),
        "fi" to listOf("fin", "fi"), "cs" to listOf("cze", "ces", "cs"), "hu" to listOf("hun", "hu"), "ar" to listOf("ara", "ar"),
        "he" to listOf("heb", "he"), "el" to listOf("gre", "ell", "el"), "uk" to listOf("ukr", "uk"), "ro" to listOf("rum", "ron", "ro"),
    )

    fun langCode(raw: String?): String {
        val v = raw.orEmpty().lowercase()
        if (v.isEmpty() || v == "und" || v == "unk") return "und"
        for ((k, aliases) in LANG_ALIASES) if (v in aliases) return k
        return v
    }

    fun langMatches(stream: MediaStream?, code: String): Boolean {
        val wanted = LANG_ALIASES[code] ?: listOf(code.lowercase())
        return stream?.language.orEmpty().lowercase() in wanted
    }

    /** Arten von Zusatzspuren: Kommentar, Audiodeskription, ohne Gesang. */
    private val EXTRA_KINDS = listOf(
        "comment|kommentar",
        "descri|deskription|audiodesk|hörfilm|hoerfilm|sehbehind|f(ü|ue)r blinde|for the blind|visually",
        "karaoke|isolated",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }
    private val HEARING = Regex("sdh|\\bcc\\b|closed.?caption|hearing|schwerh|hörgesch|hoergesch|hoerges", RegexOption.IGNORE_CASE)

    private fun names(s: MediaStream) = s.title.orEmpty() + " " + s.displayTitle.orEmpty()

    /** Welche dieser Arten eine Spur ist (je Art wahr oder falsch). */
    fun extraKinds(s: MediaStream): List<Boolean> = names(s).let { names -> EXTRA_KINDS.map { it.containsMatchIn(names) } }

    /** Zusatzspur: sie traegt dieselbe Sprache wie die Hauptspur, ist aber nicht gemeint, wenn nur die Sprache feststeht. */
    private fun isExtra(a: MediaStream) = extraKinds(a).any { it }

    /** Eine Spur fuer Hoergeschaedigte (Untertitel mit Geraeuschen), wie in media.js. */
    fun forHearingImpaired(s: MediaStream): Boolean = s.isHearingImpaired == true || HEARING.containsMatchIn(names(s))

    /** Gibt es die Spur nur in einem Strom, den der Server umwandelt? Ton und Bilduntertitel aus einer Datei neben dem Film; Text liefert er als eigene Datei. */
    fun onlyConverted(s: MediaStream): Boolean = s.isExternal == true && (s.isAudio || s.isTextSubtitleStream == false)

    fun stereoAlternative(audios: List<MediaStream>, chosen: MediaStream?): MediaStream? {
        val lang = chosen?.language
        if (lang.isNullOrEmpty() || lang == "und") return chosen
        val same = audios.filter { it.language == lang && it.channels == 2 && !isExtra(it) }
            .sortedByDescending { if (it.isDefault == true) 1 else 0 }
        return same.firstOrNull() ?: chosen
    }

    /** Wirkt die Untertitelsprache in diesem Modus? Nur bei "forced", "always", "smart". */
    fun subtitleModeNeedsLanguage(mode: String?): Boolean = mode == "forced" || mode == "always" || mode == "smart"

    data class StreamPrefs(val audioLanguage: String? = null, val subtitleMode: String? = null, val subtitleLanguage: String? = null) {
        /** Ueberlassen die Einstellungen die Wahl des Tons dem Server ("Vorgabe des Servers")? */
        val audioByServer: Boolean get() = audioLanguage.isNullOrEmpty() || audioLanguage == "server"
        /** Dasselbe fuer die Untertitel. */
        val subtitleByServer: Boolean get() = subtitleMode != "off" && !subtitleModeNeedsLanguage(subtitleMode)
    }
    data class StreamChoice(val audioIndex: Int?, val subtitleIndex: Int)

    /**
     * Ton- und Untertitelspur nach den Einstellungen (sonst die Vorgabe des Servers); `outChannels` 2 = Stereo-Ausgabe. Zusatzspuren und Untertitel fuer
     * Hoergeschaedigte kommen nur dran, wenn die Sprache nichts anderes hat.
     * Fuer TrackWish: `playing` = diese Tonspur spielt, gesucht sind nur die Untertitel dazu; `ownDefaults` = statt der Vorgabe des Servers die der Datei: ihr
     * Ton, erzwungene Untertitel in dessen Sprache, sonst keine.
     */
    fun pickStreams(source: MediaSource?, prefs: StreamPrefs, uiLang: String?, outChannels: Int?, playing: Int? = null, ownDefaults: Boolean = false): StreamChoice {
        val audios = source?.audios.orEmpty()
        val subs = source?.subtitles.orEmpty()
        val preset = if (ownDefaults) audios.firstOrNull { it.isDefault == true }?.index else source?.defaultAudioStreamIndex
        var audio: Int? = playing ?: preset ?: audios.firstOrNull()?.index
        var chosen = audios.firstOrNull { it.index == audio }
        val wantAudio = prefs.audioLanguage
        if (playing == null && wantAudio != null && !prefs.audioByServer) {
            val cand = audios.filter { langMatches(it, wantAudio) }
                .sortedWith(compareBy<MediaStream> { isExtra(it) }.thenByDescending { it.isDefault == true }.thenByDescending { it.channels ?: 0 })
            if (cand.isNotEmpty()) { audio = cand[0].index; chosen = cand[0] }
        }
        if (playing == null && outChannels == 2 && chosen != null && (chosen.channels ?: 0) > 2) {
            chosen = stereoAlternative(audios, chosen)
            audio = chosen?.index
        }
        val spoken = langCode(chosen?.language)
        var sub = (if (ownDefaults) subs.firstOrNull { it.isForced == true && spoken != "und" && langCode(it.language) == spoken }?.index else source?.defaultSubtitleStreamIndex) ?: -1
        val mode = prefs.subtitleMode ?: "server"
        if (mode == "off") sub = -1
        else if (subtitleModeNeedsLanguage(mode)) {
            val lang = prefs.subtitleLanguage?.takeIf { it.isNotEmpty() && it != "server" } ?: uiLang ?: "en"
            val inLang = subs.filter { langMatches(it, lang) }
            val forced = inLang.filter { it.isForced == true }
            val full = inLang.filter { it.isForced != true }.sortedBy { forHearingImpaired(it) }
            val firstFull = full.firstOrNull()?.index ?: forced.firstOrNull()?.index ?: -1
            val firstForced = forced.firstOrNull()?.index ?: -1
            val audioIsLang = chosen != null && langMatches(chosen, lang)
            sub = when (mode) {
                "forced" -> firstForced
                "always" -> firstFull
                else -> if (audioIsLang) firstForced else firstFull
            }
        }
        return StreamChoice(audio, sub)
    }

    private val YOUTUBE = Regex("^(?:https?://)?(?:www\\.|m\\.)?(?:youtube(?:-nocookie)?\\.com/(?:watch\\?(?:[^#]*&)?v=|embed/|shorts/|v/)|youtu\\.be/)([A-Za-z0-9_-]{11})(?:[?&#/]|$)")

    fun youtubeId(url: String?): String? = YOUTUBE.find(url.orEmpty().trim())?.groupValues?.get(1)

    fun trailerVideoId(item: BaseItem?): String? = item?.remoteTrailers.orEmpty().firstNotNullOfOrNull { youtubeId(it.url) }
}

package dev.jellycloud.player.core

import dev.jellycloud.player.playback.OwnServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.floor
import kotlin.math.roundToInt

// Wiedergabe ohne Android. DeviceProfile: Port von src/shared/android-profile.js (mit dessen Testfaellen). PlaybackRules: Adresse und Untertitel aus
// PlaybackInfo (resolvePlayback in mobile/host-capacitor.js, Token nie in der Adresse), wie der Server liefert und warum (PlaybackPlan.outlook der
// Apple-App), was die App beim Umwandeln kleiner anfragt (foreseen, followUps, wie src/shared/transcode-rules.js: weniger Ton, wenn das Bild dafuer
// unveraendert kommt, sonst eine kleinere Aufloesung) und Stuecklaenge des Stroms (pieceLength), Regeln fuer Ueberspringen aus
// src/shared/player-rules.js. PlaybackPlanner: der Plan fuer den Player wie plan() in mobile/host-capacitor.js, mit der Obergrenze aus
// `Bitrate.planBitrate`.

class PlaybackProblem(message: String) : Exception(message)

object DeviceProfile {
    data class VideoCaps(val maxWidth: Int = 0, val maxHeight: Int = 0, val tenBit: Boolean = false, val hardware: Boolean = true)
    /** Was das Geraet abspielt (DeviceCodecs.read): Decoder je Bildformat, Ton mit Decoder oder Durchleitung, Dolby Vision. */
    data class Caps(
        val video: Map<String, VideoCaps>,
        val audio: Set<String> = emptySet(),
        val passthrough: Set<String> = emptySet(),
        val dolbyVision: Boolean = false,
    )

    /** Container, die Media3 selbst oeffnet. */
    const val CONTAINERS = "mp4,m4v,mov,mkv,webm,ts,mpegts,avi"
    private val BASE_AUDIO = listOf("aac", "mp3", "opus", "flac", "vorbis")
    private val OPTIONAL_AUDIO = listOf("ac3", "eac3", "dts", "truehd", "mp2")
    /** Ohne Angaben des Geraets: was jedes Android-Handy ab Version 5 kann. */
    val FALLBACK = Caps(mapOf("h264" to VideoCaps(), "hevc" to VideoCaps(tenBit = true), "vp8" to VideoCaps(), "vp9" to VideoCaps()))
    private val TEXT_SUBS = listOf("srt", "subrip", "vtt", "webvtt", "ass", "ssa")
    private val EMBED_SUBS = TEXT_SUBS + listOf("mov_text", "pgssub", "pgs", "dvdsub", "dvbsub")
    private val VIDEO_KEYS = listOf("h264" to "h264", "hevc" to "hevc", "vp9" to "vp9", "vp8" to "vp8", "av1" to "av1", "mpeg2" to "mpeg2video", "mpeg4" to "mpeg4")

    /** Antwort von DeviceCodecs in fester Form; ohne brauchbare Antwort (kein H.264) die Annahme FALLBACK. */
    fun caps(raw: JsonElement?): Caps {
        val o = raw as? JsonObject ?: return FALLBACK
        val video = o["video"] as? JsonObject ?: return FALLBACK
        if (video["h264"] !is JsonObject) return FALLBACK
        fun prim(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { !it.isString }
        fun JsonObject.size(k: String) = prim(this[k])?.doubleOrNull?.takeIf { it.isFinite() && it > 0 }?.roundToInt() ?: 0
        fun JsonObject.flag(k: String) = prim(this[k])?.booleanOrNull
        fun flags(e: JsonElement?) = (e as? JsonObject)?.filter { (_, v) -> prim(v)?.booleanOrNull == true }?.keys ?: emptySet()
        val v = video.mapNotNull { (k, e) -> (e as? JsonObject)?.let { k to VideoCaps(it.size("maxWidth"), it.size("maxHeight"), it.flag("tenBit") == true, it.flag("hardware") != false) } }.toMap()
        return Caps(v, flags(o["audio"]), flags(o["passthrough"]), prim(o["dolbyVision"])?.booleanOrNull == true)
    }

    private fun normalize(caps: Caps?): Caps = if (caps == null || "h264" !in caps.video) FALLBACK else caps

    /** Bildformate, die unveraendert laufen; AV1 nur mit Decoder in der Hardware. */
    fun videoCodecs(caps: Caps?): List<String> {
        val c = normalize(caps)
        return VIDEO_KEYS.filter { (k, _) -> c.video[k]?.let { k != "av1" || it.hardware } == true }.map { it.second }
    }

    fun audioCodecs(caps: Caps?): List<String> {
        val c = normalize(caps)
        return BASE_AUDIO + OPTIONAL_AUDIO.filter { it in c.audio || it in c.passthrough }
    }

    /** Tonformate, die der Server in den Strom des Umwandlers (TS) uebernehmen darf; alles andere wird dort AAC. */
    fun streamedAudio(caps: Caps?): List<String> = listOf("aac", "mp3") + listOf("ac3", "eac3").filter { it in audioCodecs(caps) }

    private fun codecProfiles(c: Caps, codecs: List<String>): List<JsonObject> = codecs.mapNotNull { codec ->
        val v = c.video[if (codec == "mpeg2video") "mpeg2" else codec] ?: return@mapNotNull null
        val conditions = buildJsonArray {
            fun cond(kind: String, property: String, value: String) = addJsonObject {
                put("Condition", kind); put("Property", property); put("Value", value); put("IsRequired", false)
            }
            if (v.maxWidth > 0) cond("LessThanEqual", "Width", "${v.maxWidth}")
            if (v.maxHeight > 0) cond("LessThanEqual", "Height", "${v.maxHeight}")
            // H.264 mit 10 Bit kann kein Android-Decoder; HEVC, VP9 und AV1 nur mit Main-10- bzw. Profil-2-Unterstuetzung
            if (codec == "h264" || (codec in listOf("hevc", "vp9", "av1") && !v.tenBit)) cond("LessThanEqual", "VideoBitDepth", "8")
            // Dolby Vision ohne Basis (Profil 5) zeigt ohne DV-Decoder falsche Farben
            if (codec in listOf("hevc", "av1") && !c.dolbyVision) cond("NotEquals", "VideoRangeType", "DOVI")
        }
        if (conditions.isEmpty()) null else buildJsonObject { put("Type", "Video"); put("Codec", codec); put("Conditions", conditions) }
    }

    /**
     * Das Geraeteprofil. maxBitrate: Obergrenze der Anfrage (`Bitrate.planBitrate`, immer eine Zahl); staticFloor: so hoch mindestens fuer
     * unveraenderte Dateien; audioChannels: Kanaele beim Umwandeln des Tons; fallback: Rueckfall nach einem Fehler des Decoders (nur H.264 und AAC);
     * limits: was der Server wegen der Datenrate kleiner liefern soll (`PlaybackRules.foreseen`, `followUps`, Pflicht fuer ihn).
     */
    fun build(
        maxBitrate: Long, audioChannels: Int = 6, caps: Caps? = null, staticFloor: Long = 0, fallback: Boolean = false,
        limits: PlaybackRules.Limits? = null,
    ): JsonObject {
        val c = normalize(caps)
        val video = videoCodecs(c)
        val audio = audioCodecs(c)
        val hlsVideo = if (c.video["hevc"] != null && !fallback) "hevc,h264" else "h264"
        val hlsAudio = if (fallback) "aac" else streamedAudio(c).joinToString(",")
        return buildJsonObject {
            put("Name", "Jellycloud Player (Android, Media3)")
            put("MaxStreamingBitrate", maxBitrate)
            put("MaxStaticBitrate", maxOf(maxOf(0L, staticFloor), maxOf(0L, maxBitrate)))
            put("MusicStreamingTranscodingBitrate", 384_000)
            putJsonArray("DirectPlayProfiles") {
                addJsonObject { put("Type", "Video"); put("Container", CONTAINERS); put("VideoCodec", video.joinToString(",")); put("AudioCodec", audio.joinToString(",")) }
            }
            putJsonArray("TranscodingProfiles") {
                addJsonObject {
                    put("Type", "Video"); put("Container", "ts"); put("Protocol", "hls"); put("Context", "Streaming")
                    put("VideoCodec", hlsVideo); put("AudioCodec", hlsAudio); put("MaxAudioChannels", "${limits?.audioChannels ?: audioChannels}")
                    put("MinSegments", 1); put("BreakOnNonKeyFrames", true); put("EnableSubtitlesInManifest", false)
                }
            }
            putJsonArray("ContainerProfiles") {}
            putJsonArray("CodecProfiles") {
                codecProfiles(c, video).forEach { add(it) }
                fun atMost(type: String, vararg values: Pair<String, Int?>) {
                    if (values.any { it.second != null }) addJsonObject {
                        put("Type", type)
                        putJsonArray("Conditions") {
                            for ((property, value) in values) if (value != null) addJsonObject { put("Condition", "LessThanEqual"); put("Property", property); put("Value", "$value"); put("IsRequired", true) }
                        }
                    }
                }
                atMost("Video", "Height" to limits?.height, "VideoFramerate" to limits?.framerate)
                atMost("VideoAudio", "AudioBitrate" to limits?.audioBitrate)
            }
            putJsonArray("ResponseProfiles") {}
            putJsonArray("SubtitleProfiles") {
                TEXT_SUBS.forEach { f -> addJsonObject { put("Format", f); put("Method", "External") } }
                EMBED_SUBS.forEach { f -> addJsonObject { put("Format", f); put("Method", "Embed") } }
            }
        }
    }
}

object PlaybackRules {
    /** Abschnitte, die der Server liefert, und die Wartezeiten (src/shared/player-rules.js). */
    val SEGMENT_TYPES = listOf("Intro", "Outro", "Recap", "Preview")
    val SKIP_DELAYS = listOf(0, 3, 5, 8, 10)
    const val DEFAULT_SKIP_DELAY = 5
    const val COUNTDOWN_S = 5
    const val CREDITS_COUNTDOWN_S = 10
    val VIDEO_FORMATS = listOf("auto", "fit", "fill", "stretch")
    const val AUTO_FILL_TOLERANCE = 0.12f
    private val SKIP_MODES = mapOf("Intro" to listOf("button", "auto", "off"), "Outro" to listOf("button", "auto", "off"), "Recap" to listOf("auto", "off"), "Preview" to listOf("auto", "off"))
    private val DEFAULT_MODES = mapOf("Intro" to "button", "Outro" to "button", "Recap" to "off", "Preview" to "off")

    /** 'button' | 'auto' | 'off'; Unbekanntes (auch "Knopf" bei Rueckblick und Vorschau, die keinen haben) faellt auf den Standard der Art. */
    fun skipMode(prefs: AppPrefs, type: String): String {
        val allowed = SKIP_MODES[type] ?: return "off"
        val v = prefs.skipMode(type)
        return if (v in allowed) v else DEFAULT_MODES.getValue(type)
    }

    fun skipDelay(prefs: AppPrefs): Int = if (prefs.skipDelay in SKIP_DELAYS) prefs.skipDelay else DEFAULT_SKIP_DELAY

    fun videoFormat(value: String?): String = if (value in VIDEO_FORMATS) value!! else "auto"

    // ---------- Adressen ----------

    /** Parameter einer Adresse (auch einer relativen), Namen klein geschrieben; der erste gewinnt. */
    fun query(url: String?): Map<String, String> {
        val q = url.orEmpty().substringAfter('?', "").substringBefore('#')
        val out = linkedMapOf<String, String>()
        for (part in q.split('&')) {
            if (part.isEmpty()) continue
            val i = part.indexOf('=')
            val key = decode(if (i < 0) part else part.substring(0, i)).lowercase()
            if (key !in out) out[key] = if (i < 0) "" else decode(part.substring(i + 1))
        }
        return out
    }

    private fun decode(s: String) = try { URLDecoder.decode(s, "UTF-8") } catch (_: IllegalArgumentException) { s }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /**
     * Eine Adresse des Servers als vollstaendige Adresse ohne Token (Media3 sendet es im Kopf). Relative Adressen haengen an der Serveradresse; eine,
     * die schon mit dem Pfad des Servers beginnt, bekommt ihn nicht doppelt. Liegt sie bei einem anderen Rechner, gibt es sie nicht (sonst ginge das
     * Token dorthin).
     */
    fun absolute(base: String, rel: String): String {
        val root = base.trimEnd('/').toHttpUrlOrNull() ?: throw PlaybackProblem(UiLanguage.text("Die Serveradresse ist ungültig.", "The server address is invalid."))
        val origin = root.resolve("/").toString().trimEnd('/')
        val prefix = root.encodedPath.trimEnd('/')
        val full = when {
            Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(rel) -> rel
            rel.startsWith("//") -> "${root.scheme}:$rel" // ohne Schema: ein anderer Rechner (wird unten abgewiesen)
            prefix.isNotEmpty() && rel.startsWith("$prefix/") -> origin + rel
            else -> base.trimEnd('/') + (if (rel.startsWith("/")) "" else "/") + rel
        }
        val u = full.toHttpUrlOrNull() ?: throw PlaybackProblem(UiLanguage.text("Die Stream-Adresse ist ungültig.", "The stream address is invalid."))
        if (!OwnServer.same(root, u) || u.username.isNotEmpty() || u.password.isNotEmpty()) {
            throw PlaybackProblem(UiLanguage.text("Der Stream liegt außerhalb des angemeldeten Servers.", "The stream is outside the signed-in server."))
        }
        return Bitrate.withoutAccessToken(full)!!
    }

    fun subtitleMime(url: String): String = when {
        Regex("\\.(web)?vtt(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(url) -> "text/vtt"
        Regex("\\.(ass|ssa)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(url) -> "text/x-ssa"
        else -> "application/x-subrip"
    }

    data class ExternalSubtitle(val index: Int, val url: String, val title: String, val lang: String) {
        val mime: String get() = subtitleMime(url)
    }

    /** direct: die Datei laeuft, wie sie ist (Direct Play); hls: der Server baut den Strom (Umverpacken oder Neukodieren). */
    data class Resolved(
        val url: String, val direct: Boolean, val hls: Boolean, val source: MediaSource, val playSessionId: String?, val mediaSourceId: String?,
        val external: List<ExternalSubtitle>,
    )

    fun errorText(code: String?): String = when (code) {
        "NotAllowed" -> UiLanguage.text("Für diesen Titel fehlt die Wiedergabeberechtigung.", "You don’t have permission to play this title.")
        "RateLimitExceeded" -> UiLanguage.text("Der Server lässt zurzeit keinen weiteren Stream zu.", "The server doesn’t allow another stream right now.")
        else -> UiLanguage.text("Der Server hat keinen kompatiblen Stream angeboten.", "The server didn’t offer a compatible stream.")
    }

    /** Adresse und Untertitel aus der Antwort auf PlaybackInfo. */
    fun resolve(info: PlaybackInfoResponse, base: String, itemId: String, mediaSourceId: String?, deviceId: String, forceTranscode: Boolean): Resolved {
        val source = info.mediaSources.firstOrNull { it.id == mediaSourceId } ?: info.mediaSources.firstOrNull() ?: throw PlaybackProblem(errorText(info.errorCode))
        val sourceId = source.id ?: mediaSourceId ?: itemId
        fun static(): String {
            val q = mutableListOf("static=true", "mediaSourceId=${enc(sourceId)}", "deviceId=${enc(deviceId)}")
            info.playSessionId?.takeIf { it.isNotEmpty() }?.let { q += "playSessionId=${enc(it)}" }
            source.eTag?.takeIf { it.isNotEmpty() }?.let { q += "tag=${enc(it)}" }
            source.liveStreamId?.takeIf { it.isNotEmpty() }?.let { q += "liveStreamId=${enc(it)}" }
            return absolute(base, "/Videos/${enc(itemId)}/stream?" + q.joinToString("&"))
        }
        val transcoding = source.transcodingUrl?.takeIf { it.isNotBlank() }
        val (url, direct, hls) = when {
            source.supportsDirectPlay == true && !forceTranscode -> Triple(static(), true, false)
            transcoding != null -> Triple(absolute(base, transcoding), false, true)
            source.supportsDirectStream == true -> Triple(static(), false, false)
            else -> throw PlaybackProblem(UiLanguage.text("Der Server kann diese Datei für dieses Gerät nicht abspielen.", "The server can’t play this file on this device."))
        }
        // Untertitel als eigene Datei: bei HLS alle, die der Server so liefert (im Strom stehen keine), sonst die neben der Datei
        val external = source.streams.filter { s ->
            s.isSubtitle && !s.deliveryUrl.isNullOrBlank() && (hls || s.isExternal == true) &&
                (s.deliveryMethod == "External" || (s.deliveryMethod.isNullOrEmpty() && s.isExternal == true))
        }.mapNotNull { s ->
            val address = runCatching { absolute(base, s.deliveryUrl!!) }.getOrNull() ?: return@mapNotNull null
            ExternalSubtitle(s.index, address, s.displayTitle ?: s.title ?: s.language ?: UiLanguage.text("Extern", "External"), s.language.orEmpty())
        }
        return Resolved(url, direct, hls, source, info.playSessionId, source.id ?: mediaSourceId, external)
    }

    // ---------- Wie der Server liefert ----------

    private val AGAINST_VIDEO = listOf("Video", "RefFrames", "Anamorphic", "Interlaced")

    /** Die Umwandlung, die der Server in der Adresse seines Stroms beschreibt. video, audio: Ziele in bit/s (0 = nicht genannt). */
    private class Conversion(source: MediaSource, url: String?) {
        private val q = query(url)
        private val picture = source.video
        private fun number(name: String) = q[name]?.toDoubleOrNull()?.takeIf { it > 0 }
        private fun list(name: String) = q[name].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

        val reasons = list("transcodereasons")
        val video = number("videobitrate") ?: 0.0
        val audio = number("audiobitrate") ?: 0.0
        val pictureRate = picture?.bitRate ?: 0
        val height = minOf(picture?.height ?: 0, number("maxheight")?.toInt() ?: Int.MAX_VALUE)
        val framerate = minOf(picture.fps, number("maxframerate") ?: Double.MAX_VALUE)
        /** Kanaele, die beim Umwandeln des Tons hoechstens ankommen; Int.MAX_VALUE, wenn weder die Spur noch der Server sie nennt. */
        val channels = minOf(
            (source.streams.firstOrNull { it.isAudio && it.index == q["audiostreamindex"]?.toIntOrNull() } ?: source.defaultAudio)?.channels?.takeIf { it > 0 } ?: Int.MAX_VALUE,
            number("transcodingmaxaudiochannels")?.toInt() ?: Int.MAX_VALUE,
        )
        val overBitrate = reasons.any { it.contains("Bitrate", ignoreCase = true) }
        /** Ein Untertitel kommt ins Bild; das nennt Jellyfin nicht als Grund. */
        val burnsIn = q["subtitlemethod"] == "Encode" && (q["subtitlestreamindex"]?.toIntOrNull() ?: -1) >= 0
        /** Kodiert der Server das Bild neu, gleich bei welcher Datenrate? */
        val againstVideo = reasons.any { r -> AGAINST_VIDEO.any { r.startsWith(it) } } || breaksCondition()
        /** Kopiert er es, von einem Untertitel im Bild abgesehen? */
        val fitsVideo = !againstVideo && pictureRate > 0 && pictureRate <= video

        /**
         * Das Bild haelt eine Bedingung des Geraeteprofils nicht ein (`DeviceProfile.codecProfiles`: Groesse, Bittiefe, HDR-Art). Liegt die Datei zugleich ueber der
         * Datenrate, nennt Jellyfin nur diese als Grund; die Bedingung steht dann allein in der Adresse, und er haelt sie trotzdem ein (gemessen an 12.4).
         */
        private fun breaksCondition(): Boolean {
            val v = picture ?: return false
            val codec = v.codec.orEmpty().lowercase()
            fun over(name: String, value: Int?) = (value ?: 0) > (number(name) ?: Double.MAX_VALUE)
            val ranges = list("$codec-rangetype")
            return over("maxwidth", v.width) || over("maxheight", v.height) || over("$codec-videobitdepth", v.bitDepth) ||
                (ranges.isNotEmpty() && !v.videoRangeType.isNullOrBlank() && v.videoRangeType !in ranges)
        }
    }

    /**
     * Kopiert der Server das Bild dieser Antwort (HLS)? Ja, wenn nichts gegen das Bild selbst spricht und seine Datenrate unter dem Ziel liegt (Jellyfin
     * EncodingHelper.CanStreamCopyVideo). Ohne bekannte Datenrate des Bildes nein.
     */
    fun copiesVideo(source: MediaSource): Boolean = Conversion(source, source.transcodingUrl).let { it.fitsVideo && !it.burnsIn }

    /**
     * Was die App beim Umwandeln kleiner anfragt: das Bild (height, framerate) oder den Ton (audioBitrate in bit/s; audioChannels nur, wenn er dafuer Kanaele
     * verliert).
     */
    data class Limits(val height: Int? = null, val framerate: Int? = null, val audioBitrate: Int? = null, val audioChannels: Int? = null) {
        /** Fuers Protokoll: "Ton bis 320 kbit/s in Stereo", "Bild bis 1080p 30 fps". */
        val label: String get() = if (audioBitrate != null) "Ton bis ${audioBitrate / 1000} kbit/s" + when (audioChannels) { null -> ""; 2 -> " in Stereo"; else -> " in 5.1" }
            else "Bild bis" + (height?.let { " ${it}p" } ?: "") + (framerate?.let { " $it fps" } ?: "")
    }

    /** Der Ton wird in Stufen von 64 kbit/s begrenzt. Unter diesen Werten klaenge er hoerbar schlechter: dann lieber weniger Kanaele, zuletzt ein kleineres Bild. */
    private const val AUDIO_STEP = 64_000
    private fun leastAudio(channels: Int) = when { channels > 6 -> 512_000; channels > 2 -> 384_000; else -> 192_000 }
    private val MediaStream?.fps: Double get() = this?.let { it.realFrameRate ?: it.averageFrameRate } ?: 0.0

    /** So viel Ton passt in room (bit/s), wenn noetig mit weniger Kanaelen (7.1 -> 5.1 -> Stereo); sonst null. */
    private fun soundFor(room: Double, channels: Int): Limits? {
        val audio = floor(room / AUDIO_STEP).toInt() * AUDIO_STEP
        val kept = listOf(channels, 6, 2).firstOrNull { it <= channels && audio >= leastAudio(it) } ?: return null
        return Limits(audioBitrate = audio, audioChannels = kept.takeIf { it < channels })
    }

    /** Was zur Datenrate des Bildes passt: bis 4,5 Mbit/s 720p, bis 10 Mbit/s 1080p und hoechstens 30 Bilder je Sekunde, bis 20 Mbit/s 1440p; null: klein genug. */
    private fun sizeFor(videoBitrate: Double, height: Int, fps: Double): Limits? {
        val mbps = videoBitrate / 1_000_000
        val fits = when { mbps < 4.5 -> 720; mbps < 10 -> 1080; mbps < 20 -> 1440; else -> Int.MAX_VALUE }
        return Limits(fits.takeIf { height > it }, 30.takeIf { mbps < 10 && fps > 31 }).takeIf { it.height != null || it.framerate != null }
    }

    /**
     * Sprengt nur der Ton die Grenze? Jellyfin teilt sie auf: zuerst der Ton (Mehrkanal nach AAC 640 kbit/s), das Bild bekommt den Rest. Liegt die Bildspur nur
     * wenig ueber diesem Rest, kodiert der Server sie neu, und 4K und HDR gehen fuer ein paar hundert kbit/s Ton verloren. Reicht der Platz neben der
     * unveraenderten Bildspur fuer guten Ton, eine Grenze fuer ihn, bei zu wenig Platz fuer alle Kanaele mit weniger (soundFor), sonst null. Beide Ziele
     * zusammen sind die Grenze, die der Server angewandt hat; sie wird nie ueberschritten.
     */
    fun fittingAudio(source: MediaSource): Limits? {
        val c = Conversion(source, source.transcodingUrl)
        if (!c.overBitrate || c.againstVideo || c.burnsIn || c.video <= 0 || c.pictureRate <= c.video) return null
        return soundFor(c.video + c.audio - c.pictureRate, c.channels)
    }

    /** Muss der Server das Bild wegen der Datenrate neu kodieren: was dazu passt (sizeFor). Sonst, und wenn er das Bild kopiert, null. */
    fun fittingLimits(source: MediaSource): Limits? {
        val c = Conversion(source, source.transcodingUrl)
        return if (!c.overBitrate || c.video <= 0 || copiesVideo(source)) null else sizeFor(c.video, c.height, c.framerate)
    }

    /**
     * Was diese Antwort noch offen laesst, der Reihe nach: weniger Ton (nur er sprengt die Grenze), sonst ein kleineres Bild. Leer: die Antwort gilt.
     * keepPicture = false: Rueckfall nach einem Fehler, dann wird nichts dafuer getan, dass gerade das Bild bleibt, das sich nicht abspielen liess.
     */
    fun alternatives(source: MediaSource, keepPicture: Boolean = true): List<Limits> =
        listOfNotNull(if (keepPicture) fittingAudio(source) else null, fittingLimits(source))

    /** Bringt die Antwort, was mit diesen Grenzen angefragt war? Weniger Ton nur, wenn das Bild dafuer wirklich unveraendert kommt. */
    fun delivers(limits: Limits?, source: MediaSource?): Boolean = limits?.audioBitrate == null || (source != null && copiesVideo(source))

    /**
     * Was davon schon vor der ersten Anfrage feststeht, aus den Angaben der Datei: dann reicht eine (seit 1.2.120; Apple 147.31). ceiling: Obergrenze der Anfrage in
     * bit/s, channels: Kanaele der Ausgabe, copied: Tonformate, die der Server uebernimmt. null: die Datei liegt nicht ueber der Grenze, das Bild passt neben den
     * Ton, den der Server von sich aus waehlt (eine Spur, die er uebernimmt, mit ihrer eigenen Datenrate, sonst AAC mit 640 bzw. 384 kbit/s), oder eine Angabe
     * fehlt. Kleiner wird das Bild hier nur angefragt, wenn es allein schon ueber der Grenze liegt: sonst erzwaenge die Anfrage womoeglich erst das Neukodieren.
     * Kommt es anders (Untertitel im Bild, Decoder, niedrigere Grenze am Server), sagt es die Antwort: `followUps`.
     */
    fun foreseen(source: MediaSource, ceiling: Long, channels: Int, copied: List<String>, audioIndex: Int?): Limits? {
        val video = source.video ?: return null
        val rate = video.bitRate?.takeIf { it > 0 } ?: return null
        if ((source.bitrate ?: 0) <= ceiling) return null
        val track = source.streams.firstOrNull { it.isAudio && it.index == audioIndex } ?: source.defaultAudio
        val heard = minOf(track?.channels?.takeIf { it > 0 } ?: Int.MAX_VALUE, channels)
        val served = track?.bitRate?.takeIf { it > 0 && track.codec?.lowercase() in copied } ?: if (heard > 2) 640_000 else 384_000
        val room = (ceiling - rate).toDouble()
        return when {
            room < 0 -> sizeFor((ceiling - served).toDouble(), video.height ?: 0, video.fps)
            served > room -> soundFor(room, heard)
            else -> null
        }
    }

    /**
     * Was nach der Antwort auf die Anfrage mit asked (`foreseen`; null: ohne Grenzen) noch anzufragen ist, der Reihe nach. Es zaehlt die erste, deren Antwort
     * bringt, was sie soll (`delivers`); keine: die Antwort, die schon da ist. Noch weniger Ton bekommt hoechstens die Kanaele aus asked; dieselbe Grenze noch
     * einmal hilft nicht. War der Ton umsonst begrenzt, steht am Ende null: noch einmal ohne Grenzen.
     */
    fun followUps(asked: Limits?, source: MediaSource, keepPicture: Boolean = true): List<Limits?> {
        val list = alternatives(source, keepPicture).map { if (it.audioBitrate != null) it.copy(audioChannels = it.audioChannels ?: asked?.audioChannels) else it }.filter { it != asked }
        return if (delivers(asked, source)) list else list + null
    }

    /** So weit liegen Schluesselbilder ueblicher Dateien hoechstens auseinander (Vorgabe von x264 und x265: 250 Bilder, bei 24 je Sekunde 10,4 s). */
    private const val KEYFRAME_GAP = 10.5
    private val LONG_PIECES = 12..24
    /** Liest der Server die Schluesselbilder vorab aus der Datei? Von sich aus nur bei MKV (encoding.xml, AllowOnDemandMetadataBasedKeyframeExtraction...). */
    private val MediaSource.knowsKeyframes: Boolean get() = container == "mkv"

    /**
     * Stuecklaenge in Sekunden, um die die App bittet (SegmentLength); null: die des Servers (3 s beim Neukodieren, 6 s beim Umverpacken). runtime: Laufzeit (s).
     * Beim Neukodieren setzt er an jede Grenze ein Schluesselbild. Nur ein Rest am Ende, der kuerzer ist als ein Bild, wird nie zu einem Stueck, und er finge beim
     * Nachfragen neu an: dann eine Laenge ohne solchen Rest. Kopiert er das Bild, kann er nur an den Schluesselbildern schneiden, die da sind (seit 1.2.121,
     * gemessen an Jellyfin 12.4):
     * - MKV: er liest sie vorher aus der Datei, die Liste stimmt. 3 s statt 6 s: Starts und Spruenge muessen weniger laden, bevor das Bild steht.
     * - Sonst (MP4) nennt die Liste gleich lange Stuecke, geschnitten wird spaeter. Liegen die Schluesselbilder weiter auseinander als ein Stueck lang ist, laufen
     *   Liste und Inhalt davon. Deshalb Stuecke und ein Rest am Ende, in denen sicher ein Schluesselbild liegt (KEYFRAME_GAP). Der Player laedt vom Anfang des
     *   Stuecks bis zur Stelle (`loosePieces`): von diesen Laengen die, bei der die Startstelle (start, Sekunden) nah am Anfang eines Stuecks liegt und das Stueck
     *   auch fuer die Spruenge danach kurz ist.
     */
    fun pieceLength(source: MediaSource, runtime: Double?, start: Double = 0.0): Int? {
        fun rest(length: Int) = if (runtime != null && runtime > 0) runtime % length else 0.0
        fun ends(length: Int, least: Double) = rest(length).let { it <= 0.0005 || it >= least }
        fun visible(length: Int) = ends(length, 0.25)
        return when {
            !copiesVideo(source) -> if (visible(3) && visible(6)) null else listOf(4, 5, 2).firstOrNull(::visible)
            source.knowsKeyframes -> listOf(3, 4, 5, 2).firstOrNull(::visible) ?: 3
            runtime != null && runtime <= LONG_PIECES.first -> LONG_PIECES.first
            else -> LONG_PIECES.filter { ends(it, KEYFRAME_GAP) }.minByOrNull { start % it + it / 2.0 } ?: LONG_PIECES.maxBy(::rest)
        }
    }

    /** Die Adresse des Stroms mit dieser Stuecklaenge; eine, die der Server schon nennt, bleibt. */
    fun withPieceLength(url: String, source: MediaSource, runtime: Double?, start: Double = 0.0): String {
        if (!url.substringBefore('#').substringBefore('?').endsWith(".m3u8", ignoreCase = true) || "segmentlength" in query(url)) return url
        val length = pieceLength(source, runtime, start) ?: return url
        val hash = url.indexOf('#')
        val (head, tail) = if (hash < 0) url to "" else url.substring(0, hash) to url.substring(hash)
        return head + (if ('?' in head) "&" else "?") + "SegmentLength=$length" + tail
    }

    /** Aufnahmen und Scheiben: die Zeit in der Datei beginnt nicht bei 0, der Strom nennt sie so. */
    private val OWN_CLOCK = setOf("ts", "mpegts", "m2ts", "mts", "mpeg", "mpg", "vob", "wtv")

    /**
     * Nennt die Liste dieses Stroms die Anfaenge der Stuecke nur ungefaehr (kopiertes Bild, und der Server kennt die Schluesselbilder nicht)? Dann nimmt der
     * Player die Zeit aus dem Strom statt aus der Liste und laedt noetigenfalls ein Stueck frueher (FilmTimeHls, seit 1.2.124). Bei OWN_CLOCK bleibt es bei der
     * Liste.
     */
    fun loosePieces(source: MediaSource): Boolean = copiesVideo(source) && !source.knowsKeyframes && source.container?.lowercase() !in OWN_CLOCK

    enum class Kind(val method: String, val title: String) {
        DIRECT_PLAY("DirectPlay", "Direct Play"), DIRECT_STREAM("DirectStream", "Direct Stream"), TRANSCODE("Transcode", "Transcoding")
    }

    private val REASON_BITRATE get() = UiLanguage.text("Datenrate", "Bitrate")

    data class Outlook(val kind: Kind, val reason: String? = null) {
        /** "Transcoding · Datenrate auf 11 Mbit/s" */
        val label: String get() = reason?.let { "${kind.title} · $it" } ?: kind.title
    }

    /**
     * Wie der Server liefert und warum (Jellyfin nennt die Gruende in der Adresse des Stroms). subtitleBurnedIn: ein gewaehlter Untertitel kommt
     * weder als Datei noch in der Datei, also ins Bild.
     */
    fun outlook(r: Resolved, subtitleBurnedIn: Boolean = false): Outlook {
        if (r.direct) return Outlook(Kind.DIRECT_PLAY)
        if (!r.hls) return Outlook(Kind.DIRECT_STREAM)
        val c = Conversion(r.source, r.url)
        val reasons = c.reasons
        val copies = c.overBitrate && c.fitsVideo
        val videoOverTarget = c.video > 0 && c.pictureRate > c.video
        if (c.overBitrate && !copies) {
            val total = c.video + c.audio
            val mbit = Math.round(total / 1_000_000)
            return Outlook(Kind.TRANSCODE, if (total > 0) UiLanguage.text("Datenrate auf $mbit Mbit/s", "Bitrate limited to $mbit Mbit/s") else REASON_BITRATE)
        }
        if (c.againstVideo) return Outlook(Kind.TRANSCODE, UiLanguage.text("Videoformat", "Video format"))
        if (reasons.any { it.startsWith("Subtitle") } || subtitleBurnedIn || c.burnsIn) return Outlook(Kind.TRANSCODE, UiLanguage.text("Untertitel im Bild", "Burned-in subtitles"))
        if (reasons.any { it.startsWith("Audio") || it.startsWith("SecondaryAudio") }) {
            return if (videoOverTarget) Outlook(Kind.TRANSCODE, REASON_BITRATE) else Outlook(Kind.DIRECT_STREAM, UiLanguage.text("Tonformat", "Audio format"))
        }
        if (copies) return Outlook(Kind.DIRECT_STREAM, UiLanguage.text("Datenrate des Tons", "Audio bitrate"))
        if (reasons.any { it.startsWith("Container") }) {
            return if (videoOverTarget) Outlook(Kind.TRANSCODE, REASON_BITRATE) else Outlook(Kind.DIRECT_STREAM, UiLanguage.text("Dateiformat", "File format"))
        }
        // Kein Grund genannt (Umsetzung von der App verlangt): das Bild bleibt, wenn der Server es kopieren darf und kann
        val q = query(r.url)
        val offered = q["videocodec"].orEmpty().lowercase().split(',').map { it.trim() }
        val codec = r.source.video?.codec?.lowercase()
        if (q["allowvideostreamcopy"]?.lowercase() != "false" && codec != null && codec in offered && !videoOverTarget) return Outlook(Kind.DIRECT_STREAM)
        return Outlook(Kind.TRANSCODE)
    }

    // ---------- Angaben fuer den Player (Texte im Bundle, wie mobile/host-capacitor.js sie schickt) ----------

    fun skipJson(prefs: AppPrefs): String = buildJsonObject {
        put("intro", skipMode(prefs, "Intro")); put("outro", skipMode(prefs, "Outro"))
        put("recap", skipMode(prefs, "Recap")); put("preview", skipMode(prefs, "Preview"))
        put("delay", skipDelay(prefs)); put("autoplayNext", prefs.autoPlayNext)
        put("countdown", COUNTDOWN_S); put("creditsCountdown", CREDITS_COUNTDOWN_S)
    }.toString()

    /** Untertitelstil (Einstellungen > Untertitel): Groesse; mit Hintergrund ein Kasten, sonst eine Kontur wie unter Windows. */
    fun subtitleStyleJson(prefs: AppPrefs): String = buildJsonObject {
        put("scale", if (prefs.subtitleScale > 0) prefs.subtitleScale else 1.0)
        put("position", 100); put("color", "#ffffff")
        put("outline", if (prefs.subtitleBackground) 0 else 2)
        put("background", if (prefs.subtitleBackground) 60 else 0)
        put("bold", false); put("assStyle", false)
    }.toString()

    fun segmentsJson(segments: List<MediaSegment>): String = buildJsonArray {
        segments.filter { it.end > it.start && it.type in SEGMENT_TYPES }.forEach { s -> addJsonObject { put("type", s.type); put("start", s.start); put("end", s.end) } }
    }.toString()

    fun subtitlesJson(external: List<ExternalSubtitle>, selected: Int?): String = buildJsonArray {
        external.forEach { s -> addJsonObject { put("index", s.index); put("url", s.url); put("title", s.title); put("lang", s.lang); put("mime", s.mime); put("selected", s.index == selected) } }
    }.toString()

    /**
     * Zeilen der Spuren im Menue des Players, benannt wie auf der Detailseite und unter Windows (`TrackLabel`): die Sprache in der Sprache der Oberflaeche,
     * darunter Format und Besonderheiten. Der Text des Servers (`displayTitle`) ist immer englisch und wiederholt beides.
     */
    private fun trackRows(streams: List<MediaStream>, kind: String): JsonArray = buildJsonArray {
        streams.forEach { s -> addJsonObject { put("index", s.index); put("label", TrackLabel.name(s, kind, streams)); put("detail", TrackLabel.details(s).joinToString(" · ")) } }
    }

    private fun audioRows(streams: List<MediaStream>) = trackRows(streams.filter { it.isAudio }, UiLanguage.text("Ton", "Audio"))
    private fun subtitleRows(streams: List<MediaStream>) = trackRows(streams.filter { it.isSubtitle }, UiLanguage.text("Untertitel", "Subtitles"))
    private fun rows(streams: List<MediaStream>) = buildJsonObject {
        put("audio", audioRows(streams))
        put("subtitles", subtitleRows(streams))
    }

    /** Spuren zur Auswahl bei HLS: Media3 kennt dort nur die Spur im Strom, die Liste kommt vom Server (Wechsel = neu planen). */
    fun tracksJson(streams: List<MediaStream>): String = rows(streams).toString()

    /**
     * Direct Play: die Nummern der Ton- und der Untertitelspuren in der Datei, je in ihrer Reihenfolge (ohne die Untertitel aus Dateien daneben). Der
     * Player ordnet damit die Spuren, die Media3 in der Datei findet, denen des Servers zu (FileTracks im Player-Modul; unter Windows mpvTrackId in
     * src/main/profile.js): fuer die genaue Spur des Plans und fuer eine Wahl in seinem Menue, die ein neuer Plan behalten soll. Dazu die Namen aller
     * Spuren fuer dieses Menue. Blendet eine Bibliothek eingebettete Untertitel aus, nennt der Server sie nicht, zaehlt sie aber mit: null haelt ihre Stelle.
     */
    fun fileTracksJson(streams: List<MediaStream>): String {
        val inFile = streams.filter { it.isExternal != true }.sortedBy { it.index }
        val hidden = if (inFile.isEmpty()) emptyList() else (inFile.first().index..inFile.last().index) - streams.map { it.index }.toSet()
        return buildJsonObject {
            put("audio", JsonArray(inFile.filter { it.isAudio }.map { JsonPrimitive(it.index) }))
            put("subtitles", JsonArray((inFile.filter { it.isSubtitle }.map { it.index } + hidden).sorted().map { if (it in hidden) JsonNull else JsonPrimitive(it) }))
            put("names", rows(streams))
        }.toString()
    }

    private fun hex(c: Int) = "#%06x".format(c and 0xffffff)

    /** Tags neben dem Titel; hervorgehobene mit fertig gerechneten Farben (der Player zeichnet nur). */
    fun tagsJson(tags: List<MediaTag>): String = tagsArray(tags).toString()

    /** Direct Play: die Tags je Tonspur (Nummer bei Jellyfin), fuer eine Wahl im Menue des Players. */
    fun audioTagsJson(byIndex: Map<Int, List<MediaTag>>): String = buildJsonObject { byIndex.forEach { (index, tags) -> put("$index", tagsArray(tags)) } }.toString()

    private fun tagsArray(tags: List<MediaTag>): JsonArray = buildJsonArray {
        tags.forEach { t ->
            val p = MediaTags.paint(t.kind)
            addJsonObject {
                put("text", t.text)
                put("highlighted", p != null)
                if (p != null) {
                    put("fill", JsonArray(listOf(JsonPrimitive(hex(p.fillStart)), JsonPrimitive(hex(p.fillEnd)))))
                    put("outline", JsonArray(listOf(JsonPrimitive(hex(p.outlineStart)), JsonPrimitive(hex(p.outlineEnd)))))
                    put("ink", hex(p.ink))
                }
            }
        }
    }

    /** Karte "Naechste Folge"; mit Spoilerschutz ohne Bild und Beschreibung, solange die Folge nicht gesehen ist. */
    fun nextJson(next: BaseItem?, base: String, spoilerProtection: Boolean): String? {
        next ?: return null
        val hide = spoilerProtection && next.userData?.played != true
        val tag = if (hide) null else next.imageTags?.primary
        return buildJsonObject {
            put("id", next.id); put("label", Format.episodeNumbers(next)); put("title", next.name.orEmpty())
            put("overview", if (hide) "" else next.overview.orEmpty().take(400))
            put("imageUrl", tag?.let { "${base.trimEnd('/')}/Items/${next.id}/Images/Primary?maxWidth=960&quality=85&tag=${enc(it)}" } ?: "")
        }.toString()
    }

    /**
     * Liste "Teile" im Player (Film aus mehreren Dateien, Apple-App 112.35): je Teil Nummer und Angabe (der laufende "Läuft", sonst Gesehen, Restzeit oder
     * Laufzeit); null, wenn der laufende Eintrag kein Teil ist.
     */
    fun partsJson(parts: MovieParts?, currentId: String): String? {
        if (parts == null || parts.count < 2 || parts.indexOf(currentId) < 0) return null
        return buildJsonArray {
            parts.parts.forEachIndexed { i, p ->
                addJsonObject {
                    put("id", p.id); put("label", UiLanguage.text("Teil ${i + 1}", "Part ${i + 1}")); put("current", p.id == currentId)
                    put("detail", if (p.id == currentId) UiLanguage.text("Läuft", "Playing") else parts.detail(i).orEmpty())
                }
            }
        }.toString()
    }

    /** Der Teil nach dem laufenden: er spielt am Ende von selbst weiter (ohne Countdown, es ist derselbe Film). */
    fun nextPartId(parts: MovieParts?, currentId: String): String? = parts?.following(parts.indexOf(currentId))?.firstOrNull()?.id

    /**
     * Fassungen des laufenden Titels fuer den Knopf "Version" im Player (Apple-App 112.37): Name und Bild (Aufloesung, HDR, Codec); null bei nur einer.
     * Unter Windows derselbe Abschnitt oben im Menue "Qualitaet & Bildformat" (src/main/player.js `_versionsState`).
     */
    fun versionsJson(item: BaseItem, currentSourceId: String?): String? {
        val all = item.mediaSources.orEmpty().filter { !it.id.isNullOrEmpty() }
        if (all.size < 2) return null
        return buildJsonObject {
            put("current", currentSourceId?.takeIf { id -> all.any { it.id == id } } ?: all[0].id)
            putJsonArray("list") {
                all.forEachIndexed { i, s ->
                    val v = s.video
                    addJsonObject {
                        put("id", s.id); put("name", s.name?.takeIf { it.isNotBlank() } ?: "${i + 1}")
                        put("detail", listOfNotNull(Media.resolutionLabel(v?.width, v?.height), Media.hdrLabel(v)?.label, Media.VIDEO_CODEC_NAMES[v?.codec?.lowercase()])
                            .joinToString(" · "))
                    }
                }
            }
        }.toString()
    }

    /** "11,5" bzw. "11.5": Datenrate in Mbit/s mit hoechstens einer Nachkommastelle, in der Schreibweise der Sprache. */
    private fun mbit(n: Double): String {
        val tenths = Math.round(n * 10)
        val text = if (tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
        return if (UiLanguage.english()) text else text.replace('.', ',')
    }

    private fun rate(mbps: Double) = "${mbit(mbps)} Mbit/s"

    /** Name einer Stufe (`Bitrate.STEPS`, "auto", "setting") im Player und in den Einstellungen; ein eigener Wert heisst wie seine Datenrate. */
    private fun qualityName(name: String, mbps: Int): String = when (name) {
        "auto" -> UiLanguage.text("Automatisch", "Automatic")
        "setting" -> rate(mbps.toDouble())
        "1080high" -> UiLanguage.text("1080p hoch", "1080p high")
        "4k" -> "4K"
        else -> "${name}p"
    }

    /** Auswahl der Einstellung "Bitratengrenze": Wert in Mbit/s (0 = Automatisch) und Zeile, "4K · 40 Mbit/s". */
    fun qualitySettings(saved: Int): List<Pair<Int, String>> = Bitrate.settingChoices(saved).map { (mbps, name) ->
        val label = qualityName(name, mbps)
        mbps to if (name == "auto" || name == "setting") label else "$label · ${rate(mbps.toDouble())}"
    }

    /**
     * Abschnitt "Qualitaet" im Menue "Qualitaet & Bildformat" des Players (Apple-App 122.1; unter Windows buildQualityPopup in src/player/player.js):
     * "Automatisch" (ueber das Internet mit der Grenze des Servers: "bis 11 Mbit/s") und darunter die Stufen bis zu ihr (`Bitrate.qualityChoices`).
     * `current` ist die geltende Wahl (`qualityMbps`: die im Player, sonst die Einstellung; ueber der Grenze gilt sie als "Automatisch"). Die Zeile
     * der Einstellung (`settingMbps`) bleibt, auch wenn im Player etwas anderes gewaehlt ist.
     */
    fun qualityJson(qualityMbps: Int, settingMbps: Int, serverLimit: Long?): String = buildJsonObject {
        put("current", Bitrate.effectiveQuality(qualityMbps, serverLimit))
        putJsonArray("choices") {
            Bitrate.qualityChoices(maxOf(0, settingMbps), serverLimit).forEach { c ->
                addJsonObject {
                    put("mbps", c.mbps)
                    put("label", qualityName(c.name, c.mbps))
                    put("detail", when (c.name) {
                        // eine Grenze unter 50 kbit/s rundet sich auf 0: dann wie unter Windows ohne Angabe
                        "auto" -> c.detailMbps?.takeIf { it > 0 }?.let { UiLanguage.text("bis ${rate(it)}", "up to ${rate(it)}") }.orEmpty()
                        "setting" -> UiLanguage.text("Einstellung", "Setting")
                        else -> rate(c.detailMbps ?: c.mbps.toDouble())
                    })
                }
            }
        }
    }.toString()

    /** Zeile unter dem Titel: bei Folgen "Serie · S1 · E2". */
    fun subtitleLine(item: BaseItem): String =
        if (!item.isEpisode) "" else listOf(item.seriesName.orEmpty(), Format.episodeNumbers(item)).filter { it.isNotEmpty() }.joinToString(" · ")

    /** Titel in „Laeuft gerade“ des Systems (Apple: updateNowPlaying): bei einer Folge "S2 · E5 · Name", sonst der Name. */
    fun nowPlayingTitle(item: BaseItem): String = if (item.isEpisode) Format.episodeLabel(item) else item.name.orEmpty()

    /** Zeile darunter: bei einer Folge die Serie, sonst der Name der App. */
    fun nowPlayingArtist(item: BaseItem): String = if (item.isEpisode) item.seriesName.orEmpty() else "Jellycloud"

    /** Akzentfarbe fuer Schrift auf dem dunklen Grund des Players. */
    fun accentOnDark(hex: String?): String = hex(Accent.resolve(hex, 0x07080c).fg)
}

object PlaybackPlanner {
    /**
     * Was gespielt werden soll. choice: die verlangten Spuren und Fassung, mit dem Wunsch aus dem Titel davor (`TrackWish`). versionName: ohne verlangte Fassung
     * die mit diesem Namen, sonst die erste. playing: was in dieser Fassung schon laeuft und weiterlaufen soll (andere Qualitaet, Rueckfall); verlangt hat es
     * damit niemand; die Nummern stammen aus derselben Spurliste wie die der Wahl. startMs: feste Stelle (Spurwechsel, Rueckfall); sonst nach resume die
     * gemerkte Stelle oder der Anfang.
     */
    data class Request(
        val itemId: String, val choice: TrackWish.Choice = TrackWish.Choice(), val versionName: String? = null, val playing: Media.StreamChoice? = null,
        val startMs: Long? = null, val resume: Boolean = true,
    )

    /** Das Geraet beim Planen: Decoder, Kanaele der Tonausgabe, HDR des Bildschirms. */
    data class Device(val caps: DeviceProfile.Caps? = null, val outputChannels: Int = 2, val hdr: Boolean = false)

    /** Womit `TrackWish` waehlt: an Lautsprecher und Kopfhoerer die Stereo-Spur derselben Sprache, ausser "Mehrkanalton behalten" oder Mehrkanal-Ausgabe. */
    fun how(prefs: AppPrefs, lang: String, outputChannels: Int) = TrackWish.How(prefs.streamPrefs, lang, Bitrate.trackChannels(prefs.keepSurround, outputChannels))

    /** Der Eintrag mit der Fassung `source`, wie die Wiedergabe sie fuehrt (`TrackWish.renewed`). */
    fun withVersion(item: BaseItem, source: MediaSource?): BaseItem =
        if (source == null) item else item.copy(mediaSources = item.mediaSources?.map { if (it.id == source.id) source else it })

    /** Die Fassung, die spielt: die verlangte, sonst die mit dem Namen der vorigen, sonst die erste. */
    fun version(item: BaseItem, choice: TrackWish.Choice, name: String?): MediaSource? = item.mediaSources.orEmpty().let { all ->
        all.firstOrNull { it.id == choice.mediaSourceId } ?: name?.let { all.firstOrNull { s -> s.name == it } } ?: all.firstOrNull()
    }

    /** Die Wahl mit dem, was schon laeuft und weiterlaufen soll. */
    fun running(choice: TrackWish.Choice, playing: Media.StreamChoice?): TrackWish.Choice =
        playing?.let { choice.copy(audioIndex = it.audioIndex ?: choice.audioIndex, subtitleIndex = it.subtitleIndex) } ?: choice

    data class Plan(
        val item: BaseItem, val resolved: PlaybackRules.Resolved, val outlook: PlaybackRules.Outlook, val audio: MediaStream?, val subtitle: MediaStream?,
        val startMs: Long, val bitrate: Bitrate.Plan, val home: Boolean, val forced: Boolean, val limits: PlaybackRules.Limits?,
        /**
         * Die gespielte Fassung, wie sie am Eintrag steht: dort nennt der Server seine eigene Vorgabe, in der Antwort auf die Anfrage die verlangten Spuren.
         * Darf das Konto nicht umwandeln lassen, ohne die Spuren, die es nur umgewandelt gibt.
         */
        val source: MediaSource,
        /** Die Wahl der Qualitaet, mit der geplant wurde (Mbit/s, 0 = Automatisch): die Einstellung oder die aus dem Menue des Players. */
        val qualityMbps: Int = 0,
    ) {
        val hls: Boolean get() = resolved.hls
        val method: String get() = outlook.kind.method
    }

    /**
     * Fragt den Server und baut den Plan. Eintrag und Netz (Heimnetz, Grenze des Servers) zugleich; die App misst die Leitung nicht selbst
     * ("Automatisch" ist ueber das Internet die Grenze des Servers, Apple-App 122.1). `quality`: die Wahl im Menue des Players fuer diese Wiedergabe
     * (Mbit/s, 0 = Automatisch), null: die Einstellung. `known`: der Eintrag, wenn er schon mit seinen Mediendateien vorliegt (Start einer Serie,
     * Apple-App 122.2), sonst wird er geholt. Die Spuren werden schon fuer die Anfrage gewaehlt: beim Umwandeln steckt nur die angefragte im Strom.
     */
    suspend fun plan(
        client: JellyfinClient, request: Request, prefs: AppPrefs, device: Device, lang: String,
        network: suspend () -> Bitrate.Network?, forceTranscode: Boolean = false, log: (String) -> Unit = {},
        quality: Int? = null, known: BaseItem? = null,
    ): Plan = coroutineScope {
        val ready = known?.takeIf { it.id == request.itemId && !it.mediaSources.isNullOrEmpty() }
        val itemTask = async { ready ?: client.getItem(request.itemId) }
        val netTask = async { try { network() } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
        val item = itemTask.await()
        val net = netTask.await()
        val sources = item.mediaSources.orEmpty()
        if (sources.isEmpty()) throw PlaybackProblem(UiLanguage.text("Für diesen Eintrag gibt es keine Mediendatei.", "There’s no media file for this item."))
        val chosen = version(item, request.choice, request.versionName) ?: sources.first()
        val how = how(prefs, lang, device.outputChannels)
        var source = chosen
        var tracks = TrackWish.tracks(source, running(request.choice, request.playing), how)
        val wish = maxOf(0, quality ?: prefs.maxBitrateMbps)
        val bitrate = Bitrate.planBitrate(wish.toDouble(), net, chosen.bitrate?.toLong())
        val channels = Bitrate.outputChannelLimit(device.outputChannels)
        suspend fun ask(limits: PlaybackRules.Limits?) = client.getPlaybackInfo(
            item.id, DeviceProfile.build(bitrate.ceiling, channels, device.caps, Bitrate.UNLIMITED_FLOOR, forceTranscode, limits),
            startTicks = 0, maxBitrate = bitrate.ceiling, mediaSourceId = chosen.id, audioIndex = tracks.audioIndex, subtitleIndex = tracks.subtitleIndex,
            forceTranscode = forceTranscode,
        )
        fun answer(from: PlaybackInfoResponse) = from.mediaSources.firstOrNull { it.id == chosen.id } ?: from.mediaSources.firstOrNull()
        // Kodierte der Server das Bild wegen der Datenrate neu: nach weniger Ton fragen, notfalls in Stereo, wenn das Bild dafuer bleibt, sonst nach einer
        // Aufloesung, die dazu passt (4K60 bei 8 Mbit/s schafft kaum ein Server in Echtzeit): meist gleich mit der ersten Anfrage, sonst nach ihrer Antwort
        val asked = if (forceTranscode) null else PlaybackRules.foreseen(chosen, bitrate.ceiling, channels, DeviceProfile.streamedAudio(device.caps), tracks.audioIndex)
        var info = ask(asked)
        val refused = answer(info)?.let { it.supportsDirectPlay != true && it.supportsDirectStream != true && it.transcodingUrl.isNullOrBlank() } == true
        if (refused && request.playing == null) {
            // Das Konto darf nicht umwandeln lassen. Lag es nur an einer Spur, die es bloss umgewandelt gibt, laeuft der Titel mit denen, die in der Datei stecken;
            // laeuft er schon (request.playing), bleibt es bei dem, was laeuft
            val direct = TrackWish.playable(chosen)
            val inFile = TrackWish.tracks(direct, request.choice.inside(chosen), how)
            if (inFile != tracks) {
                source = direct
                tracks = inFile
                info = ask(asked)
            }
        }
        val first = answer(info)?.takeIf { it.supportsDirectPlay != true || forceTranscode }
        var limits = asked.takeIf { first != null }
        for (next in first?.let { PlaybackRules.followUps(asked, it, keepPicture = !forceTranscode) }.orEmpty()) {
            val again = ask(next)
            if (!PlaybackRules.delivers(next, answer(again))) continue
            info = again
            limits = next
            break
        }
        val startMs = maxOf(0L, request.startMs ?: if (request.resume) (item.userData?.playbackPositionTicks ?: 0L) / 10_000 else 0L)
        val resolved = PlaybackRules.resolve(info, client.baseUrl, item.id, chosen.id, client.deviceId, forceTranscode).let {
            if (it.hls) it.copy(url = PlaybackRules.withPieceLength(it.url, it.source, item.runtimeSeconds, startMs / 1000.0)) else it
        }
        val streams = resolved.source.streams
        val audio = streams.firstOrNull { it.isAudio && it.index == (tracks.audioIndex ?: resolved.source.defaultAudioStreamIndex) }
        val subtitle = if (tracks.subtitleIndex >= 0) streams.firstOrNull { it.isSubtitle && it.index == tracks.subtitleIndex } else null
        // Im Strom des Servers (HLS) stehen keine Untertitel: einer, der nicht als eigene Datei kommt, steht im Bild
        val outlook = PlaybackRules.outlook(resolved, subtitleBurnedIn = subtitle != null && resolved.external.none { it.index == subtitle.index })
        val home = net?.home ?: false
        log(
            "Plan: ${if (net == null) "Netz unbekannt" else if (home) "Heimnetz" else "extern"}, Datei ${(chosen.bitrate ?: 0) / 1000} kbit/s, Wahl $wish Mbit/s" +
                (if (quality != null) " (im Player)" else "") +
                ", Grenze des Servers ${bitrate.serverLimit?.let { "${it / 1000} kbit/s" } ?: "keine"}, angefragt ${bitrate.ceiling / 1000} kbit/s, $channels Kanäle" +
                (limits?.let { ", ${it.label}" } ?: "") +
                ", ${outlook.label}" + (if (forceTranscode) ", Rückfall" else ""),
        )
        Plan(item, resolved, outlook, audio, subtitle, startMs, bitrate, home, forceTranscode, limits, source, wish)
    }

    /** Abschnitte des Servers (Intro, Abspann, Rueckblick, Vorschau); welche wirken, entscheiden im Player die Einstellungen. */
    suspend fun segments(client: JellyfinClient, itemId: String): List<MediaSegment> =
        client.getMediaSegments(itemId).filter { it.end > it.start && it.type in PlaybackRules.SEGMENT_TYPES }

    /**
     * Die naechste Folge der Serie: die nach dieser in der Liste des Servers, auch ueber die Staffelgrenze (nur diese beiden geholt); null, wenn keine mehr
     * kommt. Fehlende Folgen zaehlen nicht: sie haben keine Datei, der Countdown fuehrte ins Leere. Die Liste beginnt mit der laufenden, auch wenn sie dort
     * anders heisst: laeuft eine Nebenfassung (ab Jellyfin 12 mit eigener Kennung), steht da ihre Folge.
     */
    suspend fun nextEpisode(client: JellyfinClient, item: BaseItem): BaseItem? {
        if (!item.isEpisode) return null
        val series = item.seriesId ?: return null
        val list = client.getEpisodes(series, null, limit = 2, from = item.id)
        return list.getOrNull(maxOf(0, list.indexOfFirst { it.id == item.id }) + 1)
    }

    /** Pausen von `untilAnswered` (ms); die letzte gilt fuer jeden weiteren Versuch. */
    private val ANSWER_PAUSES = listOf(3_000L, 10_000L, 30_000L, 60_000L)

    /**
     * Fragt, bis der Server geantwortet hat: fuer das, was neben dem laufenden Film kommt (Abschnitte, naechste Folge, Teile). Ein Aussetzer heisst nicht
     * "gibt es nicht", sonst fehlte es bis zum Ende. Ohne Verbindung und bei einem Fehler des Servers (ab 500) nach 3, 10 und 30 s noch einmal, dann
     * jede Minute, bis der Aufrufer abbricht (anderer Eintrag, Player zu). Jede andere Ablehnung ist eine Antwort: null (404: ein aelterer Server ohne
     * Abschnitte). Wirft nur beim Abbruch; daneben faengt niemand einen Fehler, er beendete die App.
     */
    suspend fun <T : Any> untilAnswered(ask: suspend () -> T?): T? = try {
        retrying({ tries, e ->
            ANSWER_PAUSES.getOrElse(tries) { ANSWER_PAUSES.last() }.takeIf { ConnectionTrouble.isConnectionError(e) || ((e as? JellyfinError)?.status ?: 0) >= 500 }
        }, ask)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Fragt noch einmal, solange `pause` zu einem Fehler eine Wartezeit (ms) nennt, sonst wirft es ihn; `tries`: gescheiterte Versuche davor. */
    suspend fun <T> retrying(pause: (tries: Int, e: Exception) -> Long?, ask: suspend () -> T): T {
        var tries = 0
        while (true) {
            val wait = try {
                return ask()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pause(tries++, e) ?: throw e
            }
            delay(wait)
        }
    }
}

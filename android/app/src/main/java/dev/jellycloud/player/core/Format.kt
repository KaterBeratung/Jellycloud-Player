package dev.jellycloud.player.core

import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

// Schreibweisen der Angabenzeilen (Laufzeit, Uhrzeit, Staffeln, Bewertung, Folgen, Art). Port von src/shared/format.js (Vorlage:
// Design/Format.swift der Apple-App). Die App spricht Deutsch wie die Apple-App; `lang = "en"` nur, wo die Windows-App es auch kennt.

object Format {
    private data class Words(
        val h: String, val min: String, val season: String, val seasons: String, val one: String, val many: String,
        val kinds: Map<String, String>, val play: String, val resumeAt: String, val playOf: String, val resumeOf: String,
        /** Restzeit als Wert fuer die Bedienungshilfen ("noch 47 Min."); `%s` ist die Zeit. */
        val left: String,
        /** Folge einer Serie: `%1$s` "S1 E3", `%2$s` die Stelle. */
        val playEpisode: String, val resumeEpisode: String,
        /** Ohne Stelle (Bildkopf des Fernsehers): "Fortsetzen", "S1 E3 Fortsetzen". */
        val resume: String, val resumeEpisodeShort: String,
        /** Aufzaehlung: das Wort vor dem letzten Namen und ob davor ein Komma steht ("A, B und C", "A, B, and C"). */
        val and: String, val serialComma: Boolean,
    )

    private val DE = Words("Std.", "Min.", "Staffel", "Staffeln", "Staffel", "Staffeln",
        mapOf("Movie" to "Film", "Series" to "Serie", "Episode" to "Folge", "Season" to "Staffel", "BoxSet" to "Kollektion"),
        "Abspielen", "Fortsetzen ab", "Abspielen: ", "Fortsetzen: ", "noch %s", "%1\$s Abspielen", "%1\$s Fortsetzen ab %2\$s",
        "Fortsetzen", "%1\$s Fortsetzen", "und", false)
    private val EN = Words("h", "min", "Season", "Seasons", "season", "seasons",
        mapOf("Movie" to "Movie", "Series" to "TV show", "Episode" to "Episode", "Season" to "Season", "BoxSet" to "Collection"),
        "Play", "Resume from", "Play: ", "Resume: ", "%s left", "Play %1\$s", "Resume %1\$s from %2\$s",
        "Resume", "Resume %1\$s", "and", true)

    private fun words(lang: String?) = if (UiLanguage.english(lang)) EN else DE

    /** "1:05" bzw. "1:02:05". */
    fun clock(seconds: Double?): String {
        val t = maxOf(0.0, floor(seconds?.takeIf { it.isFinite() } ?: 0.0)).toLong()
        val h = t / 3600
        val m = (t % 3600) / 60
        val s = (t % 60).toString().padStart(2, '0')
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$s" else "$m:$s"
    }

    /** "45 Min.", "2 Std. 10 Min.", volle Stunden "2 Std."; null ohne Laufzeit. */
    fun runtime(seconds: Double?, lang: String? = null): String? {
        if (seconds == null || !seconds.isFinite() || seconds <= 0) return null
        val w = words(lang)
        val minutes = maxOf(1, (seconds / 60).roundToInt())
        if (minutes < 60) return "$minutes ${w.min}"
        val rest = minutes % 60
        return if (rest > 0) "${minutes / 60} ${w.h} $rest ${w.min}" else "${minutes / 60} ${w.h}"
    }

    fun seasonCount(n: Int?, lang: String? = null): String {
        if (n == null || n < 1) return ""
        val w = words(lang)
        return "$n ${if (n == 1) w.one else w.many}"
    }

    /** "Staffel 3", "Staffeln 1, 2", "Staffeln 1–20", "Staffeln 1–3, 5, 7–9". */
    fun seasonList(numbers: List<Int?>?, lang: String? = null): String {
        val w = words(lang)
        val sorted = numbers.orEmpty().filterNotNull().filter { it >= 0 }.toSortedSet().toList()
        if (sorted.isEmpty()) return ""
        if (sorted.size == 1) return "${w.season} ${sorted[0]}"
        val parts = mutableListOf<String>()
        var start = sorted[0]
        var last = sorted[0]
        fun close() { if (last - start >= 2) parts += "$start–$last" else for (n in start..last) parts += "$n" }
        for (n in sorted.drop(1)) {
            if (n == last + 1) last = n else { close(); start = n; last = n }
        }
        close()
        return "${w.seasons} ${parts.joinToString(", ")}"
    }

    /** "8.1"; '' ohne Bewertung. */
    fun score(value: Double?): String =
        if (value == null || !value.isFinite() || value <= 0) "" else String.format(Locale.ROOT, "%.1f", Math.round(value * 10) / 10.0 + 1e-9)

    fun rating(value: Double?): String = score(value).let { if (it.isEmpty()) "" else "★ $it" }

    /** Restzeit: "noch 47 Min." bzw. "47 min left". */
    fun timeLeft(time: String, lang: String? = null): String = words(lang).left.replace("%s", time)

    /** "S1 · E3". */
    fun episodeNumbers(item: BaseItem?): String =
        listOfNotNull(item?.parentIndexNumber?.let { "S$it" }, item?.indexNumber?.let { "E$it" }).joinToString(" · ")

    /** "S2 · E5 · Titel". */
    fun episodeLabel(item: BaseItem?): String = listOf(episodeNumbers(item), item?.name.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")

    /** Zeile unter dem Titel einer Karte (`BaseItem.cardTitle`): Folge "S2 · E5 · Titel", Staffel einer Serie "Staffel 2", sonst das Jahr. */
    fun cardDetail(item: BaseItem): String? = when {
        item.isEpisode -> episodeLabel(item)
        item.isSeason && item.seriesName != null -> item.name
        else -> item.productionYear?.toString()
    }

    fun kindName(type: String?, lang: String? = null): String = words(lang).kinds.let { it[type] ?: it.getValue("Movie") }

    /** Art und bis zu drei Genres (Bildkopf einer Detailseite auf dem Fernseher, Apple TV `tvTail`): "Film · Action · Drama · Krimi". */
    fun kindAndGenres(type: String?, genres: List<String>?, lang: String? = null): String =
        (listOf(kindName(type, lang)) + genres.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.take(3)).joinToString(" · ")

    /** Namen als Aufzaehlung in der Sprache der Oberflaeche (Apple `formatted(.list(type: .and))`): "A", "A und B", "A, B und C". */
    fun andList(names: List<String>, lang: String? = null): String {
        val w = words(lang)
        return when (names.size) {
            0 -> ""
            1 -> names[0]
            2 -> "${names[0]} ${w.and} ${names[1]}"
            else -> names.dropLast(1).joinToString(", ") + (if (w.serialComma) ", " else " ") + "${w.and} ${names.last()}"
        }
    }

    /** Beschriftung von "Abspielen": `target` startet, `shown` ist die Seite des Knopfs. */
    fun playLabel(target: BaseItem?, shown: BaseItem?, lang: String? = null): String {
        val w = words(lang)
        if (target == null) return w.play
        val resume = target.resumeSeconds
        val type = shown?.type
        if (type == "BoxSet") return (if (resume != null) w.resumeOf else w.playOf) + target.name.orEmpty()
        if (type != "Series") return if (resume != null) "${w.resumeAt} ${clock(resume)}" else w.play
        // Welche Folge startet, steht noch nicht fest (`playTarget`)
        if (target.isSeries) return w.play
        // Ein ganzer Satz je Fall (Apple Build 104.1): "S1 E1 Abspielen" heisst "Play S1 E1", nicht "S1 E1 Play"
        val episode = "S${target.parentIndexNumber ?: 1} E${target.indexNumber ?: 1}"
        return if (resume != null) w.resumeEpisode.format(episode, clock(resume)) else w.playEpisode.format(episode)
    }

    /**
     * "Abspielen" im Bildkopf der Startseite auf dem Fernseher (Apple `TVHomeHero.playTitle`): "Fortsetzen", wenn an der Stelle weitergespielt wird,
     * sonst "Abspielen", ohne die Stelle. Bei einer Serie mit der Folge, die startet (`seriesTarget`, "S1 E2 Fortsetzen"); ist sie noch nicht bekannt,
     * "Abspielen".
     */
    fun heroPlayLabel(item: BaseItem, seriesTarget: BaseItem?, lang: String? = null): String {
        val w = words(lang)
        if (!item.isSeries) return if (item.resumeSeconds != null) w.resume else w.play
        val target = seriesTarget ?: return w.play
        val episode = "S${target.parentIndexNumber ?: 1} E${target.indexNumber ?: 1}"
        return if (target.resumeSeconds != null) w.resumeEpisodeShort.format(episode) else w.playEpisode.format(episode)
    }

    /**
     * Inhalt von "Abspielen" (Port von format.js playContent; Vorlage PlayButtonLabel der Apple-App, Build 112.20 und 112.36): `episode` "S1 E3" bei
     * einer Serie (sonst leer), `progress` 0..1 bei einem angefangenen Titel (sonst null), `time` die Restzeit bzw. die Laufzeit der Folge, `value`
     * dieselbe Zeit fuer die Bedienungshilfen ("noch 47 Min."). Ein nicht angefangener Film oder eine Folge heisst "Abspielen" (die Laufzeit steht
     * schon in der Angabenzeile): dann null, ebenso fuer Kollektionen und Ziele ohne Laufzeit. Unter einer Minute Rest steht "1 Min.", nicht "0 Min.".
     */
    data class PlayContent(val episode: String, val progress: Double?, val time: String, val value: String)

    fun playContent(target: BaseItem?, shown: BaseItem?, lang: String? = null): PlayContent? {
        if (target == null || target.isSeries || shown?.type == "BoxSet") return null
        val total = target.runtimeSeconds?.takeIf { it.isFinite() && it > 0 } ?: return null
        val resume = target.resumeSeconds?.takeIf { it < total }
        val series = shown?.type == "Series"
        if (resume == null && !series) return null
        val time = runtime(if (resume != null) maxOf(total - resume, 60.0) else total, lang) ?: return null
        return PlayContent(
            episode = if (series) "S${target.parentIndexNumber ?: 1} E${target.indexNumber ?: 1}" else "",
            progress = resume?.let { minOf(1.0, it / total) },
            time = time,
            value = if (resume != null) words(lang).left.replace("%s", time) else time,
        )
    }
}

/** Bezeichnung einer Ton- oder Untertitelspur (Detailseite, Spur-Auswahl). Vorlage: TrackLabel in Format.swift der Apple-App. */
object TrackLabel {
    private val TWO_LETTER: Map<String, String> = Media.LANG_ALIASES.flatMap { (two, list) -> list.map { it to two } }.toMap()

    fun languageCode(t: MediaStream): String? = t.language?.lowercase()?.let { TWO_LETTER[it] ?: it.takeIf { c -> c.length == 2 } }

    fun language(t: MediaStream): String? {
        val two = languageCode(t) ?: return null
        val shown = UiLanguage.locale()
        val name = Locale(two).getDisplayLanguage(shown)
        return name.takeIf { it.isNotEmpty() && !it.equals(two, ignoreCase = true) }?.replaceFirstChar { it.titlecase(shown) }
    }

    private fun languageNames(t: MediaStream): List<String> {
        val code = t.language?.lowercase()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val two = languageCode(t) ?: return listOf(code)
        return listOf(code, Locale(two).getDisplayLanguage(Locale.GERMAN), Locale(two).getDisplayLanguage(Locale.ENGLISH))
    }

    fun menuTitle(t: MediaStream, kind: String, among: List<MediaStream> = emptyList()): String =
        (listOf(name(t, kind, among)) + details(t).take(2)).joinToString(" · ")

    fun fieldTitle(t: MediaStream, kind: String, among: List<MediaStream> = emptyList()): String =
        (listOf(name(t, kind, among)) + details(t).take(1)).joinToString(" · ")

    fun name(t: MediaStream, kind: String, among: List<MediaStream> = emptyList()): String {
        language(t)?.let { return it }
        usefulTitle(t)?.let { return it }
        val i = among.indexOfFirst { it.index == t.index }
        return if (i >= 0) "$kind ${i + 1}" else "$kind ${t.index}"
    }

    private fun usefulTitle(t: MediaStream): String? {
        val title = t.title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (listOf("handler", "gpac", "mainconcept", "lavf", "mediainfo").any { title.contains(it, ignoreCase = true) }) null else title
    }

    private fun codecName(codec: String?): String? {
        val c = codec?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return when (c) {
            "ac3" -> "Dolby Digital"
            "eac3" -> "Dolby Digital Plus"
            "truehd" -> "Dolby TrueHD"
            "dts" -> "DTS"
            "aac" -> "AAC"
            "flac" -> "FLAC"
            "opus" -> "Opus"
            "mp3" -> "MP3"
            "subrip", "srt" -> "SRT"
            "ass", "ssa" -> "ASS"
            "webvtt", "vtt" -> "WebVTT"
            "mov_text" -> "Text"
            "pgssub", "hdmv_pgs_subtitle" -> "PGS"
            "dvdsub", "dvd_subtitle" -> "DVD"
            else -> c.uppercase()
        }
    }

    fun details(t: MediaStream): List<String> {
        val out = mutableListOf<String>()
        if (t.isAudio) {
            codecName(t.codec)?.let { out += it }
            when (val n = t.channels) { null -> {}; 1 -> out += "Mono"; 2 -> out += "Stereo"; 6 -> out += "5.1"; 8 -> out += "7.1"; else -> out += UiLanguage.text("$n Kanäle", "$n channels") }
            if (t.audioSpatialFormat.orEmpty().contains("atmos", ignoreCase = true)) out += "Atmos"
        } else {
            codecName(t.codec)?.let { out += it }
            if (t.isForced == true) out += UiLanguage.text("Erzwungen", "Forced")
            if (t.isHearingImpaired == true) out += "SDH"
            if (t.isExternal == true) out += UiLanguage.text("Extern", "External")
            if (t.deliveryMethod == "Encode" || t.isTextSubtitleStream == false) out += UiLanguage.text("Bild", "Image")
        }
        if (t.isDefault == true) out += UiLanguage.text("Standard", "Default")
        val extra = usefulTitle(t)
        if (language(t) != null && extra != null && languageNames(t).none { it.equals(extra, ignoreCase = true) } && out.none { it.equals(extra, ignoreCase = true) }) out += extra
        return out
    }
}

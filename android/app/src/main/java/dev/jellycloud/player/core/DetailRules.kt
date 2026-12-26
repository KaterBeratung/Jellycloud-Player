package dev.jellycloud.player.core

import kotlinx.coroutines.CancellationException
import java.text.NumberFormat
import java.util.Locale

// Regeln der Detailseite. SeasonChoice: Port von src/shared/season-choice.js (Vorlage: SeasonChoice.swift); DetailFacts: Port von
// src/shared/detail-facts.js (Vorlage: DetailView+Information.swift, TrackLabel).

object SeasonChoice {
    /** Eine richtige Staffel (Nummer ueber 0; ohne Nummer gilt sie als richtig), nicht die Extras. */
    fun regular(season: BaseItem): Boolean = (season.indexNumber ?: 1) > 0

    /** Die erste richtige Staffel; nur Extras: diese; keine: null. */
    fun first(seasons: List<BaseItem>?): BaseItem? = seasons.orEmpty().let { list -> list.firstOrNull(::regular) ?: list.firstOrNull() }

    /** Die Staffel beim Oeffnen der Serie: die der naechsten Folge (nach Id, sonst Nummer), sonst `first`. */
    fun initial(seasons: List<BaseItem>?, nextUp: BaseItem?): BaseItem? {
        val list = seasons.orEmpty()
        if (nextUp != null) {
            nextUp.seasonId?.let { id -> list.firstOrNull { it.id == id }?.let { return it } }
            nextUp.parentIndexNumber?.let { n -> list.firstOrNull { it.indexNumber == n }?.let { return it } }
        }
        return first(list)
    }

    data class Target(val episode: BaseItem?, val resume: Boolean)

    /**
     * Was "Abspielen" einer Serie startet: die naechste Folge (an ihrer Stelle), sonst die erste Folge der ersten richtigen Staffel. Scheitert eine Abfrage,
     * zaehlt sie wie eine leere Antwort, solange eine andere die Folge nennt; fehlt sie danach, ist das der Fehler und nicht "keine Folgen" (bis 1.2.127
     * meldete die App ohne Netz "Diese Serie hat noch keine Folgen"). Wie season-choice.js der Windows-App.
     */
    suspend fun seriesTarget(nextUp: suspend () -> List<BaseItem>, seasons: suspend () -> List<BaseItem>, episodes: suspend (String) -> List<BaseItem>): Target {
        var failure: Exception? = null
        suspend fun <T> ask(f: suspend () -> T): T? = try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { if (failure == null) failure = e; null }
        ask(nextUp)?.firstOrNull()?.let { return Target(it, true) }
        val season = first(ask(seasons))
        val episode = season?.let { s -> ask { episodes(s.id) } }?.firstOrNull()
        if (episode == null) failure?.let { throw it }
        return Target(episode, false)
    }

    /** `full`: die Folge kommt mit ihren Mediendateien (Apple-App 122.2): "Abspielen" plant damit ohne eine zweite Anfrage nach dem Eintrag. */
    suspend fun seriesTarget(client: JellyfinClient, seriesId: String, full: Boolean = false): Target = seriesTarget(
        { client.getNextUp(1, seriesId, full) }, { client.getSeasons(seriesId) },
        { client.getEpisodes(seriesId, it, limit = if (full) 1 else null, full = full) },
    )

    /**
     * Die Folge fuer die Beschriftung von "Abspielen": laesst sie sich gerade nicht ermitteln, bleibt es bei der Beschriftung ohne Folge. `fromStart`: die
     * Serie wird gerade als (nicht) gesehen gespeichert, die naechste Folge des Servers zaehlt nicht mehr.
     */
    suspend fun previewEpisode(client: JellyfinClient, seriesId: String, fromStart: Boolean = false): BaseItem? = try {
        if (fromStart) seriesTarget({ emptyList() }, { client.getSeasons(seriesId) }, { client.getEpisodes(seriesId, it) }).episode
        else seriesTarget(client, seriesId).episode
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
}

object DetailFacts {
    data class Row(val label: String, val value: String)
    data class Group(val title: String, val rows: List<Row>)

    private data class Words(
        val general: String, val languages: String, val file: String, val genre: String, val released: String, val runtime: String,
        val certification: String, val studio: String, val audio: String, val subtitles: String, val version: String, val video: String,
        val container: String, val playback: String, val pending: String, val failed: String, val mono: String, val stereo: String, val channels: String,
        val parts: String,
    )
    private val DE = Words("Allgemein", "Sprachen", "Datei", "Genre", "Erschienen", "Laufzeit", "Freigabe", "Studio", "Ton", "Untertitel", "Version", "Video",
        "Datei", "Wiedergabe", "Wird ermittelt …", "Nicht ermittelt", "Mono", "Stereo", "Kanäle", "Teile")
    private val EN = Words("General", "Languages", "File", "Genre", "Released", "Runtime", "Rating", "Studio", "Audio", "Subtitles", "Version", "Video",
        "File", "Playback", "Determining…", "Unknown", "Mono", "Stereo", "channels", "Parts")
    private fun en(lang: String?) = UiLanguage.english(lang)
    private fun words(lang: String?) = if (en(lang)) EN else DE
    private fun locale(lang: String?) = if (en(lang)) Locale.US else Locale.GERMANY
    private val PLAYABLE = setOf("Movie", "Episode", "Video", "MusicVideo")

    fun trackLanguage(stream: MediaStream?, lang: String? = null): String? {
        val code = Media.langCode(stream?.language)
        if (code == "und") return null
        val name = Locale(code).getDisplayLanguage(locale(lang))
        return name.takeIf { it.isNotEmpty() && !it.equals(code, ignoreCase = true) }?.replaceFirstChar { it.titlecase(locale(lang)) }
    }

    fun usefulTitle(stream: MediaStream?): String? {
        val title = stream?.title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (Regex("handler|gpac|mainconcept|lavf|mediainfo", RegexOption.IGNORE_CASE).containsMatchIn(title)) null else title
    }

    fun trackName(stream: MediaStream, type: String, tracks: List<MediaStream>, lang: String? = null): String {
        trackLanguage(stream, lang)?.let { return it }
        usefulTitle(stream)?.let { return it }
        val w = words(lang)
        val kind = if (type == "Subtitle") w.subtitles else w.audio
        val i = tracks.indexOfFirst { it.index == stream.index }
        return "$kind ${if (i >= 0) i + 1 else stream.index}"
    }

    fun audioDetails(stream: MediaStream?, lang: String? = null): List<String> {
        val w = words(lang)
        val out = mutableListOf<String>()
        Media.audioLabel(stream)?.name?.let { out += it }
        val n = stream?.channels ?: 0
        if (n > 0) out += when (n) { 1 -> w.mono; 2 -> w.stereo; 6 -> "5.1"; 8 -> "7.1"; else -> "$n ${w.channels}" }
        return out
    }

    /** Groesse in der Einheit des Explorers (1 GB = 1024 MB), Dezimalzeichen der Sprache; null ohne Angabe. */
    fun size(bytes: Long?, lang: String? = null): String? {
        if (bytes == null || bytes <= 0) return null
        fun fmt(v: Double, digits: Int) = NumberFormat.getNumberInstance(locale(lang)).apply { minimumFractionDigits = digits; maximumFractionDigits = digits }.format(v)
        val gb = bytes / Math.pow(1024.0, 3.0)
        if (gb >= 1) return "${fmt(gb, if (gb >= 10) 1 else 2)} GB"
        val mb = bytes / Math.pow(1024.0, 2.0)
        return if (mb >= 1) "${fmt(Math.round(mb).toDouble(), 0)} MB" else "${fmt(maxOf(1L, Math.round(bytes / 1024.0)).toDouble(), 0)} KB"
    }

    fun containerName(raw: String?): String? {
        val parts = raw.orEmpty().lowercase().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        if ("mp4" in parts) return "MP4"
        if ("mkv" in parts || "matroska" in parts) return "MKV"
        return parts[0].uppercase()
    }

    /** Ein Tag ohne Uhrzeit ("2021-03-12T…") in der Schreibweise der Sprache; der Tag des Servers, nicht der der Zeitzone. */
    fun day(text: String?, lang: String? = null): String? {
        val m = Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(text.orEmpty()) ?: return null
        val date = Dates.Day.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) ?: return null
        return Dates.format(date, en(lang))
    }

    /** Wie der Server liefert: method fuer das Tag, label mit Grund ("Transcoding · Datenrate auf 11 Mbit/s", `PlaybackRules.Outlook`). */
    data class Playback(val method: String? = null, val failed: Boolean = false, val label: String? = null)

    /** parts: Film aus mehreren Dateien (`MovieParts`): Laufzeit aller Teile und ihre Zahl ("Teile 2", Apple-App 109.7). */
    fun informationGroups(item: BaseItem?, source: MediaSource? = null, playback: Playback? = null, lang: String? = null, parts: MovieParts? = null): List<Group> {
        val it = item ?: return emptyList()
        val w = words(lang)
        fun MutableList<Row>.add(label: String, value: String?) { if (!value.isNullOrEmpty()) add(Row(label, value)) }
        val general = mutableListOf<Row>()
        general.add(w.genre, it.genres.orEmpty().take(3).joinToString(", "))
        general.add(w.released, day(it.premiereDate, lang) ?: it.productionYear?.toString())
        val several = parts?.takeIf { p -> p.count > 1 }
        general.add(w.runtime, Format.runtime(several?.totalSeconds ?: it.runtimeSeconds, lang))
        if (several != null) general.add(w.parts, several.count.toString())
        general.add(w.certification, it.officialRating)
        general.add(w.studio, it.studios.orEmpty().mapNotNull { s -> s.name?.takeIf { n -> n.isNotEmpty() } }.take(3).joinToString(", "))

        val streams = source?.streams.orEmpty()
        val audio = streams.filter { s -> s.isAudio }
        val subs = streams.filter { s -> s.isSubtitle }
        val languages = mutableListOf<Row>()
        languages.add(w.audio, audio.joinToString("\n") { s -> (listOf(trackName(s, "Audio", audio, lang)) + audioDetails(s, lang)).joinToString(" · ") })
        languages.add(w.subtitles, subs.map { s -> trackName(s, "Subtitle", subs, lang) }.distinct().joinToString(", "))

        val file = mutableListOf<Row>()
        if (source != null) {
            if (it.mediaSources.orEmpty().size > 1) file.add(w.version, source.name)
            val video = source.video
            file.add(w.video, listOfNotNull(Media.VIDEO_CODEC_NAMES[video?.codec.orEmpty().lowercase()] ?: video?.codec?.uppercase(),
                Media.resolutionLabel(video?.width, video?.height), Media.hdrLabel(video)?.label).joinToString(" · "))
            file.add(w.container, listOfNotNull(containerName(source.container), size(source.size, lang)).joinToString(" · "))
            if (it.type in PLAYABLE) {
                val tag = playback?.method?.let(MediaTags::playback)
                file.add(w.playback, playback?.label ?: tag?.text ?: if (playback?.failed == true) w.failed else w.pending)
            }
        }
        return listOf(Group(w.general, general), Group(w.languages, languages), Group(w.file, file)).filter { g -> g.rows.isNotEmpty() }
    }
}

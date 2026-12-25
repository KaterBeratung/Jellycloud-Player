package dev.jellycloud.player.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Faelle aus test/season-choice.test.js und test/detail-facts.test.js der Windows-App. */
class DetailRulesTest {
    private fun season(n: Int?, id: String) = BaseItem(id = id, name = if (n == 0) "Extras" else "Staffel", type = "Season", indexNumber = n)
    private fun episode(seasonId: String?, n: Int?) = BaseItem(id = "e", name = "Folge", type = "Episode", seasonId = seasonId, parentIndexNumber = n)
    private fun withSpecials() = listOf(season(0, "extras"), season(1, "one"), season(2, "two"))

    @Test fun ersteRichtigeStaffel() {
        assertEquals("one", SeasonChoice.initial(withSpecials(), null)?.id)
        assertEquals("one", SeasonChoice.first(withSpecials())?.id)
        assertEquals("extras", SeasonChoice.initial(listOf(season(0, "extras")), null)?.id)
        assertNull(SeasonChoice.initial(emptyList(), null))
        assertNull(SeasonChoice.first(null))
        assertEquals("plain", SeasonChoice.initial(listOf(season(0, "extras"), season(null, "plain")), null)?.id)
    }

    @Test fun naechsteFolge() {
        assertEquals("two", SeasonChoice.initial(withSpecials(), episode("two", 2))?.id)
        assertEquals("two", SeasonChoice.initial(withSpecials(), episode("fremd", 2))?.id)
        assertEquals("extras", SeasonChoice.initial(withSpecials(), episode("extras", 0))?.id)
        assertEquals("two", SeasonChoice.initial(withSpecials(), episode("two", 1))?.id)
        assertEquals("one", SeasonChoice.initial(withSpecials(), episode("fremd", 7))?.id)
        assertEquals("one", SeasonChoice.initial(withSpecials(), episode(null, null))?.id)
        assertEquals("plain", SeasonChoice.initial(listOf(season(null, "plain"), season(1, "one")), episode(null, null))?.id)
    }

    @Test fun abspielenEinerSerie() = runBlocking {
        val next = BaseItem(id = "n", type = "Episode")
        val calls = mutableListOf<String>()
        val r1 = SeasonChoice.seriesTarget({ calls += "next"; listOf(next) }, { calls += "seasons"; emptyList() }, { calls += "episodes"; emptyList() })
        assertEquals(SeasonChoice.Target(next, true), r1)
        assertEquals(listOf("next"), calls)
        val fail: suspend () -> List<BaseItem> = { throw IllegalStateException("kein Netz") }
        val x = BaseItem(id = "x")
        assertEquals(SeasonChoice.Target(x, false), SeasonChoice.seriesTarget(fail, { listOf(season(1, "one")) }, { listOf(x) }))
        // Nichts abzuspielen: ohne Fehler "keine Folgen", mit einem der Fehler selbst
        assertEquals(SeasonChoice.Target(null, false), SeasonChoice.seriesTarget({ emptyList() }, { emptyList() }, { listOf(x) }))
        suspend fun reason(next: suspend () -> List<BaseItem>, seasons: suspend () -> List<BaseItem>, episodes: suspend (String) -> List<BaseItem>) =
            runCatching { SeasonChoice.seriesTarget(next, seasons, episodes) }.exceptionOrNull()?.message
        assertEquals("kein Netz", reason({ emptyList() }, fail, { listOf(x) }))
        assertEquals("Zeit um", reason({ emptyList() }, { listOf(season(1, "one")) }, { throw IllegalStateException("Zeit um") }))
        assertEquals("der erste Fehler zaehlt", "kein Netz", reason(fail, { emptyList() }, { listOf(x) }))
        // ohne naechste Folge: die erste Folge der ersten richtigen Staffel, nicht der Extras
        var asked: String? = null
        val r2 = SeasonChoice.seriesTarget({ emptyList() }, { listOf(season(0, "extras"), season(1, "one")) }, { id -> asked = id; listOf(BaseItem(id = "folge-$id")) })
        assertEquals("folge-one", r2.episode?.id)
        assertEquals("one", asked)
    }

    private val gib = 1024L * 1024 * 1024
    private fun source(name: String = "Kinofassung", container: String = "mkv", id: String = "src1") = MediaSource(
        id = id, name = name, container = container, size = (4.5 * gib).toLong(), mediaStreams = listOf(
            MediaStream(index = 0, type = "Video", codec = "hevc", width = 3840, height = 2160, videoRangeType = "DOVIWithHDR10"),
            MediaStream(index = 1, type = "Audio", codec = "truehd", channels = 8, language = "eng"),
            MediaStream(index = 2, type = "Audio", codec = "eac3", channels = 6, language = "ger"),
            MediaStream(index = 3, type = "Audio", codec = "aac", channels = 2, title = "SoundHandler"),
            MediaStream(index = 4, type = "Subtitle", codec = "subrip", language = "ger"),
            MediaStream(index = 5, type = "Subtitle", codec = "pgssub", language = "ger", isForced = true),
            MediaStream(index = 6, type = "Subtitle", codec = "subrip", language = "eng"),
            MediaStream(index = 7, type = "Subtitle", codec = "subrip", title = "Kommentar"),
        ),
    )
    private fun movie(sources: List<MediaSource> = listOf(source()), premiere: String? = "2021-03-12T00:00:00.0000000Z") = BaseItem(
        id = "m", type = "Movie", name = "Film", genres = listOf("Drama", "Krimi", "Thriller", "Mystery"), premiereDate = premiere, productionYear = 2021,
        runTimeTicks = 130L * 60 * 10_000_000, officialRating = "FSK 12", studios = listOf(NamedId("Nordlicht")), mediaSources = sources,
    )
    private fun rows(groups: List<DetailFacts.Group>, title: String) = groups.firstOrNull { it.title == title }?.rows.orEmpty().associate { it.label to it.value }

    @Test fun allgemein() {
        val g = DetailFacts.informationGroups(movie(), source())
        assertEquals(listOf("Allgemein", "Sprachen", "Datei"), g.map { it.title })
        assertEquals(mapOf("Genre" to "Drama, Krimi, Thriller", "Erschienen" to "12. März 2021", "Laufzeit" to "2 Std. 10 Min.", "Freigabe" to "FSK 12",
            "Studio" to "Nordlicht"), rows(g, "Allgemein"))
        assertEquals("2021", rows(DetailFacts.informationGroups(movie(premiere = null)), "Allgemein")["Erschienen"])
        assertEquals("12. März 2021", rows(DetailFacts.informationGroups(movie(premiere = "2021-03-12T23:30:00Z")), "Allgemein")["Erschienen"])
    }

    @Test fun sprachen() {
        val l = rows(DetailFacts.informationGroups(movie(), source()), "Sprachen")
        assertEquals("Englisch · Dolby TrueHD · 7.1\nDeutsch · Dolby Digital Plus · 5.1\nTon 3 · AAC · Stereo", l["Ton"])
        assertEquals("Deutsch, Englisch, Kommentar", l["Untertitel"])
    }

    @Test fun datei() {
        assertEquals(mapOf("Video" to "HEVC · 4K · Dolby Vision", "Datei" to "MKV · 4,50 GB", "Wiedergabe" to "Wird ermittelt …"),
            rows(DetailFacts.informationGroups(movie(), source()), "Datei"))
        val two = movie(listOf(source(), source("Director’s Cut", id = "src2")))
        assertEquals("Director’s Cut", rows(DetailFacts.informationGroups(two, two.mediaSources!![1]), "Datei")["Version"])
        assertEquals("Direct Play", rows(DetailFacts.informationGroups(movie(), source(), DetailFacts.Playback("DirectPlay")), "Datei")["Wiedergabe"])
        assertEquals("Transcoding", rows(DetailFacts.informationGroups(movie(), source(), DetailFacts.Playback("Transcode")), "Datei")["Wiedergabe"])
        assertEquals("Nicht ermittelt", rows(DetailFacts.informationGroups(movie(), source(), DetailFacts.Playback(failed = true)), "Datei")["Wiedergabe"])
        assertEquals("MP4 · 4,50 GB", rows(DetailFacts.informationGroups(movie(), source(container = "mov,mp4,m4a,3gp,3g2,mj2")), "Datei")["Datei"])
    }

    @Test fun serieUndLeer() {
        val g = DetailFacts.informationGroups(BaseItem(id = "s", type = "Series", genres = listOf("Drama"), productionYear = 2019), null)
        assertEquals(listOf(DetailFacts.Group("Allgemein", listOf(DetailFacts.Row("Genre", "Drama"), DetailFacts.Row("Erschienen", "2019")))), g)
        assertEquals(emptyList<DetailFacts.Group>(), DetailFacts.informationGroups(BaseItem(id = "m", type = "Movie")))
        assertEquals(emptyList<DetailFacts.Group>(), DetailFacts.informationGroups(null))
        assertNull(rows(DetailFacts.informationGroups(BaseItem(id = "s", type = "Series"), source()), "Datei")["Wiedergabe"])
    }

    @Test fun englisch() {
        val g = DetailFacts.informationGroups(movie(), source(), DetailFacts.Playback("DirectStream"), "en")
        assertEquals(listOf("General", "Languages", "File"), g.map { it.title })
        assertEquals("March 12, 2021", rows(g, "General")["Released"])
        assertEquals("English · Dolby TrueHD · 7.1", rows(g, "Languages")["Audio"]!!.split("\n")[0])
        assertEquals("MKV · 4.50 GB", rows(g, "File")["File"])
        assertEquals("Direct Stream", rows(g, "File")["Playback"])
    }

    @Test fun spurenUndGroesse() {
        val tracks = listOf(MediaStream(index = 4, type = "Audio"), MediaStream(index = 9, type = "Audio", title = "GPAC ISO Audio Handler"))
        assertEquals("Ton 2", DetailFacts.trackName(tracks[1], "Audio", tracks))
        assertEquals("Japanisch", DetailFacts.trackName(MediaStream(index = 2, language = "jpn"), "Subtitle", emptyList()))
        assertEquals("Signs & Songs", DetailFacts.trackName(MediaStream(index = 2, language = "und", title = "Signs & Songs"), "Subtitle", emptyList()))
        assertEquals("Subtitles 1", DetailFacts.trackName(MediaStream(index = 2), "Subtitle", listOf(MediaStream(index = 2)), "en"))
        assertEquals(listOf("Dolby Digital", "Mono"), DetailFacts.audioDetails(MediaStream(codec = "ac3", channels = 1)))
        assertEquals(listOf("DTS-HD MA", "4 Kanäle"), DetailFacts.audioDetails(MediaStream(codec = "dts", profile = "DTS-HD MA", channels = 4)))
        assertEquals(listOf("FLAC", "4 channels"), DetailFacts.audioDetails(MediaStream(codec = "flac", channels = 4), "en"))
        assertEquals("4,50 GB", DetailFacts.size((4.5 * gib).toLong()))
        assertEquals("15,0 GB", DetailFacts.size(15 * gib))
        assertEquals("700 MB", DetailFacts.size(700L * 1024 * 1024))
        assertEquals("2 KB", DetailFacts.size(2048))
        assertEquals("1 KB", DetailFacts.size(10))
        assertEquals("4.50 GB", DetailFacts.size((4.5 * gib).toLong(), "en"))
        assertNull(DetailFacts.size(0))
        assertNull(DetailFacts.size(null))
        assertEquals("MKV", DetailFacts.containerName("matroska,webm"))
        assertEquals("AVI", DetailFacts.containerName("avi"))
        assertNull(DetailFacts.containerName(""))
        assertTrue(true)
    }
}

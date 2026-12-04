package dev.jellycloud.player.core

// Angaben zu einem Seerr-Titel (Vorlage: seerr-facts.js der Windows-App, SeerrDetailSheet der Apple-App): die Angabenzeile im Kopf und der Block
// "Informationen" unten auf der Seite. Was Seerr nicht nennt, entfaellt; eine Gruppe ohne Zeile entfaellt ganz.

object SeerrFacts {
    private data class Words(
        val general: String, val ratings: String, val production: String, val original: String, val genre: String, val released: String,
        val firstAired: String, val runtime: String, val runtimeEp: String, val extent: String, val episode: String, val episodes: String,
        val status: String, val networks: String, val studios: String, val states: Map<String, String>,
    )
    private val DE = Words("Allgemein", "Bewertungen", "Produktion", "Originaltitel", "Genre", "Erschienen", "Erstausstrahlung", "Laufzeit",
        "Laufzeit je Folge", "Umfang", "Folge", "Folgen", "Status", "Sender", "Studio",
        mapOf("Returning Series" to "Wird fortgesetzt", "Ended" to "Abgeschlossen", "Canceled" to "Abgesetzt", "In Production" to "In Produktion",
            "Post Production" to "In Nachbearbeitung", "Planned" to "Geplant", "Pilot" to "Pilot"))
    private val EN = Words("General", "Ratings", "Production", "Original title", "Genre", "Released", "First aired", "Runtime", "Runtime per episode",
        "Extent", "episode", "episodes", "Status", "Network", "Studio",
        mapOf("Returning Series" to "Returning", "Ended" to "Ended", "Canceled" to "Canceled", "In Production" to "In production",
            "Post Production" to "Post production", "Planned" to "Planned", "Pilot" to "Pilot"))
    private fun en(lang: String?) = lang.orEmpty().take(2).lowercase() == "en"
    private fun words(lang: String?) = if (en(lang)) EN else DE

    /** Stand der Produktion einer Serie in Worten (seerr-facts.js `statusLabel`); Unbekanntes bleibt, wie Seerr es nennt. */
    fun statusLabel(status: String?, lang: String? = null): String? = status?.takeIf { it.isNotBlank() }?.let { words(lang).states[it] ?: it }

    /** Angabenzeile unter dem Titel: Jahr, Laufzeit (Seerr nennt Minuten), Staffeln, Bewertung; die Genres stellt die Seite davor. */
    fun metaParts(d: SeerrDetails, lang: String? = null): List<String> = listOfNotNull(
        d.year?.toString(),
        d.runtime?.let { Format.runtime(it * 60.0, lang) },
        Format.seasonCount(d.seasons, lang).takeIf { it.isNotEmpty() },
        Format.rating(d.rating).takeIf { it.isNotEmpty() },
    )

    /** Block "Informationen": Allgemein (Originaltitel, Genre, Erscheinen, Laufzeit bzw. Umfang), Bewertungen (TMDB), Produktion (Status, Sender, Studio). */
    fun informationGroups(d: SeerrDetails, lang: String? = null): List<DetailFacts.Group> {
        val w = words(lang)
        fun MutableList<DetailFacts.Row>.add(label: String, value: String?) { if (!value.isNullOrEmpty()) add(DetailFacts.Row(label, value)) }
        val runtime = d.runtime?.let { Format.runtime(it * 60.0, lang) }
        val general = mutableListOf<DetailFacts.Row>()
        general.add(w.original, d.originalTitle)
        general.add(w.genre, d.genres.take(3).joinToString(", "))
        general.add(if (d.isMovie) w.released else w.firstAired, DetailFacts.day(d.releaseDate, lang))
        if (d.isMovie) general.add(w.runtime, runtime)
        else {
            val episodes = d.episodes?.takeIf { it > 0 }?.let { "$it ${if (it == 1) w.episode else w.episodes}" }
            general.add(w.extent, listOfNotNull(Format.seasonCount(d.seasons, lang).takeIf { it.isNotEmpty() }, episodes).joinToString(" · "))
            general.add(w.runtimeEp, runtime)
        }
        val ratings = mutableListOf<DetailFacts.Row>()
        ratings.add("TMDB", Format.rating(d.rating))
        val production = mutableListOf<DetailFacts.Row>()
        if (!d.isMovie) production.add(w.status, statusLabel(d.seriesStatus, lang))
        production.add(w.networks, d.networks.joinToString(", "))
        production.add(w.studios, d.studios.joinToString(", "))
        return listOf(DetailFacts.Group(w.general, general), DetailFacts.Group(w.ratings, ratings), DetailFacts.Group(w.production, production))
            .filter { it.rows.isNotEmpty() }
    }
}

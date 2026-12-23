package dev.jellycloud.player.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.Normalizer

// Die Seite eines Titels bei IMDb und TMDB, aus den Kennungen, die der Server zum Eintrag nennt (ProviderIds), bzw. aus den Nummern eines Titels von
// Seerr. Nur Adressen: die App fragt dort nichts ab, ein Tippen oeffnet die Seite im Browser. Lieber kein Link als ein falscher.
// Port von src/shared/external-links.js (Vorlage: Core/ExternalLinks.swift der Apple-App, Build 112.9, im Block "Informationen" seit 112.31).

object ExternalLinks {
    data class Link(val site: String, val label: String, val url: String)

    private val IMDB = Regex("^tt\\d+$")
    private val DIGITS = Regex("^\\d+$")

    /** Kennung eines Anbieters aus ProviderIds ("Imdb", "Tmdb", "Tvdb"; Gross- und Kleinschreibung egal); leer, wenn keine da ist. */
    fun providerId(item: BaseItem?, name: String): String =
        item?.providerIds?.entries?.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.trim().orEmpty()

    private fun make(imdb: String, tmdb: String, series: Boolean): List<Link> = buildList {
        if (IMDB.matches(imdb)) add(Link("imdb", "IMDb", "https://www.imdb.com/title/$imdb/"))
        if (DIGITS.matches(tmdb)) add(Link("tmdb", "TMDB", "https://www.themoviedb.org/${if (series) "tv" else "movie"}/$tmdb"))
    }

    /** Ein Eintrag der Mediathek: IMDb fuer Filme, Serien und Folgen; TMDB fuer Filme und Serien (die Nummer einer Folge fuehrt zu keiner eigenen Seite). */
    fun forItem(item: BaseItem?): List<Link> {
        if (item == null) return emptyList()
        val withImdb = item.isMovie || item.isSeries || item.isEpisode
        return make(if (withImdb) providerId(item, "imdb") else "", if (item.isMovie || item.isSeries) providerId(item, "tmdb") else "", item.isSeries)
    }

    /** Ein Titel von Seerr: die TMDB-Nummer traegt jeder, die IMDb-Kennung nennen erst die Einzelheiten. */
    fun forSeerr(mediaType: String, tmdbId: Int?, imdb: String? = null): List<Link> =
        make(imdb?.trim().orEmpty(), tmdbId?.takeIf { it > 0 }?.toString().orEmpty(), mediaType == "tv")

    /**
     * Die Seite eines Titels bei Seerr selbst ("In Seerr oeffnen"): `<Adresse>/movie/<TMDB-Nummer>` bzw. `/tv/<...>`. base: die Adresse, ueber die Seerr
     * gerade antwortet; ein Unterpfad bleibt, ein Schraegstrich am Ende stoert nicht. Nur http und https, nie Zugangsdaten oder Zusaetze der Adresse;
     * sonst null.
     */
    fun seerrPage(base: String?, mediaType: String, tmdbId: Int?): String? {
        if (tmdbId == null || tmdbId <= 0 || (mediaType != "movie" && mediaType != "tv")) return null
        val url = base?.trim()?.toHttpUrlOrNull() ?: return null
        return url.newBuilder().username("").password("").query(null).fragment(null)
            .encodedPath("${url.encodedPath.trimEnd('/')}/$mediaType/$tmdbId").build().toString()
    }
}

// Woran sich ein Titel von Seerr in der Mediathek des Jellyfin-Servers wiederfinden laesst, und in welcher Reihenfolge (vom sichersten Weg zum
// unsichersten; der naechste nur, wenn der davor nichts fand): die Kennung des Eintrags, die Seerr nach seinem Abgleich selbst fuehrt
// (mediaInfo.jellyfinMediaId), die TMDB-, TVDB- und IMDb-Nummer in den Metadaten, zuletzt Name und Jahr (nur bei genau einem Treffer). Jede Antwort
// des Servers wird am Eintrag nachgeprueft (Art, Kennung, Name): ein Server, der einen Filter nicht beachtet, liefert beliebige Eintraege.
// Reine Regeln; die Anfragen stellt die Seite eines Seerr-Titels. Port von src/shared/library-match.js (Vorlage: SeerrLibraryMatch.swift, Build 109.4).

object LibraryMatch {
    sealed interface Step {
        data class JellyfinId(val id: String) : Step
        data class Provider(val name: String, val value: String) : Step
        data class Title(val title: String, val year: Int?) : Step
    }

    /** Woran Seerr den Titel in der Mediathek kennt (aus seinen Einzelheiten); fehlt etwas, entfaellt der Weg. */
    data class Ids(val jellyfinId: String? = null, val imdb: String? = null, val tvdb: Int? = null)

    /** Alle Wege der Reihe nach. */
    fun steps(tmdbId: Int?, title: String?, year: Int?, ids: Ids?): List<Step> = buildList {
        ids?.jellyfinId?.takeIf { it.isNotEmpty() }?.let { add(Step.JellyfinId(it)) }
        addAll(quick(tmdbId))
        ids?.tvdb?.takeIf { it > 0 }?.let { add(Step.Provider("tvdb", it.toString())) }
        ids?.imdb?.takeIf { it.isNotEmpty() }?.let { add(Step.Provider("imdb", it)) }
        title?.takeIf { it.isNotBlank() }?.let { add(Step.Title(it, year)) }
    }

    /** Der schnelle Weg, schon bevor Seerr die Einzelheiten geliefert hat: die TMDB-Nummer (eine Anfrage). */
    fun quick(tmdbId: Int?): List<Step> = listOfNotNull(tmdbId?.takeIf { it > 0 }?.let { Step.Provider("tmdb", it.toString()) })

    /** Die uebrigen Wege, wenn der schnelle nichts fand (nur fuer Titel, die Seerr vorhanden nennt; sonst gibt es nichts zu finden). */
    fun remaining(tmdbId: Int?, title: String?, year: Int?, ids: Ids?): List<Step> =
        steps(tmdbId, title, year, ids).filterNot { it is Step.Provider && it.name == "tmdb" }

    /** Widerspricht die TMDB-Nummer des Eintrags der von Seerr? Ohne Nummer am Eintrag kein Widerspruch. */
    fun tmdbAgrees(item: BaseItem, tmdbId: Int?): Boolean {
        val own = ExternalLinks.providerId(item, "tmdb")
        return own.isEmpty() || own == tmdbId?.toString()
    }

    private fun plain(text: String?): String =
        Normalizer.normalize(text.orEmpty(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().trim()

    /**
     * Passt ein Eintrag zu Name und Jahr? Der Name genau (ohne Gross- und Kleinschreibung, Akzente und Randzeichen), das Jahr hoechstens um eins
     * verschoben (Erstauffuehrung und Jahr der Produktion weichen oft um eins ab); ohne Jahr bei Seerr zaehlt nur der Name.
     */
    fun titleMatches(item: BaseItem, title: String, year: Int?): Boolean {
        if (item.name == null || plain(item.name) != plain(title)) return false
        if (year == null) return true
        val own = item.productionYear ?: return false
        return kotlin.math.abs(year - own) <= 1
    }

    /** Was eine Antwort des Servers zu einem Weg ergibt: der passende Eintrag oder null. `movie`: Film (sonst Serie). */
    fun pick(step: Step, items: List<BaseItem>, movie: Boolean, tmdbId: Int?): BaseItem? {
        val type = if (movie) "Movie" else "Series"
        val list = items.filter { it.type == type }
        return when (step) {
            is Step.JellyfinId -> list.firstOrNull { it.id == step.id }
            is Step.Provider -> list.firstOrNull { ExternalLinks.providerId(it, step.name).equals(step.value, ignoreCase = true) }
            is Step.Title -> list.filter { titleMatches(it, step.title, step.year) && tmdbAgrees(it, tmdbId) }.singleOrNull() // mehrere gleichnamige: kein sicherer Treffer
        }
    }

    /** Kurz fuer das Protokoll. */
    fun logText(step: Step): String = when (step) {
        is Step.JellyfinId -> "Kennung von Seerr"
        is Step.Provider -> "${step.name.uppercase()}-Nummer"
        is Step.Title -> "Name und Jahr"
    }
}

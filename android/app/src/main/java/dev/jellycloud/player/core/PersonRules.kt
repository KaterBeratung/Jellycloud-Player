package dev.jellycloud.player.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

// Seite einer Person und die Besetzungsreihen, die auf sie fuehren. Port von src/shared/person.js (Vorlage: PersonView.swift, CastRow.swift der
// Apple-App) mit den Faellen aus test/person.test.js. Eine Seite fuer zwei Wege: aus der Besetzung eines Titels der Mediathek (Kennung bei Jellyfin)
// und eines Seerr-Titels (TMDB-Nummer). Die Quellen bleiben getrennt, verbunden nur ueber die TMDB-Nummer der Person, nie ueber den Namen.
// Fehlendes bleibt leer, nichts wird geschaetzt.

object PersonRules {
    private val ID = Regex("^[0-9a-fA-F-]{8,40}$")
    private fun en(lang: String?) = lang.orEmpty().take(2).lowercase() == "en"

    // ---------- Ziel ----------

    /** Schluessel einer Person: Mediathek und Seerr sind verschiedene Ziele, auch bei gleicher Zahl; ohne gueltige Kennung null. */
    fun routeKey(libraryId: String? = null, seerrId: Int? = null): String? = when {
        libraryId != null -> if (ID.matches(libraryId)) "lib-$libraryId" else null
        seerrId != null && seerrId > 0 -> "tmdb-$seerrId"
        else -> null
    }

    // ---------- Lebensdaten ----------

    /** Seerr nennt den Tag ohne Uhrzeit ("1980-04-07"): so bleibt er, in jeder Zeitzone derselbe Tag. Unlesbares ergibt null. */
    fun seerrDay(text: String?): String? {
        val m = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").find(text.orEmpty().trim()) ?: return null
        return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()).toString() }.getOrNull()
    }

    /** Jellyfin liefert den Tag als Mitternacht beim Server in UTC ("1918-04-06T23:00:00Z" fuer den 7. April): mit zwoelf Stunden Aufschlag stimmt er. */
    fun libraryDay(iso: String?): String? {
        val s = iso.orEmpty().trim()
        if (s.length < 10) return null
        if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(s)) return seerrDay(s)
        val instant = try {
            Instant.parse(s.replace(Regex("(\\.\\d{3})\\d+"), "$1"))
        } catch (_: DateTimeParseException) {
            return null
        }
        return instant.plusSeconds(12 * 3600).atOffset(ZoneOffset.UTC).toLocalDate().toString()
    }

    private fun yearsBetween(from: String, to: String): Int {
        val a = LocalDate.parse(from)
        val b = LocalDate.parse(to)
        return b.year - a.year - (if (b.monthValue < a.monthValue || (b.monthValue == a.monthValue && b.dayOfMonth < a.dayOfMonth)) 1 else 0)
    }

    /** "Norwood, London, England, UK" -> "Norwood, London". */
    fun shortPlace(place: String?): String = place.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(2).joinToString(", ")

    // ---------- Angaben der Person ----------

    /** Was die Seite zeigt, gleich aus welcher Quelle. Tage als "YYYY-MM-DD". */
    data class Profile(
        val name: String = "", val biography: String = "", val born: String? = null, val died: String? = null, val birthplace: String? = null,
        val image: String? = null,
    )

    fun fromLibrary(p: BaseItem, image: String? = null): Profile {
        val place = p.productionLocations.orEmpty().firstOrNull { it.isNotBlank() }
        return Profile(p.name.orEmpty().trim().take(200), p.overview.orEmpty().trim(), libraryDay(p.premiereDate), libraryDay(p.endDate),
            place?.let { shortPlace(it) }?.takeIf { it.isNotEmpty() }, image)
    }

    fun fromSeerr(name: String?, biography: String?, birthday: String?, deathday: String?, placeOfBirth: String?, image: String? = null): Profile =
        Profile(name.orEmpty().trim().take(200), biography.orEmpty().trim(), seerrDay(birthday), seerrDay(deathday),
            placeOfBirth?.let { shortPlace(it) }?.takeIf { it.isNotEmpty() }, image)

    /** Ergaenzt, was fehlt, aus einer zweiten Quelle (die Mediathek kennt Biografie und Daten oft nicht, Seerr schon). Vorhandenes bleibt. */
    fun fillGaps(a: Profile?, b: Profile?): Profile? {
        if (a == null) return b
        if (b == null) return a
        return Profile(
            a.name.ifEmpty { b.name }, a.biography.ifEmpty { b.biography }, a.born ?: b.born, a.died ?: b.died, a.birthplace ?: b.birthplace, a.image ?: b.image,
        )
    }

    /** Fehlt etwas, das Seerr ergaenzen koennte (Biografie, Geburtstag, Bild)? */
    fun hasGaps(p: Profile?): Boolean = p == null || p.biography.isEmpty() || p.born == null || p.image == null

    /** Zeilen unter dem Namen: "Geboren am 7. April 1918 in Norwood, London", "Gestorben am 19. Dezember 1996 (78 Jahre)" bzw. "38 Jahre alt". */
    fun facts(p: Profile?, lang: String? = null, today: LocalDate = LocalDate.now()): List<String> {
        p ?: return emptyList()
        val e = en(lang)
        val out = mutableListOf<String>()
        val born = p.born?.let { DetailFacts.day(it, lang) }
        val died = p.died?.let { DetailFacts.day(it, lang) }
        if (born != null) out += if (p.birthplace != null) (if (e) "Born $born in ${p.birthplace}" else "Geboren am $born in ${p.birthplace}") else (if (e) "Born $born" else "Geboren am $born")
        else if (p.birthplace != null) out += if (e) "Born in ${p.birthplace}" else "Geboren in ${p.birthplace}"
        if (died != null) {
            out += if (p.born != null) {
                val age = yearsBetween(p.born, p.died!!)
                if (e) "Died $died (aged $age)" else "Gestorben am $died ($age Jahre)"
            } else if (e) "Died $died" else "Gestorben am $died"
        } else if (p.born != null) {
            val age = yearsBetween(p.born, today.toString())
            if (age in 0..129) out += if (e) "$age years old" else "$age Jahre alt"
        }
        return out
    }

    // ---------- Titel der Seite ----------

    data class Groups(val movies: List<BaseItem>, val series: List<BaseItem>, val episodes: List<BaseItem>)

    /** Titel der Mediathek nach Art: Filme, Serien und Folgen (nur Folgen aus Serien, die nicht schon als Ganzes in der Liste stehen). */
    fun libraryGroups(items: List<BaseItem?>?): Groups {
        val list = items.orEmpty().filterNotNull()
        val series = list.filter { it.type == "Series" }
        val ids = series.map { it.id }.toSet()
        return Groups(list.filter { it.type == "Movie" }, series, list.filter { it.type == "Episode" && (it.seriesId ?: "") !in ids })
    }

    /** "1 Titel in deiner Bibliothek", sonst "3 Filme und 1 Serie in deiner Bibliothek" (Folgen zaehlen zu ihrer Serie); ohne Titel null. */
    fun libraryBadge(items: List<BaseItem?>?, lang: String? = null): String? {
        val list = items.orEmpty().filterNotNull()
        if (list.isEmpty()) return null
        val e = en(lang)
        if (list.size == 1) return if (e) "1 title in your library" else "1 Titel in deiner Bibliothek"
        val movies = list.count { it.type == "Movie" }
        val series = list.mapNotNull { if (it.type == "Series") it.id else if (it.type == "Episode") it.seriesId else null }.toSet().size
        val parts = listOfNotNull(
            if (movies == 0) null else if (e) (if (movies == 1) "1 movie" else "$movies movies") else (if (movies == 1) "1 Film" else "$movies Filme"),
            if (series == 0) null else if (e) (if (series == 1) "1 show" else "$series shows") else (if (series == 1) "1 Serie" else "$series Serien"),
        )
        if (parts.isEmpty()) return null
        return parts.joinToString(if (e) " and " else " und ") + if (e) " in your library" else " in deiner Bibliothek"
    }

    /** Ein Titel der Filmografie aus Seerr fuer den Abgleich: Art ("movie", "tv") und TMDB-Nummer. */
    interface CreditRef {
        val mediaType: String
        val tmdbId: Int
    }

    data class Filmography<T : CreditRef>(val movies: List<T> = emptyList(), val series: List<T> = emptyList(), val crew: List<T> = emptyList())

    sealed interface Row {
        val key: String
        data class Library(override val key: String, val items: List<BaseItem>, val thumbs: Boolean) : Row
        data class Credits<T : CreditRef>(override val key: String, val credits: List<T>) : Row
    }

    /** Ueberschriften der Reihen. */
    fun rowTitle(key: String, lang: String? = null): String = if (en(lang)) when (key) {
        "movies" -> "Movies"; "series" -> "Shows"; "episodes" -> "Episodes"; "moreMovies" -> "More movies"; "moreSeries" -> "More shows"; else -> "Behind the camera"
    } else when (key) {
        "movies" -> "Filme"; "series" -> "Serien"; "episodes" -> "Folgen"; "moreMovies" -> "Weitere Filme"; "moreSeries" -> "Weitere Serien"; else -> "Hinter der Kamera"
    }

    /**
     * Die Reihen der Seite: zuerst, was in der Mediathek liegt, darunter die Filmografie aus Seerr ohne die Titel, die schon in den Reihen der Mediathek
     * stehen (nur ueber die TMDB-Nummer): vor der Kamera Filme und Serien ("moreMovies", "moreSeries"; ohne Titel der Mediathek "movies", "series"),
     * dann hinter der Kamera ("crew"). Leere Reihen fallen weg.
     */
    fun <T : CreditRef> rows(items: List<BaseItem?>?, filmography: Filmography<T>?): List<Row> {
        val g = libraryGroups(items)
        val out = mutableListOf<Row>()
        listOf(Triple("movies", g.movies, false), Triple("series", g.series, false), Triple("episodes", g.episodes, true))
            .filter { it.second.isNotEmpty() }.forEach { (k, l, t) -> out += Row.Library(k, l, t) }
        filmography ?: return out
        fun tmdb(i: BaseItem) = i.tmdbId?.takeIf { Regex("^\\d{1,9}$").matches(it) }?.toInt()
        val owned = (g.movies.mapNotNull { tmdb(it)?.let { n -> "movie-$n" } } + g.series.mapNotNull { tmdb(it)?.let { n -> "tv-$n" } }).toSet()
        val more = out.isNotEmpty()
        for ((key, list) in listOf((if (more) "moreMovies" else "movies") to filmography.movies, (if (more) "moreSeries" else "series") to filmography.series,
            "crew" to filmography.crew)) {
            val left = list.filter { "${it.mediaType}-${it.tmdbId}" !in owned }
            if (left.isNotEmpty()) out += Row.Credits(key, left)
        }
        return out
    }

    // ---------- Besetzungsreihe ----------

    /** Eine Rolle: Schluessel einer Aufgabe ("director" ...) oder ein Text (die Figur, eine unbekannte Aufgabe). */
    data class Role(val key: String? = null, val text: String? = null)

    private val ROLE_DE = mapOf("director" to "Regie", "writer" to "Drehbuch", "producer" to "Produktion", "music" to "Musik", "creator" to "Idee", "source" to "Vorlage",
        "camera" to "Kamera", "editing" to "Schnitt", "sound" to "Ton", "art" to "Ausstattung", "costume" to "Kostüm und Maske", "effects" to "Effekte",
        "lighting" to "Licht", "acting" to "Schauspiel", "crew" to "Stab", "guestStar" to "Gaststar")
    private val ROLE_EN = mapOf("director" to "Director", "writer" to "Writer", "producer" to "Producer", "music" to "Music", "creator" to "Creator",
        "source" to "Source material", "camera" to "Camera", "editing" to "Editing", "sound" to "Sound", "art" to "Art", "costume" to "Costume & make-up",
        "effects" to "Visual effects", "lighting" to "Lighting", "acting" to "Acting", "crew" to "Crew", "guestStar" to "Guest star")

    fun roleLabel(roles: List<Role>, lang: String? = null): String =
        roles.mapNotNull { r -> r.key?.let { (if (en(lang)) ROLE_EN else ROLE_DE)[it] ?: it } ?: r.text }.joinToString(", ")

    /** Aufgaben der Mediathek als Schluessel. */
    private val LIBRARY_JOBS = mapOf("Director" to "director", "Writer" to "writer", "Producer" to "producer", "Composer" to "music", "GuestStar" to "guestStar", "Actor" to "acting")

    /** Rolle einer Person der Mediathek: bei Schauspiel die Figur, sonst die Taetigkeit; Unbekanntes bleibt, wie der Server es nennt. */
    fun libraryRole(p: Person?): Role? {
        val role = p?.role.orEmpty().trim().take(200)
        if (role.isNotEmpty() && role !in LIBRARY_JOBS) return Role(text = role)
        val type = p?.type.orEmpty().trim().take(60)
        LIBRARY_JOBS[type]?.let { return Role(key = it) }
        return if (type.isNotEmpty()) Role(text = type) else null
    }

    /** Ein Eintrag der Besetzung: Name, Rollen, Ziel (Kennung der Mediathek bzw. TMDB-Nummer; ohne: nur angezeigt), Person der Mediathek fuer ihr Bild. */
    data class CastEntry(
        val name: String, val roles: List<Role>, val libraryId: String? = null, val seerrId: Int? = null, val person: Person? = null,
        val profilePath: String? = null,
    ) {
        val key: String get() = (libraryId ?: seerrId?.toString() ?: "") + "|" + name + "|" + roles.joinToString { it.key ?: it.text.orEmpty() }
    }

    /** Besetzung eines Titels der Mediathek: Schauspiel, Regie und Gastrollen, hoechstens 30, in der Reihenfolge des Servers. */
    fun libraryCast(people: List<Person?>?): List<CastEntry> = people.orEmpty().filterNotNull()
        .filter { it.type in listOf("Actor", "Director", "GuestStar") && !it.name.isNullOrBlank() }
        .take(30)
        .map { p -> CastEntry(p.name!!.trim().take(200), listOfNotNull(libraryRole(p)), p.id?.takeIf { ID.matches(it) }, person = p) }
}

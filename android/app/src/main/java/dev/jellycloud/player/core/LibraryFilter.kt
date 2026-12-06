package dev.jellycloud.player.core

import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Buchstabenfilter "A–Z" und "Filter und Sortierung merken" der Mediatheken (Apple Build 115, 115.3 und 115.4; Plan-Apple-B115 N1). Vorlage:
// Core/LibraryFilter.swift der Apple-App (LibraryLetters, LetterCatalog, LibraryFilter, LibraryFilterMemory, FilterQuestionRule); dieselben Regeln wie
// src/shared/library-filter.js der Windows-App. Die Auswahl selbst ist `Libraries.Query` (Sortierung samt Richtung, Ansicht, Genre, Buchstabe).

object LibraryLetters {
    /** Fuer Titel, die mit einer Ziffer oder einem Zeichen anfangen (wie im Index von iOS); steht ganz unten (Wunsch des Nutzers vom 3.12.2026). */
    const val OTHER = "#"
    val ALPHABET: List<String> = ('A'..'Z').map { it.toString() }

    /**
     * Buchstabe eines Sortiernamens: das erste Zeichen ohne Akzent und Umlautpunkte als Grossbuchstabe A bis Z ("Ä" unter A, "É" unter E, auch
     * Vollbreite), alles andere unter "#". Es gilt der Sortiername des Servers, nicht der Titel: Jellyfin laesst darin Artikel weg ("The Amber Coast"
     * steht unter A). Menue und Liste rechnen beide mit dieser einen Regel, deshalb passt der Filter immer zum Menue.
     */
    fun letter(sortName: String?): String {
        val text = sortName.orEmpty().trimStart()
        if (text.isEmpty()) return OTHER
        // NFKD zerlegt "Ä" in "A" und die Umlautpunkte (Vollbreite und Ligaturen in ihre Grundzeichen): vorn steht der Grundbuchstabe
        val first = String(Character.toChars(text.codePointAt(0)))
        val base = Normalizer.normalize(first, Normalizer.Form.NFKD).uppercase(Locale.ROOT).firstOrNull() ?: return OTHER
        return if (base in 'A'..'Z') base.toString() else OTHER
    }

    /** Ein gueltiger Wert des Filters: "A" bis "Z" oder "#". */
    fun isLetter(value: String?): Boolean = value == OTHER || value in ALPHABET

    /** Reihenfolge im Menue: A bis Z, "#" ganz unten; nur vorhandene. */
    fun ordered(letters: Collection<String>): List<String> {
        val present = letters.toSet()
        return ALPHABET.filter { it in present } + listOfNotNull(OTHER.takeIf { it in present })
    }
}

/** Ein Titel des Katalogs: nur Kennung, Name und Sortiername (`GET /Items` mit `fields=SortName`, ohne Bilder und Stand). */
@Serializable
data class SortNameItem(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String? = null,
    @SerialName("SortName") val sortName: String? = null,
)

@Serializable
data class SortNamePage(@SerialName("Items") val items: List<SortNameItem> = emptyList())

/**
 * Welche Titel einer Abfrage welchen Buchstaben haben: aus den Sortiernamen aller Titel, die die Abfrage ohne Buchstaben liefert, in der Reihenfolge des
 * Servers (also der gewaehlten Sortierung). `letters`: nur die, zu denen es Titel gibt.
 */
class LetterCatalog(items: List<SortNameItem>) {
    private val byLetter: Map<String, List<String>>
    val count: Int
    val letters: List<String>

    init {
        val map = LinkedHashMap<String, MutableList<String>>()
        var n = 0
        for (item in items) {
            if (item.id.isEmpty()) continue
            map.getOrPut(LibraryLetters.letter(item.sortName?.takeIf { it.isNotEmpty() } ?: item.name)) { mutableListOf() }.add(item.id)
            n++
        }
        byLetter = map
        count = n
        letters = LibraryLetters.ordered(map.keys)
    }

    fun ids(letter: String): List<String> = byLetter[letter].orEmpty()
}

/** Regeln der Auswahl im Menue einer Mediathek. */
object LibraryFilter {
    /** Ist etwas gefiltert (Ansicht, Genre, Buchstabe)? Die Sortierung zaehlt nicht: sie blendet nichts aus. */
    fun isFiltering(q: Libraries.Query): Boolean = q.filter != Libraries.Filter.ALL || q.genre != null || q.letter != null

    /** "Filter zurücksetzen": Ansicht, Genre und Buchstabe zurueck auf alle; die Sortierung bleibt. */
    fun clearing(q: Libraries.Query): Libraries.Query = q.copy(filter = Libraries.Filter.ALL, genre = null, letter = null)

    /** Die Grundeinstellung (Name aufsteigend, ungefiltert); sie wird nicht eigens gemerkt. */
    fun isDefault(q: Libraries.Query): Boolean = !isFiltering(q) && q.sortBy == Libraries.SORTS.first().key && !q.descending

    /** Gibt es zum gemerkten Buchstaben keinen Titel mehr (mit den uebrigen Filtern), faellt nur er auf "Alle" zurueck. */
    fun keepingLetter(q: Libraries.Query, catalog: LetterCatalog): Libraries.Query =
        if (q.letter != null && catalog.ids(q.letter).isEmpty()) q.copy(letter = null) else q

    /** Frage "Filter und Sortierung merken?" nach dem Schliessen des Menues: nur auf Handy und Tablet, solange das Profil nicht geantwortet hat. */
    fun asks(answer: Boolean?, tv: Boolean): Boolean = !tv && answer == null
}

/** Eine gemerkte Auswahl, wie sie gespeichert wird (die Bibliothek ist der Schluessel). Unbekannte Werte fallen beim Lesen einzeln auf ihren Standard. */
@Serializable
data class SavedLibraryFilter(
    val sortBy: String = "SortName",
    val descending: Boolean = false,
    val genre: String? = null,
    val filter: String = "ALL",
    val letter: String? = null,
) {
    /** Auf eine Abfrage gelegt; eine Sortierung, die diese Version nicht (mehr) anbietet, faellt auf den Namen zurueck. */
    fun applied(q: Libraries.Query): Libraries.Query {
        val sort = Libraries.SORTS.firstOrNull { it.key == sortBy }
        return q.copy(
            sortBy = sort?.key ?: Libraries.SORTS.first().key,
            descending = if (sort != null) descending else false,
            genre = genre?.takeIf { it.isNotBlank() },
            filter = Libraries.Filter.entries.firstOrNull { it.name == filter } ?: Libraries.Filter.ALL,
            letter = letter?.takeIf { LibraryLetters.isLetter(it) },
        )
    }

    companion object {
        fun of(q: Libraries.Query) = SavedLibraryFilter(q.sortBy, q.descending, q.genre, q.filter.name, q.letter)
    }
}

/**
 * Was ein Profil zum Merken der Auswahl gesagt hat (`remember`: null = noch keine Antwort, die Frage kommt beim naechsten Schliessen des Menues; wahr =
 * merken; falsch = nicht merken, X oder Schalter aus) und die gemerkte Auswahl je Bibliothek (nur, solange gemerkt wird).
 */
@Serializable
data class LibraryFilterMemory(val remember: Boolean? = null, val libraries: Map<String, SavedLibraryFilter> = emptyMap()) {
    /** Die gemerkte Auswahl einer Bibliothek; null ohne eine oder wenn nicht gemerkt wird. */
    fun selection(libraryId: String): SavedLibraryFilter? = if (remember == true) libraries[libraryId] else null

    /** Merkt die Auswahl einer Bibliothek (nur, wenn gemerkt wird; die Grundeinstellung als fehlender Eintrag). */
    fun memorizing(libraryId: String, q: Libraries.Query): LibraryFilterMemory {
        if (remember != true || libraryId.isEmpty()) return this
        return copy(libraries = if (LibraryFilter.isDefault(q)) libraries - libraryId else libraries + (libraryId to SavedLibraryFilter.of(q)))
    }

    /** Schalter oder Antwort: aus verwirft die gemerkte Auswahl, an beginnt mit der bisherigen (die es nur gibt, solange gemerkt wurde). */
    fun switched(on: Boolean): LibraryFilterMemory = LibraryFilterMemory(on, if (on && remember == true) libraries else emptyMap())
}

package dev.jellycloud.player.core

// Regeln der Suche: Port von src/shared/search-status.js (Vorlage: SearchStatus.swift und SearchView.swift der Apple-App) mit den Faellen aus
// test/search.test.js. Was die Seite ohne Treffer zeigt, und welche Treffer von Seerr unter denen der Mediathek stehen.

object SearchStatus {
    /** So lange ruht die Eingabe, bevor gesucht wird. */
    const val QUIET_MS = 350L

    sealed interface Status {
        /** Leeres Suchfeld: der Hinweis, was sich finden laesst. */
        data object Prompt : Status
        /** Die Suche nach dem Text laeuft oder steht noch aus. */
        data object Loading : Status
        data class Failed(val message: String) : Status
        data class NoResults(val term: String) : Status
    }

    /**
     * term: Suchtext ohne Leerraum am Rand; answered: der Text der letzten abgeschlossenen Suche (null: noch keine). "Keine Ergebnisse" und ein
     * Fehler gelten nur fuer den beantworteten Text; waehrend der Eingabe, bevor die Suche beginnt, hiesse es sonst "Keine Ergebnisse" zu einem
     * Text, nach dem noch gar nicht gesucht wurde.
     */
    fun resolve(term: String, answered: String?, searching: Boolean, error: String?): Status = when {
        term.isEmpty() -> Status.Prompt
        searching || answered != term -> Status.Loading
        error != null -> Status.Failed(error)
        else -> Status.NoResults(term)
    }

    /** Ein Treffer von Seerr fuer den Abgleich: Art ("movie", "tv"), TMDB-Nummer, Stand bei Seerr (`SeerrState.Media`). */
    interface SeerrHit {
        val mediaType: String
        val tmdbId: Int
        val mediaStatus: Int
    }

    /** "Art-Nummer" eines Titels der Mediathek (nur Filme und Serien mit TMDB-Nummer), sonst null. */
    fun libraryKey(item: BaseItem?): String? {
        val kind = when (item?.type) { "Movie" -> "movie"; "Series" -> "tv"; else -> return null }
        val tmdb = item.tmdbId?.takeIf { Regex("^\\d{1,9}$").matches(it) } ?: return null
        return "$kind-${tmdb.toInt()}"
    }

    /**
     * Treffer von Seerr, die nicht (ganz) in der Mediathek sind: ohne die, die Seerr als vorhanden kennt, und ohne die, die schon unter den
     * Treffern der Mediathek stehen (gleiche TMDB-Nummer und Art, nie ueber den Titel). Teilweise vorhandene Serien bleiben anfragbar.
     */
    fun <T : SeerrHit> requestable(results: List<T?>?, library: List<BaseItem?>?): List<T> {
        val owned = library.orEmpty().mapNotNull(::libraryKey).toSet()
        return results.orEmpty().filterNotNull().filter { r ->
            r.mediaStatus != SeerrState.Media.AVAILABLE &&
                (r.mediaStatus == SeerrState.Media.PARTIALLY_AVAILABLE || "${r.mediaType}-${r.tmdbId}" !in owned)
        }
    }
}

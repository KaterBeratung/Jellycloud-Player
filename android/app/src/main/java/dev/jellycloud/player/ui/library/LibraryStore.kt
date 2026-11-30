package dev.jellycloud.player.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.Libraries
import kotlinx.coroutines.CancellationException

// Raster einer Bibliothek (Vorlage: LibraryGridView der Apple-App): seitenweise je 60 Titel, Sortierung, Genre und Filter; ein neuer Wunsch (andere
// Sortierung) laedt von vorn und verwirft ein noch laufendes aelteres Ergebnis (Generation). Die Zahl fuer die Kopfzeile meldet der Server.

class LibraryStore(initial: Libraries.Query) {
    var query by mutableStateOf(initial)
        private set
    var items by mutableStateOf(emptyList<BaseItem>())
        private set
    var total by mutableIntStateOf(0)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var hasLoaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var genres by mutableStateOf(emptyList<String>())
        private set
    private var generation = 0
    /** Fuer welchen Stand des Aktualisierens zuletzt geladen wurde (kein Neuladen bei jeder Rueckkehr). */
    var loadedKey: String? = null
    /** Das zuletzt eingearbeitete Ende einer Wiedergabe (`AppModel.playbackEndedTick`); null: die Seite ist neu. */
    var seenEnded: Int? = null

    val canLoadMore: Boolean get() = hasLoaded && items.size < total && error == null

    fun change(next: Libraries.Query) {
        if (next == query) return
        query = next
        generation++
        items = emptyList()
        total = 0
        hasLoaded = false
        error = null
    }

    /** Erste Seite (neu) laden. Wirft nur bei 401. */
    suspend fun reload(client: JellyfinClient) {
        val mine = ++generation
        isLoading = true
        error = null
        try {
            val page = client.getItems(query.params(0, PAGE))
            if (mine != generation) return
            items = page.items
            total = page.totalRecordCount ?: page.items.size
            hasLoaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            if (e.isUnauthorized) throw e
            if (mine == generation) error = e.message
        } finally {
            if (mine == generation) isLoading = false
        }
    }

    /** Die naechste Seite, wenn das Ende des Rasters naht; eine zur Zeit. */
    suspend fun loadMore(client: JellyfinClient) {
        if (isLoading || !canLoadMore) return
        val mine = generation
        isLoading = true
        try {
            val page = client.getItems(query.params(items.size, PAGE))
            if (mine != generation) return
            items = (items + page.items).distinctBy { it.id }
            total = page.totalRecordCount ?: total
            if (page.items.isEmpty()) total = items.size
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            if (e.isUnauthorized) throw e
            if (mine == generation) error = e.message
        } finally {
            if (mine == generation) isLoading = false
        }
    }

    suspend fun loadGenres(client: JellyfinClient) {
        if (genres.isNotEmpty()) return
        genres = runCatching { client.getGenres(query.parentId, query.includeTypes) }.getOrDefault(emptyList())
    }

    /** Ein Eintrag hat seinen Stand geaendert: einzeln ersetzen. */
    suspend fun refreshItem(client: JellyfinClient, id: String) {
        if (items.none { it.id == id }) return
        val fresh = runCatching { client.getItem(id) }.getOrNull() ?: return
        items = items.map { if (it.id == id) fresh else it }
    }

    companion object {
        const val PAGE = 60
    }
}

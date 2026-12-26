package dev.jellycloud.player.ui.library

import dev.jellycloud.player.core.ConnectionTrouble
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.LetterCatalog
import dev.jellycloud.player.core.Libraries
import dev.jellycloud.player.core.LibraryFilter
import dev.jellycloud.player.core.ResultSwapRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

// Raster einer Bibliothek (Vorlage: LibraryGridView der Apple-App): seitenweise je 60 Titel, Sortierung, Genre und Filter; ein neuer Wunsch (andere
// Sortierung) laedt von vorn und verwirft ein noch laufendes aelteres Ergebnis (Generation). Die Zahl fuer die Kopfzeile meldet der Server.
// Buchstabenfilter "A–Z" (Apple Build 115.3, LetterCatalogStore): die Titel eines Buchstabens kommen aus dem Katalog der Abfrage ohne ihn (Sortiernamen
// aller Titel, in der gewaehlten Sortierung), geladen in Bloecken zu 60 Kennungen; Menue und Liste rechnen mit derselben Regel (`LibraryLetters`).

/** `refused`: wartet nach einem 401 ab, ob die Anmeldung noch gilt (`AppModel.refused`); der Grund, den die Liste nennt, oder null, wenn sie abgelaufen ist. */
class LibraryStore(initial: Libraries.Query, private val refused: suspend (JellyfinClient, JellyfinError) -> JellyfinError? = { _, e -> e }) {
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
    /** Die Genres sind geladen (auch wenn es keine gibt): erst dann fehlt der Eintrag "Genre" einer Bibliothek ohne Genres. */
    var genresLoaded by mutableStateOf(false)
        private set
    private var generation = 0
    /** Das zuletzt eingearbeitete Aktualisieren (`AppModel.refresh`): ein neues holt auch die Kataloge neu. */
    private var loadedRefresh: Int? = null

    /** Kennungen der Titel des gewaehlten Buchstabens in der Reihenfolge des Katalogs; null ohne Buchstaben. */
    private var letterIds: List<String>? = null
    /**
     * Wie viele Titel der Server schon geliefert hat; mit Buchstaben, wie viele der Kennungen schon gelesen sind. Danach blaettert das Raster weiter, nicht
     * nach dem, was dasteht: kam einer doppelt, fragte es bis 1.2.128 ohne Ende nach dem einen, der laut Zahl noch fehlte.
     */
    private var consumed by mutableIntStateOf(0)
    /** Zaehlt die abgeschlossenen Ladevorgaenge: das Weiterblaettern bemerkt so auch einen, nach dem das Raster gleich aussieht. */
    var loads by mutableIntStateOf(0)
        private set
    /**
     * Das Neuladen der gezeigten Liste laeuft noch, ist gescheitert oder abgebrochen: beim Server kann sie sich verschoben haben. Dann holt das naechste
     * Weiterblaettern sie von vorn samt der naechsten Seite, statt an der alten Stelle weiterzulesen (`loadMore`).
     */
    private var stale = false
    /** Mit einem gemerkten Buchstaben geoeffnet: gibt es zu ihm keinen Titel mehr, faellt nur er auf "Alle" (ein selbst gewaehlter bleibt). */
    private var restoringLetter = initial.letter != null

    /** Kataloge je Abfrage ohne Buchstaben: fertige und laufende (eine Abfrage zur Zeit je Schluessel). */
    private val catalogs = HashMap<Libraries.Query, LetterCatalog>()
    private val running = HashMap<Libraries.Query, CompletableDeferred<LetterCatalog>>()

    /** Was das Untermenue "A–Z" zeigt: die Buchstaben der Abfrage `base` (null, solange sie laden), oder gescheitert. */
    data class LetterMenu(val base: Libraries.Query, val letters: List<String>?, val failed: Boolean = false)
    var letterMenu by mutableStateOf<LetterMenu?>(null)
        private set

    /**
     * Die Abfrage, deren Ergebnis gerade dasteht (null vor dem ersten). Ist es eine andere als `query`, laeuft ein Wechsel (`swapping`, Apple 115.5):
     * das alte Raster bleibt bis zur Antwort stehen, ausgeblendet und ohne Eingaben; `items`, `total` und das Nachladen gehoeren bis dahin noch zu ihm.
     */
    var shownQuery by mutableStateOf<Libraries.Query?>(null)
        private set
    val swapping: Boolean get() = ResultSwapRule.hidesOld(shownQuery, query)

    val canLoadMore: Boolean get() = hasLoaded && error == null && !swapping && consumed < (letterIds?.size ?: total)

    /** Wie viele Titel schon gelesen sind: so viele laedt das Aktualisieren neu. */
    val loaded: Int get() = consumed

    /** Eine andere Auswahl: gilt sofort (eine laufende aeltere Antwort wird verworfen); das bisherige Ergebnis bleibt bis zur neuen Antwort stehen. */
    fun change(next: Libraries.Query) {
        if (next == query) return
        query = next
        generation++
        restoringLetter = false
        error = null
    }

    /**
     * Laedt fuer einen Stand des Aktualisierens. Aktualisieren (Ziehen, bei offener App jede Viertelstunde, Apple 116.10) liest so viele Titel neu, wie schon
     * da sind: das Raster bleibt, wo es ist; ebenso nach einer anderen Auswahl und gleich wieder dieser. Ergebnis wie `reload`.
     */
    suspend fun load(client: JellyfinClient, refresh: Int): String? {
        val again = loadedRefresh != null && loadedRefresh != refresh
        if (again) invalidateCatalogs()
        loadedRefresh = refresh
        return reloadShown(client)
    }

    /** Die gewaehlte Liste neu und so lang, wie sie dasteht; steht eine andere da, ihre erste Seite. */
    private suspend fun reloadShown(client: JellyfinClient): String? = reload(client, if (shownQuery == query) loaded else 0)

    /** Nach einem Fehler: die erste Seite neu, wenn noch nichts (oder ein anderes Ergebnis) dasteht, sonst die naechste. */
    suspend fun retry(client: JellyfinClient) {
        if (items.isEmpty() || swapping) { reload(client); return }
        error = null
        loadMore(client)
    }

    /**
     * Erste Seite (neu) laden. `keep`: so viele Titel, wie schon zu sehen sind (Aktualisieren, Apple `reload(keepLoaded:)`, 116.10): das Raster bleibt an
     * seiner Stelle, statt auf die erste Seite zurueckzufallen (bis 1.2.69 sprang es nach oben). Ergebnis: warum es nicht ging, sonst null. Steht schon das
     * Ergebnis dieser Abfrage da, bleibt es, und die Seite zeigt keinen Fehler (das naechste Weiterblaettern oder Aktualisieren holt es nach); mit `more`
     * steht er am Ende des Rasters.
     */
    suspend fun reload(client: JellyfinClient, keep: Int = 0, more: Boolean = false): String? {
        val mine = ++generation
        stale = true
        isLoading = true
        error = null
        val count = maxOf(keep, PAGE)
        val q = query
        try {
            val letter = q.letter
            if (letter == null) {
                val page = client.getItems(q.params(0, count))
                if (mine != generation) return null
                letterIds = null
                consumed = page.items.size
                items = page.items
                shownQuery = q
                total = page.totalRecordCount ?: page.items.size
                hasLoaded = true
                stale = false
                noteTotal(q, total)
                return null
            }
            val catalog = catalog(client, q.withoutLetter)
            if (mine != generation) return null
            if (restoringLetter) {
                restoringLetter = false
                val kept = LibraryFilter.keepingLetter(q, catalog)
                // Die Seite laedt mit der neuen Auswahl von vorn (sie wird auch so gemerkt)
                if (kept != q) { change(kept); return null }
            }
            val ids = catalog.ids(letter)
            val first = ids.take(count)
            val page = itemsFor(client, first)
            if (mine != generation) return null
            letterIds = ids
            consumed = first.size
            items = page
            shownQuery = q
            total = ids.size
            hasLoaded = true
            stale = false
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            val reason = refused(client, e)?.takeIf { mine == generation }?.let { ConnectionTrouble.pageError(it, "Mediathek") } ?: return null
            if (more || items.isEmpty() || shownQuery != q) error = reason
            return reason
        } finally {
            if (mine == generation) { isLoading = false; loads++ }
        }
    }

    /** Die naechste Seite, wenn das Ende des Rasters naht; eine zur Zeit. Fehlt noch ein Neuladen (`stale`), beides in einer Anfrage. */
    suspend fun loadMore(client: JellyfinClient) {
        if (isLoading || !canLoadMore) return // auch nicht waehrend eines Wechsels (`canLoadMore`): das alte Raster ist nur noch ausgeblendet
        if (stale) { reload(client, loaded + PAGE, more = true); return }
        val mine = generation
        isLoading = true
        try {
            val ids = letterIds
            if (ids != null) {
                val next = ids.drop(consumed).take(PAGE)
                val page = itemsFor(client, next)
                if (mine != generation) return
                consumed += next.size
                items = (items + page).distinctBy { it.id }
                return
            }
            val page = client.getItems(query.params(consumed, PAGE))
            if (mine != generation) return
            consumed += page.items.size
            items = (items + page.items).distinctBy { it.id }
            total = if (page.items.isEmpty()) consumed else page.totalRecordCount ?: total
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            val reason = refused(client, e) ?: return
            if (mine == generation) error = ConnectionTrouble.pageError(reason, "Mediathek")
        } finally {
            if (mine == generation) { isLoading = false; loads++ }
        }
    }

    /**
     * Titel zu Kennungen des Katalogs, in dessen Reihenfolge (der Server liefert sie in seiner eigenen); verschwundene fehlen einfach. Je Anfrage hoechstens
     * eine Seite Kennungen (die Adresse bleibt kurz, auch wenn das Aktualisieren viele Titel neu liest).
     */
    private suspend fun itemsFor(client: JellyfinClient, ids: List<String>): List<BaseItem> {
        if (ids.isEmpty()) return emptyList()
        val byId = HashMap<String, BaseItem>()
        for (block in ids.chunked(PAGE)) client.getItems(mapOf("ids" to block.joinToString(","))).items.forEach { byId[it.id] = it }
        return ids.mapNotNull { byId[it] }
    }

    /** Die Genres fuer das Menue; kamen sie nicht, fragt das naechste Oeffnen noch einmal (bis 1.2.126 blieb es dann ohne Genres). */
    suspend fun loadGenres(client: JellyfinClient) {
        if (genresLoaded) return
        try {
            genres = client.getGenres(query.parentId, query.includeTypes)
            genresLoaded = true
        } catch (e: JellyfinError) {
            refused(client, e)
        }
    }

    /** Die Buchstaben fuer das Untermenue "A–Z" (geholt, wenn das Menue aufgeht; das Untermenue wartet nicht darauf, bis dahin "Wird geladen …"). */
    suspend fun loadLetters(client: JellyfinClient) {
        val base = query.withoutLetter
        if (letterMenu?.base == base && letterMenu?.letters != null) return
        letterMenu = LetterMenu(base, catalogs[base]?.letters)
        if (letterMenu?.letters != null) return
        val next = try {
            LetterMenu(base, catalog(client, base).letters)
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            refused(client, e)
            LetterMenu(base, null, failed = true)
        }
        if (query.withoutLetter == base) letterMenu = next
    }

    /** Der Katalog einer Abfrage ohne Buchstaben; laeuft er schon, wird auf ihn gewartet. */
    private suspend fun catalog(client: JellyfinClient, base: Libraries.Query): LetterCatalog {
        while (true) {
            catalogs[base]?.let { return it }
            val waiting = running[base]
            if (waiting != null) {
                try { return waiting.await() } catch (_: Abandoned) { continue }
            }
            val job = CompletableDeferred<LetterCatalog>()
            running[base] = job
            try {
                val catalog = LetterCatalog(client.getSortNames(base.catalogParams()))
                if (running[base] === job) { running.remove(base); catalogs[base] = catalog }
                job.complete(catalog)
                return catalog
            } catch (e: CancellationException) {
                // Wer darauf wartet, holt ihn selbst (der Abbruch gilt nur dem, der ihn angestossen hat)
                if (running[base] === job) running.remove(base)
                job.completeExceptionally(Abandoned())
                throw e
            } catch (e: Exception) {
                if (running[base] === job) running.remove(base)
                job.completeExceptionally(e)
                throw e
            }
        }
    }

    private class Abandoned : Exception()

    /** Kennt der Server eine andere Zahl von Titeln als der Katalog derselben Abfrage, ist der Katalog veraltet (Apple: `noteTotal`). */
    private fun noteTotal(q: Libraries.Query, total: Int) {
        val catalog = catalogs[q] ?: return
        if (catalog.count != total) dropCatalog(q)
    }

    private fun dropCatalog(base: Libraries.Query) {
        catalogs.remove(base)
        if (letterMenu?.base == base) letterMenu = null
    }

    /** Aktualisieren, Gesehen oder Favorit: die Buchstaben koennen sich geaendert haben, die Kataloge werden beim naechsten Bedarf neu geholt. */
    private fun invalidateCatalogs() {
        catalogs.clear()
        running.clear()
        letterMenu = null
    }

    /**
     * Eintraege haben ihren Stand geaendert (gesehen, Favorit, nach dem Player). Unter "Alle" aendert sich nur ihre Karte. Unter jedem anderen Filter kann
     * einer dazukommen oder wegfallen: die Liste laedt still neu (bis 1.2.128 blieb er stehen, und das Weiterblaettern uebersprang einen). Ebenso, wenn
     * gerade etwas laedt (die Antwort kann noch den alten Stand tragen), und bei den Kollektionen: ihre Karten zaehlen die ungesehenen Titel, und welche
     * den Eintrag enthalten, weiss nur der Server.
     */
    suspend fun refreshItem(client: JellyfinClient, vararg ids: String) {
        invalidateCatalogs()
        if (query.filter != Libraries.Filter.ALL || isLoading || query.includeTypes == Libraries.includeTypes("boxsets")) { reloadShown(client); return }
        for (id in ids) {
            if (items.none { it.id == id }) continue
            val fresh = runCatching { client.getItem(id) }.getOrNull() ?: continue
            items = items.map { if (it.id == id) fresh else it }
        }
    }

    companion object {
        const val PAGE = 60
    }
}

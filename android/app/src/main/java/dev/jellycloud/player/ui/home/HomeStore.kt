package dev.jellycloud.player.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.HomeRows
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

// Was die Startseite zeigt (Vorlage: HomeStore.swift der Apple-App): Reihen des Servers parallel geladen, geordnet nach den Wuenschen des Profils
// (`HomeRows`), Banner mit Neuem aus der Mediathek. Ein Laden waehrend eines Ladens wird gemerkt und laeuft gleich danach (der juengste Wunsch
// zaehlt). Einzelne gescheiterte Reihen bleiben aus; kommt keine einzige, ist das ein Fehler der Seite. Nur 401 wirft (Sitzung abgelaufen).

class HomeStore {
    enum class Style { POSTER, THUMB, SEERR, TOP_TEN, REQUESTS }

    data class Row(
        val id: String,
        val title: String,
        val style: Style,
        val items: List<BaseItem> = emptyList(),
        val libraryId: String? = null,
        val libraryKind: String? = null,
    )

    data class Slide(val item: BaseItem, val label: String) {
        val id: String get() = "item-" + item.id
    }

    data class Library(val id: String, val name: String, val kind: String)

    private data class Loaded(
        val libraries: List<BaseItem>,
        val results: Map<String, List<BaseItem>>,
        val serverDown: Boolean,
    )

    private data class Request(val client: JellyfinClient, val prefs: AppPrefs, val profile: String?)

    var rows by mutableStateOf(emptyList<Row>())
        private set
    var slides by mutableStateOf(emptyList<Slide>())
        private set
    var libraries by mutableStateOf(emptyList<Library>())
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var hasLoaded by mutableStateOf(false)
        private set
    /** Leer, weil der Nutzer alle Reihen mit Inhalt ausgeblendet hat (nicht weil der Server leer ist). */
    var emptyByChoice by mutableStateOf(false)
        private set
    /** Fuer welches Profil zuletzt geladen wurde. */
    var owner: String? = null
        private set

    /** Fuer welches Profil und welchen Stand des Aktualisierens zuletzt geladen wurde (kein Neuladen bei jeder Rueckkehr). */
    var loadedKey: String? = null
    /** Das zuletzt eingearbeitete Schliessen des Players (`AppModel.playbackStoppedTick`). */
    var seenStop: Int = 0

    private var loaded: Loaded? = null
    private var pending: Request? = null

    val isEmptyPage: Boolean get() = rows.isEmpty() && slides.isEmpty()

    suspend fun load(client: JellyfinClient, prefs: AppPrefs, profile: String?) {
        if (isLoading) { pending = Request(client, prefs, profile); return }
        isLoading = true
        loadError = null
        try {
            var request = Request(client, prefs, profile)
            while (true) {
                performLoad(request)
                request = pending ?: break
                pending = null
            }
        } finally {
            isLoading = false
            pending = null
        }
    }

    private suspend fun performLoad(r: Request) {
        val client = r.client
        try {
            val views = client.getViews()
            // Nur Video-Bibliotheken: Filme, Serien oder gemischt (ohne Art)
            val libs = views.filter { it.collectionType in listOf("movies", "tvshows", "mixed", null) }
            libraries = libs.map { Library(it.id, it.name ?: "Bibliothek", it.collectionType ?: "movies") }
            val jobs = mutableListOf<Pair<String, suspend () -> List<BaseItem>>>(
                HomeRows.CONTINUE to { client.getResume() },
                HomeRows.NEXT_UP to { client.getNextUp() },
                HomeRows.FAVORITES to { client.getFavorites() },
            )
            for (lib in libs) jobs += HomeRows.latest(lib.id) to { client.getLatest(lib.id) }
            val results = mutableMapOf<String, List<BaseItem>>()
            val failures = mutableListOf<String>()
            var anySucceeded = false
            coroutineScope {
                jobs.map { (id, work) ->
                    async {
                        try { Triple(id, work(), null as String?) } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
                            if (e.isUnauthorized) throw e
                            Triple(id, emptyList(), e.message)
                        } catch (e: Exception) {
                            Triple(id, emptyList(), e.message ?: "Fehler")
                        }
                    }
                }.awaitAll().forEach { (id, items, error) ->
                    results[id] = items
                    if (error != null) failures += error else anySucceeded = true
                }
            }
            if (!anySucceeded && failures.isNotEmpty()) loadError = failures.first()
            loaded = Loaded(libs, results, !anySucceeded && failures.isNotEmpty())
            owner = r.profile
            arrange(r.prefs, r.profile)
            hasLoaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            if (e.isUnauthorized) throw e
            loadError = e.message
        }
    }

    /** Bildet Reihen und Folien aus dem zuletzt Geladenen nach den Einstellungen (ohne Anfrage an den Server). */
    fun arrange(prefs: AppPrefs, profile: String?) {
        val l = loaded ?: return
        val fixed = mapOf(HomeRows.CONTINUE to "Weiterschauen", HomeRows.NEXT_UP to "Als Nächstes", HomeRows.FAVORITES to "Favoriten")
        val byRow = l.libraries.associateBy { HomeRows.latest(it.id) }
        fun hasContent(id: String) = l.results[id].orEmpty().isNotEmpty()
        val all = HomeRows.defaultOrder(l.libraries.map { it.id })
        val setup = prefs.homeRows(profile)
        val present = if (l.serverDown) emptyList() else HomeRows.arrangeRows(all, setup.order, setup.hidden)
        rows = present.filter(::hasContent).map { id ->
            val lib = byRow[id]
            Row(
                id = id,
                title = fixed[id] ?: lib?.let { "Neu in ${it.name ?: "Bibliothek"}" } ?: id,
                style = if (id in HomeRows.TOP_ROWS) Style.THUMB else Style.POSTER,
                items = l.results[id].orEmpty(),
                libraryId = lib?.id,
                libraryKind = lib?.let { it.collectionType ?: "movies" },
            )
        }
        slides = makeSlides(l.libraries, l.results, prefs)
        emptyByChoice = isEmptyPage && !l.serverDown && HomeRows.hiddenRowsHaveContent(all, setup, ::hasContent)
    }

    /** Der Player wurde geschlossen: Karten dieses Titels zeigen die neue Stelle sofort; Weiterschauen bekommt ihn vorn. */
    fun applyLocalStop(item: BaseItem, seconds: Double) {
        val updated = item.resuming(seconds)
        rows = rows.map { r ->
            val items = r.items.map { if (it.id == item.id) it.resuming(seconds) else it }
            if (r.id == HomeRows.CONTINUE && items.none { it.id == item.id }) r.copy(items = listOf(updated) + items) else r.copy(items = items)
        }
    }

    /**
     * Ein Eintrag hat seinen Stand geaendert (gesehen, Favorit): er wird einzeln neu gelesen und in Reihen und Banner ersetzt, ohne Neuaufbau
     * der Seite (wie `itemStateChanged` unter Windows 1.2.36). Favoriten: ein neuer Favorit kommt dazu, ein entfernter faellt weg.
     */
    suspend fun refreshItem(client: JellyfinClient, id: String) {
        val fresh = try { client.getItem(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        val l = loaded ?: return
        val results = l.results.mapValues { (_, list) -> list.map { if (it.id == id) fresh else it } }.toMutableMap()
        val favs = results[HomeRows.FAVORITES].orEmpty()
        val favorite = fresh.userData?.isFavorite == true && (fresh.isMovie || fresh.isSeries)
        results[HomeRows.FAVORITES] = when {
            favorite && favs.none { it.id == id } -> (favs + fresh).sortedBy { it.name.orEmpty().lowercase() }
            !favorite -> favs.filter { it.id != id }
            else -> favs
        }
        loaded = l.copy(results = results)
        rows = rows.map { r -> r.copy(items = if (r.id == HomeRows.FAVORITES) results[HomeRows.FAVORITES].orEmpty() else r.items.map { if (it.id == id) fresh else it }) }
        slides = slides.map { if (it.item.id == id) it.copy(item = fresh) else it }
    }

    /** Nach dem Profilwechsel nichts vom alten Profil zeigen. */
    fun clear() {
        rows = emptyList(); slides = emptyList(); libraries = emptyList(); loaded = null; hasLoaded = false; loadError = null; owner = null
    }

    companion object {
        /** Banner: nur Neues aus der Mediathek mit Hintergrundbild, Filme und Serien abwechselnd. */
        fun makeSlides(libraries: List<BaseItem>, results: Map<String, List<BaseItem>>, prefs: AppPrefs): List<Slide> {
            if (!prefs.homeHero) return emptyList()
            val movies = libraries.filter { it.collectionType != "tvshows" }.flatMap { results[HomeRows.latest(it.id)].orEmpty() }.filter { !it.backdropImageTags.isNullOrEmpty() }
            val shows = libraries.filter { it.collectionType == "tvshows" }.flatMap { results[HomeRows.latest(it.id)].orEmpty() }.filter { !it.backdropImageTags.isNullOrEmpty() }
            val own = maxOf(1, prefs.heroSlides)
            val out = mutableListOf<Slide>()
            var i = 0
            while (out.size < own && i < maxOf(movies.size, shows.size)) {
                if (i < movies.size && out.size < own) out += Slide(movies[i], "Neu in Filme")
                if (i < shows.size && out.size < own) out += Slide(shows[i], "Neu in Serien")
                i++
            }
            return out
        }

        /** Hoehe des Banners (Apple `bannerHeight`): `screen` ohne Statusleiste und Reiterleiste. */
        fun bannerHeight(screen: Float, tablet: Boolean): Float {
            val reference = if (tablet) 104f else 92f
            if (tablet) {
                val room = maxOf(600f, screen - reference - 120f)
                return minOf(maxOf(screen * 0.62f, 600f), 860f, room) + reference
            }
            val floor = minOf(600f, screen - reference - 120f)
            val room = maxOf(floor, screen - reference - 75f)
            return minOf(maxOf(screen * 0.82f, floor), 800f, room) + reference
        }
    }
}

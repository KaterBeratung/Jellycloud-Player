package dev.jellycloud.player.ui.home

import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.core.UiLanguage
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.jellycloud.player.core.AppPrefs
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.HomeRows
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.QuickActions
import dev.jellycloud.player.core.Rankings
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrRequest
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.core.SeerrState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

// Was die Startseite zeigt (Vorlage: HomeStore.swift der Apple-App): Reihen des Servers parallel geladen, geordnet nach den Wuenschen des Profils
// (`HomeRows`), Banner mit Neuem aus der Mediathek. Ein Laden waehrend eines Ladens wird gemerkt und laeuft gleich danach (der juengste Wunsch
// zaehlt). Einzelne gescheiterte Reihen bleiben aus; kommt keine einzige, ist das ein Fehler der Seite. Nur 401 wirft (Sitzung abgelaufen).

/** rankings: Zwischenspeicher der Top 10, in der App der eine des Modells (`AppModel.rankings`, mit Ablage). */
class HomeStore(private val rankings: Rankings.Store = Rankings.Store()) {
    enum class Style { POSTER, THUMB, SEERR, TOP_TEN, REQUESTS }

    data class Row(
        val id: String,
        val title: String,
        val style: Style,
        val items: List<BaseItem> = emptyList(),
        val libraryId: String? = null,
        /** Name der Bibliothek (Titel der Seite, die der Titel der Reihe oeffnet). */
        val libraryName: String? = null,
        val libraryKind: String? = null,
        /** Seerr-Titel (Trend, Entdecken). */
        val seerr: List<SeerrResult> = emptyList(),
        /** Eigene Anfragen mit ihrem Titel. */
        val requests: List<Pair<SeerrRequest, SeerrResult?>> = emptyList(),
        /** Zeile unter dem Titel (Top 10: Quelle und Zeitraum). */
        val caption: String? = null,
        /**
         * Stand des Inhalts (Apple Build 115.5, `HomeStore.revised`): zaehlt weiter, sobald die Reihe andere Eintraege zeigt oder dieselben in anderer
         * Reihenfolge. Die Karten gehoeren zu diesem Stand (`HomeRowView`): ein anderer Stand ist ein neuer Inhalt, dessen Karten gemeinsam auftreten
         * und der vorn beginnt; derselbe Stand (neue Stelle, "gesehen", neues Bild) laesst die Karten stehen, wo sie sind.
         */
        val content: Int = 0,
    ) {
        /** Kennungen der Eintraege in ihrer Reihenfolge (Titel, Seerr-Titel, Anfragen; eine Reihe hat nur eine dieser Arten). */
        val entryIds: List<String> get() = items.map { it.id } + seerr.map { it.key } + requests.map { "anfrage-" + it.first.id }
    }

    data class Slide(val item: BaseItem, val label: String) {
        val id: String get() = "item-" + item.id
    }

    data class Library(val id: String, val name: String, val kind: String)

    /** Ein Eintrag der Liste der Startseite im Bild (`heldRow`): Kennung, Ober- und Unterkante ab dem oberen Rand der Liste. */
    data class Placed(val key: Any?, val top: Int, val bottom: Int)

    private data class Loaded(
        val libraries: List<BaseItem>,
        val results: Map<String, List<BaseItem>>,
        /** Die Serien hinter neuen Staffeln und Folgen (Id der Serie), fuer das Banner (`HomeRows.bannerItems`). */
        val series: Map<String, BaseItem>,
        val serverDown: Boolean,
        /** Beide Reihen fuer den Kurzbefehl "Weiterschauen" kamen (`onResume`). */
        val resumeRowsLoaded: Boolean = false,
    )

    /** seerr: Adresse, unter der das Seerr dieses Profils gefuehrt wird, solange es verbunden ist, noch prueft oder gerade nicht antwortet (sonst null). */
    private data class Request(val client: JellyfinClient, val prefs: AppPrefs, val profile: String?, val seerr: String?)

    var rows by mutableStateOf(emptyList<Row>())
        private set
    /**
     * Fernseher: die Reihe, in der der Fokus liegt (`TvHome` meldet sie; null, sobald er im Kopfbereich oder in der oberen Leiste ist). Sie behaelt beim
     * Neuladen ihren Stand (`revised`), sonst ersetzte ein neuer Stand die Karte mit dem Fokus und er ginge verloren. Keine Ansicht haengt daran.
     */
    var focusedRow: String? = null
    var slides by mutableStateOf(emptyList<Slide>())
        private set
    /** Je Serie (Id der Serie) die Folge fuer "Abspielen" einer Serien-Folie im Banner, aus den Reihen der Startseite (`seriesTargets`). */
    var seriesTargets by mutableStateOf(emptyMap<String, BaseItem>())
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

    /**
     * Meldet nach jedem Laden den Titel fuer den Kurzbefehl "Weiterschauen" am App-Symbol (`QuickActions.resumeCandidate`, Apple 115.1) mit dem Profil,
     * fuer das geladen wurde (`AppModel.rememberResume`). Nur, wenn "Weiterschauen" und "Als Nächstes" beide geladen sind: scheitert eine der beiden
     * Abfragen, bleibt der bisherige Eintrag stehen.
     */
    var onResume: ((BaseItem?, String?) -> Unit)? = null

    val isEmptyPage: Boolean get() = rows.isEmpty() && slides.isEmpty()

    /**
     * seerr: Adresse, unter der das Seerr dieses Profils gefuehrt wird (`SeerrHub.rememberedAddress`: auch waehrend es noch prueft oder gerade nicht
     * antwortet; null ohne Seerr oder ohne gueltige Sitzung). Mit ihr stehen die zuletzt geladenen Top 10 schon beim ersten Aufbau da (aus der Ablage,
     * ohne Anfrage; Apple 145.22). Bis 1.2.100 fehlten die Reihen nach jedem Start, bis Seerr geantwortet hatte, und schoben sich dann vor "Neu in …".
     */
    suspend fun load(client: JellyfinClient, prefs: AppPrefs, profile: String?, seerr: String? = null) {
        if (isLoading) { pending = Request(client, prefs, profile, seerr); return }
        isLoading = true
        loadError = null
        try {
            var request = Request(client, prefs, profile, seerr)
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
            libraries = libs.map { Library(it.id, it.name ?: UiLanguage.text("Bibliothek", "Library"), it.collectionType ?: "movies") }
            val jobs = mutableListOf<Pair<String, suspend () -> List<BaseItem>>>(
                HomeRows.CONTINUE to { client.getResume() },
                HomeRows.NEXT_UP to { client.getNextUp() },
                HomeRows.FAVORITES to { client.getFavorites() },
            )
            val series = ConcurrentHashMap<String, BaseItem>()
            for (lib in libs) jobs += HomeRows.latest(lib.id) to { client.getLatest(lib.id).also { new -> seriesBehind(client, new).associateByTo(series) { it.id } } }
            val results = mutableMapOf<String, List<BaseItem>>()
            val failures = mutableListOf<Exception>()
            val failed = HashSet<String>()
            var anySucceeded = false
            coroutineScope {
                // Die gemerkten Top 10 neben den Reihen des Servers her (eine Datei, keine Anfrage): nur, solange die Seite noch keine Rangfolge kennt
                val kept = async { if (ranking == null && r.seerr != null) quiet { rankings.remembered(Rankings.keyFor(client, r.seerr, r.prefs.rankingWindow)) } else null }
                jobs.map { (id, work) ->
                    async {
                        try { Triple(id, work(), null as Exception?) } catch (e: CancellationException) { throw e } catch (e: JellyfinError) {
                            if (e.isUnauthorized) throw e
                            Triple(id, emptyList(), e)
                        } catch (e: Exception) {
                            Triple(id, emptyList(), e)
                        }
                    }
                }.awaitAll().forEach { (id, items, error) ->
                    results[id] = items
                    if (error != null) { failures += error; failed += id } else anySucceeded = true
                }
                kept.await()?.let { if (ranking == null) ranking = it }
            }
            val resumeRows = HomeRows.CONTINUE !in failed && HomeRows.NEXT_UP !in failed
            if (resumeRows) onResume?.invoke(QuickActions.resumeCandidate(results[HomeRows.CONTINUE].orEmpty(), results[HomeRows.NEXT_UP].orEmpty()), r.profile)
            // Keine Reihe kam an: der Grund der ersten (fehlt die Verbindung, der gemeinsame Satz, Apple 121.5)
            if (!anySucceeded && failures.isNotEmpty()) loadError = ConnectionTrouble.pageError(failures.first(), "Start")
            loaded = Loaded(libs, results, series, !anySucceeded && failures.isNotEmpty(), resumeRows)
            owner = r.profile
            arrange(r.prefs, r.profile)
            hasLoaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: JellyfinError) {
            if (e.isUnauthorized) throw e
            loadError = ConnectionTrouble.pageError(e, "Start")
        }
    }

    /**
     * Die Serien hinter neuen Staffeln und Folgen: eine Anfrage, und nur, wenn welche dabei sind. Kommt sie nicht, fehlen diese Serien nur im Banner. Wirft
     * nur bei 401.
     */
    private suspend fun seriesBehind(client: JellyfinClient, new: List<BaseItem>): List<BaseItem> = try {
        client.itemsInOrder(HomeRows.bannerSeriesIds(new))
    } catch (e: CancellationException) { throw e } catch (e: JellyfinError) { if (e.isUnauthorized) throw e; emptyList() } catch (_: Exception) { emptyList() }

    // ---------- Seerr-Reihen (Filme im Trend, Top 10, Meine Anfragen, Entdecken): laden neben der Startseite her ----------

    /** Titel der Trend- und Entdecken-Reihen je Kennung. */
    private var seerrRows: Map<String, List<SeerrResult>> = emptyMap()
    private var myRequests: List<Pair<SeerrRequest, SeerrResult?>> = emptyList()
    private var ranking: Rankings.Result? = null
    var rankingLoading by mutableStateOf(false)
        private set
    var seerrKey: String? = null

    /**
     * Laedt die Seerr-Reihen; ohne Seerr fallen sie weg (kein Hinweis, keine Ersatzinhalte). Jede Reihe fuer sich: scheitert eine, bleiben die anderen.
     * Danach ordnen sich nur die Reihen neu (keine Anfrage an den Server fuer die uebrigen). keepRanking (nur ohne `seerr`): Seerr prueft noch oder
     * antwortet gerade nicht; die Top 10 von vorhin bleiben dann stehen (wie unter Windows), statt nach dem Start gleich wieder zu verschwinden.
     */
    suspend fun loadSeerr(seerr: SeerrClient?, client: JellyfinClient, userId: Int?, prefs: AppPrefs, profile: String?, force: Boolean = false, keepRanking: Boolean = false) {
        if (seerr == null) {
            seerrRows = emptyMap(); myRequests = emptyList()
            if (!keepRanking) {
                ranking = null
                runCatching { rankings.get(null, full = { error("") }, items = { emptyList() }) }
            }
            arrange(prefs, profile)
            return
        }
        rankingLoading = ranking == null
        try {
            coroutineScope {
                val trending = async { quiet { seerr.trending(20) } }
                val discover = HomeRows.DISCOVER.map { (id, d) -> id to async { quiet { seerr.discover(d.path).first.take(HomeRows.DISCOVER_LIMIT) } } }
                val requests = async {
                    if (userId == null) null else quiet {
                        val page = seerr.requestPage(userId, 0, HomeRows.MY_REQUESTS_LIMIT)
                        page.requests.filter { SeerrState.isOpen(it.facts) }.map { r -> r to runCatching { seerr.media(r.mediaType, r.tmdbId) }.getOrNull() }
                    }
                }
                val top = async {
                    try {
                        rankings.get(Rankings.keyFor(client, seerr.origin, prefs.rankingWindow), force, full = {
                            Rankings.load(
                                index = { kind -> client.tmdbIndex(kind.itemType) },
                                rankingPage = { kind, w, page -> Rankings.parsePage(seerr.trendingPage(kind.mediaType, w, page), kind, page) },
                                items = { client.itemsInOrder(it) }, window = prefs.rankingWindow,
                            )
                        }, items = { client.itemsInOrder(it) })
                    } catch (e: CancellationException) { throw e } catch (e: JellyfinError) { if (e.isUnauthorized) throw e; null } catch (_: Exception) { null }
                }
                seerrRows = buildMap {
                    trending.await()?.let { put(HomeRows.TRENDING, it.filter { r -> r.isMovie }) }
                    discover.forEach { (id, d) -> d.await()?.let { put(id, it) } }
                    // "Entdecken" aus denselben beiden Listen (Apple 116.14); fehlt eine, steht die Reihe mit der anderen, fehlen beide, gibt es keine
                    val movies = get("seerrPopularMovies")
                    val series = get("seerrPopularSeries")
                    if (movies != null || series != null) put(HomeRows.DISCOVER_MIXED, HomeRows.interleaved(movies.orEmpty(), series.orEmpty()))
                }
                requests.await()?.let { myRequests = it }
                ranking = top.await() ?: ranking
            }
        } finally {
            rankingLoading = false
        }
        arrange(prefs, profile)
    }

    private suspend fun <T> quiet(work: suspend () -> T): T? = try { work() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /** Bildet Reihen und Folien aus dem zuletzt Geladenen nach den Einstellungen (ohne Anfrage an den Server). */
    fun arrange(prefs: AppPrefs, profile: String?) {
        val l = loaded ?: return
        val byRow = l.libraries.associateBy { HomeRows.latest(it.id) }
        val top = ranking
        fun topItems(id: String) = when (id) { HomeRows.TOP_MOVIES -> top?.movies.orEmpty(); HomeRows.TOP_SERIES -> top?.series.orEmpty(); else -> emptyList() }
        fun hasContent(id: String) = l.results[id].orEmpty().isNotEmpty() || seerrRows[id].orEmpty().isNotEmpty() ||
            (id == HomeRows.MY_REQUESTS && myRequests.isNotEmpty()) || topItems(id).isNotEmpty()
        val all = HomeRows.defaultOrder(l.libraries.map { it.id })
        val setup = prefs.homeRows(profile)
        val present = if (l.serverDown) emptyList() else HomeRows.arrangeRows(all, setup.order, setup.hidden)
        rows = revised(present.filter(::hasContent).map { id ->
            val lib = byRow[id]
            Row(
                id = id,
                title = HomeRows.title(id, lib?.name),
                style = when {
                    id in HomeRows.TOP_ROWS -> Style.THUMB
                    id in HomeRows.RANKING_ROWS -> Style.TOP_TEN
                    id == HomeRows.MY_REQUESTS -> Style.REQUESTS
                    id in seerrRows -> Style.SEERR
                    else -> Style.POSTER
                },
                items = if (id in HomeRows.RANKING_ROWS) topItems(id) else l.results[id].orEmpty(),
                libraryId = lib?.id,
                libraryName = lib?.let { it.name ?: UiLanguage.text("Bibliothek", "Library") },
                libraryKind = lib?.let { it.collectionType ?: "movies" },
                seerr = seerrRows[id].orEmpty(),
                requests = if (id == HomeRows.MY_REQUESTS) myRequests else emptyList(),
                caption = if (id in HomeRows.RANKING_ROWS) Rankings.caption(top?.window) else null,
            )
        }, rows, focusedRow)
        slides = makeSlides(l.libraries, l.results, l.series, prefs)
        seriesTargets = seriesTargets(l.results)
        emptyByChoice = isEmptyPage && !l.serverDown && HomeRows.hiddenRowsHaveContent(all, setup, ::hasContent)
    }

    /** Der Player wurde geschlossen: Karten dieses Titels zeigen die neue Stelle sofort; Weiterschauen bekommt ihn vorn. */
    fun applyLocalStop(item: BaseItem, seconds: Double) {
        val updated = item.resuming(seconds)
        // Neu vorn in "Weiterschauen" ist ein anderer Inhalt der Reihe (`revised`); nur eine neue Stelle laesst die Karten stehen
        rows = revised(rows.map { r ->
            val items = r.items.map { if (it.id == item.id) it.resuming(seconds) else it }
            if (r.id == HomeRows.CONTINUE && items.none { it.id == item.id }) r.copy(items = listOf(updated) + items) else r.copy(items = items)
        }, rows, focusedRow)
    }

    /**
     * Ein Eintrag hat seinen Stand geaendert (gesehen, Favorit): er wird einzeln neu gelesen und in Reihen und Banner ersetzt, ohne Neuaufbau
     * der Seite (wie `itemStateChanged` unter Windows 1.2.36). Favoriten: ein neuer Favorit kommt dazu, ein entfernter faellt weg. "Weiterschauen":
     * ohne gemerkte Stelle (gesehen, "Aus „Weiterschauen“ entfernen") faellt er heraus wie in der Antwort des Servers; bis 1.2.64 blieb die Karte
     * ohne Balken stehen, und "Entfernen" tat sichtbar nichts.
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
        val leftContinue = fresh.resumeSeconds == null && results[HomeRows.CONTINUE].orEmpty().any { it.id == id }
        if (leftContinue) results[HomeRows.CONTINUE] = results[HomeRows.CONTINUE].orEmpty().filter { it.id != id }
        loaded = l.copy(results = results, series = if (id in l.series) l.series + (id to fresh) else l.series)
        // Der Kurzbefehl "Weiterschauen" zeigt nicht mehr auf einen Titel, der aus der Reihe gefallen ist
        if (leftContinue && l.resumeRowsLoaded) {
            onResume?.invoke(QuickActions.resumeCandidate(results[HomeRows.CONTINUE].orEmpty(), results[HomeRows.NEXT_UP].orEmpty()), owner)
        }
        rows = revised(rows.map { r ->
            r.copy(items = when (r.id) {
                HomeRows.FAVORITES -> results[HomeRows.FAVORITES].orEmpty()
                HomeRows.CONTINUE -> r.items.filter { it.id != id || fresh.resumeSeconds != null }.map { if (it.id == id) fresh else it }
                else -> r.items.map { if (it.id == id) fresh else it }
            })
        }, rows, focusedRow)
        slides = slides.map { if (it.item.id == id) it.copy(item = fresh) else it }
        seriesTargets = seriesTargets(results)
    }

    /** Nach dem Profilwechsel nichts vom alten Profil zeigen. */
    fun clear() {
        rows = emptyList(); slides = emptyList(); seriesTargets = emptyMap(); libraries = emptyList(); loaded = null; hasLoaded = false; loadError = null; owner = null
        seerrRows = emptyMap(); myRequests = emptyList(); ranking = null; seerrKey = null
    }

    companion object {
        /**
         * Fuehrt den Stand des Inhalts jeder Reihe fort (Apple Build 115.5): gleiche Eintraege in gleicher Reihenfolge behalten den Stand der vorigen Reihe
         * mit derselben Kennung, alles andere bekommt den naechsten. Bis dahin trugen die Karten allein die Kennung ihres Titels: kam beim Neuladen eine
         * geaenderte Reihe, sprangen die schon geladenen Karten ohne Uebergang an ihren neuen Platz, und nur die neuen traten dazwischen auf. `held`:
         * Fernseher, die Reihe mit dem Fokus; sie behaelt ihren Stand auch bei anderen Eintraegen (der Fokus bleibt auf seiner Karte).
         */
        fun revised(new: List<Row>, previous: List<Row>, held: String? = null): List<Row> = new.map { row ->
            val before = previous.firstOrNull { it.id == row.id } ?: return@map row
            row.copy(content = if (before.entryIds == row.entryIds || row.id == held) before.content else before.content + 1)
        }

        /** Banner: nur Neues aus der Mediathek mit Hintergrundbild, Filme und Serien abwechselnd; fuer neue Staffeln und Folgen ihre Serie aus `series`. */
        fun makeSlides(libraries: List<BaseItem>, results: Map<String, List<BaseItem>>, series: Map<String, BaseItem>, prefs: AppPrefs): List<Slide> {
            if (!prefs.homeHero) return emptyList()
            fun new(from: List<BaseItem>) = HomeRows.bannerItems(from.flatMap { results[HomeRows.latest(it.id)].orEmpty() }, series).filter { !it.backdropImageTags.isNullOrEmpty() }
            val (tv, other) = libraries.partition { it.collectionType == "tvshows" }
            val shows = new(tv)
            val movies = new(other)
            val own = maxOf(1, prefs.heroSlides)
            val out = mutableListOf<Slide>()
            var i = 0
            while (out.size < own && i < maxOf(movies.size, shows.size)) {
                if (i < movies.size && out.size < own) out += Slide(movies[i], UiLanguage.text("Neu in Filme", "New in Movies"))
                if (i < shows.size && out.size < own) out += Slide(shows[i], UiLanguage.text("Neu in Serien", "New in TV shows"))
                i++
            }
            return out
        }

        /**
         * Je Serie die Folge fuer "Abspielen" im Banner (Apple `HomeStore.seriesTargets`, Build 100), aus dem, was die Startseite ohnehin laedt: zuerst
         * "Als Naechstes" (angefangene Folgen gehoeren bei Jellyfin dazu), sonst die angefangene aus "Weiterschauen". Fehlt eine Serie in beiden, steht
         * dort "Abspielen", und erst der Tipp sucht ihre Folge. Bis 1.2.45 fragte jede Serien-Folie ihre Folge selbst beim Server, sobald sie ins Bild kam,
         * und der Knopf wechselte nach der Antwort von "Abspielen" auf "Fortsetzen", waehrend die Folie zu sehen war.
         */
        fun seriesTargets(results: Map<String, List<BaseItem>>): Map<String, BaseItem> {
            val targets = LinkedHashMap<String, BaseItem>()
            for (episode in results[HomeRows.NEXT_UP].orEmpty() + results[HomeRows.CONTINUE].orEmpty()) {
                val series = episode.seriesId ?: continue
                if (episode.isEpisode && series !in targets) targets[series] = episode
            }
            return targets
        }

        /**
         * Hoehe des Banners (Apple `bannerHeight`, Build 112: "der banner koennte noch etwas weiter nach unten also mehr flaeche"): `screen` ohne
         * Statusleiste und Reiterleiste. Handy 96 % (hoechstens 940 dp), darunter bleiben 30 dp fuer die Ueberschrift der ersten Reihe; Tablet 80 %
         * (hoechstens 1040 dp), darunter 80 dp. Bis 1.2.45 Handy 82 % (800, 75), Tablet 62 % (860, 120).
         *
         * Tablet im niedrigen Fenster (Querformat, geteilter Bildschirm; Apple 147.8/147.24): der kleinste Wert aus 80 % + 104, Hoehe - 80 und 1144.
         * Bis 1.2.101 war das Banner dort mindestens 704 dp hoch: auf einem Tablet im Querformat (800 dp) hoeher als der Platz ueber der
         * Reiterleiste, die erste Reihe war nicht zu sehen.
         */
        fun bannerHeight(screen: Float, tablet: Boolean): Float {
            val reference = if (tablet) 104f else 92f
            if (tablet) return minOf(screen * 0.80f + reference, 1040f + reference, screen - 80f).coerceAtLeast(reference)
            val floor = minOf(600f, screen - reference - 120f)
            val room = maxOf(floor, screen - reference - 30f)
            return minOf(maxOf(screen * 0.96f, floor), 940f, room) + reference
        }

        /**
         * Ab welchem Rollweg die Flaeche der Seite hinter der Kopfzeile liegt (Apple 145.13, `HomeScrollState`): das Banner bleibt hinter der
         * Kopfzeile sichtbar, die Flaeche kommt erst, wenn sein Block mit Logo, Angaben und Knoepfen (`content` hoch, unten im Banner) die Kopfzeile
         * (`head` hoch) erreicht; ohne Banner (`banner` null), sobald die Reihen unter sie laufen (`rest`). Bis 1.2.101 deckte die Flaeche das
         * Banner schon nach 8 dp Rollweg, obwohl es noch fast das ganze Bild fuellte.
         */
        fun barSurfaceAt(banner: Float?, content: Float, head: Float, rest: Float): Float =
            if (banner == null) rest else maxOf(rest, banner - content - head)

        /**
         * Die oberste Reihe unter der Kopfzeile bleibt stehen, wenn sich darueber etwas aendert (Apple 140.8). Die Liste selbst haelt ihren ersten
         * Eintrag im Bild fest, und das ist oft eine Reihe, die schon hinter der Kopfzeile (`head` hoch) liegt: kommt oder geht dann eine Reihe
         * zwischen ihr und der ersten sichtbaren, oder aendert die verdeckte ihren Inhalt, rutscht alles Sichtbare. Ergebnis: die Reihe, die an
         * ihrer Stelle bleiben soll, mit ihrer Oberkante; null, wenn die Liste es schon selbst richtig haelt (dann bleibt auch ein laufendes Rollen
         * ungestoert). `shown`: was vor der Aenderung im Bild lag, von oben; `before`, `after`: Kennung und Stand (`Row.content`) der Reihen.
         */
        fun heldRow(shown: List<Placed>, head: Int, before: List<Pair<String, Int>>, after: List<Pair<String, Int>>): Placed? {
            val listAnchor = shown.firstOrNull() ?: return null
            // Sichtbar ist, was unter der Kopfzeile hervorschaut. Ist das Oberste davon keine Reihe (das Banner) oder geht es selbst, haelt die
            // Liste ihren Eintrag: was darunter steht, rueckt dann nach
            val held = shown.firstOrNull { it.bottom > head } ?: return null
            if (held.key == listAnchor.key || before.none { it.first == held.key } || after.none { it.first == held.key }) return null
            // Der Abschnitt vom Anker der Liste bis vor die gehaltene Reihe; ist der Anker keine Reihe (das Banner) oder gibt es ihn nicht mehr,
            // beginnt er mit der ersten Reihe. Derselbe Abschnitt mit demselben Stand: nichts verschiebt sich
            fun stretch(rows: List<Pair<String, Int>>): List<Pair<String, Int>> {
                val from = rows.indexOfFirst { it.first == listAnchor.key }.coerceAtLeast(0)
                return rows.subList(from, rows.indexOfFirst { it.first == held.key }.coerceAtLeast(from))
            }
            return if (stretch(before) == stretch(after)) null else held
        }
    }
}

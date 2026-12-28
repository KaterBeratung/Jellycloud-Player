package dev.jellycloud.player.ui.library

import dev.jellycloud.player.core.ConnectionTrouble
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.R
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.ResultSwapRule
import dev.jellycloud.player.core.SeerrBrowse
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrGenre
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.design.AppMenuDivider
import dev.jellycloud.player.design.AppMenuHeading
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.AppMenuNote
import dev.jellycloud.player.design.CardFocusList
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.LocalRetryCapsule
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.gridFooter
import dev.jellycloud.player.design.SubmenuState
import dev.jellycloud.player.design.TvPageHeaderGap
import dev.jellycloud.player.design.cardFocusList
import dev.jellycloud.player.design.cardFocusSlot
import dev.jellycloud.player.design.fadesUnderHeader
import dev.jellycloud.player.design.gridRise
import dev.jellycloud.player.design.rememberGridRise
import dev.jellycloud.player.design.resultSwap
import dev.jellycloud.player.ui.seerr.SeerrExpired
import dev.jellycloud.player.ui.seerr.SeerrOpening
import dev.jellycloud.player.ui.seerr.SeerrPosterCard
import dev.jellycloud.player.ui.seerr.retryResult
import dev.jellycloud.player.ui.seerr.seerrOwner
import dev.jellycloud.player.ui.shell.CollectInStack
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.OnReselect
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.TvGridPage
import dev.jellycloud.player.ui.shell.TvTopOnBar
import dev.jellycloud.player.ui.shell.loadInStack
import dev.jellycloud.player.ui.shell.retained
import dev.jellycloud.player.ui.shell.standingCapsuleSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// "Entdecken" unter Filme und Serien (Apple 116.13: SeerrBrowseView(embedded:) in LibraryView, SeerrDiscover.swift; Windows: views/discover.js): die
// Listen von Seerr fuer die Art des Reiters an Stelle der Bibliothek, gewaehlt in "Bibliothek wechseln". "Beliebt", "Im Trend" oder "Demnaechst", ein
// Genre (nur "Beliebt") und "Nur Fehlende" (gemerkt) im Menue "Liste und Filter"; seitenweise, Antippen oeffnet den Titel (in der Mediathek, wenn er
// da ist, sonst bei Seerr). Ohne Seerr der Weg in die Einstellungen, abgelaufen "Erneut anmelden".

class DiscoverStore(private val movies: Boolean) {
    /** Was Seerr liefern soll; "Nur Fehlende" gehoert nicht dazu (es blendet nur aus, ohne neu zu laden). */
    data class Query(val source: SeerrBrowse.Source = SeerrBrowse.Source.POPULAR, val genre: SeerrGenre? = null)

    var query by mutableStateOf(Query())
        private set
    var titles by mutableStateOf(emptyList<SeerrResult>())
        private set
    /** Die Abfrage, deren Titel dastehen (null vor dem ersten Ergebnis); eine andere als `query`: ein Wechsel laeuft (`ResultSwapRule`). */
    var shownQuery by mutableStateOf<Query?>(null)
        private set
    var hasMore by mutableStateOf(false)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Genres der Art (null: noch nicht geladen). */
    var genres by mutableStateOf<List<SeerrGenre>?>(null)
        private set
    var genresFailed by mutableStateOf(false)
        private set
    /** Zaehlt die abgeschlossenen Ladevorgaenge: das Nachladen bemerkt so auch eine Seite, von der nichts zu sehen ist ("Nur Fehlende"). */
    var loads by mutableIntStateOf(0)
        private set
    /** Fuer welches Konto bei Seerr die Titel geladen sind (`SeerrOwner.account`). */
    var owner: Int? = null
        private set
    private var page = 0
    private var generation = 0
    /** Die Verbindung, ueber die gerade eine erste Seite laedt. */
    private var reloading: SeerrClient? = null
    private var loadingGenres = false

    val hasLoaded: Boolean get() = shownQuery != null
    val swapping: Boolean get() = ResultSwapRule.hidesOld(shownQuery, query)
    val canLoadMore: Boolean get() = hasLoaded && error == null && !swapping && hasMore
    /** Das Ergebnis der gewaehlten Abfrage steht da, auch wenn eine weitere Seite scheiterte. */
    val stands: Boolean get() = shownQuery == query && (error == null || titles.isNotEmpty())
    private val mediaType: String get() = if (movies) "movie" else "tv"

    /** Eine andere Liste oder ein anderes Genre: gilt sofort, eine laufende aeltere Antwort wird verworfen; die bisherigen Titel bleiben bis zur neuen. */
    fun change(next: Query) {
        if (next == query) return
        query = next
        generation++
        error = null
        // Zurueckgenommen, bevor etwas anderes kam: das Ergebnis steht noch da und blaettert weiter
        if (stands) { reloading = null; isLoading = false; loads++ }
    }

    /**
     * Ein anderes Profil, ein anderes Seerr oder ein anderes Konto dort sieht nichts vom vorigen. null (Seerr getrennt oder Anmeldung abgelaufen): nichts zu
     * zeigen, nichts zu vergessen. Dass Seerr den Benutzer nach dem Start erst bestaetigt, aendert nichts: es ist dasselbe Konto (die Seite luede doppelt).
     */
    fun forOwner(id: Int?) {
        if (id == null || id == owner) return
        owner = id
        generation++
        titles = emptyList(); shownQuery = null; hasMore = false; isLoading = false; reloading = null; error = null; page = 0
        genres = null; genresFailed = false
    }

    /** Ueber `seerr` von vorn laden? Ja, wenn die erste Seite noch ueber eine fruehere Verbindung laedt oder nichts Brauchbares dasteht. */
    fun startsOver(seerr: SeerrClient): Boolean = if (isLoading) reloading.let { it != null && it !== seerr } else !stands

    /**
     * Erste Seite der gewaehlten Abfrage. `refused`: was Seerr ablehnte (`SeerrHub.refused`). Ergebnis: warum es nicht ging, sonst null.
     * Stehen schon Titel dieser Abfrage da, bleiben sie, und die Seite zeigt keinen Fehler (wie die Mediathek).
     */
    suspend fun reload(seerr: SeerrClient, refused: (SeerrClient, Exception) -> Unit): String? {
        val mine = ++generation
        val q = query
        reloading = seerr
        isLoading = true
        error = null
        try {
            val (list, more) = seerr.discover(q.source.path(movies), 1, q.genre?.id, mediaType)
            if (mine != generation) return null
            val merged = SeerrBrowse.merged(emptyList(), list)
            titles = merged.titles
            page = 1
            hasMore = more && merged.fresh > 0
            shownQuery = q
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine != generation) return null
            val reason = failed(e, seerr, refused)
            if (titles.isEmpty() || shownQuery != q) error = reason
            return reason
        } finally {
            if (mine == generation) { reloading = null; isLoading = false; loads++ }
        }
    }

    /** Die naechste Seite; eine zur Zeit, nicht waehrend eines Wechsels. Eine Seite ohne neue Titel beendet die Liste (`SeerrBrowse.merged`). */
    suspend fun loadMore(seerr: SeerrClient, refused: (SeerrClient, Exception) -> Unit) {
        if (isLoading || !canLoadMore) return
        val mine = generation
        val q = query
        isLoading = true
        try {
            val (list, more) = seerr.discover(q.source.path(movies), page + 1, q.genre?.id, mediaType)
            if (mine != generation) return
            val merged = SeerrBrowse.merged(titles, list)
            titles = merged.titles
            page++
            hasMore = more && merged.fresh > 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine == generation) error = failed(e, seerr, refused)
        } finally {
            if (mine == generation) { isLoading = false; loads++ }
        }
    }

    /** Nach einem Fehler: die erste Seite neu, wenn noch nichts (oder ein anderes Ergebnis) dasteht, sonst die naechste. */
    suspend fun retry(seerr: SeerrClient, refused: (SeerrClient, Exception) -> Unit) {
        if (titles.isEmpty() || swapping) { reload(seerr, refused); return }
        error = null
        loadMore(seerr, refused)
    }

    /** Ein Titel wurde angefragt oder seine Anfrage geaendert: nur sein Stand kommt neu (die Liste neu zu laden, liesse sie auf ihre erste Seite fallen). */
    suspend fun refreshTitle(seerr: SeerrClient, type: String, id: Int) {
        if (type != mediaType || titles.none { it.id == id }) return
        val asked = owner
        val fresh = try { seerr.media(type, id) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return
        if (owner == asked) titles = titles.map { if (it.id == id) it.copy(status = fresh.status) else it }
    }

    suspend fun loadGenres(seerr: SeerrClient) {
        if (genres != null || loadingGenres) return
        loadingGenres = true
        genresFailed = false
        val asked = owner
        try {
            val found = seerr.genres(mediaType)
            if (owner == asked) genres = found
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (owner == asked) genresFailed = true
        } finally {
            loadingGenres = false
        }
    }

    private fun failed(e: Exception, seerr: SeerrClient, refused: (SeerrClient, Exception) -> Unit): String {
        refused(seerr, e)
        return ConnectionTrouble.pageError(e, "Entdecken")
    }
}

/** Untermenue "Genre" in "Liste und Filter". */
private enum class DiscoverSub { GENRE }

/** Wie viele Titel mindestens dastehen sollen, bevor das Nachladen auf das Ende des Rasters wartet ("Nur Fehlende" blendet viele aus). */
private const val DISCOVER_FILL = 24

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiscoverPage(movies: Boolean, switcher: @Composable () -> Unit) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    val theme = LocalTheme.current
    val account by model.account.collectAsState()
    val connection by model.seerr.connection.collectAsState()
    val seerr by model.seerr.client.collectAsState()
    val prefsState = model.prefs.collectAsState()
    val onlyMissing = prefsState.value.discoverOnlyMissing
    val store = retained("discover") { DiscoverStore(movies) }
    val grid = retained("discoverGrid") { LazyGridState() }
    // Fernseher: das Raster merkt sich die Karte mit dem Fokus (wie die Mediathek)
    val cards = if (layout.isTV) retained("discoverCards") { CardFocusList() } else null
    TvTopOnBar(grid)
    val still = dev.jellycloud.player.design.LocalMotionReduced.current
    OnReselect { if (still) grid.scrollToItem(0) else grid.animateScrollToItem(0) }
    val scope = rememberCoroutineScope()
    val opening = remember { SeerrOpening(scope) }
    var pulling by remember { mutableStateOf(false) }
    val refused = model.seerr::refused
    val connected = account?.seerr != null
    // Geladen wird nur, solange die Anmeldung gilt (oder eben geprueft wird); abgelaufen oder nicht erreichbar steht der Hinweis da
    val live = connected && (connection.status == SeerrHub.Status.CONNECTED || connection.status == SeerrHub.Status.CHECKING)
    val signInAgain = connection.status == SeerrHub.Status.UNAUTHORIZED
    // Seerr antwortet nicht: derselbe Satz wie jede Seite ohne Verbindung (Apple 121.5, Entscheidung 2)
    val trouble = if (connection.status != SeerrHub.Status.UNREACHABLE) null
        else remember(connection) { ConnectionTrouble.current } // fragt das System nach dem Netz: einmal je Stand, nicht je Bild

    val capsule = LocalRetryCapsule.current
    // Was beim letzten Bild dastand, auch von einem anderen Seerr (darum vor `forOwner`)
    val before = remember { object { var owner = store.owner; var shown = store.shownQuery } }
    // Das Konto, nicht die gerade benutzte Adresse: wechselt sie still, bleibt die Liste stehen
    val owner = seerrOwner()?.account
    remember(store, owner) { owner.also(store::forOwner) } // schon beim Aufbau: kein Bild mit den Titeln des vorigen
    // Haengt die erste Seite noch, wenn Seerr sich zurueckmeldet (`tick`), beginnt sie neu; ein Ergebnis bleibt stehen
    val tick by model.seerr.requestsTick.collectAsState()
    val reload = loadInStack("discover", owner?.takeIf { live }?.let { listOf(it, store.query, tick) }) {
        val pulled = pulling
        if (pulled || !store.stands) model.seerr.client.value?.let { c ->
            store.reload(c, refused)?.let { reason -> if (pulled && store.error == null) capsule?.invoke(reason) }
        }
        pulling = false
    }
    // Seerr antwortet wieder (auch, wenn es nur kurz fort war: `tick`), die Anmeldung ist erneuert oder die Adresse eine andere: was scheiterte oder ueber die
    // alte Verbindung haengt, laedt von selbst
    LaunchedEffect(seerr, live, tick) {
        val c = model.seerr.client.value
        if (!live || c == null) return@LaunchedEffect
        if (store.startsOver(c)) reload() else if (store.error != null) store.retry(c, refused)
    }
    CollectInStack("titleChanged", store, model.seerr.titleChanged) { (type, id) -> model.seerr.client.value?.let { store.refreshTitle(it, type, id) } }
    val visible = remember(store.titles, onlyMissing) { SeerrBrowse.visible(store.titles, onlyMissing) }
    // Nachladen, wenn das Ende naht oder zu wenig zu sehen ist. `loads` gehoert dazu: blendet "Nur Fehlende" eine Seite ganz aus, ist sonst alles wie vor ihr,
    // und `snapshotFlow` meldet Gleiches nicht noch einmal (bis 1.2.128 blieb dann der Wartezeiger stehen). Eine Seite laedt neben dem Beobachten: haengt
    // eine der vorigen Liste, blaettert die neue trotzdem weiter. Mit `tick` beginnt auch sie neu
    LaunchedEffect(grid, store, seerr, live, tick) {
        val c = seerr ?: return@LaunchedEffect
        if (!live) return@LaunchedEffect
        snapshotFlow {
            val count = SeerrBrowse.visible(store.titles, prefsState.value.discoverOnlyMissing).size
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            store.loads to (store.canLoadMore && !store.isLoading && (last >= count - 12 || count < DISCOVER_FILL))
        }.collect { (_, wanted) -> if (wanted) launch { store.loadMore(c, refused) } }
    }
    // Eine andere Liste, ein anderes Genre oder ein anderes Seerr beginnt oben (Apple 115.5, wie die Mediathek)
    val toTop = before.owner != store.owner || ResultSwapRule.scrollsToTop(before.shown, store.shownQuery)
    SideEffect {
        if (toTop) { grid.requestScrollToItem(0); cards?.forgetPlace() }
        before.owner = store.owner
        before.shown = store.shownQuery
    }
    /** "Erneut versuchen", ueber der ganzen Seite oder am Ende der Titel: antwortet Seerr nicht, zuerst danach sehen (dann laedt die Seite von selbst). */
    suspend fun again(): String? {
        if (trouble != null) { model.seerr.check(); return model.seerr.retryFailure }
        seerr?.let { store.retry(it, refused) }
        return model.seerr.retryResult(store.error, layout.isTV)
    }

    val q = store.query
    val sourceLabel = sourceLabel(q.source)
    val subtitle = if (connected) listOfNotNull(sourceLabel, q.genre?.name).joinToString(" · ") else null
    val tools: @Composable () -> Unit = {
        switcher()
        val sub = remember { SubmenuState<DiscoverSub>() }
        val filters = listOfNotNull(q.genre?.name, if (onlyMissing) stringResource(R.string.discover_only_missing) else null).joinToString(", ")
        MenuButton(JcIcons.Filter, stringResource(R.string.discover_options), Modifier.semantics { if (filters.isNotEmpty()) stateDescription = filters },
            active = q.genre != null || onlyMissing, enabled = connected, submenu = sub, onOpen = {
            sub.reset()
            seerr?.let { c -> scope.launch { store.loadGenres(c) } }
        }) { close ->
            DiscoverMenu(store, onlyMissing, sub, close) {
                scope.launch { model.settings.update { it.copy(discoverOnlyMissing = !it.discoverOnlyMissing) } }
            }
        }
    }

    val insets = LocalChromeInsets.current
    val capsuleSpace = standingCapsuleSpace()
    val cells = layout.grid()
    val title = stringResource(R.string.discover)
    // Kein Titel zu sehen, und es kaeme noch etwas: ohne gueltige Verbindung gilt ihr Hinweis der ganzen Seite
    val hidden = store.titles.isEmpty() || store.swapping || (visible.isEmpty() && (store.canLoadMore || store.error != null))
    val failed = store.error != null && (visible.isEmpty() || store.swapping)
    val waiting = !store.hasLoaded || (store.titles.isEmpty() && store.swapping) || (visible.isEmpty() && (store.canLoadMore || store.isLoading))
    val showsGrid = connected && !failed && !waiting && visible.isNotEmpty() &&
        !(hidden && (signInAgain || trouble != null))
    // `top`: Platz der Kopfzeile auf dem Fernseher (sie liegt dort ueber dem Raster, `TvGridPage`), sonst 0
    val body: @Composable (Modifier, Dp) -> Unit = { modifier, top ->
        val status = Modifier.padding(top = top)
        Box(modifier) {
            when {
                !connected -> PageStatus(PageState.Action(stringResource(R.string.seerr_not_connected), JcIcons.Sparkle,
                    stringResource(R.string.discover_no_seerr_note), stringResource(R.string.seerr_connect)) { nav.push(Page.SeerrSettings) }, status)
                hidden && signInAgain -> SeerrExpired(status)
                hidden && trouble != null -> PageStatus(PageState.Failed(trouble.title, trouble.message, ::again), status)
                failed -> PageStatus(PageState.Failed(title, store.error.orEmpty(), ::again), status)
                waiting -> PageStatus(PageState.Loading, status)
                visible.isEmpty() -> PageStatus(
                    if (store.titles.isNotEmpty()) PageState.Empty(stringResource(R.string.discover_all_there), JcIcons.CheckCircle, stringResource(R.string.discover_all_there_note))
                    else PageState.Empty(stringResource(R.string.discover_empty), if (movies) JcIcons.Film else JcIcons.Tv, stringResource(R.string.discover_empty_note)),
                    status,
                )
                else -> PullToRefreshBox(isRefreshing = pulling, onRefresh = { if (live) { pulling = true; scope.launch { reload() } } }) {
                    // Ein anderes Ergebnis ist ein neuer Inhalt: alle Karten treten gemeinsam auf (Apple 115.5, `resultSwap`)
                    key(store.shownQuery) {
                        val rise = rememberGridRise(grid, cells, store.shownQuery, visible.size) { i -> visible.getOrNull(i)?.posterPath?.let { SeerrClient.imageUrl("w342", it) } }
                        LazyVerticalGrid(
                            GridCells.Fixed(cells.columns), state = grid,
                            modifier = Modifier.fillMaxSize().then(if (layout.isTV) Modifier else Modifier.fadesUnderHeader(grid)).resultSwap(store.swapping)
                                .cardFocusList(cards, visible.map { it.key }).testTag("discoverGrid"),
                            contentPadding = PaddingValues(start = layout.pad, end = layout.pad, top = if (layout.isTV) top + TvPageHeaderGap else 8.dp,
                                bottom = insets.bottom + 16.dp + capsuleSpace),
                            horizontalArrangement = Arrangement.spacedBy(layout.gap), verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            itemsIndexed(visible, key = { _, r -> r.key }) { i, r ->
                                SeerrPosterCard(r, Modifier.gridRise(rise, i).cardFocusSlot(cards, r.key, i), width = cells.cell) { opening.open(r, model, nav) }
                            }
                            // Ohne gueltige Verbindung laedt am Ende nichts: dort steht der Grund mit seinem Weg statt eines Wartezeigers
                            val open = store.canLoadMore || store.error != null
                            if (open && signInAgain) item(key = "gridFooter", span = { GridItemSpan(maxLineSpan) }) { SeerrExpired(inline = true) }
                            else gridFooter(open, title, trouble?.message?.takeIf { open } ?: store.error, ::again)
                        }
                    }
                    AnimatedVisibility(store.swapping, Modifier.fillMaxSize(), enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
                        PageStatus(PageState.Loading, Modifier.fillMaxSize().then(status))
                    }
                }
            }
        }
    }
    if (layout.isTV) TvGridPage(grid, cards, scrolls = showsGrid, header = { m -> LibraryHeader(title, subtitle, pushed = false, m, tools) }) { top ->
        body(Modifier.fillMaxSize(), top)
    } else Column(Modifier.fillMaxSize()) {
        LibraryHeader(title, subtitle, pushed = false, tools = tools)
        body(Modifier.weight(1f), 0.dp)
    }
}

@Composable
private fun sourceLabel(source: SeerrBrowse.Source): String = stringResource(when (source) {
    SeerrBrowse.Source.POPULAR -> R.string.discover_popular
    SeerrBrowse.Source.TRENDING -> R.string.discover_trending
    SeerrBrowse.Source.UPCOMING -> R.string.discover_upcoming
})

/**
 * Menue "Liste und Filter" (Apple 116.13): die drei Listen, "Genre" als Untermenue mit der aktuellen Wahl (nur bei "Beliebt"; eine andere Liste setzt
 * das Genre zurueck), "Nur Fehlende"; jeder Eintrag mit Symbol (Apple 121.10). Die Genres laden beim Oeffnen; bis dahin zeigt das Untermenue "Wird geladen …".
 */
@Composable
private fun DiscoverMenu(store: DiscoverStore, onlyMissing: Boolean, sub: SubmenuState<DiscoverSub>, close: () -> Unit, toggleMissing: () -> Unit) {
    val q = store.query
    val all = stringResource(R.string.all_genres)
    when (sub.sub) {
        null -> {
            SeerrBrowse.Source.entries.forEach { s ->
                MenuItem(sourceLabel(s), q.source == s, FilterMenuSymbol.list(s)) { close(); store.change(DiscoverStore.Query(s, if (s.hasGenres) q.genre else null)) }
            }
            val genres = store.genres
            if (q.source.hasGenres && (q.genre != null || genres == null || genres.isNotEmpty() || store.genresFailed)) {
                AppMenuDivider()
                AppMenuItem(stringResource(R.string.genre), { sub.open(DiscoverSub.GENRE) }, FilterMenuSymbol.genre, detail = q.genre?.name ?: all, next = true,
                    startFocus = sub.from == DiscoverSub.GENRE)
            }
            AppMenuDivider()
            AppMenuItem(stringResource(R.string.discover_only_missing), { close(); toggleMissing() }, FilterMenuSymbol.missing, checked = onlyMissing)
        }
        DiscoverSub.GENRE -> {
            AppMenuItem(stringResource(R.string.back), { sub.back() }, JcIcons.ChevronLeft)
            AppMenuHeading(stringResource(R.string.genre))
            MenuItem(all, q.genre == null) { close(); store.change(q.copy(genre = null)) }
            val genres = store.genres
            when {
                genres != null -> (genres + listOfNotNull(q.genre?.takeIf { it !in genres })).forEach { g ->
                    MenuItem(g.name, q.genre == g) { close(); store.change(q.copy(genre = g)) }
                }
                store.genresFailed -> AppMenuNote(stringResource(R.string.discover_genres_failed))
                else -> AppMenuNote(stringResource(R.string.letters_loading))
            }
        }
    }
}

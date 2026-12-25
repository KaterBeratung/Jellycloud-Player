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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.R
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.ResultSwapRule
import dev.jellycloud.player.core.SeerrBrowse
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrError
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
import dev.jellycloud.player.ui.seerr.SeerrOpening
import dev.jellycloud.player.ui.seerr.SeerrPosterCard
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.OnReselect
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.TvGridPage
import dev.jellycloud.player.ui.shell.TvTopOnBar
import dev.jellycloud.player.ui.shell.loadInStack
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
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
    private var profile: String? = null
    private var page = 0
    private var generation = 0
    private var loadingGenres = false

    val hasLoaded: Boolean get() = shownQuery != null
    val swapping: Boolean get() = ResultSwapRule.hidesOld(shownQuery, query)
    val canLoadMore: Boolean get() = hasLoaded && error == null && !swapping && hasMore
    private val mediaType: String get() = if (movies) "movie" else "tv"

    /** Eine andere Liste oder ein anderes Genre: gilt sofort, eine laufende aeltere Antwort wird verworfen; die bisherigen Titel bleiben bis zur neuen. */
    fun change(next: Query) {
        if (next == query) return
        query = next
        generation++
        error = null
    }

    /** Ein anderes Profil sieht nichts vom vorigen (Staende und Seerr-Konto gehoeren zum Profil). */
    fun forProfile(id: String?) {
        if (id == profile) return
        profile = id
        generation++
        titles = emptyList(); shownQuery = null; hasMore = false; isLoading = false; error = null; page = 0
        genres = null; genresFailed = false
    }

    /**
     * Erste Seite der gewaehlten Abfrage. `expired`: die Anmeldung bei Seerr ist abgelaufen (401). Ergebnis: warum es nicht ging, sonst null.
     * Stehen schon Titel dieser Abfrage da, bleiben sie, und die Seite zeigt keinen Fehler (wie die Mediathek).
     */
    suspend fun reload(seerr: SeerrClient, expired: (SeerrClient) -> Unit): String? {
        val mine = ++generation
        val q = query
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
            val reason = failed(e, seerr, expired)
            if (titles.isEmpty() || shownQuery != q) error = reason
            return reason
        } finally {
            if (mine == generation) isLoading = false
        }
    }

    /** Die naechste Seite; eine zur Zeit, nicht waehrend eines Wechsels. Eine Seite ohne neue Titel beendet die Liste (`SeerrBrowse.merged`). */
    suspend fun loadMore(seerr: SeerrClient, expired: (SeerrClient) -> Unit) {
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
            if (mine == generation) error = failed(e, seerr, expired)
        } finally {
            if (mine == generation) isLoading = false
        }
    }

    /** Nach einem Fehler: die erste Seite neu, wenn noch nichts (oder ein anderes Ergebnis) dasteht, sonst die naechste. */
    suspend fun retry(seerr: SeerrClient, expired: (SeerrClient) -> Unit) {
        if (titles.isEmpty() || swapping) { reload(seerr, expired); return }
        error = null
        loadMore(seerr, expired)
    }

    suspend fun loadGenres(seerr: SeerrClient) {
        if (genres != null || loadingGenres) return
        loadingGenres = true
        genresFailed = false
        try {
            genres = seerr.genres(mediaType)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            genresFailed = true
        } finally {
            loadingGenres = false
        }
    }

    private fun failed(e: Exception, seerr: SeerrClient, expired: (SeerrClient) -> Unit): String {
        if (e is SeerrError && e.status == 401) expired(seerr)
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
    val expired = model.seerr::sessionExpired
    val connected = account?.seerr != null
    // Geladen wird nur, solange die Anmeldung gilt (oder eben geprueft wird); abgelaufen oder nicht erreichbar steht der Hinweis da
    val live = connected && (connection.status == SeerrHub.Status.CONNECTED || connection.status == SeerrHub.Status.CHECKING)

    val capsule = LocalRetryCapsule.current
    val origin = seerr?.takeIf { live }?.baseUrl
    val reload = loadInStack("discover", origin?.let { listOf(it, account?.id, store.query) }) {
        store.forProfile(account?.id)
        val pulled = pulling
        model.seerr.client.value?.let { c -> store.reload(c, expired)?.let { reason -> if (pulled && store.error == null) capsule?.invoke(reason) } }
        pulling = false
    }
    // Nach einem Fehler (auch einer abgelaufenen Anmeldung, die inzwischen erneuert ist) laedt die Seite von selbst neu, sobald Seerr wieder antwortet
    LaunchedEffect(live) { if (live && store.error != null && (store.titles.isEmpty() || store.swapping)) reload() }
    val visible = remember(store.titles, onlyMissing) { SeerrBrowse.visible(store.titles, onlyMissing) }
    // Nachladen, wenn das Ende naht oder zu wenig zu sehen ist (auch wenn "Nur Fehlende" eine ganze Seite ausblendet)
    LaunchedEffect(grid, store, seerr, live) {
        val c = seerr ?: return@LaunchedEffect
        if (!live) return@LaunchedEffect
        snapshotFlow {
            val count = SeerrBrowse.visible(store.titles, prefsState.value.discoverOnlyMissing).size
            Triple(grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0, count, store.canLoadMore && !store.isLoading)
        }.distinctUntilChanged().collect { (last, count, can) ->
            if (can && (last >= count - 12 || count < DISCOVER_FILL)) store.loadMore(c, expired)
        }
    }
    // Eine andere Liste oder ein anderes Genre beginnt oben (Apple 115.5, wie die Mediathek)
    val lastShown = remember { arrayOf(store.shownQuery) }
    val toTop = ResultSwapRule.scrollsToTop(lastShown[0], store.shownQuery)
    SideEffect {
        if (toTop) { grid.requestScrollToItem(0); cards?.forgetPlace() }
        lastShown[0] = store.shownQuery
    }

    val q = store.query
    val sourceLabel = sourceLabel(q.source)
    val subtitle = if (connected) listOfNotNull(sourceLabel, q.genre?.name).joinToString(" · ") else null
    val tools: @Composable () -> Unit = {
        switcher()
        val sub = remember { SubmenuState<DiscoverSub>() }
        MenuButton(JcIcons.Sliders, stringResource(R.string.discover_options), active = q.genre != null || onlyMissing, enabled = connected, submenu = sub, onOpen = {
            sub.reset()
            seerr?.let { c -> scope.launch { store.loadGenres(c) } }
        }) { close ->
            DiscoverMenu(store, onlyMissing, sub, close) {
                scope.launch { model.settings.update { it.copy(discoverOnlyMissing = !it.discoverOnlyMissing) } }
            }
        }
    }

    val insets = LocalChromeInsets.current
    val cells = layout.grid()
    val title = stringResource(R.string.discover)
    val hidden = store.titles.isEmpty() || store.swapping
    val failed = store.error != null && (visible.isEmpty() || store.swapping)
    val waiting = !store.hasLoaded || (store.titles.isEmpty() && store.swapping) || (visible.isEmpty() && (store.canLoadMore || store.isLoading))
    val showsGrid = connected && !failed && !waiting && visible.isNotEmpty() &&
        !(hidden && (connection.status == SeerrHub.Status.UNAUTHORIZED || connection.status == SeerrHub.Status.UNREACHABLE))
    // `top`: Platz der Kopfzeile auf dem Fernseher (sie liegt dort ueber dem Raster, `TvGridPage`), sonst 0
    val body: @Composable (Modifier, Dp) -> Unit = { modifier, top ->
        val status = Modifier.padding(top = top)
        Box(modifier) {
            when {
                !connected -> PageStatus(PageState.Action(stringResource(R.string.seerr_not_connected), JcIcons.Sparkle,
                    stringResource(R.string.discover_no_seerr_note), stringResource(R.string.seerr_connect)) { nav.push(Page.SeerrSettings) }, status)
                hidden && connection.status == SeerrHub.Status.UNAUTHORIZED -> PageStatus(PageState.Action(stringResource(R.string.seerr_expired), JcIcons.KeyOff,
                    stringResource(R.string.seerr_expired_note), stringResource(R.string.discover_sign_in_again)) { nav.push(Page.SeerrSettings) }, status)
                hidden && connection.status == SeerrHub.Status.UNREACHABLE -> {
                    // Seerr antwortet nicht: derselbe Satz wie jede Seite ohne Verbindung (Apple 121.5, Entscheidung 2)
                    val trouble = remember(connection) { ConnectionTrouble.current } // fragt das System nach dem Netz: einmal je Stand, nicht je Bild
                    PageStatus(PageState.Failed(trouble.title, trouble.message) { model.seerr.check(); model.seerr.retryFailure }, status)
                }
                failed -> PageStatus(PageState.Failed(stringResource(R.string.discover), store.error.orEmpty()) {
                    seerr?.let { store.retry(it, expired) }
                    store.error
                }, status)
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
                            contentPadding = PaddingValues(start = layout.pad, end = layout.pad, top = if (layout.isTV) top + TvPageHeaderGap else 8.dp, bottom = insets.bottom + 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(layout.gap), verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            itemsIndexed(visible, key = { _, r -> r.key }) { i, r ->
                                SeerrPosterCard(r, Modifier.gridRise(rise, i).cardFocusSlot(cards, r.key, i), width = cells.cell) { opening.open(r, model, nav) }
                            }
                            gridFooter(store.canLoadMore, title, store.error) { seerr?.let { store.retry(it, expired) }; store.error }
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

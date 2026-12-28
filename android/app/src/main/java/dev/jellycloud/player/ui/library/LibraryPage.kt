package dev.jellycloud.player.ui.library

import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.ui.platform.testTag
import dev.jellycloud.player.core.ResultSwapRule
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.resultSwap
import dev.jellycloud.player.design.CardFocusList
import dev.jellycloud.player.design.cardFocusList
import dev.jellycloud.player.design.cardFocusSlot
import dev.jellycloud.player.design.fadesUnderHeader
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.design.SubmenuState
import dev.jellycloud.player.design.TvHeaderButtons
import dev.jellycloud.player.design.TvPageHeader
import dev.jellycloud.player.design.TvPageHeaderGap
import dev.jellycloud.player.ui.shell.TvGridPage
import dev.jellycloud.player.ui.shell.tvPageTop
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.BottomCapsule
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.Libraries
import dev.jellycloud.player.core.LibraryFilter
import dev.jellycloud.player.core.LibraryLetters
import dev.jellycloud.player.design.AppMenuDivider
import dev.jellycloud.player.design.AppMenuHeading
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.AppMenuNote
import dev.jellycloud.player.design.BackArrowButton
import dev.jellycloud.player.design.PlainIconButton
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.LocalRetryCapsule
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.gridFooter
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.gridRise
import dev.jellycloud.player.design.rememberGridRise
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import dev.jellycloud.player.ui.shell.LocalEntry
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.cast.CastButton
import dev.jellycloud.player.ui.shell.LocalStandingCapsules
import dev.jellycloud.player.ui.shell.HeaderTitle
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.OnReselect
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ProfileButton
import dev.jellycloud.player.ui.shell.loadInStack
import dev.jellycloud.player.ui.shell.rememberPageScope
import dev.jellycloud.player.ui.shell.retained
import dev.jellycloud.player.ui.shell.standingCapsuleSpace
import dev.jellycloud.player.ui.shell.title
import kotlinx.coroutines.launch

// Reiter "Filme" und "Serien" und eine Bibliothek, die von der Startseite aus geoeffnet wird (Vorlage: LibraryTab, LibraryGridView der Apple-App):
// Raster, das seitenweise nachlaedt, Kopfzeile mit Zahl der Titel, Bibliothek wechseln, Sortierung, Filter, Genre und Buchstabe "A–Z" (Apple Build
// 115.3), "Filter und Sortierung merken" je Profil und Bibliothek (115.4), Ziehen zum Aktualisieren. In "Bibliothek wechseln" steht unter den
// Bibliotheken "Entdecken" (Apple 116.13, `DiscoverPage`).

/** Erste Seite des Reiters Filme oder Serien: die Bibliotheken des Servers dieser Art, wechselbar. */
@Composable
fun LibraryTabPage(tab: MainTab) {
    val model = LocalAppModel.current
    val client by model.client.collectAsState()
    val c = client ?: return
    val title = tab.title
    val views = retained("views") { mutableStateOf<List<BaseItem>?>(null) }
    val failed = retained("viewsFailed") { mutableStateOf<String?>(null) }
    val selected = retained("selected") { mutableStateOf<String?>(null) }
    suspend fun load() {
        try { views.value = c.getViews(); failed.value = null } catch (e: JellyfinError) {
            model.refused(c, e)?.let { failed.value = ConnectionTrouble.pageError(it, title) }
        }
    }
    // Fehlen sie noch, mit jedem Nachladen der App noch einmal: bis 1.2.138 blieb der Reiter nach einem Aussetzer beim Fehler
    val refresh by model.refresh.collectAsState()
    LaunchedEffect(c, refresh) { if (views.value == null) load() }
    val own = Libraries.own(views.value, if (tab == MainTab.SHOWS) Libraries.Tab.SHOWS else Libraries.Tab.MOVIES)
    val library = Libraries.pick(own, selected.value)
    // "Entdecken" an Stelle der Bibliothek (Apple 116.13): nicht gemerkt, der Reiter oeffnet nach dem Start mit der Bibliothek
    val discovering = retained("discovering") { mutableStateOf(false) }
    // Fernseher: der Fokus lag auf "Bibliothek wechseln"; nach dem Wechsel steht der Knopf in der neuen Kopfzeile und bekommt ihn wieder
    val switchFocus = remember { FocusRequester() }
    var refocus by remember { mutableStateOf(false) }
    val tv = LocalLayout.current.isTV
    val switcher: @Composable () -> Unit = {
        LibrarySwitcher(own, library?.id, discovering.value, Modifier.focusRequester(switchFocus), onLibrary = { id ->
            refocus = tv && discovering.value
            selected.value = id
            discovering.value = false
        }, onDiscover = {
            refocus = tv && !discovering.value
            discovering.value = true
        })
        if (refocus) LaunchedEffect(discovering.value) {
            refocus = false
            runCatching { switchFocus.requestFocus() }
        }
    }
    when {
        library != null && discovering.value -> DiscoverPage(movies = tab != MainTab.SHOWS, switcher)
        library != null -> {
            val collections = library.collectionType == "boxsets"
            LibraryGrid(library.id, if (collections) stringResource(R.string.collections) else title, if (collections) "boxsets" else (library.collectionType ?: "movies"),
                pushed = false, switcher = switcher)
        }
        else -> Column(Modifier.fillMaxSize()) {
            LibraryHeader(title, null, pushed = false, if (LocalLayout.current.isTV) Modifier.tvPageTop() else Modifier, tools = null)
            PageStatus(
                when {
                    failed.value != null -> PageState.Failed(title, failed.value.orEmpty()) { load(); failed.value }
                    views.value != null -> PageState.Empty(title, if (tab == MainTab.SHOWS) JcIcons.Tv else JcIcons.Film, stringResource(R.string.library_none_of_kind))
                    else -> PageState.Loading
                },
                Modifier.weight(1f),
            )
        }
    }
}

/** Eine Bibliothek, von einer anderen Seite aus geoeffnet ("Neu in ..." der Startseite): mit Zurueck. */
@Composable
fun LibraryPushedPage(page: Page.Library) {
    LibraryGrid(page.viewId, page.title, page.kind.ifEmpty { "movies" }, pushed = true)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryGrid(
    libraryId: String,
    title: String,
    kind: String,
    pushed: Boolean,
    switcher: (@Composable () -> Unit)? = null,
) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    val theme = LocalTheme.current
    val client by model.client.collectAsState()
    val refresh by model.refresh.collectAsState()
    val c = client ?: return
    // Oeffnet mit der gemerkten Auswahl, wenn das Profil merkt ("Filter und Sortierung merken", Apple Build 115.4)
    val store = retained("lib-$libraryId") {
        LibraryStore(model.libraryFilters.opening(libraryId, Libraries.Query(libraryId, Libraries.includeTypes(kind))), model::refused)
    }
    val grid = retained("grid-$libraryId") { LazyGridState() }
    // Fernseher: das Raster merkt sich die Karte mit dem Fokus (aus der oberen Leiste oder dem Kopf hinein: diese Karte, Apple `cardFocusMemory`)
    val cards = if (layout.isTV) retained("cards-$libraryId") { CardFocusList() } else null
    dev.jellycloud.player.ui.shell.TvTopOnBar(grid)
    val still = dev.jellycloud.player.design.LocalMotionReduced.current
    OnReselect { if (still) grid.scrollToItem(0) else grid.animateScrollToItem(0) }
    val scope = rememberCoroutineScope()
    var pulling by remember { mutableStateOf(false) }
    val capsule = LocalRetryCapsule.current
    // Je Bibliothek: der Reiter wechselt sie auf derselben Seite. Bis 1.2.126 kam ein Haken in der zweiten nie an, sie hoerte weiter fuer die erste
    val reload = loadInStack("items-$libraryId", listOf(c.userId, refresh, store.query)) {
        val pulled = pulling
        store.load(c, refresh)?.let { reason -> if (pulled && store.error == null) capsule?.invoke(reason) }
        pulling = false
    }
    dev.jellycloud.player.ui.shell.CollectInStack("itemChanged-$libraryId", c, model.itemChanged) { id -> store.refreshItem(c, id) }
    // Jede Aenderung der Auswahl wird gemerkt, solange das Profil merkt; schaltet es das Merken ein (Haken der Frage), gleich die, die gerade gilt
    val prefs by model.prefs.collectAsState()
    val account by model.account.collectAsState()
    val remembering = prefs.libraryFilters(account?.id).remember == true
    LaunchedEffect(store.query, remembering) { if (remembering) model.libraryFilters.remember(libraryId, store.query) }
    // Unbeantwortet geht die Frage mit der Seite (anderer Reiter, Seite darueber, andere Bibliothek, anderes Profil) und kommt spaeter wieder
    DisposableEffect(libraryId) { onDispose { model.libraryFilters.drop(libraryId) } }
    // "Filter zurücksetzen" in der Kapsel ueber der Reiterleiste (Apple 116.1; Handy und Tablet), solange diese Seite vorn steht und gefiltert ist: nicht
    // unter einer Seite darueber, auch nicht als Vorschau der Zurueck-Geste oder waehrend eine Seite aufgeht
    val entry = LocalEntry.current
    val filtering = LibraryFilter.isFiltering(store.query)
    val offersReset = filtering && !layout.isTV && entry != null && nav.top.key == entry.key
    LaunchedEffect(libraryId, offersReset) { model.libraryFilters.offerReset(libraryId, offersReset) }
    val resetRequest by model.libraryFilters.resetRequest.collectAsState()
    LaunchedEffect(resetRequest) {
        if (resetRequest != libraryId) return@LaunchedEffect
        model.libraryFilters.resetHandled(libraryId)
        store.change(LibraryFilter.clearing(store.query))
    }
    // Nach einer Wiedergabe nur die gespielten Titel und ihre Serien neu lesen (das Raster bleibt, wo es ist): alles, was lief, seit die Seite zuletzt nachlas.
    // Bis 1.2.128 war es nur das Letzte; ein Titel davor, waehrend ein anderer Reiter vorn war, blieb ungesehen
    val ended by model.playbackEndedTick.collectAsState()
    val seen = retained("playbacksSeen-$libraryId") { intArrayOf(model.playbacks.size) }
    loadInStack("played-$libraryId", ended.takeIf { model.playbacks.size > seen[0] }) {
        val all = model.playbacks
        store.refreshItem(c, *all.drop(seen[0]).flatMap { it.itemIds + it.seriesIds }.distinct().toTypedArray())
        seen[0] = all.size
    }
    // Nachladen, wenn das Ende des Rasters naht (20 Titel vorher), nach jedem Ladevorgang neu gefragt. Ohne auf die Antwort zu warten: haengt eine Seite der
    // vorigen Auswahl, blaettert die neue trotzdem weiter. Mit der Verbindung, die dann gilt: bis 1.2.128 blieb es bei der ersten, auch nach einem Wechsel
    // der Adresse. Und zu Ende, wenn man inzwischen anderswo ist (wie "Anfragen"): bis 1.2.128 brach sie ab und begann bei der Rueckkehr noch einmal
    val pageScope = rememberPageScope()
    LaunchedEffect(grid, store) {
        snapshotFlow {
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            store.loads to (last >= store.items.size - 20 && store.canLoadMore && !store.isLoading)
        }.collect { (_, wanted) ->
            val now = model.client.value
            if (wanted && now != null) pageScope.launch { store.loadMore(now) }
        }
    }
    val cells = layout.grid()
    // Kommt das Ergebnis einer anderen Abfrage, beginnt das Raster oben (Apple 115.5; nicht beim ersten Ergebnis und nicht beim Aktualisieren). Vor dem
    // Messen des neuen Rasters angefordert: es steht gleich oben, statt erst an der alten Stelle zu erscheinen
    val lastShown = remember { arrayOf(store.shownQuery) }
    val toTop = ResultSwapRule.scrollsToTop(lastShown[0], store.shownQuery)
    SideEffect {
        if (toTop) { grid.requestScrollToItem(0); cards?.forgetPlace() }
        lastShown[0] = store.shownQuery
    }
    val swapping = store.swapping
    val subtitle = if (store.hasLoaded) Libraries.countLabel(store.total) else null
    val tools: @Composable () -> Unit = {
        switcher?.invoke()
        // Nach dem Schliessen von "Sortieren" oder "Filter": die Frage "Filter und Sortierung merken?" (Handy und Tablet, bis das Profil antwortet)
        val asked = { model.libraryFilters.menuClosed(libraryId, layout.isTV) }
        MenuButton(JcIcons.Sort, stringResource(R.string.sort), onClose = asked) { close ->
            // Jede Sortierung mit ihrem Symbol, der Haken an der gewaehlten; dieselbe noch einmal kehrt die Richtung um (Apple 121.10)
            Libraries.SORTS.forEach { s ->
                MenuItem(s.name + if (store.query.sortBy == s.key) (if (store.query.descending) " ↓" else " ↑") else "", store.query.sortBy == s.key,
                    FilterMenuSymbol.sort(s.key)) {
                    close()
                    val desc = if (store.query.sortBy == s.key) !store.query.descending else s.descending
                    store.change(store.query.copy(sortBy = s.key, descending = desc))
                }
            }
        }
        val sub = remember { SubmenuState<FilterSub>() }
        val filters = store.query.let { q -> listOfNotNull(q.filter.takeIf { it != Libraries.Filter.ALL }?.title, q.genre, q.letter) }.joinToString(", ")
        MenuButton(JcIcons.Filter, "Filter", Modifier.semantics { if (filters.isNotEmpty()) stateDescription = filters },
            active = LibraryFilter.isFiltering(store.query), submenu = sub, onOpen = {
            sub.reset()
            scope.launch { store.loadGenres(c) }
            scope.launch { store.loadLetters(c) }
        }, onClose = asked) { close ->
            FilterMenu(store, sub, close)
        }
    }
    val insets = LocalChromeInsets.current
    // Steht eine Kapsel ueber der Reiterleiste, endet die letzte Zeile darueber (Apple 116.1, 145.19)
    val capsuleSpace = standingCapsuleSpace()
    // Eine andere Abfrage ist gescheitert: der Grund fuer die ganze Seite (das alte Ergebnis bleibt ausgeblendet), wie ohne Ergebnis
    val failed = store.error != null && (store.items.isEmpty() || swapping)
    val waiting = !store.hasLoaded || (store.items.isEmpty() && swapping)
    // `top`: Platz der Kopfzeile auf dem Fernseher (sie liegt dort ueber dem Raster, `TvGridPage`), sonst 0
    val body: @Composable (Modifier, Dp) -> Unit = { modifier, top ->
        val status = Modifier.padding(top = top)
        Box(modifier) {
            when {
                failed -> PageStatus(PageState.Failed(title, store.error.orEmpty()) { reload(); store.error }, status)
                waiting -> PageStatus(PageState.Loading, status)
                store.items.isEmpty() -> PageStatus(
                    if (LibraryFilter.isFiltering(store.query))
                        PageState.Empty(stringResource(R.string.nothing_found), JcIcons.Search, stringResource(R.string.library_no_match))
                    else PageState.Empty(title, if (kind == "tvshows") JcIcons.Tv else JcIcons.Film, stringResource(R.string.library_empty)),
                    status,
                )
                else -> PullToRefreshBox(isRefreshing = pulling, onRefresh = { pulling = true; model.refreshAll() }) {
                    // Ein anderes Ergebnis ist ein neuer Inhalt: alle Karten treten gemeinsam auf, keine bleibt stehen (Apple 115.5, `resultSwap`)
                    key(store.shownQuery) {
                        val artwork = LocalArtwork.current
                        val rise = rememberGridRise(grid, cells, store.shownQuery, store.items.size) { i -> store.items.getOrNull(i)?.let { artwork?.poster(it, maxWidth = 400)?.url } }
                        LazyVerticalGrid(
                            GridCells.Fixed(cells.columns), state = grid,
                            modifier = Modifier.fillMaxSize().then(if (layout.isTV) Modifier else Modifier.fadesUnderHeader(grid)).resultSwap(swapping)
                                .cardFocusList(cards, store.items.map { it.id }).testTag("libraryGrid"),
                            contentPadding = PaddingValues(start = layout.pad, end = layout.pad, top = if (layout.isTV) top + TvPageHeaderGap else 8.dp,
                                bottom = insets.bottom + 16.dp + capsuleSpace),
                            horizontalArrangement = Arrangement.spacedBy(layout.gap), verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            itemsIndexed(store.items, key = { _, it -> it.id }) { i, item ->
                                dev.jellycloud.player.ui.detail.WithItemActions(item) { long ->
                                    PosterCard(item, Modifier.gridRise(rise, i).cardFocusSlot(cards, item.id, i), width = cells.cell, onLongClick = long,
                                        onClick = { nav.push(Page.Detail.of(item)) })
                                }
                            }
                            gridFooter(store.canLoadMore, title, store.error) { store.retry(c); store.error }
                        }
                    }
                    // Bis das andere Ergebnis da ist: der Ladehinweis der Seite an Stelle des ausgeblendeten Rasters; er blendet ein und aus wie das Raster
                    androidx.compose.animation.AnimatedVisibility(swapping, Modifier.fillMaxSize(),
                        enter = androidx.compose.animation.fadeIn(Motion.fade()), exit = androidx.compose.animation.fadeOut(Motion.fade())) {
                        PageStatus(PageState.Loading, Modifier.fillMaxSize().then(status))
                    }
                }
            }
        }
    }
    if (layout.isTV) TvGridPage(grid, cards, scrolls = !failed && !waiting && store.items.isNotEmpty(), header = { m -> LibraryHeader(title, subtitle, pushed, m, tools) }) { top ->
        body(Modifier.fillMaxSize(), top)
    } else Column(Modifier.fillMaxSize()) {
        LibraryHeader(title, subtitle, pushed, tools = tools)
        body(Modifier.weight(1f), 0.dp)
    }
}

/**
 * "Bibliothek wechseln" auf den Reitern Filme und Serien (Apple 116.13, `switcherMenu`): die Bibliotheken dieser Art (Kollektionen eingeschlossen) mit
 * dem Symbol ihrer Art und dem Haken an der gewaehlten (Apple 121.10), darunter "Entdecken" (Seerr). Immer da, auch mit nur einer Bibliothek (bis 1.2.83 erst ab zwei). In Entdecken zeigt der Knopf dessen Symbol.
 */
@Composable
internal fun LibrarySwitcher(own: List<BaseItem>, current: String?, discovering: Boolean, modifier: Modifier, onLibrary: (String) -> Unit, onDiscover: () -> Unit) {
    MenuButton(if (discovering) JcIcons.Sparkle else JcIcons.Layers, stringResource(R.string.library_switch), modifier) { close ->
        own.forEach { lib ->
            MenuItem(if (lib.collectionType == "boxsets") stringResource(R.string.collections) else lib.name ?: stringResource(R.string.library),
                !discovering && lib.id == current, FilterMenuSymbol.library(lib.collectionType)) { close(); onLibrary(lib.id) }
        }
        AppMenuDivider()
        AppMenuItem(stringResource(R.string.discover), { close(); onDiscover() }, icon = FilterMenuSymbol.discover, checked = discovering)
    }
}

/**
 * Kopfzeile einer Mediathek: Titel mit Zahl der Titel, Werkzeuge, Profil (bzw. Zurueck auf einer geoeffneten Bibliothek). Fernseher: wie Apple TV
 * (`TvPageHeader`, seit 1.2.78; vorher Titel und Zahl klein untereinander), die Werkzeuge in einer Glasleiste, das Profil steht in der Leiste oben.
 */
@Composable
internal fun LibraryHeader(title: String, subtitle: String?, pushed: Boolean, modifier: Modifier = Modifier, tools: (@Composable () -> Unit)?) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val nav = LocalNavigator.current
    // Fernseher: den Abstand zur Leiste bringt `modifier` mit (`TvGridPage`, sonst `tvPageTop`)
    if (layout.isTV) {
        TvPageHeader(title, subtitle, modifier) { if (tools != null) TvHeaderButtons { tools() } }
        return
    }
    // Titel, Pfeil, Werkzeuge und Profil auf der Hoehe der uebrigen Kopfzeilen (`PageHeader` der Reiter, `SubpageHeader` der Unterseiten): beim Wechsel
    // springt nichts. Bis 1.2.127 zog die Zahl unter dem Titel alles um ihre halbe Hoehe nach oben, und Unterseiten hatten eine eigene Schrift
    val style = if (pushed) MaterialTheme.typography.titleLarge else JcType.largeTitle
    val lead = with(LocalDensity.current) { (HEADER_ROW - style.lineHeight.toDp()) / 2 }.coerceAtLeast(0.dp)
    Row(
        modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(top = LocalChromeInsets.current.top)
            .padding(start = if (pushed) 4.dp + layout.side else layout.pad, end = layout.pad - 4.dp, top = 8.dp, bottom = 6.dp),
        // Auf dem Handy ruecken die Werkzeuge zusammen (jedes bringt 48 dp Trefferflaeche mit): bei 360 dp braucht der Titel den Platz
        horizontalArrangement = Arrangement.spacedBy(if (pushed) 4.dp else if (layout.isTablet) 8.dp else 0.dp),
    ) {
        if (pushed) BackArrowButton({ nav.pop() })
        Column(Modifier.weight(1f).padding(top = lead)) {
            HeaderTitle(title, style)
            // Die Zeile darunter steht immer, leer bis die Zahl kommt (bzw. in Entdecken ohne Seerr): sonst saesse der Titel bis dahin tiefer und
            // spraenge beim Laden und beim Wechsel zwischen Bibliothek und Entdecken
            Text(subtitle.orEmpty(), style = JcType.footnote.copy(fontWeight = FontWeight.Medium), color = theme.muted, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = if (subtitle == null) Modifier.clearAndSetSemantics { } else Modifier)
        }
        tools?.invoke()
        if (!pushed) {
            // Diese beiden stehen auf jeder Seite an derselben Stelle
            Row(horizontalArrangement = Arrangement.spacedBy(layout.headerGap)) {
                CastButton()
                ProfileButton()
            }
        }
    }
}

/** Hoehe der Knoepfe einer Kopfzeile: der Titel steht auf ihrer Mitte. */
private val HEADER_ROW = 48.dp

/** Untermenues von "Filter" (wie "Genre" und "A–Z" im Menue der Apple-App). */
private enum class FilterSub { GENRE, LETTERS }

/**
 * Menue "Filter": Ansicht (Alle, Ungesehen, Gesehen, Favoriten), darunter "Genre" und "A–Z" als Untermenue mit der aktuellen Wahl; "Filter zurücksetzen",
 * sobald etwas gefiltert ist (die Sortierung bleibt), auf dem Fernseher und solange "Läuft auf …" ueber der Reiterleiste steht: sonst haben Handy und Tablet
 * dafuer die Kapsel (Apple 116.1, `BottomCapsules`), die hinter ihr wartet. Die Buchstaben kommen aus dem Katalog der Abfrage ohne Buchstaben, also nur
 * solche mit Titeln (passend zu den uebrigen Filtern); das Untermenue steht von Anfang an da und zeigt bis dahin "Wird geladen …". Ein gewaehlter Buchstabe
 * bleibt darin, auch wenn ein weiterer Filter ihm gerade alle Titel nimmt; gibt es ohne Wahl gar keinen Buchstaben, fehlt das Untermenue. Zurueck aus einem
 * Untermenue steht der Fokus des Fernsehers wieder auf seinem Eintrag (`SubmenuState.from`).
 */
@Composable
private fun FilterMenu(store: LibraryStore, sub: SubmenuState<FilterSub>, close: () -> Unit) {
    val q = store.query
    val letters = store.letterMenu?.takeIf { it.base == q.withoutLetter }
    val allLetters = stringResource(R.string.letters_all)
    // Wie beim Oeffnen: endet die Wiedergabe dort, waehrend das Menue offen ist, verschwindet kein Eintrag unter dem Finger
    val tv = LocalLayout.current.isTV
    val standing = LocalStandingCapsules.current
    val resets = remember { tv || standing.capsule == BottomCapsule.HANDOFF || standing.capsule == BottomCapsule.CAST }
    when (sub.sub) {
        null -> {
            Libraries.Filter.entries.forEach { f -> MenuItem(f.title, q.filter == f, FilterMenuSymbol.filter(f)) { close(); store.change(q.copy(filter = f)) } }
            val genres = q.genre != null || !store.genresLoaded || store.genres.isNotEmpty()
            val hasLetters = q.letter != null || letters?.letters?.isEmpty() != true
            if (genres || hasLetters) AppMenuDivider()
            if (genres) AppMenuItem(stringResource(R.string.genre), { sub.open(FilterSub.GENRE) }, FilterMenuSymbol.genre, detail = q.genre ?: stringResource(R.string.all_genres),
                next = true, startFocus = sub.from == FilterSub.GENRE)
            if (hasLetters) AppMenuItem(stringResource(R.string.letters), { sub.open(FilterSub.LETTERS) }, FilterMenuSymbol.letter, detail = q.letter ?: allLetters,
                next = true, startFocus = sub.from == FilterSub.LETTERS)
            if (resets && LibraryFilter.isFiltering(q)) {
                AppMenuDivider()
                AppMenuItem(stringResource(R.string.reset_filters), { close(); store.change(LibraryFilter.clearing(q)) }, FilterMenuSymbol.reset)
            }
        }
        FilterSub.GENRE -> {
            AppMenuItem(stringResource(R.string.back), { sub.back() }, JcIcons.ChevronLeft)
            AppMenuHeading(stringResource(R.string.genre))
            MenuItem(stringResource(R.string.all_genres), q.genre == null) { close(); store.change(q.copy(genre = null)) }
            if (!store.genresLoaded) AppMenuNote(stringResource(R.string.letters_loading))
            (store.genres + listOfNotNull(q.genre?.takeIf { it !in store.genres })).forEach { g -> MenuItem(g, q.genre == g) { close(); store.change(q.copy(genre = g)) } }
        }
        FilterSub.LETTERS -> {
            AppMenuItem(stringResource(R.string.back), { sub.back() }, JcIcons.ChevronLeft)
            AppMenuHeading(stringResource(R.string.letters))
            MenuItem(allLetters, q.letter == null) { close(); store.change(q.copy(letter = null)) }
            val shown = letters?.letters
            when {
                shown != null -> LibraryLetters.ordered(shown + listOfNotNull(q.letter)).forEach { l ->
                    MenuItem(l, q.letter == l) { close(); store.change(q.copy(letter = l)) }
                }
                letters?.failed == true -> AppMenuNote(stringResource(R.string.letters_failed))
                else -> AppMenuNote(stringResource(R.string.letters_loading))
            }
        }
    }
}

/**
 * Werkzeugknopf mit Menue (Bibliothek, Sortierung, Filter; "Liste und Filter" in Entdecken). `active`: eine Auswahl weicht vom Standard ab. `onClose`:
 * das Menue ist zu, ob mit einer Wahl, Zurueck oder einem Tipp daneben. `submenu`: die Untermenues des Menues (`AppMenu`).
 */
@Composable
internal fun MenuButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, active: Boolean = false, enabled: Boolean = true,
    submenu: SubmenuState<*>? = null, onOpen: () -> Unit = {}, onClose: () -> Unit = {}, items: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val close = { if (open) { open = false; onClose() } }
    Box {
        PlainIconButton(icon, label, { onOpen(); open = true }, modifier, enabled = enabled, selected = active)
        dev.jellycloud.player.design.AppMenu(open, close, title = label, submenu = submenu) { items(close) }
    }
}

/** Eintrag einer Wahl: der Haken an der gewaehlten; `icon` bleibt auch an ihr stehen (Apple 121.10). */
@Composable
internal fun MenuItem(title: String, checked: Boolean, icon: ImageVector? = null, onClick: () -> Unit) = AppMenuItem(title, onClick, icon, checked = checked)


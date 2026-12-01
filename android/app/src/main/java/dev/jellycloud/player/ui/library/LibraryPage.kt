package dev.jellycloud.player.ui.library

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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.Libraries
import dev.jellycloud.player.design.GlassIconButton
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.appearRise
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ProfileButton
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

// Reiter "Filme" und "Serien" und eine Bibliothek, die von der Startseite aus geoeffnet wird (Vorlage: LibraryTab, LibraryGridView der Apple-App):
// Raster, das seitenweise nachlaedt, Kopfzeile mit Zahl der Titel, Bibliothek wechseln, Sortierung, Filter und Genre, Ziehen zum Aktualisieren.

/** Erste Seite des Reiters Filme oder Serien: die Bibliotheken des Servers dieser Art, wechselbar. */
@Composable
fun LibraryTabPage(tab: MainTab) {
    val model = LocalAppModel.current
    val client by model.client.collectAsState()
    val c = client ?: return
    val title = if (tab == MainTab.SHOWS) "Serien" else "Filme"
    val views = retained("views") { mutableStateOf<List<BaseItem>?>(null) }
    val failed = retained("viewsFailed") { mutableStateOf<String?>(null) }
    val selected = retained("selected") { mutableStateOf<String?>(null) }
    suspend fun load() {
        try { views.value = c.getViews(); failed.value = null } catch (e: JellyfinError) {
            if (e.isUnauthorized) model.sessionExpired(c) else failed.value = e.message
        }
    }
    LaunchedEffect(c) { if (views.value == null) load() }
    val own = Libraries.own(views.value, if (tab == MainTab.SHOWS) Libraries.Tab.SHOWS else Libraries.Tab.MOVIES)
    val library = Libraries.pick(own, selected.value)
    when {
        library != null -> {
            val collections = library.collectionType == "boxsets"
            LibraryGrid(library.id, if (collections) "Kollektionen" else title, if (collections) "boxsets" else (library.collectionType ?: "movies"),
                pushed = false, libraries = own, onSelect = { selected.value = it })
        }
        else -> Column(Modifier.fillMaxSize()) {
            LibraryHeader(title, null, pushed = false) {}
            PageStatus(
                when {
                    failed.value != null -> PageState.Failed(title, failed.value.orEmpty()) { load() }
                    views.value != null -> PageState.Empty(title, if (tab == MainTab.SHOWS) JcIcons.Tv else JcIcons.Film, "Auf dem Server gibt es keine Bibliothek dieser Art.")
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
    libraries: List<BaseItem> = emptyList(),
    onSelect: (String) -> Unit = {},
) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    val theme = LocalTheme.current
    val client by model.client.collectAsState()
    val refresh by model.refresh.collectAsState()
    val c = client ?: return
    val store = retained("lib-$libraryId") { LibraryStore(Libraries.Query(libraryId, Libraries.includeTypes(kind))) }
    val grid = retained("grid-$libraryId") { LazyGridState() }
    val scope = rememberCoroutineScope()
    var pulling by remember { mutableStateOf(false) }
    suspend fun guarded(work: suspend () -> Unit) {
        try { work() } catch (e: JellyfinError) { if (e.isUnauthorized) model.sessionExpired(c) }
    }
    LaunchedEffect(c, refresh, store.query) {
        val key = "${c.userId}|$refresh|${store.query}"
        if (store.loadedKey != key) { store.loadedKey = key; guarded { store.reload(c) } }
        pulling = false
    }
    LaunchedEffect(c) { model.itemChanged.collect { id -> store.refreshItem(c, id) } }
    // Nach einer Wiedergabe nur die gespielten Titel und ihre Serien neu lesen (das Raster bleibt, wo es ist)
    val ended by model.playbackEndedTick.collectAsState()
    LaunchedEffect(c, ended) {
        if (store.seenEnded == null) { store.seenEnded = ended; return@LaunchedEffect }
        if (store.seenEnded == ended) return@LaunchedEffect
        store.seenEnded = ended
        model.lastPlayback?.let { done -> (done.itemIds + done.seriesIds).forEach { store.refreshItem(c, it) } }
    }
    // Nachladen, wenn das Ende des Rasters naht (20 Titel vorher)
    LaunchedEffect(grid, store) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.distinctUntilChanged().collect { last ->
            if (last >= store.items.size - 20) guarded { store.loadMore(c) }
        }
    }
    val cells = layout.grid()
    Column(Modifier.fillMaxSize()) {
        LibraryHeader(title, if (store.hasLoaded) Libraries.countLabel(store.total) else null, pushed) {
            if (libraries.size > 1) MenuButton(JcIcons.Layers, "Bibliothek wechseln") { close ->
                libraries.forEach { lib ->
                    MenuItem(if (lib.collectionType == "boxsets") "Kollektionen" else lib.name ?: "Bibliothek", lib.id == libraryId) { close(); onSelect(lib.id) }
                }
            }
            MenuButton(JcIcons.List, "Sortieren") { close ->
                Libraries.SORTS.forEach { s ->
                    MenuItem(s.name + if (store.query.sortBy == s.key) (if (store.query.descending) " ↓" else " ↑") else "", store.query.sortBy == s.key) {
                        close()
                        val desc = if (store.query.sortBy == s.key) !store.query.descending else s.descending
                        store.change(store.query.copy(sortBy = s.key, descending = desc))
                    }
                }
            }
            MenuButton(JcIcons.Settings, "Filter", active = store.query.filter != Libraries.Filter.ALL || store.query.genre != null, onOpen = {
                scope.launch { store.loadGenres(c) }
            }) { close ->
                Libraries.Filter.entries.forEach { f -> MenuItem(f.title, store.query.filter == f) { close(); store.change(store.query.copy(filter = f)) } }
                if (store.genres.isNotEmpty()) {
                    HorizontalDivider(color = theme.line2, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    MenuItem("Alle Genres", store.query.genre == null) { close(); store.change(store.query.copy(genre = null)) }
                    store.genres.forEach { g -> MenuItem(g, store.query.genre == g) { close(); store.change(store.query.copy(genre = g)) } }
                }
            }
        }
        val insets = LocalChromeInsets.current
        Box(Modifier.weight(1f)) {
            when {
                !store.hasLoaded && store.error == null -> PageStatus(PageState.Loading)
                store.error != null && store.items.isEmpty() -> PageStatus(PageState.Failed(title, store.error.orEmpty()) { guarded { store.reload(c) } })
                store.items.isEmpty() -> PageStatus(
                    if (store.query.filter != Libraries.Filter.ALL || store.query.genre != null)
                        PageState.Empty("Nichts gefunden", JcIcons.Search, "Für diese Auswahl gibt es keine Titel.")
                    else PageState.Empty(title, if (kind == "tvshows") JcIcons.Tv else JcIcons.Film, "In dieser Bibliothek sind keine Titel."),
                )
                else -> PullToRefreshBox(isRefreshing = pulling, onRefresh = { pulling = true; model.refreshAll() }) {
                    LazyVerticalGrid(
                        GridCells.Fixed(cells.columns), state = grid, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = layout.pad, end = layout.pad, top = 8.dp, bottom = insets.bottom + 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(layout.gap), verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        itemsIndexed(store.items, key = { _, it -> it.id }) { i, item ->
                            dev.jellycloud.player.ui.detail.WithItemActions(item) { long ->
                                PosterCard(item, Modifier.appearRise(i, limit = cells.columns * 3), width = cells.cell, onLongClick = long,
                                    onClick = { nav.push(Page.Detail(item.id, item.cardTitle)) })
                            }
                        }
                        if (store.canLoadMore || (store.isLoading && store.hasLoaded)) item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(24.dp), color = theme.muted, strokeWidth = 2.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Kopfzeile einer Mediathek: Titel mit Zahl der Titel, Werkzeuge, Profil (bzw. Zurueck auf einer geoeffneten Bibliothek). */
@Composable
private fun LibraryHeader(title: String, subtitle: String?, pushed: Boolean, tools: @Composable () -> Unit) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val nav = LocalNavigator.current
    Row(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(top = LocalChromeInsets.current.top)
            .padding(start = if (pushed) layout.pad - 4.dp else layout.pad, end = layout.pad - 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (pushed) GlassIconButton(JcIcons.ChevronLeft, "Zurück", { nav.pop() }, size = 42.dp, iconSize = 21.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = if (pushed) JcType.title2 else JcType.largeTitle, color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() })
            if (subtitle != null) Text(subtitle, style = JcType.footnote.copy(fontWeight = FontWeight.Medium), color = theme.muted)
        }
        tools()
        if (!pushed) ProfileButton()
    }
}

/** Werkzeugknopf mit Menue (Bibliothek, Sortierung, Filter). `active`: eine Auswahl weicht vom Standard ab. */
@Composable
private fun MenuButton(icon: ImageVector, label: String, active: Boolean = false, onOpen: () -> Unit = {}, items: @Composable (close: () -> Unit) -> Unit) {
    val theme = LocalTheme.current
    var open by remember { mutableStateOf(false) }
    Box {
        GlassIconButton(icon, label, { onOpen(); open = true }, size = 42.dp, iconSize = 20.dp, selected = active)
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(22.dp), containerColor = theme.surface2) { items { open = false } }
    }
}

@Composable
private fun MenuItem(title: String, checked: Boolean, onClick: () -> Unit) {
    val theme = LocalTheme.current
    DropdownMenuItem(
        text = { Text(title, style = JcType.body, color = theme.text, maxLines = 1) },
        trailingIcon = { if (checked) Icon(JcIcons.Check, null, tint = theme.text, modifier = Modifier.size(18.dp)) },
        onClick = onClick,
    )
}

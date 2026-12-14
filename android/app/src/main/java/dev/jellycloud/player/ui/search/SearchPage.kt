package dev.jellycloud.player.ui.search

import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.ResultSwapRule
import dev.jellycloud.player.core.SearchStatus
import dev.jellycloud.player.design.PlainIconButton
import dev.jellycloud.player.design.SearchField
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.RiseRule
import dev.jellycloud.player.design.gridRise
import dev.jellycloud.player.design.rememberGridRise
import dev.jellycloud.player.ui.detail.WithItemActions
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ProfileButton
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import androidx.compose.ui.semantics.heading
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.ui.seerr.SeerrPosterCard
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

// Suche (Vorlage: SearchView.swift der Apple-App, search-status.js der Windows-App): das Suchfeld ist die Kopfzeile; gesucht wird, wenn die Eingabe
// 350 ms ruht; die Treffer der Mediathek stehen als Raster wie die Bibliothek und bleiben stehen, bis die neue Suche antwortet (kein Flackern).
// Ohne Treffer der Hinweis der ganzen Seite nach `SearchStatus.resolve`. Die Titel, die es noch nicht gibt (Seerr, "Nicht in der Bibliothek"),
// kommen mit K11 unter die Treffer (`SearchStatus.requestable`).

class SearchStore {
    var text by mutableStateOf("")
    var results by mutableStateOf(emptyList<BaseItem>())
        private set
    /** Treffer von Seerr (leer ohne Seerr oder wenn Seerr nicht antwortet). */
    var seerrResults by mutableStateOf(emptyList<SeerrResult>())
        private set
    /**
     * Der Suchtext, zu dem `results` bzw. `seerrResults` gehoeren (Apple `resultsTerm`, `seerrTerm`; Build 115.5): die Identitaet der Treffer. Andere
     * Treffer sind ein neuer Inhalt, alle Karten treten gemeinsam auf und das Raster beginnt oben; bis dahin bleiben die alten stehen (kein Ausblenden
     * beim Tippen).
     */
    var resultsTerm by mutableStateOf<String?>(null)
        private set
    var seerrTerm by mutableStateOf<String?>(null)
        private set
    /** Was es in der Bibliothek (noch) nicht gibt: zum Anfragen. */
    val requestable: List<SeerrResult> get() = SearchStatus.requestable(seerrResults, results)
    var searching by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Der Text der letzten abgeschlossenen Suche: nur fuer ihn gelten "Keine Ergebnisse" und ein Fehler. */
    var answered by mutableStateOf<String?>(null)
        private set
    /** Wofuer zuletzt gesucht wurde (Profil, Text, Stand nach einer Wiedergabe): keine neue Suche bei jeder Rueckkehr von einer Detailseite. */
    var doneKey: String? = null
        private set

    val term: String get() = text.trim()
    val status: SearchStatus.Status get() = SearchStatus.resolve(term, answered, searching, error)

    /** Sucht nach einer kurzen Ruhe der Eingabe; eine neue Eingabe bricht ab (die Treffer bleiben bis zur Antwort). Wirft nur bei 401. */
    suspend fun search(client: JellyfinClient, key: String, quiet: Boolean = true, seerr: SeerrClient? = null) {
        val term = term
        if (term.isEmpty()) {
            results = emptyList(); seerrResults = emptyList(); error = null; answered = term; doneKey = key
            resultsTerm = term; seerrTerm = term
            return
        }
        if (quiet) delay(SearchStatus.QUIET_MS)
        searching = true
        error = null
        try {
            coroutineScope {
                // Seerr daneben; scheitert es, fehlen nur seine Treffer
                val fromSeerr = async { seerr?.let { s -> try { s.search(term) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } } }
                try {
                    results = client.search(term, 60)
                } catch (e: JellyfinError) {
                    if (e.isUnauthorized) throw e
                    error = ConnectionTrouble.pageError(e, "Suche")
                    results = emptyList()
                }
                resultsTerm = term
                seerrResults = fromSeerr.await().orEmpty()
                seerrTerm = term
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            searching = false
        }
        // Erst jetzt gilt fuer diesen Text "keine Treffer" oder der Fehler; eine abgebrochene Suche beantwortet nichts
        answered = term
        doneKey = key
    }

    /** Ein Eintrag hat seinen Stand geaendert (gesehen, Favorit): einzeln ersetzen. */
    suspend fun refreshItem(client: JellyfinClient, id: String) {
        if (results.none { it.id == id }) return
        val fresh = try { client.getItem(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        results = results.map { if (it.id == id) fresh else it }
    }
}

@Composable
fun SearchPage() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    val theme = LocalTheme.current
    val client by model.client.collectAsState()
    val ended by model.playbackEndedTick.collectAsState()
    val c = client ?: return
    val store = retained("search") { SearchStore() }
    val grid = retained("searchGrid") { LazyGridState() }
    dev.jellycloud.player.ui.shell.TvTopOnBar(grid)
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    // Neu suchen, wenn sich der Text aendert, nach einer Wiedergabe (Stelle, Gesehen) und wenn Seerr (wieder) verbunden ist; nicht bei jeder
    // Rueckkehr von einer Detailseite
    val seerrConnection by model.seerr.connection.collectAsState()
    val seerrTick by model.seerr.requestsTick.collectAsState()
    val seerr = model.seerr.client.collectAsState().value.takeIf { seerrConnection.status == dev.jellycloud.player.app.SeerrHub.Status.CONNECTED }
    LaunchedEffect(c, store.text, ended, seerr, seerrTick) {
        val key = "${c.userId}|${seerr?.baseUrl}|$seerrTick|${store.term}|$ended"
        if (store.doneKey == key) return@LaunchedEffect
        try { store.search(c, key, quiet = store.doneKey?.substringBeforeLast('|') != key.substringBeforeLast('|'), seerr = seerr) } catch (e: JellyfinError) {
            if (e.isUnauthorized) model.sessionExpired(c)
        }
    }
    dev.jellycloud.player.ui.shell.CollectInStack("itemChanged", c, model.itemChanged) { id -> store.refreshItem(c, id) }
    // Reiter Suche erneut gewaehlt (auf seiner ersten Seite): das Suchfeld bekommt den Fokus
    LaunchedEffect(nav) {
        snapshotFlow { nav.reselect to nav.tab }.drop(1).distinctUntilChanged().collect { (_, tab) ->
            if (tab == MainTab.SEARCH) runCatching { focus.requestFocus() }
        }
    }
    // Kurzbefehl "Suche" am App-Symbol: Fokus ins Feld, die Tastatur erscheint (auch wenn diese Seite erst mit dem Wechsel auf den Reiter entstand;
    // ein Bild warten, bis das Feld steht)
    LaunchedEffect(nav) {
        snapshotFlow { nav.searchRequest }.collect { n ->
            if (n <= nav.searchHandled) return@collect
            nav.searchHandled = n
            withFrameNanos { }
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }
    // Ziehen in den Treffern (Finger, Maus) schliesst die Tastatur. Nur das Ziehen: der Fokus der Fernbedienung rollt das Raster auch, und bis 1.2.68
    // nahm ihm jedes Rollen den Fokus (auf dem Fernseher lag er danach nirgends, Plan-Apple-B118 TV1)
    LaunchedEffect(grid) {
        grid.interactionSource.interactions.collect { if (it is DragInteraction.Start) { keyboard?.hide(); focusManager.clearFocus() } }
    }

    val searchTitle = stringResource(R.string.tab_search)
    Column(Modifier.fillMaxSize()) {
        Row(
            // Fuer TalkBack die Ueberschrift der Seite ("Suche"; das Feld selbst traegt seine eigene Beschriftung); Fernseher: unter der oberen Leiste
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(top = LocalChromeInsets.current.top)
                .semantics { heading(); contentDescription = searchTitle }
                .padding(start = layout.pad, end = layout.pad - 4.dp, top = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SearchField(
                store.text, { store.text = it }, stringResource(R.string.search_hint),
                Modifier.weight(1f).focusRequester(focus), label = stringResource(R.string.tab_search),
                trailing = if (store.text.isEmpty()) null else {
                    { PlainIconButton(JcIcons.Close, stringResource(R.string.search_clear), { store.text = "" }) }
                },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); focusManager.clearFocus() }),
            )
            ProfileButton()
        }
        val insets = LocalChromeInsets.current
        val cells = layout.grid()
        val requestable = store.requestable
        // Andere Treffer: das Raster beginnt oben (vor dem Messen angefordert, nicht beim ersten und nicht bei denselben Treffern; Apple 115.5)
        val lastTerm = remember { arrayOf(store.resultsTerm) }
        val toTop = ResultSwapRule.scrollsToTop(lastTerm[0], store.resultsTerm)
        SideEffect {
            if (toTop) grid.requestScrollToItem(0)
            lastTerm[0] = store.resultsTerm
        }
        val shownTerm = store.resultsTerm
        val seerrTerm = store.seerrTerm
        Box(Modifier.weight(1f)) {
            if (store.term.isNotEmpty() && (store.results.isNotEmpty() || requestable.isNotEmpty())) {
                // Zwei Raster in einem: die Treffer der Mediathek, darunter die bei Seerr (nach der Ueberschrift, eine Zeile); jedes tritt mit seinem
                // eigenen Bestand auf, die von Seerr nach denen der Mediathek
                val artwork = LocalArtwork.current
                val results = store.results
                val libraryRise = rememberGridRise(grid, cells, shownTerm, results.size) { i -> results.getOrNull(i)?.let { artwork?.poster(it, maxWidth = 400)?.url } }
                val seerrRise = rememberGridRise(grid, cells, seerrTerm, requestable.size) { i -> requestable.getOrNull(i)?.let { SeerrClient.imageUrl("w342", it.posterPath) } }
                val seerrFirstRow = if (results.isEmpty()) 0 else RiseRule.gridRow(results.size - 1, cells.columns) + 2
                LazyVerticalGrid(
                    GridCells.Fixed(cells.columns), state = grid, modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = layout.pad, end = layout.pad, top = 8.dp, bottom = insets.bottom + 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(layout.gap), verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    // Der Suchtext gehoert zur Kennung der Karte: ein Titel, der schon unter dem vorigen Text stand, steht nicht sofort da, waehrend die
                    // uebrigen aufsteigen (Apple 115.5)
                    itemsIndexed(store.results, key = { _, it -> "$shownTerm|${it.id}" }) { i, item ->
                        WithItemActions(item) { long ->
                            PosterCard(item, Modifier.gridRise(libraryRise, i), width = cells.cell, onLongClick = long,
                                onClick = { nav.push(Page.Detail(item.id, item.cardTitle)) })
                        }
                    }
                    // Was es in der Bibliothek nicht gibt: dasselbe Raster und dieselbe Karte, mit dem Stand bei Seerr
                    if (requestable.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "seerrHead") {
                            Column(Modifier.padding(top = if (store.results.isEmpty()) 0.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.search_not_in_library), style = JcType.rowTitle, color = theme.text, modifier = Modifier.semantics { heading() })
                                Text(stringResource(R.string.search_request_seerr), style = JcType.footnote, color = theme.muted)
                            }
                        }
                        itemsIndexed(requestable, key = { _, r -> "seerr-$seerrTerm|${r.key}" }) { i, r ->
                            SeerrPosterCard(r, Modifier.gridRise(seerrRise, i, seerrFirstRow), width = cells.cell) {
                                nav.push(Page.SeerrTitle(r.mediaType, r.id, r.title))
                            }
                        }
                    }
                    // Ein Fehler, waehrend Treffer dastehen, steht klein darunter
                    store.error?.let { e ->
                        item(span = { GridItemSpan(maxLineSpan) }) { Text(e, style = JcType.footnote, color = theme.muted) }
                    }
                }
            } else {
                when (val s = store.status) {
                    SearchStatus.Status.Prompt -> PageStatus(PageState.Empty(stringResource(R.string.tab_search), JcIcons.Search, stringResource(R.string.search_prompt)))
                    SearchStatus.Status.Loading -> PageStatus(PageState.Loading)
                    is SearchStatus.Status.Failed -> PageStatus(PageState.Failed(stringResource(R.string.tab_search), s.message) {
                        try { store.search(c, "${c.userId}|${store.term}|$ended", quiet = false) } catch (e: JellyfinError) { if (e.isUnauthorized) model.sessionExpired(c) }
                        store.error
                    })
                    is SearchStatus.Status.NoResults -> PageStatus(PageState.NoResults(s.term))
                }
            }
        }
    }
}

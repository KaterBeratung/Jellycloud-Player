package dev.jellycloud.player.ui.search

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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.FreshAnswers
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.ResultSwapRule
import dev.jellycloud.player.core.SearchStatus
import dev.jellycloud.player.design.CardFocusList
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
import dev.jellycloud.player.design.cardFocusList
import dev.jellycloud.player.design.cardFocusSlot
import dev.jellycloud.player.design.fadesUnderHeader
import dev.jellycloud.player.design.gridRise
import dev.jellycloud.player.design.rememberGridRise
import dev.jellycloud.player.ui.detail.WithItemActions
import dev.jellycloud.player.ui.cast.CastButton
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.OnReselect
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.ProfileButton
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import androidx.compose.ui.semantics.heading
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.ui.seerr.SeerrExpired
import dev.jellycloud.player.ui.seerr.SeerrPosterCard
import dev.jellycloud.player.ui.seerr.retryResult

// Suche (Vorlage: SearchView.swift der Apple-App, search-status.js der Windows-App): das Suchfeld ist die Kopfzeile; gesucht wird, wenn die Eingabe
// 350 ms ruht; die Treffer der Mediathek stehen als Raster wie die Bibliothek und bleiben stehen, bis die neue Suche antwortet (kein Flackern).
// Ohne Treffer der Hinweis der ganzen Seite nach `SearchStatus.resolve`. Die Titel, die es noch nicht gibt (Seerr, "Nicht in der Bibliothek"),
// stehen unter den Treffern (`SearchStatus.requestable`).

class SearchStore {
    var text by mutableStateOf("")
    var results by mutableStateOf(emptyList<BaseItem>())
        private set
    /** Treffer von Seerr (leer ohne Seerr oder wenn es zu diesem Text nie antwortete). */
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
    /** Woran die Frage an Seerr scheiterte (null: beantwortet oder nicht gefragt). */
    var seerrError by mutableStateOf<SeerrError?>(null)
        private set
    /** Der Text der letzten abgeschlossenen Suche: nur fuer ihn gelten "Keine Ergebnisse" und ein Fehler. */
    var answered by mutableStateOf<String?>(null)
        private set
    /**
     * Wofuer die Treffer stehen (Profil, Text, Seerr, Stand nach einer Wiedergabe): keine neue Suche bei jeder Rueckkehr von einer Detailseite. null, solange
     * eine Suche laeuft: bricht sie ab, ist wieder zu suchen.
     */
    var doneKey by mutableStateOf<String?>(null)
        private set
    /** Bis zu welchem Aktualisieren der App (`AppModel.refresh`) die Treffer gelten. */
    var refreshed by mutableIntStateOf(0)
        private set
    /** Nur die juengste Suche zaehlt: "Erneut versuchen" laeuft neben einer neuen Eingabe weiter. */
    private var run = 0
    private val answers = FreshAnswers()

    val term: String get() = text.trim()
    val status: SearchStatus.Status get() = SearchStatus.resolve(term, answered, searching, error)

    /**
     * Sucht nach einer kurzen Ruhe der Eingabe; eine neue Eingabe bricht ab (die Treffer bleiben bis zur Antwort, und zum selben Text auch nach einem Fehler).
     * `seerr` null: nicht fragen; `hasSeerr`: eingerichtet, aber gerade nicht zu fragen. `seerrRefused`: was Seerr ablehnte (`SeerrHub.refused`). `refused`:
     * wartet nach einem 401 der Mediathek ab, ob die Anmeldung noch gilt (`AppModel.refused`): der Grund, den die Seite nennt, oder null, wenn sie abgelaufen
     * ist. Zur selben Suche (`key`) mit einem neueren `refresh` laedt sie still nach: kein Laden, und was dabei nicht kommt, aendert nichts (beim naechsten
     * Mal wieder).
     */
    suspend fun search(
        client: JellyfinClient, key: String, quiet: Boolean = true, seerr: SeerrClient? = null, hasSeerr: Boolean = seerr != null, seerrRefused: (SeerrClient, Exception) -> Unit = { _, _ -> },
        refused: suspend (JellyfinError) -> JellyfinError? = { it }, refresh: Int = refreshed,
    ) {
        val mine = ++run
        val term = term
        val silent = doneKey == key && refresh != refreshed
        if (term.isEmpty()) {
            results = emptyList(); seerrResults = emptyList(); error = null; seerrError = null; answered = term; doneKey = key; refreshed = refresh
            resultsTerm = term; seerrTerm = term; searching = false
            return
        }
        try {
            if (quiet) delay(SearchStatus.QUIET_MS)
            if (!silent) { searching = true; doneKey = null }
            coroutineScope {
                val fromSeerr = seerr?.let { s ->
                    async { try { s.search(term) to null } catch (e: SeerrError) { null to e } }
                }
                val found = try { answers.current { client.search(term, 60) } to null } catch (e: JellyfinError) { null to (refused(e) ?: return@coroutineScope) }
                if (mine == run && !(silent && found.second != null)) {
                    results = found.first ?: if (resultsTerm == term) results else emptyList()
                    error = found.second?.let { ConnectionTrouble.pageError(it, "Suche") }
                    resultsTerm = term
                }
                val (hits, failure) = fromSeerr?.await() ?: (null to null)
                if (seerr != null && failure != null) seerrRefused(seerr, failure)
                if (failure?.isNetworkProblem == true) ConnectionTrouble.noteTrouble(ConnectionTrouble.current, "Suche: Seerr: ${failure.message}")
                if (mine == run && !(silent && failure != null)) {
                    seerrResults = hits ?: if (hasSeerr && seerrTerm == term) seerrResults else emptyList()
                    seerrError = failure
                    seerrTerm = term
                    // Erst jetzt gilt fuer diesen Text "keine Treffer" oder der Fehler; eine abgebrochene Suche beantwortet nichts
                    answered = term
                    doneKey = key
                    if (!silent || found.second == null) refreshed = refresh
                }
            }
        } finally {
            if (mine == run) searching = false
        }
    }

    /**
     * Ein Eintrag hat seinen Stand geaendert (gesehen, Favorit): seine Karte zeigt ihn, bei einer Serie auch die Karten ihrer Folgen. Dazu die der
     * Kollektionen: sie zaehlen ihre ungesehenen Titel, und welche den Eintrag enthaelt, weiss nur der Server.
     */
    suspend fun refreshItem(client: JellyfinClient, id: String) {
        answers.changed()
        val shown = results.filter { it.id == id || it.seriesId == id || it.isCollection }.map { it.id }
        val fresh = try { client.itemsInOrder(shown) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        results = results.map { old -> fresh.firstOrNull { it.id == old.id } ?: old }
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
    // Fernseher: geht beim stillen Nachladen der Treffer mit dem Fokus (jetzt in der Mediathek), bekommt ihn die Karte an seinem Platz (Apple 115.6)
    val cards = if (layout.isTV) retained("searchCards") { CardFocusList() } else null
    dev.jellycloud.player.ui.shell.TvTopOnBar(grid)
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    // Neu suchen, wenn sich der Text aendert, nach einer Wiedergabe (Stelle, Gesehen) und wenn Seerr (wieder) verbunden ist; nicht bei jeder
    // Rueckkehr von einer Detailseite. Nur eine Eingabe wartet auf ihre Ruhe
    val seerrStatus = model.seerr.connection.collectAsState().value.status
    val seerrTick by model.seerr.requestsTick.collectAsState()
    val refresh by model.refresh.collectAsState()
    val seerr = model.seerr.client.collectAsState().value.takeIf { seerrStatus == SeerrHub.Status.CONNECTED }
    val hasSeerr = seerrStatus != SeerrHub.Status.NONE
    val searchKey = "${c.userId}|${seerr?.baseUrl ?: hasSeerr}|$seerrTick|${store.term}|$ended"
    suspend fun search(quiet: Boolean) = store.search(c, searchKey, quiet, seerr, hasSeerr, model.seerr::refused, { model.refused(c, it) }, refresh)
    LaunchedEffect(c, searchKey) { if (store.doneKey != searchKey) search(quiet = store.answered != store.term) }
    // Neues beim Server, Rueckkehr in die App: die offene Suche laedt still nach wie jede Seite, sobald die uebrige Suche fertig ist
    val done = store.doneKey == searchKey
    LaunchedEffect(c, done, refresh) { if (done && store.refreshed != refresh) search(quiet = false) }
    // Warum die Treffer von Seerr fehlen oder nicht neu sind (bis 1.2.128 stand davon nichts da); null: nichts zu sagen
    val unreachable = stringResource(R.string.seerr_unreachable)
    val expired = stringResource(R.string.seerr_expired)
    fun seerrTrouble(status: SeerrHub.Status): String? = when (status) {
        SeerrHub.Status.UNREACHABLE -> unreachable
        SeerrHub.Status.UNAUTHORIZED -> expired
        SeerrHub.Status.CONNECTED -> store.seerrError?.let { e ->
            val message = e.message.orEmpty()
            if (e.isNetworkProblem) unreachable else if ("Seerr" in message) message else "Seerr: $message"
        }
        SeerrHub.Status.NONE, SeerrHub.Status.CHECKING -> null
    }
    val trouble = seerrTrouble(seerrStatus)
    val signInAgain = seerrStatus == SeerrHub.Status.UNAUTHORIZED
    /** "Erneut versuchen": antwortet Seerr nicht, zuerst danach sehen. Ist es wieder da, sucht die Seite von selbst neu (`searchKey`). */
    suspend fun again(): String? {
        if (seerrStatus == SeerrHub.Status.UNREACHABLE) {
            model.seerr.check()
            if (model.seerr.isConnected) return null
        }
        if (seerr != null || store.error != null) search(quiet = false)
        return model.seerr.retryResult(store.error ?: seerrTrouble(model.seerr.connection.value.status), layout.isTV)
    }
    dev.jellycloud.player.ui.shell.CollectInStack("itemChanged", c, model.itemChanged) { id -> store.refreshItem(c, id) }
    // Reiter Suche erneut gewaehlt (auf seiner ersten Seite): das Suchfeld bekommt den Fokus
    OnReselect { runCatching { focus.requestFocus() } }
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
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(layout.headerGap),
        ) {
            SearchField(
                store.text, { store.text = it }, stringResource(R.string.search_hint),
                Modifier.weight(1f).focusRequester(focus), label = stringResource(R.string.tab_search),
                trailing = if (store.text.isEmpty()) null else {
                    { PlainIconButton(JcIcons.Close, stringResource(R.string.search_clear), { store.text = "" }) }
                },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                // Fernseher: nur die Tastatur geht zu, der Fokus bleibt im Feld (ohne ihn begaenne der naechste Druck oben in der Leiste)
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); if (!layout.isTV) focusManager.clearFocus() }),
            )
            CastButton()
            ProfileButton()
        }
        val insets = LocalChromeInsets.current
        val cells = layout.grid()
        val requestable = store.requestable
        // Andere Treffer: das Raster beginnt oben (vor dem Messen angefordert, nicht beim ersten und nicht bei denselben Treffern; Apple 115.5)
        val lastTerm = remember { arrayOf(store.resultsTerm) }
        val toTop = ResultSwapRule.scrollsToTop(lastTerm[0], store.resultsTerm)
        SideEffect {
            if (toTop) { grid.requestScrollToItem(0); cards?.forgetPlace() }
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
                    GridCells.Fixed(cells.columns), state = grid,
                    modifier = Modifier.fillMaxSize().fadesUnderHeader(grid).cardFocusList(cards, results.map { it.id } + requestable.map { it.key }),
                    contentPadding = PaddingValues(start = layout.pad, end = layout.pad, top = 8.dp, bottom = insets.bottom + 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(layout.gap), verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    // Der Suchtext gehoert zur Kennung der Karte: ein Titel, der schon unter dem vorigen Text stand, steht nicht sofort da, waehrend die
                    // uebrigen aufsteigen (Apple 115.5)
                    itemsIndexed(store.results, key = { _, it -> "$shownTerm|${it.id}" }) { i, item ->
                        WithItemActions(item) { long ->
                            PosterCard(item, Modifier.gridRise(libraryRise, i).cardFocusSlot(cards, item.id, i), width = cells.cell, onLongClick = long,
                                onClick = { nav.push(Page.Detail.of(item)) })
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
                            SeerrPosterCard(r, Modifier.gridRise(seerrRise, i, seerrFirstRow).cardFocusSlot(cards, r.key, results.size + i), width = cells.cell) {
                                nav.push(Page.SeerrTitle(r.mediaType, r.id, r.title))
                            }
                        }
                    }
                    // Ein Fehler, waehrend Treffer dastehen, steht klein darunter
                    for (e in listOfNotNull(store.error, trouble.takeUnless { signInAgain })) {
                        item(span = { GridItemSpan(maxLineSpan) }) { Text(e, style = JcType.footnote, color = theme.muted) }
                    }
                    if (signInAgain) item(span = { GridItemSpan(maxLineSpan) }, key = "seerrExpired") { SeerrExpired(inline = true) }
                }
            } else {
                // Solange Seerr prueft oder die Suche dazu noch aussteht, hiesse es sonst schon "Keine Ergebnisse"
                val pending = store.term.isNotEmpty() && (seerrStatus == SeerrHub.Status.CHECKING || store.doneKey != searchKey)
                when (val s = if (pending) SearchStatus.Status.Loading else store.status) {
                    SearchStatus.Status.Prompt -> PageStatus(PageState.Empty(stringResource(R.string.tab_search), JcIcons.Search, stringResource(R.string.search_prompt)))
                    SearchStatus.Status.Loading -> PageStatus(PageState.Loading)
                    is SearchStatus.Status.Failed -> PageStatus(PageState.Failed(stringResource(R.string.tab_search), s.message, ::again))
                    // "Prüfe die Schreibweise" gilt nur, wenn auch Seerr geantwortet hat
                    is SearchStatus.Status.NoResults -> when {
                        trouble == null -> PageStatus(PageState.NoResults(s.term))
                        signInAgain -> SeerrExpired()
                        else -> PageStatus(PageState.Failed(stringResource(R.string.no_results), trouble, ::again))
                    }
                }
            }
        }
    }
}

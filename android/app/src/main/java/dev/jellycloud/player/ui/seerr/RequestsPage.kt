package dev.jellycloud.player.ui.seerr

import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.R
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.SideEffect
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.ColumnScope
import dev.jellycloud.player.design.TvHeaderButtons
import dev.jellycloud.player.design.TvPageHeader
import dev.jellycloud.player.design.TvPageHeaderGap
import dev.jellycloud.player.ui.cast.CastButton
import dev.jellycloud.player.ui.shell.TvGridPage
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.SeerrRequest
import dev.jellycloud.player.core.SeerrRequests
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.core.SeerrState
import dev.jellycloud.player.design.PlainIconButton
import dev.jellycloud.player.design.AppMenuDivider
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.CardFocusList
import dev.jellycloud.player.design.ErrorText
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.LocalRetryCapsule
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.gridFooter
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.Segmented
import dev.jellycloud.player.design.gridRise
import dev.jellycloud.player.design.rememberGridRise
import dev.jellycloud.player.design.cardFocusList
import dev.jellycloud.player.design.cardFocusSlot
import dev.jellycloud.player.design.fadesUnderHeader
import dev.jellycloud.player.design.ConfirmDialog
import dev.jellycloud.player.ui.library.MenuButton
import dev.jellycloud.player.ui.library.MenuItem
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import dev.jellycloud.player.ui.shell.LocalEntry
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.OnReselect
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.PageHeader
import dev.jellycloud.player.ui.shell.ProfileButton
import dev.jellycloud.player.ui.shell.loadInStack
import dev.jellycloud.player.ui.shell.rememberPageScope
import dev.jellycloud.player.ui.shell.retained
import dev.jellycloud.player.ui.shell.standingCapsuleSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// Reiter Anfragen (Vorlage: RequestsView.swift der Apple-App, seerr-requests.js): die Anfragen als Plakate mit ihrem Stand, neueste zuerst, seitenweise;
// "Offen" und "Abgeschlossen"; wer alle sehen darf, waehlt zwischen den eigenen und allen. Langes Druecken zeigt, was man mit einer Anfrage tun darf
// (allein nach den Rechten; entscheiden tut Seerr), Ablehnen, Zurueckziehen und Entfernen erst nach einer Rueckfrage. Antippen oeffnet den Titel:
// in der Mediathek, wenn er da ist, sonst bei Seerr. Ohne Seerr der Weg in die Einstellungen.

class RequestsStore {
    val paging = SeerrRequests.Paging()
    var requests by mutableStateOf(emptyList<SeerrRequest>())
        private set
    var loading by mutableStateOf(false)
        private set
    var hasLoaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var chosenFilter by mutableStateOf(SeerrRequests.Filter.OPEN)
    private var chosenAll by mutableStateOf(false)
    /** Offen oder abgeschlossen; `all`: die Anfragen aller statt der eigenen. Mit einer anderen Wahl ist `actionError` erledigt. */
    var filter: SeerrRequests.Filter
        get() = chosenFilter
        set(value) { if (value != chosenFilter) { chosenFilter = value; actionError = null } }
    var all: Boolean
        get() = chosenAll
        set(value) { if (value != chosenAll) { chosenAll = value; actionError = null } }
    /**
     * Rueckfrage vor einer Aktion und der Grund, warum die letzte scheiterte: beides steht nach dem Drehen noch da (bis 1.2.127 war es fort). Der Grund geht
     * mit dem Verlassen der Seite.
     */
    var confirm by mutableStateOf<Pair<SeerrRequest, SeerrRequests.Action>?>(null)
    var actionError by mutableStateOf<String?>(null)
    /** Titel der Anfragen (die Liste nennt nur Art und Nummer), je "Art-Nummer". */
    val media = mutableStateMapOf<String, SeerrResult>()
    /** Wessen Anfragen dastehen: das Konto bei Seerr und die Ansicht (`all`). */
    private var owner: Pair<Int, Boolean>? = null
    /** Weiterblaettern: nicht waehrend eines Ladens und nach einem Fehler erst wieder auf Zuruf (`retry`). */
    val canLoadMore: Boolean get() = hasLoaded && !loading && error == null && paging.hasMore
    /** Der Nutzer hat eben selbst eine Anfrage geaendert: die Mitteilungen merken sich den neuen Stand beim naechsten Laden sofort. */
    var afterAction = false
    /** Zaehlt die abgeschlossenen Ladevorgaenge: das Weiterblaettern bemerkt so auch eine Seite, die der Anzeige nichts bringt. */
    var loads by mutableIntStateOf(0)
        private set
    /** Anfragen, an denen gerade eine Aktion laeuft: ein zweites Tippen zaehlt nicht. */
    val busy = HashSet<Int>()
    private var generation = 0
    /** Das letzte stille Neuladen kam nicht an: das naechste Weiterblaettern holt die Liste von vorn samt der naechsten Seite. */
    private var outdated = false

    fun shown(): List<SeerrRequest> = requests.filter { SeerrRequests.matches(it, filter) }

    /**
     * Schon beim Aufbau der Seite: die Anfragen eines anderen Kontos oder der anderen Ansicht gehen, kein Bild zeigt sie. null: gerade niemandes, nichts zu
     * vergessen. Bis 1.2.136 gingen sie erst mit dem Laden.
     */
    fun forOwner(who: Pair<Int, Boolean>?) {
        if (who == null || who == owner) return
        if (owner != null) clear()
        owner = who
    }

    /** Nach einem Fehler: die erste Seite neu, wenn noch nichts dasteht, sonst die naechste. */
    suspend fun retry(model: AppModel) {
        if (requests.isEmpty()) { reload(model); return }
        error = null
        loadMore(model)
    }

    /**
     * Erste Seite (neu); beim Neuladen so viel wie schon geladen war, damit nichts springt. Ergebnis: warum es nicht ging, sonst null. Eine geladene Liste
     * bleibt, auch eine leere, und die Seite zeigt keinen Fehler (wie die Mediathek).
     */
    suspend fun reload(model: AppModel): String? {
        val seerr = model.seerr.client.value ?: return null
        val account = model.seerr.owner?.account
        val mine = ++generation
        loading = true
        // Der alte Fehler geht mit dem neuen Versuch, wie in der Mediathek (bis 1.2.127 erst mit der Antwort: neu angemeldet, stand noch "abgelaufen" da)
        if (error != null) { error = null; if (requests.isEmpty()) hasLoaded = false }
        try {
            val userId = if (all) null else model.seerr.user.value?.id
            val page = seerr.requestPage(userId, 0, paging.reloadSize)
            if (mine != generation) return null
            paging.start(page)
            requests = paging.requests
            hasLoaded = true
            outdated = false
            resolveMedia(seerr)
            // Die eigenen Anfragen sind gerade geladen: die Mitteilungen gleichen damit ab (kein zweiter Abruf; Titel, die hier fehlen, holen sie selbst); nach
            // einer eigenen Aktion sofort, sonst mit Mindestabstand. Inzwischen ein anderes Konto: ihm gehoeren sie nicht
            if (!all && mine == generation && model.seerr.owner?.account == account) {
                val force = afterAction
                afterAction = false
                model.syncNotifications(force = force, own = page.requests.take(SeerrRequests.PAGE_SIZE), known = media.toMap())
            }
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: SeerrError) {
            model.seerr.refused(seerr, e)
            if (mine != generation) return null
            val reason = ConnectionTrouble.pageError(e, "Anfragen")
            if (hasLoaded) outdated = true else error = reason
            hasLoaded = true
            return reason
        } finally {
            if (mine == generation) { loading = false; loads++ }
        }
    }

    suspend fun loadMore(model: AppModel) {
        val seerr = model.seerr.client.value ?: return
        if (!canLoadMore) return
        val mine = generation
        loading = true
        try {
            val userId = if (all) null else model.seerr.user.value?.id
            // Nach einem gescheiterten Neuladen stimmt der Versatz nicht mehr (Neues kam oben dazu, Entferntes ist fort)
            val page = if (outdated) seerr.requestPage(userId, 0, paging.received + SeerrRequests.PAGE_SIZE)
                else seerr.requestPage(userId, paging.received, SeerrRequests.PAGE_SIZE)
            if (mine != generation) return
            if (outdated) paging.start(page) else paging.append(page)
            outdated = false
            requests = paging.requests
            resolveMedia(seerr)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SeerrError) {
            model.seerr.refused(seerr, e)
            if (mine == generation) error = ConnectionTrouble.pageError(e, "Anfragen")
        } finally {
            if (mine == generation) { loading = false; loads++ }
        }
    }

    /**
     * Titel, Jahr und Bild der gezeigten Anfragen, hoechstens sechs Abrufe zugleich; schon bekannte nicht noch einmal. Die der anderen Anzeige kommen mit ihr
     * (bis 1.2.128 holte jede Seite alle: weit zu blaettern dauerte).
     */
    suspend fun resolveMedia(seerr: SeerrClient) {
        val gate = Semaphore(6)
        val whose = owner
        val missing = shown().map { it.mediaType to it.tmdbId }.distinct().filter { (t, id) -> "$t-$id" !in media }
        coroutineScope {
            missing.map { (t, id) ->
                async { gate.withPermit { runCatching { seerr.media(t, id) }.getOrNull()?.takeIf { whose == owner }?.let { media["$t-$id"] = it } } }
            }.awaitAll()
        }
    }

    private fun clear() {
        paging.clear()
        requests = emptyList(); media.clear(); hasLoaded = false; error = null; actionError = null; confirm = null; outdated = false; generation++
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RequestsPage() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val connection by model.seerr.connection.collectAsState()
    val user by model.seerr.user.collectAsState()
    val tick by model.seerr.requestsTick.collectAsState()
    val store = retained("requests") { RequestsStore() }
    val grid = retained("requestsGrid") { LazyGridState() }
    // Fernseher: schliesst eine Aktion im Menue eine Anfrage ab (sie faellt aus "Offen"), geht der Fokus auf die Karte an ihrem Platz (Apple 115.6)
    val cards = if (layout.isTV) retained("requestsCards") { CardFocusList() } else null
    dev.jellycloud.player.ui.shell.TvTopOnBar(grid)
    val still = dev.jellycloud.player.design.LocalMotionReduced.current
    OnReselect { if (still) grid.scrollToItem(0) else grid.animateScrollToItem(0) }
    val scope = rememberCoroutineScope()
    // Eine Aktion an einer Anfrage laeuft zu Ende, auch wenn die Seite dabei verlassen wird
    val pageScope = rememberPageScope()
    val opening = remember { SeerrOpening(scope) }
    val entry = LocalEntry.current
    // Beim Drehen ist die Seite noch die oberste. Was erst nach dem Verlassen scheitert, steht bei der Rueckkehr da
    DisposableEffect(store) { onDispose { if (nav.top !== entry) store.actionError = null } }
    var pulling by remember { mutableStateOf(false) }
    val perms = user?.permissions
    val manage = SeerrState.canManageRequests(perms)

    val capsule = LocalRetryCapsule.current
    // Auch beim Aktualisieren der App (Rueckkehr, jede Viertelstunde, eine Meldung des Servers): bis 1.2.126 blieb die Liste, wie sie beim ersten Oeffnen war
    val refresh by model.refresh.collectAsState()
    // Zieht Seerr oder der Server um, ist es dasselbe Konto, und die Liste bleibt stehen
    val who = seerrAccount()?.let { it to store.all }
    remember(store, who) { who.also(store::forOwner) }
    val reload = loadInStack("requests", who?.let { listOf(it, tick, refresh) }) {
        val pulled = pulling
        store.reload(model)?.let { reason -> if (pulled && store.error == null) capsule?.invoke(reason) }
        pulling = false
    }
    loadInStack("requestTitles", store.filter) { model.seerr.client.value?.let { store.resolveMedia(it) } }
    // Weiterblaettern, wenn das Ende naht oder die gewaehlte Anzeige den Bildschirm nicht fuellt. `loads` gehoert dazu wie in "Entdecken": bringt eine Seite
    // der Anzeige nichts, ist sonst alles wie vor ihr, und "Offen" drehte bis 1.2.128 nach der zweiten Seite ohne Ende. Eine Seite laedt neben dem Beobachten:
    // haengt eine der vorigen Ansicht, blaettert die neue trotzdem weiter. Und sie laedt zu Ende, wenn man inzwischen anderswo ist: abgebrochen fehlten ihren
    // Karten Titel und Bild, bis neu geladen wurde
    LaunchedEffect(grid, store) {
        snapshotFlow {
            val count = store.shown().size
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            store.loads to (store.canLoadMore && (last >= count - 12 || count < SeerrRequests.FILL))
        }.collect { (_, wanted) -> if (wanted) pageScope.launch { store.loadMore(model) } }
    }
    // Eine andere Ansicht oder Anzeige beginnt oben
    val view = store.filter to store.all
    val lastView = remember { arrayOf(view) }
    SideEffect {
        if (lastView[0] != view) { grid.requestScrollToItem(0); cards?.forgetPlace() }
        lastView[0] = view
    }

    suspend fun perform(r: SeerrRequest, a: SeerrRequests.Action) {
        val seerr = model.seerr.client.value ?: return
        if (a == SeerrRequests.Action.SEASONS || a == SeerrRequests.Action.EDIT || !store.busy.add(r.id)) return
        store.actionError = null
        // Was der Nutzer hier selbst ausloest, meldet die App ihm nicht
        model.notifications.willChange(r.id)
        try {
            when (a) {
                SeerrRequests.Action.AVAILABLE -> r.seerrMediaId?.let { seerr.markAvailable(it, r.is4k, if (r.mediaType == "tv") r.seasons else emptyList()) }
                SeerrRequests.Action.APPROVE -> seerr.requestAction(r.id, "approve")
                SeerrRequests.Action.DECLINE -> seerr.requestAction(r.id, "decline")
                SeerrRequests.Action.RETRY -> seerr.requestAction(r.id, "retry")
                SeerrRequests.Action.WITHDRAW -> seerr.requestAction(r.id, "withdraw")
                SeerrRequests.Action.REMOVE -> seerr.requestAction(r.id, "remove")
                SeerrRequests.Action.SEASONS, SeerrRequests.Action.EDIT -> return
            }
        } catch (e: CancellationException) { throw e } catch (e: SeerrError) {
            store.actionError = SeerrRequests.refusal(e)
            model.seerr.refused(seerr, e)
        } finally { store.busy.remove(r.id) }
        // Auch nach einem Fehler neu laden: dann ist der Stand oft ein anderer als gezeigt
        store.afterAction = true
        model.seerr.requested(r.mediaType, r.tmdbId)
    }

    val tv = layout.isTV
    val both = SeerrState.canViewAllRequests(perms)
    // Recht entzogen: "Verwalten" schliesst (wie Apple und Windows). Sonst bliebe die Ansicht gewaehlt, ohne dass sie sich noch abwaehlen liesse
    LaunchedEffect(user?.id, both) { if (user != null && !both) store.all = false }
    val failed = store.error != null && store.requests.isEmpty()
    // Antwortet Seerr nicht, sagt es die Seite nur, wenn nichts dasteht: eine geladene Liste, auch eine leere, bleibt waehrend eines Aussetzers stehen
    val out = connection.status == SeerrHub.Status.UNREACHABLE && (!store.hasLoaded || failed)
    val ready = model.account.value?.seerr != null && connection.status != SeerrHub.Status.UNAUTHORIZED && !out && user != null
    val issues = ready && SeerrRequests.Issues.shows(perms)
    val shown = store.shown()
    val tabTitle = stringResource(R.string.tab_requests)
    val capsuleSpace = standingCapsuleSpace()
    val nothing = shown.isEmpty() && !store.paging.hasMore
    // `top`: Platz der Kopfzeile auf dem Fernseher (sie liegt dort ueber dem Raster, `TvGridPage`), sonst 0
    val content: @Composable ColumnScope.(Dp) -> Unit = { top ->
        val status = Modifier.weight(1f).padding(top = top)
        when {
            model.account.value?.seerr == null -> PageStatus(PageState.Action(stringResource(R.string.seerr_not_connected), JcIcons.Tray,
                stringResource(R.string.requests_connect_note), stringResource(R.string.seerr_connect)) { nav.push(Page.SeerrSettings) }, status)
            connection.status == SeerrHub.Status.UNAUTHORIZED -> SeerrExpired(status)
            out -> {
                // Derselbe Satz wie jede Seite ohne Verbindung (Apple 121.5, Entscheidung 2)
                val trouble = remember(connection) { ConnectionTrouble.current } // fragt das System nach dem Netz: einmal je Stand, nicht je Bild
                PageStatus(PageState.Failed(trouble.title, trouble.message) { model.seerr.check(); model.seerr.retryFailure }, status)
            }
            user == null -> PageStatus(PageState.Loading, status)
            else -> {
                // Fernseher: Ansicht und Anzeige als Knoepfe in der Kopfzeile (`RequestsTvHeader`). Auf dem Handy untereinander (nebeneinander wuerde
                // "Abgeschlossen" abgeschnitten), auf breiten Bildschirmen nebeneinander
                if (!tv) {
                    val filterControl = @Composable { m: Modifier -> Segmented(SeerrRequests.Filter.entries.map { it to it.title }, store.filter, { store.filter = it }, m) }
                    val scopeControl = @Composable { m: Modifier -> Segmented(listOf(false to stringResource(R.string.requests_mine), true to stringResource(R.string.requests_all)), store.all, { store.all = it }, m) }
                    if (both && layout.width >= 600.dp) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = layout.pad, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            filterControl(Modifier.weight(1f)); scopeControl(Modifier.weight(1f))
                        }
                    } else {
                        Column(Modifier.fillMaxWidth().padding(horizontal = layout.pad, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            filterControl(Modifier.fillMaxWidth())
                            if (both) scopeControl(Modifier.fillMaxWidth())
                        }
                    }
                    store.actionError?.let { ErrorText(it, Modifier.padding(horizontal = layout.pad, vertical = 4.dp)) }
                }
                val insets = LocalChromeInsets.current
                val cells = layout.grid()
                val inner = Modifier.padding(top = top)
                Box(Modifier.weight(1f)) {
                    when {
                        !store.hasLoaded -> PageStatus(PageState.Loading, inner)
                        failed -> PageStatus(PageState.Failed(stringResource(R.string.tab_requests), store.error.orEmpty()) { reload(); model.seerr.retryResult(store.error, tv) }, inner)
                        nothing -> PageStatus(PageState.Empty(
                            if (store.filter == SeerrRequests.Filter.OPEN) stringResource(R.string.requests_none_open) else stringResource(R.string.requests_none_done), JcIcons.Tray,
                            if (store.filter == SeerrRequests.Filter.OPEN) stringResource(R.string.requests_open_note) else stringResource(R.string.requests_done_note)), inner)
                        else -> PullToRefreshBox(isRefreshing = pulling, onRefresh = { pulling = true; scope.launch { reload() } }) {
                            val rise = rememberGridRise(grid, cells, store.filter to store.all, shown.size) { i ->
                                shown.getOrNull(i)?.let { r -> store.media["${r.mediaType}-${r.tmdbId}"]?.posterPath?.let { SeerrClient.imageUrl("w342", it) } }
                            }
                            LazyVerticalGrid(GridCells.Fixed(cells.columns), state = grid,
                                modifier = Modifier.fillMaxSize().then(if (tv) Modifier else Modifier.fadesUnderHeader(grid)).cardFocusList(cards, shown.map { it.id })
                                    .testTag("requestsGrid"),
                                contentPadding = PaddingValues(start = layout.pad, end = layout.pad, top = if (tv) top + TvPageHeaderGap else 8.dp,
                                    bottom = insets.bottom + 16.dp + capsuleSpace),
                                horizontalArrangement = Arrangement.spacedBy(layout.gap), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                                itemsIndexed(shown, key = { _, r -> r.id }) { i, r ->
                                    val m = store.media["${r.mediaType}-${r.tmdbId}"]
                                    val actions = SeerrRequests.actionsFor(r, perms ?: 0, user?.id)
                                    var menu by remember { mutableStateOf(false) }
                                    Box {
                                        PosterCard(
                                            title = m?.title ?: "…", subtitle = SeerrRequests.detailLine(r, m?.year, manage && store.all),
                                            image = m?.posterPath?.let { p -> SeerrClient.imageUrl("w342", p)?.let { dev.jellycloud.player.core.Artwork.Image(it, null) } },
                                            modifier = Modifier.gridRise(rise, i).cardFocusSlot(cards, r.id, i), width = cells.cell,
                                            tags = listOf(MediaTags.seerrRequest(r.facts)), placeholderTitle = m?.title,
                                            onLongClick = if (actions.isEmpty()) null else ({ menu = true }),
                                            onClick = { opening.open(SeerrRequests.title(r, m), model, nav) },
                                        )
                                        dev.jellycloud.player.design.AppMenu(menu, { menu = false }, title = m?.title) {
                                            SeerrRequests.detailLines(r, user?.id).forEach { line -> dev.jellycloud.player.design.AppMenuNote(line) }
                                            actions.filter { it != SeerrRequests.Action.SEASONS && it != SeerrRequests.Action.EDIT }.forEach { a ->
                                                dev.jellycloud.player.design.AppMenuItem(a.title, {
                                                    menu = false
                                                    if (a.destructive || a.confirmed) store.confirm = r to a else pageScope.launch { perform(r, a) }
                                                }, danger = a.destructive)
                                            }
                                        }
                                    }
                                }
                                gridFooter(store.paging.hasMore, tabTitle, store.error) { store.retry(model); model.seerr.retryResult(store.error, tv) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (tv) TvGridPage(grid, cards, scrolls = ready && store.hasLoaded && !failed && !nothing, header = { m ->
        RequestsTvHeader(m, ready, both, issues, store) { nav.push(Page.SeerrIssues) }
    }) { top -> Column(Modifier.fillMaxSize()) { content(top) } }
    else Column(Modifier.fillMaxSize()) {
        PageHeader(stringResource(R.string.tab_requests), trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(layout.headerGap), verticalAlignment = Alignment.CenterVertically) {
                if (issues) PlainIconButton(JcIcons.Warning, stringResource(R.string.issues_title), { nav.push(Page.SeerrIssues) })
                CastButton()
                ProfileButton()
            }
        })
        content(0.dp)
    }

    store.confirm?.let { (r, a) ->
        val title = store.media["${r.mediaType}-${r.tmdbId}"]?.title ?: stringResource(R.string.this_request)
        val (question, text) = when (a) {
            SeerrRequests.Action.DECLINE -> stringResource(R.string.request_decline_q) to stringResource(R.string.request_decline_text, title)
            SeerrRequests.Action.WITHDRAW -> stringResource(R.string.request_withdraw_q) to stringResource(R.string.request_withdraw_text, title)
            SeerrRequests.Action.REMOVE -> stringResource(R.string.request_remove_q) to stringResource(R.string.request_remove_text, title)
            else -> stringResource(R.string.request_available_q) to stringResource(R.string.request_available_text, title)
        }
        // "Als verfügbar markieren" steht schon in der Frage; auf dem Knopf der Dialogkarte (Fernseher) waere es abgeschnitten
        ConfirmDialog(question, text, if (a == SeerrRequests.Action.AVAILABLE) stringResource(R.string.request_available_confirm) else a.title,
            onConfirm = { pageScope.launch { perform(r, a) } }, onDismiss = { store.confirm = null }, danger = a.destructive)
    }
}

/**
 * Fernseher: Kopfzeile wie unter Filme und Serien (Apple TV `RequestsView.tvHeader`, Plan-Apple-B118 TV3; bis 1.2.77 zwei Segmentleisten unter dem
 * Titel): "Anfragen", daneben die gewaehlte Ansicht und Anzeige ("Meine Anfragen · Offen"). Runde Knoepfe in der Glasleiste, jeder mit seinem Menue
 * wie dort (Apple 132.4, Plan-Apple-B132 S9; bis 1.2.114 schalteten sie mit Auswaehlen um, die gemeldeten Probleme hatten einen eigenen Knopf):
 * "Ansicht" mit "Meine Anfragen" und "Verwalten" (nur wer alle sehen darf), darunter "Gemeldete Probleme" (nur mit dem Recht dazu; ohne beides gibt
 * es das Menue nicht), und "Anzeige" mit "Offen" und "Abgeschlossen" (der Knopf gefuellt bei "Abgeschlossen"). Darunter der Grund, wenn eine Aktion
 * an einer Anfrage scheiterte. `ready`: Seerr verbunden und der Benutzer bekannt (vorher gibt es nichts zu waehlen, und die Seite sagt selbst, was fehlt).
 */
@Composable
private fun RequestsTvHeader(
    modifier: Modifier, ready: Boolean, both: Boolean, issues: Boolean, store: RequestsStore, onIssues: () -> Unit,
) {
    val layout = LocalLayout.current
    val mine = stringResource(R.string.requests_scope_mine)
    val manage = stringResource(R.string.requests_scope_manage)
    val scopeTitle = if (store.all) manage else mine
    val filterTitle = store.filter.title
    val scopes = ready && both
    // Den Abstand zur Leiste bringt `modifier` mit (`TvGridPage`)
    Column(modifier) {
        TvPageHeader(stringResource(R.string.tab_requests), if (ready) "$scopeTitle · $filterTitle" else null) {
            if (ready || issues) TvHeaderButtons {
                if (scopes || issues) {
                    MenuButton(if (store.all) JcIcons.Users else JcIcons.PersonCircle, stringResource(R.string.requests_view),
                        Modifier.semantics { stateDescription = scopeTitle }) { close ->
                        if (scopes) {
                            MenuItem(mine, !store.all, JcIcons.User) { close(); store.all = false }
                            MenuItem(manage, store.all, JcIcons.Users) { close(); store.all = true }
                        }
                        if (scopes && issues) AppMenuDivider()
                        if (issues) AppMenuItem(stringResource(R.string.issues_title), { close(); onIssues() }, JcIcons.Warning)
                    }
                }
                if (ready) {
                    MenuButton(JcIcons.Filter, stringResource(R.string.requests_show), Modifier.semantics { stateDescription = filterTitle },
                        active = store.filter == SeerrRequests.Filter.CLOSED) { close ->
                        SeerrRequests.Filter.entries.forEach { f ->
                            MenuItem(f.title, store.filter == f, if (f == SeerrRequests.Filter.OPEN) JcIcons.Clock else JcIcons.CheckCircle) { close(); store.filter = f }
                        }
                    }
                }
            }
        }
        store.actionError?.takeIf { ready }?.let { ErrorText(it, Modifier.padding(horizontal = layout.pad)) }
    }
}

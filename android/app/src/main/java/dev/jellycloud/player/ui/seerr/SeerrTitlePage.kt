package dev.jellycloud.player.ui.seerr

import dev.jellycloud.player.core.ConnectionTrouble
import dev.jellycloud.player.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.jellycloud.player.design.TvDialogCard
import dev.jellycloud.player.design.TvDialogNote
import dev.jellycloud.player.design.TvDialogRows
import dev.jellycloud.player.design.TvPanelInfo
import dev.jellycloud.player.design.TvPanelItem
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import dev.jellycloud.player.app.AppModel
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.SeerrHub
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.ExternalLinks
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.JellyfinClient
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.LibraryMatch
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.PersonRules
import dev.jellycloud.player.core.SeerrClient
import dev.jellycloud.player.core.SeerrDetails
import dev.jellycloud.player.core.SeerrError
import dev.jellycloud.player.core.SeerrFacts
import dev.jellycloud.player.core.SeerrQuota
import dev.jellycloud.player.core.SeerrRequests
import dev.jellycloud.player.core.SeerrResult
import dev.jellycloud.player.core.SeerrSeason
import dev.jellycloud.player.core.SeerrState
import dev.jellycloud.player.core.TagSurface
import dev.jellycloud.player.design.AppMenu
import dev.jellycloud.player.design.AppMenuDivider
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.ErrorText
import dev.jellycloud.player.design.ImageBackButton
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.LogoTitle
import dev.jellycloud.player.design.MediaTagRow
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.AppSheet
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.PrimaryContentButton
import dev.jellycloud.player.design.RatingText
import dev.jellycloud.player.design.RemoteImage
import dev.jellycloud.player.design.RowTitle
import dev.jellycloud.player.design.SecondaryButton
import dev.jellycloud.player.design.TagSize
import dev.jellycloud.player.design.TonalIconButton
import dev.jellycloud.player.design.TvHeaderBackdrop
import dev.jellycloud.player.design.TvGlassPanel
import dev.jellycloud.player.design.TvHeaderScroll
import dev.jellycloud.player.design.appearRise
import dev.jellycloud.player.design.focusMemorySlot
import dev.jellycloud.player.ui.detail.CastCard
import dev.jellycloud.player.ui.detail.ExpandableText
import dev.jellycloud.player.ui.detail.FittedMetaLine
import dev.jellycloud.player.ui.detail.headerFrame
import dev.jellycloud.player.ui.detail.headerPassed
import dev.jellycloud.player.ui.detail.Information
import dev.jellycloud.player.ui.detail.TvExpandableText
import dev.jellycloud.player.ui.detail.TvStarring
import dev.jellycloud.player.ui.detail.castMetrics
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.TopVeil
import dev.jellycloud.player.ui.shell.loadInStack
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// Seite eines Seerr-Titels (Vorlage: SeerrDetailSheet.swift der Apple-App ab Build 112, seerr-title.js; auf Android eine Seite im Stapel wie die
// Detailseite), aufgebaut wie die Detailseite: im Bild das Logo (aus der Mediathek, sonst der Titel), die Angabenzeile mit den Genres vorn, der Stand
// als Tag und der Hauptknopf: liegt der Titel in der Mediathek, "Zur Serie" bzw. "Zum Film" (Apple 121.6; abgespielt wird auf der Detailseite, bis
// 1.2.87 stand hier "Abspielen"), bei einer Serie mit offenen Staffeln daneben "Weitere Staffeln"; sonst die Anfrage. Alles Weitere im Menue "…" oben
// rechts: Weitere Staffeln anfragen, Trailer. Die Seite erscheint mit den Angaben von Seerr und dem Abgleich mit der Mediathek: die Knopfreihe steht
// gleich vollstaendig da (Apple wartet dafuer hoechstens 1 s, `SeerrMissingSeasons.holdsRowForSeasons`). Darunter Slogan und Handlung, Staffeln
// mit Stand, Besetzung (fuehrt zur Person), Empfohlen, Aehnliche Titel und Informationen mit den Links zu IMDb und TMDB. Der Fernseher hat den grossen
// Bildkopf der Detailseite mit allen Knoepfen in einer Reihe (`TvTop`). Nach einer Anfrage liest die Seite ihren Stand neu und sagt es den anderen
// Seiten (`SeerrHub.requested`).

class SeerrTitleStore(val mediaType: String, val tmdbId: Int) {
    var details by mutableStateOf<SeerrDetails?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Der Titel in der Mediathek (`LibraryMatch`); null: nicht gefunden. */
    var libraryItem by mutableStateOf<BaseItem?>(null)
        private set
    /** Was der Benutzer von dieser Art noch anfragen darf (`loadQuota`); null: nicht bekannt, das sperrt nie. */
    var quota by mutableStateOf<SeerrQuota?>(null)
        private set
    var recommendations by mutableStateOf(emptyList<SeerrResult>())
        private set
    var similar by mutableStateOf(emptyList<SeerrResult>())
        private set
    /** Eine Anfrage laeuft: vom Tippen, bis die Seite den neuen Stand kennt. Bis 1.2.127 war der Knopf dazwischen kurz wieder bedienbar. */
    var requesting by mutableStateOf(false)
        private set
    var requestError by mutableStateOf<String?>(null)
        private set
    private var requestSent = false
    /** Die Verbindung, ueber die die Anfrage mit `requestError` scheiterte: mit einer anderen (neu angemeldet) ist der Grund ueberholt. */
    private var failedWith: SeerrClient? = null
    /** Die Seite steht da und zeigt `requestError`; sonst sagt ihn ein Hinweis. */
    var shown = false

    /**
     * Laedt die Angaben und sucht den Titel in der Mediathek (seerr-title.js, Apple 109.4): zuerst ueber die TMDB-Nummer, gleichzeitig mit den
     * Angaben; nennt Seerr ihn vorhanden und fand das nichts, ueber die Kennung bei Seerr, TVDB, IMDb, zuletzt Name und Jahr. Jede Antwort wird am
     * Eintrag nachgeprueft (`LibraryMatch.pick`). Die Seite erscheint erst danach: Logo und Hauptknopf stehen gleich richtig da.
     */
    suspend fun load(model: AppModel) {
        val seerr = model.seerr.client.value ?: return
        val client = model.client.value
        val movie = mediaType == "movie"
        error = null
        if (failedWith !== seerr) requestError = null
        try {
            coroutineScope {
                val d = async { seerr.details(mediaType, tmdbId) }
                // Kommen sie beim Nachladen nicht, bleiben die bisherigen stehen
                val rec = async { try { seerr.related(mediaType, tmdbId, "recommendations") } catch (_: SeerrError) { recommendations } }
                val sim = async { try { seerr.related(mediaType, tmdbId, "similar") } catch (_: SeerrError) { similar } }
                val quick = async { client?.let { match(model, it, LibraryMatch.quick(tmdbId), movie) } }
                val found = d.await()
                var hit = quick.await()
                if (hit == null && client != null && SeerrState.isPresent(found.status)) {
                    hit = match(model, client, LibraryMatch.remaining(tmdbId, found.title, found.year, found.library), movie)
                }
                libraryItem = hit
                details = found
                recommendations = rec.await()
                similar = sim.await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SeerrError) {
            model.seerr.refused(seerr, e)
            if (details == null) error = ConnectionTrouble.pageError(e, "Seerr-Titel")
        }
        if (requestSent) { requestSent = false; requesting = false }
    }

    /** Wessen Kontingent `quota` ist (`seerrAccount`). */
    private var quotaOf: Int? = null

    /** Schon beim Aufbau der Seite: das Kontingent eines anderen Kontos geht. */
    fun forAccount(who: Int?) { if (who != quotaOf) { quotaOf = who; quota = null } }

    /** Das Kontingent fuer sich: es haengt am Benutzer, den Seerr nach dem Start erst bestaetigt (bis 1.2.128 fehlte es dann, bis die Seite neu lud). */
    suspend fun loadQuota(model: AppModel) {
        val seerr = model.seerr.client.value ?: return
        val userId = model.seerr.user.value?.id ?: return
        val who = quotaOf
        val left = try { seerr.quota(userId).let { (movies, series) -> if (mediaType == "movie") movies else series } } catch (_: SeerrError) { null }
        if (quotaOf == who) quota = left
    }

    /**
     * Ein Weg des Abgleichs; ein Fehler des Servers zaehlt als "nicht gefunden", eine abgelaufene Anmeldung meldet sich ab. Antwortet der Server nicht, bleibt
     * es bei dem, was schon gefunden ist.
     */
    private suspend fun match(model: AppModel, client: JellyfinClient, steps: List<LibraryMatch.Step>, movie: Boolean): BaseItem? {
        if (steps.isEmpty()) return null
        return try {
            client.libraryItem(steps, movie, tmdbId)?.first
        } catch (e: JellyfinError) {
            if (e.isUnauthorized) model.sessionExpired(client)
            libraryItem.takeIf { ConnectionTrouble.isConnectionError(e) }
        }
    }

    /** Stellt die Anfrage; bleibt die Antwort aus, sieht die Seite nach, ob sie doch angekommen ist (erneut gesendet wird nie). */
    suspend fun request(model: AppModel, seasons: List<Int>?) {
        val seerr = model.seerr.client.value ?: return
        val before = details ?: return
        if (requesting) return
        requesting = true
        requestError = null
        try {
            seerr.requestMedia(mediaType, tmdbId, seasons)
        } catch (e: SeerrError) {
            val fresh = try { seerr.details(mediaType, tmdbId) } catch (_: SeerrError) { null }
            if (fresh == null || !SeerrRequests.arrived(seasons, fresh.seasonList, before.status, fresh.status)) {
                val reason = ConnectionTrouble.pageError(e, "Anfrage")
                requestError = reason
                failedWith = seerr
                if (!shown) noteSeerrNotDone(model, R.string.request_not_sent, reason)
            }
            model.seerr.refused(seerr, e)
        }
        // Der neue Stand kommt mit dem Neuladen, das `requested` auf jeder Seite mit Seerr ausloest, auch auf dieser (`load`)
        requestSent = true
        model.seerr.requested(mediaType, tmdbId)
    }
}

/**
 * Was die Seite anbietet, nach dem Stand des Titels und den Rechten des Kontos (seerr-title.js `inLibrary`, `canRequestMore`, `offersMoreSeasons`).
 * `signIn`: "Erneut anmelden", wenn die Anmeldung bei Seerr abgelaufen ist. Der Knopf der Anfrage heisst dann so und fuehrt dorthin; bis 1.2.128
 * verschwand er ohne ein Wort. Es ist derselbe Knopf: auf dem Fernseher behaelt er den Fokus.
 */
private class Offer(d: SeerrDetails, store: SeerrTitleStore, permissions: Long?, signIn: String?) {
    val expired = signIn != null
    val inLibrary = SeerrState.isPresent(d.status) && store.libraryItem != null
    val canRequest = expired || SeerrRequests.canRequestMore(d.mediaType, d.status, d.seasonList, permissions)
    /** Weitere Staffeln anfragen neben "Zur Serie" bzw. im Menue (die Staffeln sind mit der Seite geladen). */
    val offersMore = SeerrRequests.offersMore(inLibrary, canRequest)
    val moreBeside = offersMore && (expired || !d.isMovie)
    val requestLabel = signIn ?: SeerrRequests.requestLabel(d.mediaType, d.status, d.seasonList)
    val requestIcon = JcIcons.Plus.takeUnless { expired }
    /** Das Kontingent laesst eine Anfrage zu. */
    val quotaLeft = expired || !SeerrRequests.quotaExhausted(store.quota)
    val requesting = store.requesting && !expired
    val requestEnabled = quotaLeft && !requesting
}

/** Die Knoepfe im Bildkopf auf dem Fernseher, von links nach rechts. */
private enum class HeadButton { BACK, LIBRARY, REQUEST, MORE, TRAILER }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeerrTitlePage(page: Page.SeerrTitle) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    val seerrClient by model.seerr.client.collectAsState()
    val user by model.seerr.user.collectAsState()
    val connection by model.seerr.connection.collectAsState()
    val tick by model.seerr.requestsTick.collectAsState()
    val refresh by model.refresh.collectAsState()
    val store = retained("seerrTitle") { SeerrTitleStore(page.mediaType, page.tmdbId) }
    val list = retained("seerrTitleList") { LazyListState() }
    val scope = rememberCoroutineScope()
    val opening = remember { SeerrOpening(scope) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    // Auch wenn die App nachlaedt: antwortete nur die Mediathek nicht, fehlte "Zum Film" bis 1.2.138, bis man die Seite neu oeffnete
    val reload = loadInStack("title", listOf(seerrClient?.baseUrl, tick, refresh)) { store.load(model) }
    val who = seerrAccount()
    remember(store, who) { who.also(store::forAccount) }
    loadInStack("quota", who?.let { listOf(seerrClient?.baseUrl, it, tick) }) { store.loadQuota(model) }
    DisposableEffect(store) {
        store.shown = true
        onDispose { store.shown = false }
    }
    val d = store.details
    val signIn = stringResource(R.string.sign_in_again).takeIf { connection.status == SeerrHub.Status.UNAUTHORIZED }
    val offer = d?.let { Offer(it, store, user?.permissions, signIn) }
    // Im Bereich der App: eine Anfrage laeuft zu Ende, auch wenn die Seite dabei zugeht (deren eigener Bereich endet dann; bis 1.2.127 brach sie so ab)
    val request = { seasons: List<Int>? -> model.viewModelScope.launch { store.request(model, seasons) } }
    // Nennt Seerr keine Staffeln, die ganze Serie: die Auswahl ginge leer auf, und anfragen liesse sich nichts
    val onRequest: () -> Unit = {
        if (signIn != null) nav.push(Page.SeerrSettings)
        else if (d != null) { if (d.isMovie || d.seasonList.isEmpty()) request(null) else choosing = true }
    }
    val hint = seerrHint()
    val onLibrary: () -> Unit = { store.libraryItem?.let { nav.openOrReturn(Page.Detail(it.id, it.name)) } }
    Box(Modifier.fillMaxSize()) {
        when {
            d == null && hint != null -> PageStatus(hint)
            d == null && store.error != null -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                Spacer(Modifier.height(56.dp))
                PageStatus(PageState.Failed(page.title ?: stringResource(R.string.title), store.error.orEmpty()) { reload(); store.error }, Modifier.weight(1f))
            }
            d == null || offer == null -> PageStatus(PageState.Loading)
            // Fernseher: der Bildkopf fuellt den ersten Bildschirm, Rollen zum Fokus wie auf der Detailseite (`TvHeaderScroll`)
            else -> TvHeaderScroll(list) { LazyColumn(Modifier.fillMaxSize(), state = list) {
                item("top") {
                    if (layout.isTV) TvTop(d, store, offer, user?.permissions, onRequest, onLibrary, { nav.pop() }, Modifier.fillParentMaxHeight())
                    else Top(d, store, offer, user?.permissions, onRequest, onLibrary)
                }
                // Fernseher: die Handlung steht im Bildkopf
                if (!layout.isTV && (d.overview.isNotEmpty() || d.tagline.isNotEmpty())) item("overview") { Overview(d) }
                if (!d.isMovie && d.seasonList.isNotEmpty()) item("seasons") { Seasons(d.seasonList) }
                // Wie person.js seerrCast: vorn Regie bzw. Idee und Drehbuch, dann die Darsteller, dahinter Produktion und Musik
                fun crewEntries(list: List<dev.jellycloud.player.core.SeerrCrewMember>) =
                    list.map { PersonRules.CastEntry(it.name, it.roles.map { k -> PersonRules.Role(key = k) }, seerrId = it.id, profilePath = it.profilePath) }
                val cast = crewEntries(d.crew) +
                    d.cast.map { PersonRules.CastEntry(it.name, listOf(if (it.character.isNotEmpty()) PersonRules.Role(text = it.character) else PersonRules.Role(key = "acting")), seerrId = it.id, profilePath = it.profilePath) } +
                    crewEntries(d.furtherCrew)
                if (cast.isNotEmpty()) item("cast") { SeerrCastRow(cast) { c -> c.seerrId?.let { nav.push(Page.SeerrPerson(it, c.name)) } } }
                if (store.recommendations.isNotEmpty()) item("rec") { SeerrRow(stringResource(R.string.recommended), store.recommendations) { opening.open(it, model, nav) } }
                if (store.similar.isNotEmpty()) item("sim") { SeerrRow(stringResource(R.string.similar), store.similar) { opening.open(it, model, nav) } }
                item("info") {
                    val groups = remember(d) { SeerrFacts.informationGroups(d) }
                    // Die Links zu IMDb und TMDB unten im Block (Apple 112.31); auf dem Fernseher oeffnet sich kein Browser
                    val links = if (layout.isTV) emptyList() else ExternalLinks.forSeerr(d.mediaType, d.id, d.library.imdb)
                    if (groups.isNotEmpty() || links.isNotEmpty()) Information(groups, links, Modifier.padding(horizontal = layout.pad, vertical = 18.dp))
                }
                item("end") { BottomBarSpace() }
            } }
        }
        TopVeil(headerPassed(list))
        // "…" oben rechts, gegenueber dem Zurueck-Knopf (Apple Build 112); auf dem Fernseher stehen die Knoepfe im Kopf
        // "In Seerr oeffnen": ueber die Adresse, die gerade antwortet; erst beim Antippen gefragt, sie kann inzwischen gewechselt haben
        if (d != null && offer != null && !layout.isTV) MoreButton(d, offer, onRequest, { ExternalLinks.seerrPage(model.seerr.client.value?.baseUrl, d.mediaType, d.id) },
            Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(end = layout.pad - 2.dp, top = 6.dp))
        ImageBackButton({ nav.pop() }, Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = layout.pad - 2.dp, top = 6.dp))
    }
    if (choosing && d != null) {
        // Fernseher: Dialogkarte in der Mitte (Apple TV `TVDialogCard`, seit 1.2.79), sonst das Blatt von unten
        val left = SeerrRequests.seasonsLeft(store.quota)
        if (layout.isTV) TvSeasonChooser(d.title, d.seasonList, left, onCancel = { choosing = false }, onRequest = { choosing = false; request(it) })
        else AppSheet({ choosing = false }) { close -> SeasonChooser(d.seasonList, left, onCancel = close, onRequest = { close(); request(it) }) }
    }
}

/**
 * Kopf auf Handy und Tablet (Apple `SeerrDetailSheet`, Build 112): Bild, darin auf dem Handy mittig (Tablet links) Logo bzw. Titel, Angabenzeile, Stand
 * und der Hauptknopf; der Stand "Verfuegbar" entfaellt neben "Zur Serie" / "Zum Film". Der Fernseher hat seinen eigenen Bildkopf (`TvTop`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Top(
    d: SeerrDetails, store: SeerrTitleStore, offer: Offer, permissions: Long?, onRequest: () -> Unit, onLibrary: () -> Unit,
) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val artwork = LocalArtwork.current
    val tablet = layout.isTablet
    val frame = headerFrame()
    val (height, overlap, logoHeight) = frame
    val library = store.libraryItem
    // Das Logo des Titels in der Mediathek (Apple `SeerrLogos`); ohne Treffer bzw. Logo der Name
    val logo = remember(library?.id) { library?.let { artwork?.logo(it, 700) } }
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(height)) {
            RemoteImage(SeerrClient.imageUrl("w1280", d.backdropPath) ?: SeerrClient.imageUrl("w780", d.posterPath), Modifier.fillMaxSize(), placeholderTitle = d.title, placeholderText = false)
            Box(Modifier.fillMaxWidth().height(150.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent))))
            Box(Modifier.fillMaxWidth().height(300.dp).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.62f to theme.bg.copy(alpha = 0.7f), 1f to theme.bg)))
        }
        Column(
            Modifier.padding(top = height - overlap).padding(horizontal = layout.pad).fillMaxWidth().appearRise(0).heightIn(min = overlap),
            horizontalAlignment = if (tablet) Alignment.Start else Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
        ) {
            val textAlign = if (tablet) TextAlign.Start else TextAlign.Center
            Box(Modifier.widthIn(max = frame.titleWidth(layout))) {
                LogoTitle(logo?.url, d.title, width = if (tablet) 480.dp else 320.dp, height = logoHeight,
                    alignment = if (tablet) Alignment.CenterStart else Alignment.Center) {
                    Text(d.title, style = JcType.largeTitle, color = theme.text, textAlign = textAlign, modifier = Modifier.semantics { heading() })
                }
            }
            FittedMetaLine(d.genres, SeerrFacts.metaParts(d), tablet)
            StateTag(d, offer, Modifier.padding(vertical = 4.dp))
            when {
                // Apple 121.6: eine Reihe mit 10 Abstand wie "Abspielen" und "Gesehen" auf der Detailseite; passt sie nicht (grosse Schrift), steht
                // "Weitere Staffeln" darunter, nichts wird gekuerzt. Nach der Anfrage geht er, "Zur Serie" bleibt an seinem Platz.
                offer.inLibrary -> FlowRow(
                    Modifier.padding(top = 4.dp).testTag("seerrLibraryRow"),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, if (tablet) Alignment.Start else Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    LibraryButton(d.isMovie, onLibrary)
                    if (offer.moreBeside) SecondaryButton(if (offer.expired) offer.requestLabel else stringResource(R.string.seerr_more_seasons), onRequest,
                        enabled = offer.requestEnabled, busy = offer.requesting, icon = offer.requestIcon)
                }
                offer.canRequest -> PrimaryButton(offer.requestLabel, onRequest, Modifier.padding(top = 4.dp), fullWidth = false, enabled = offer.requestEnabled,
                    busy = offer.requesting, icon = offer.requestIcon, large = true)
            }
            RequestNotes(d, store, offer, permissions, textAlign)
        }
    }
}

/**
 * "Zur Serie" / "Zum Film" (Apple `libraryButton`, 121.6): der Hauptknopf eines Titels der Mediathek, gestaltet wie "Abspielen" auf der Detailseite;
 * oeffnet dort seine Detailseite, abgespielt wird dort.
 */
@Composable
private fun LibraryButton(isMovie: Boolean, onLibrary: () -> Unit) {
    val label = stringResource(if (isMovie) R.string.go_to_movie else R.string.go_to_show)
    PrimaryContentButton(onLibrary, label, Modifier.testTag("seerrLibrary"), minWidth = if (LocalLayout.current.isTablet) 170.dp else 130.dp) {
        Icon(JcIcons.Layers, null, Modifier.size(20.dp))
        Text(label, maxLines = 1, softWrap = false)
    }
}

/** Stand bei Seerr als Tag (Apple `stateTag`); nicht "Verfuegbar" bei einem Titel der Mediathek, dort steht "Zur Serie" / "Zum Film". */
@Composable
private fun StateTag(d: SeerrDetails, offer: Offer, modifier: Modifier = Modifier) {
    val tag = MediaTags.seerrAvailability(d.status, d.latestRequest)
    if (tag != null && !(d.status == SeerrState.Media.AVAILABLE && offer.inLibrary)) {
        MediaTagRow(listOf(tag), size = TagSize.REGULAR, surface = TagSurface.PAGE, modifier = modifier)
    }
}

/**
 * Unter den Knoepfen: die abgelaufene Anmeldung bei Seerr, eine gescheiterte Anfrage, sonst warum sich der Titel nicht anfragen laesst bzw. was vom Kontingent
 * bleibt (Apple `requestNote`).
 */
@Composable
private fun RequestNotes(d: SeerrDetails, store: SeerrTitleStore, offer: Offer, permissions: Long?, textAlign: TextAlign) {
    val failure = if (offer.expired) seerrExpiredText() else store.requestError
    if (failure != null) return ErrorText(failure, textAlign = textAlign)
    SeerrRequests.note(d.mediaType, d.status, d.seasonList, permissions, store.quota)?.let {
        Text(it, style = JcType.footnote, color = LocalTheme.current.muted, textAlign = textAlign)
    }
}

/** Trailer bei YouTube: in der YouTube-App oder im Browser des Geraets (YouTube verweigert eingebettete Videos in WebViews). */
private fun openTrailer(context: android.content.Context, key: String) {
    openLink(context, "https://www.youtube.com/watch?v=$key")
}

/** Oeffnet eine Seite im Browser des Geraets (bzw. in der App, die fuer sie zustaendig ist); gibt es keinen, geschieht nichts. */
private fun openLink(context: android.content.Context, url: String) {
    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
}

/**
 * Bildkopf auf dem Fernseher (Apple TV `SeerrDetailSheet.tvBody` und `tvTopBlock`, Plan-Apple-B118 TV2b), aufgebaut wie die Detailseite der Mediathek: das
 * Bild fuellt den ersten Bildschirm (`TvHeaderBackdrop`); unten links Logo bzw. Titel, Art und Genres, die Handlung (vier Zeilen, eine laengere klappt
 * auf), Angaben mit dem Stand, darunter die Knoepfe: "Zurueck" vorn (Apple, Wunsch des Nutzers in Build 89), der Hauptknopf ("Zur Serie" bzw. "Zum
 * Film" weiss, Apple 121.6: abgespielt wird auf der Detailseite; sonst die Anfrage), daneben "Weitere Staffeln anfragen" und der Trailer; reicht die
 * Breite nicht, eine zweite Reihe.
 * Unten rechts die Hauptrollen. Wer von oben oder unten hineinkommt, landet auf dem Hauptknopf. Bis 1.2.75 stand das Bild oben rechts und die weiteren
 * Aktionen waren runde Symbole (Plan 8 T2).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvTop(
    d: SeerrDetails, store: SeerrTitleStore, offer: Offer, permissions: Long?, onRequest: () -> Unit, onLibrary: () -> Unit,
    onBack: () -> Unit, modifier: Modifier,
) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val artwork = LocalArtwork.current
    val context = LocalContext.current
    val library = store.libraryItem
    val logo = remember(library?.id) { library?.let { artwork?.logo(it, 700) } }
    val trailer = d.trailerKey
    val shown = listOfNotNull(
        HeadButton.BACK,
        HeadButton.LIBRARY.takeIf { offer.inLibrary },
        HeadButton.REQUEST.takeIf { offer.canRequest && !offer.inLibrary },
        HeadButton.MORE.takeIf { offer.offersMore },
        HeadButton.TRAILER.takeIf { trailer != null },
    )
    val usable = if (offer.quotaLeft) shown else shown - setOf(HeadButton.REQUEST, HeadButton.MORE)
    // `main` fuehrt auf den Hauptknopf; gibt es keinen oder ist das Kontingent aufgebraucht, auf "Zurück"
    val main = remember { FocusRequester() }
    val mainButton = usable.firstOrNull { it == HeadButton.LIBRARY || it == HeadButton.REQUEST } ?: HeadButton.BACK
    // Ein Knopf geht, waehrend der Fokus auf ihm liegt (die Anfrage ist gestellt, der Titel ist da): dann bekommt ihn `main`; sonst stuende er nirgends,
    // und der naechste Druck begaenne wieder oben auf der Seite (wie `cardFocusList` bei einer Karte, die verschwindet)
    val standing by rememberUpdatedState(shown)
    val held = remember { arrayOfNulls<HeadButton>(1) }
    val scope = rememberCoroutineScope()
    // Nach links aus dem ersten und nach rechts aus dem letzten Knopf geht der Fokus nicht weiter (er sprang sonst schraeg in die Abschnitte darunter)
    fun Modifier.place(button: HeadButton) = then(if (button == mainButton) Modifier.focusRequester(main) else Modifier)
        .onFocusChanged { if (it.isFocused) held[0] = button else if (held[0] == button && button in standing) held[0] = null }
        .focusProperties {
            if (usable.none { it < button }) left = FocusRequester.Cancel
            if (usable.none { it > button }) right = FocusRequester.Cancel
        }
    Box(modifier.fillMaxWidth().testTag("tvSeerrHead")) {
        TvHeaderBackdrop(SeerrClient.imageUrl("w1280", d.backdropPath) ?: SeerrClient.imageUrl("w780", d.posterPath), null, Modifier.matchParentSize())
        // Unten 32 (Apple 64 pt ueber dem sicheren Bereich des Fernsehers)
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = layout.pad, end = layout.pad, bottom = 32.dp).appearRise(0)
                .focusProperties {
                    onEnter = {
                        if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) runCatching { main.requestFocus() }
                    }
                }
                .onFocusChanged {
                    val gone = held[0]
                    if (!it.hasFocus && gone != null && gone !in standing) {
                        held[0] = null
                        scope.launch { runCatching { main.requestFocus() } }
                    }
                }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(30.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    LogoTitle(logo?.url, d.title, width = 300.dp, height = 75.dp, alignment = Alignment.BottomStart) {
                        Text(d.title, style = JcType.largeTitle, color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 430.dp).semantics { heading() })
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(Format.kindAndGenres(if (d.isMovie) "Movie" else "Series", d.genres), style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold),
                            color = theme.text.copy(alpha = 0.9f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // Von der Handlung nach unten auf den Hauptknopf
                        if (d.overview.isNotEmpty()) Box(Modifier.widthIn(max = 430.dp)) {
                            TvExpandableText(d.overview, JcType.callout, theme.text.copy(alpha = 0.88f), lines = 4, below = main)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                            SeerrFacts.metaParts(d).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                                RatingText(it, style = JcType.subheadline, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false))
                            }
                            StateTag(d, offer)
                        }
                    }
                }
                // Abstand 19 (Apple 38 pt): Platz fuer das Anheben mit dem Fokus
                FlowRow(horizontalArrangement = Arrangement.spacedBy(19.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(stringResource(R.string.back), onBack, Modifier.place(HeadButton.BACK), icon = JcIcons.ChevronLeft)
                    when {
                        // Genau ein Hauptknopf (Apple `mainButtons`): "Zur Serie" / "Zum Film" mit dem Startfokus; zurueck aus der Mediathek bzw. aus den
                        // Einstellungen von Seerr ("Erneut anmelden") liegt der Fokus wieder auf seinem Knopf (`focusMemorySlot`)
                        offer.inLibrary -> PrimaryButton(stringResource(if (d.isMovie) R.string.go_to_movie else R.string.go_to_show), onLibrary,
                            Modifier.focusMemorySlot("seerr-library").place(HeadButton.LIBRARY), fullWidth = false, icon = JcIcons.Layers)
                        offer.canRequest -> PrimaryButton(offer.requestLabel, onRequest, Modifier.focusMemorySlot("seerr-request").place(HeadButton.REQUEST),
                            fullWidth = false, enabled = offer.requestEnabled, busy = offer.requesting, icon = offer.requestIcon)
                    }
                    if (offer.offersMore) SecondaryButton(offer.requestLabel, onRequest, Modifier.focusMemorySlot("seerr-more").place(HeadButton.MORE),
                        enabled = offer.requestEnabled, busy = offer.requesting, icon = offer.requestIcon)
                    if (trailer != null) TonalIconButton(JcIcons.PlayRect, "Trailer", { openTrailer(context, trailer) }, Modifier.place(HeadButton.TRAILER))
                }
                RequestNotes(d, store, offer, permissions, TextAlign.Start)
            }
            TvStarring(d.cast.map { it.name.trim() }.filter { it.isNotEmpty() }.take(3))
        }
    }
}

/**
 * "…" (Apple `SeerrDetailSheet.moreActions`): oben weitere Staffeln anfragen, darunter der Trailer und die Seite des Titels bei Seerr selbst (seit
 * 1.2.113). "Zur Serie" / "Zum Film" ist der Hauptknopf (121.6) und steht nicht noch einmal hier. `seerrPage`: Adresse dieser Seite, null ohne Seerr.
 */
@Composable
private fun MoreButton(d: SeerrDetails, offer: Offer, onRequest: () -> Unit, seerrPage: () -> String?, modifier: Modifier) {
    val context = LocalContext.current
    val trailer = d.trailerKey
    val requestEntry = offer.offersMore && !offer.expired // "Erneut anmelden" steht schon im Kopf
    val seerrEntry = seerrPage() != null
    if (!requestEntry && trailer == null && !seerrEntry) return
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        TonalIconButton(JcIcons.More, stringResource(R.string.more), { open = true }, size = 44.dp, iconSize = 22.dp, shade = Color.Black.copy(alpha = 0.4f))
        AppMenu(open, { open = false }, title = d.title) {
            if (requestEntry) AppMenuItem(offer.requestLabel, { open = false; onRequest() }, JcIcons.Plus, enabled = offer.requestEnabled)
            if (requestEntry && (trailer != null || seerrEntry)) AppMenuDivider()
            if (trailer != null) AppMenuItem("Trailer", { open = false; openTrailer(context, trailer) }, JcIcons.PlayRect)
            if (seerrEntry) AppMenuItem(stringResource(R.string.seerr_open), { open = false; seerrPage()?.let { openLink(context, it) } }, JcIcons.External)
        }
    }
}

/** Slogan ueber der Handlung (Apple 112.33), die Handlung aufklappbar; die Genres nennen die Angabenzeile und der Block "Informationen". */
@Composable
private fun Overview(d: SeerrDetails) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    Column(Modifier.padding(start = layout.pad, end = layout.pad, top = 18.dp, bottom = 10.dp).widthIn(max = layout.readable), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (d.tagline.isNotEmpty()) Text(d.tagline, style = JcType.body.copy(fontWeight = FontWeight.SemiBold), color = theme.text)
        if (d.overview.isNotEmpty()) ExpandableText(d.overview)
    }
}

/** Staffeln mit ihrem Stand. */
@Composable
private fun Seasons(seasons: List<SeerrSeason>) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    if (layout.isTV) return TvSeasons(seasons)
    Column(Modifier.padding(start = layout.pad, end = layout.pad, top = 18.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle(stringResource(R.string.seasons))
        seasons.forEach { s ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(s.name.ifEmpty { stringResource(R.string.season_n, s.number.toString()) }, style = JcType.body, color = theme.text)
                    if (s.episodes > 0) Text(pluralStringResource(R.plurals.episodes, s.episodes, s.episodes), style = JcType.footnote, color = theme.muted)
                }
                MediaTags.seerrAvailability(s.status)?.let { MediaTagRow(listOf(it), surface = TagSurface.PAGE) }
            }
        }
    }
}

/**
 * Fernseher (Apple TV `tvSeasons`, Plan-Apple-B118 TV2c): die Staffeln als Raster aus Glasfeldern, drei nebeneinander, gleich breit; je Feld Name,
 * Folgen und Jahr, rechts der Stand. Die Felder nehmen den Fokus an (nur zum Lesen): bis 1.2.76 eine Liste ohne Fokus, "nach unten" sprang darueber,
 * und was unter dem Bildkopf stand, war nicht zu erreichen. Kein faules Raster: "nach unten" findet jedes Feld.
 */
@Composable
private fun TvSeasons(seasons: List<SeerrSeason>) {
    val layout = LocalLayout.current
    Column(Modifier.fillMaxWidth().padding(start = layout.pad, end = layout.pad, top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle(stringResource(R.string.seasons))
        // 12 zwischen den Feldern (Apple 24 Punkte); leere Plaetze der letzten Zeile halten die Spalten gleich breit
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            seasons.chunked(TV_SEASON_COLUMNS).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    line.forEach { s -> TvSeasonField(s, Modifier.weight(1f)) }
                    repeat(TV_SEASON_COLUMNS - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private const val TV_SEASON_COLUMNS = 3

/** Ein Feld im Raster der Staffeln: Name (halbfett) und "N Folgen · Jahr" untereinander, rechts der Stand als Tag (Apple `seasonField`). */
@Composable
private fun TvSeasonField(s: SeerrSeason, modifier: Modifier) {
    val theme = LocalTheme.current
    val name = s.name.ifEmpty { stringResource(R.string.season_n, s.number.toString()) }
    val episodes = if (s.episodes > 0) pluralStringResource(R.plurals.episodes, s.episodes, s.episodes) else null
    val detail = listOfNotNull(episodes, s.airDate?.take(4)?.takeIf { it.length == 4 }).joinToString(" · ")
    TvGlassPanel(modifier.testTag("tvSeason")) {
        // Innen 11 x 8 (Apple 22 x 16 Punkte); die zweite Zeile steht auch leer da, alle Felder sind gleich hoch
        Row(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = JcType.callout.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, style = JcType.footnote, color = theme.text.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            MediaTags.seerrAvailability(s.status)?.let { MediaTagRow(listOf(it), surface = TagSurface.PAGE) }
        }
    }
}

/**
 * Besetzung eines Seerr-Titels: vorn Regie bzw. Idee und Drehbuch, dann die Darsteller. Fuehrt zur Person (TMDB-Nummer). Dieselben Karten wie auf der
 * Detailseite (`CastCard`, Apple Build 112: groesser); das Bild in der Groesse, die die Karte braucht.
 */
@Composable
fun SeerrCastRow(cast: List<PersonRules.CastEntry>, onOpen: (PersonRules.CastEntry) -> Unit) {
    val layout = LocalLayout.current
    val metrics = castMetrics()
    val size = if (with(LocalDensity.current) { metrics.image.roundToPx() } > 185) "h632" else "w185"
    Column(Modifier.fillMaxWidth().padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle(stringResource(R.string.cast), Modifier.padding(horizontal = layout.pad))
        dev.jellycloud.player.design.TvRowScroll {
            LazyRow(contentPadding = PaddingValues(horizontal = layout.pad), horizontalArrangement = Arrangement.spacedBy(metrics.spacing)) {
                items(cast, key = { it.key }) { c ->
                    CastCard(c, SeerrClient.imageUrl(size, c.profilePath), metrics, c.seerrId?.let { { onOpen(c) } })
                }
            }
        }
    }
}

/**
 * Staffelwahl einer Anfrage (season-chooser): offene Staffeln waehlbar, "Alle" oben; da oder angefragt als Angabe mit Stand (`TakenSeasonRow`). Viele
 * Staffeln rollen zwischen Ueberschrift und Knoepfen (bis 1.2.127 lagen die letzten samt "Anfragen" unter dem Bildschirmrand). `left`: so viele Staffeln gibt
 * das Kontingent noch her (`SeerrRequests.seasonsLeft`); vorgewaehlt sind hoechstens so viele, und mit mehr ist "Anfragen" gesperrt.
 */
@Composable
private fun SeasonChooser(seasons: List<SeerrSeason>, left: Int?, onCancel: () -> Unit, onRequest: (List<Int>) -> Unit) {
    val theme = LocalTheme.current
    val open = SeerrRequests.openSeasons(seasons).map { it.number }
    // Nur beim Oeffnen: kommt das Kontingent spaeter, bleibt die Wahl des Nutzers
    var chosen by rememberSaveable { mutableStateOf(open.take(left ?: open.size).toSet()) }
    val over = left != null && chosen.size > left
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.request_seasons_title), style = JcType.title2, color = theme.text, modifier = Modifier.semantics { heading() })
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            SeasonCheck(chosen.size == open.size && open.isNotEmpty(), { chosen = if (it) open.toSet() else emptySet() }) {
                Text(stringResource(R.string.all_open_seasons), style = JcType.body.copy(fontWeight = FontWeight.SemiBold), color = theme.text)
            }
            seasons.forEach { s ->
                val name = s.name.ifEmpty { stringResource(R.string.season_n, s.number.toString()) }
                if (s.number !in open) return@forEach TakenSeasonRow(s, name)
                SeasonCheck(s.number in chosen, { chosen = if (it) chosen + s.number else chosen - s.number }) {
                    Text(name, style = JcType.body, color = theme.text)
                    if (s.episodes > 0) Text(pluralStringResource(R.plurals.episodes, s.episodes, s.episodes), style = JcType.footnote, color = theme.muted)
                }
            }
        }
        SeasonFoot(left, over, JcType.footnote, Alignment.CenterStart, Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp))
        PrimaryButton(pluralStringResource(R.plurals.request_seasons, chosen.size, chosen.size), { onRequest(chosen.sorted()) }, enabled = chosen.isNotEmpty() && !over)
        dev.jellycloud.player.design.TextButton(stringResource(R.string.cancel), onCancel, Modifier.align(Alignment.CenterHorizontally))
    }
}

/**
 * Der Satz ueber den Knoepfen der Staffelwahl: was nicht noch einmal angefragt wird, oder (`over`) dass das Kontingent fuer die Wahl nicht reicht. Beide haben
 * von Anfang an Platz: beim Wechsel rueckt nichts.
 */
@Composable
private fun SeasonFoot(left: Int?, over: Boolean, style: TextStyle, alignment: Alignment, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val hidden = Modifier.alpha(0f).clearAndSetSemantics { }
    Box(modifier.semantics { liveRegion = LiveRegionMode.Polite }, contentAlignment = alignment) {
        Text(stringResource(R.string.request_seasons_note), style = style, color = theme.muted, modifier = if (over) hidden else Modifier)
        if (left != null) Text(if (left > 0) pluralStringResource(R.plurals.quota_seasons_left, left, left) else stringResource(R.string.quota_used_up),
            style = style, color = theme.text, modifier = if (over) Modifier else hidden)
    }
}

/**
 * Zeile mit Haken in der Staffelwahl: ganz antippbar, mindestens 48 dp hoch; TalkBack liest sie als Kaestchen mit seinem Stand. Der Haken in der Schrift
 * auf dem Akzent (`ink`, wie das Haekchen der Karten); bis 1.2.71 `accentFg` (Akzent als Schrift auf dem Grund): beim silbernen Standardakzent ein
 * weisser Haken auf weissem Kaestchen, gewaehlte Staffeln sahen aus wie leere weisse Flaechen.
 */
@Composable
private fun SeasonCheck(checked: Boolean, onChange: (Boolean) -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val theme = LocalTheme.current
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null, colors = CheckboxDefaults.colors(checkedColor = theme.accent, checkmarkColor = theme.ink, uncheckedColor = theme.muted))
        // Eigener Rand oben und unten: mit grosser Schrift fuellen Name und Folgen die Mindesthoehe ganz, die Staffeln klebten sonst aneinander
        Column(Modifier.weight(1f).padding(start = 8.dp, top = 4.dp, bottom = 4.dp), content = content)
    }
}

/**
 * Fernseher: Staffelwahl als Dialogkarte in der Mitte (Apple TV `SeasonChooser` in `TVDialogCard`; bis 1.2.78 das Blatt des Handys von unten).
 * Unter der Ueberschrift die Serie; offene Staffeln als Zeilen mit Haken (alle vorausgewaehlt, der Fokus beginnt auf der ersten, ein zweiter schneller
 * Druck fragt so nicht gleich alles an), vorhandene oder angefragte als Angabe mit ihrem Stand (Apple 117.2); viele rollen in der Karte. Ohne Auswahl und
 * mit mehr Staffeln, als das Kontingent hergibt (`left`, wie `SeasonChooser`), bleibt "Anfragen" bedienbar ohne Wirkung: gesperrt verloere er den Fokus.
 */
@Composable
private fun TvSeasonChooser(title: String, seasons: List<SeerrSeason>, left: Int?, onCancel: () -> Unit, onRequest: (List<Int>) -> Unit) {
    val open = SeerrRequests.openSeasons(seasons).map { it.number }
    var chosen by rememberSaveable { mutableStateOf(open.take(left ?: open.size).toSet()) }
    val over = left != null && chosen.size > left
    val locked = chosen.isEmpty() || over
    TvDialogCard(stringResource(R.string.request_seasons_title), title, onCancel, actions = {
        PrimaryButton(stringResource(R.string.request_confirm), { if (!locked) onRequest(chosen.sorted()) },
            // Ohne eigene Zeichenflaeche: sie schnitt dem im Fokus vergroesserten Knopf die Rundungen ab
            Modifier.weight(1f).graphicsLayer { alpha = if (locked) 0.5f else 1f; compositingStrategy = CompositingStrategy.ModulateAlpha }
                .semantics { if (locked) disabled() })
        SecondaryButton(stringResource(R.string.cancel), onCancel, Modifier.weight(1f), fullWidth = true)
    }) {
        TvDialogRows {
            seasons.forEach { s ->
                val name = s.name.ifEmpty { stringResource(R.string.season_n, s.number.toString()) }
                if (s.number in open) {
                    TvPanelItem(name, { chosen = if (s.number in chosen) chosen - s.number else chosen + s.number },
                        detail = if (s.episodes > 0) pluralStringResource(R.plurals.episodes, s.episodes, s.episodes) else null,
                        checked = s.number in chosen, role = Role.Checkbox)
                } else TvPanelInfo(name, SeerrState.titleState(s.status)?.label, Modifier.testTag("takenSeason"))
            }
        }
        SeasonFoot(left, over, TvDialogNote, Alignment.Center)
    }
}

/** Platz des Kaestchens vor einer Staffel (Material 3: 20 dp Kaestchen und 2 dp Rand ohne eigene Tippflaeche); haelt die Namen in einer Flucht. */
private val CHECKBOX_SLOT = 24.dp

/**
 * Eine Staffel, die schon vorhanden oder angefragt ist (Apple 117.2, `takenRow`): eine Angabe, nichts zu waehlen. Bis 1.2.71 stand dort ein angehaktes,
 * gesperrtes Kaestchen, das aussah, als wuerde die Staffel mit angefragt. Name und Folgen in der Flucht der waehlbaren Staffeln, rechts ihr Stand als Tag
 * wie in der Staffelliste der Seite (Fernseher: `TvSeasonChooser`). TalkBack liest die Zeile als eine Angabe.
 */
@Composable
private fun TakenSeasonRow(s: SeerrSeason, name: String) {
    val theme = LocalTheme.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("takenSeason").semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(CHECKBOX_SLOT))
        Column(Modifier.weight(1f).padding(start = 8.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)) {
            Text(name, style = JcType.body, color = theme.text)
            if (s.episodes > 0) Text(pluralStringResource(R.plurals.episodes, s.episodes, s.episodes), style = JcType.footnote, color = theme.muted)
        }
        MediaTags.seerrAvailability(s.status)?.let { MediaTagRow(listOf(it), surface = TagSurface.DARK) }
    }
}

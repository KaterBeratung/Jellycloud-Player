package dev.jellycloud.player.ui.detail

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.viewModelScope
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.PlaybackHost
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.DetailFacts
import dev.jellycloud.player.core.ExternalLinks
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.Libraries
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.Media
import dev.jellycloud.player.core.MediaSource
import dev.jellycloud.player.core.MediaStream
import dev.jellycloud.player.core.MediaTag
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.core.PersonRules
import dev.jellycloud.player.core.PlaybackPlanner
import dev.jellycloud.player.core.TagSurface
import dev.jellycloud.player.core.TrackLabel
import dev.jellycloud.player.core.TrackWish
import dev.jellycloud.player.design.AppMenu
import dev.jellycloud.player.design.AppMenuDivider
import dev.jellycloud.player.design.AppMenuHeading
import dev.jellycloud.player.design.AppMenuItem
import dev.jellycloud.player.design.CappedFontScale
import dev.jellycloud.player.design.CardFocusList
import dev.jellycloud.player.design.ImageBackButton
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcLayout
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalPageHeight
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.LogoTitle
import dev.jellycloud.player.design.focusMemorySlot
import dev.jellycloud.player.design.focusRing
import dev.jellycloud.player.design.MediaTagChip
import dev.jellycloud.player.design.MediaTagRow
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.PlayedMark
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.PrimaryContentButton
import dev.jellycloud.player.design.ProgressBar
import dev.jellycloud.player.design.RatingText
import dev.jellycloud.player.design.RemoteImage
import dev.jellycloud.player.design.RowTitle
import dev.jellycloud.player.design.SubmenuState
import dev.jellycloud.player.design.TabChips
import dev.jellycloud.player.design.TagSize
import dev.jellycloud.player.design.TonalIconButton
import dev.jellycloud.player.design.TvGlassPanel
import dev.jellycloud.player.design.TvHeaderScroll
import dev.jellycloud.player.design.TvRowTitleButton
import dev.jellycloud.player.design.appearRise
import dev.jellycloud.player.design.cardChrome
import dev.jellycloud.player.design.cardFocusList
import dev.jellycloud.player.design.cardFocusSlot
import dev.jellycloud.player.design.cardPress
import dev.jellycloud.player.design.contentCard
import dev.jellycloud.player.design.pressFeedback
import dev.jellycloud.player.design.ratingWidth
import dev.jellycloud.player.design.resultSwap
import dev.jellycloud.player.ui.seerr.IssueReport
import dev.jellycloud.player.ui.seerr.ReportIssue
import dev.jellycloud.player.ui.seerr.SeerrOpening
import dev.jellycloud.player.ui.seerr.SeerrRow
import dev.jellycloud.player.ui.seerr.rememberIssueReport
import dev.jellycloud.player.ui.cast.CastButton
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import dev.jellycloud.player.ui.shell.LocalEntry
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.TOP_VEIL
import dev.jellycloud.player.ui.shell.TopVeil
import dev.jellycloud.player.ui.shell.loadInStack
import dev.jellycloud.player.ui.shell.rememberPageScope
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Detailseite eines Films, einer Serie, einer Folge oder Kollektion (Vorlage: DetailView*.swift, DetailBackdrop, EpisodeRow, PlayAction der Apple-App,
// Build 112/113): Bild oben bis an den Rand, darin auf dem Handy mittig (Tablet links) Logo, Angabenzeile mit den Genres vorn, die hervorgehobenen Tags
// und die Knoepfe Abspielen (mit Balken und Restzeit) und Gesehen (faehrt zur Kapsel aus); oben rechts "…" (Von vorn, Trailer, Version, Ton,
// Untertitel, Favorit, Problem melden). Darunter Slogan und Handlung, Staffeln und Folgen, Titel einer Kollektion, Besetzung, Empfohlen (Seerr),
// Aehnliche, Informationen mit den Links zu IMDb und TMDB. Der Fernseher hat seinen eigenen Kopf (TvDetail.kt).

@Composable
fun DetailPage(page: Page.Detail) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    val client by model.client.collectAsState()
    val refresh by model.refresh.collectAsState()
    val ended by model.playbackEndedTick.collectAsState()
    val prefs by model.prefs.collectAsState()
    val seerrClient by model.seerr.client.collectAsState()
    val seerrUser by model.seerr.user.collectAsState()
    val c = client ?: return
    val store = retained("detail") { DetailStore(page.id, page.season) }
    val list = retained("detailList") { LazyListState() }
    val lateRows = retained("lateRows") { LateRows(list) }
    val entry = LocalEntry.current
    val scope = rememberCoroutineScope()
    val work = rememberPageScope()
    val opening = remember { SeerrOpening(scope) }
    val context = LocalContext.current
    val toggle = rememberToggle(store)
    val arrival = remember { EpisodeArrival() }
    val retryFocus = remember { EpisodeRetryFocus() }
    suspend fun guarded(work: suspend () -> Unit) { try { work() } catch (e: JellyfinError) { model.refused(c, e)?.let(store::fail) } }
    // Nach einer Wiedergabe (vom Server bestaetigt) still nachlesen: Stelle, Gesehen, naechste Folge
    val reload = loadInStack("detail", listOf(c.userId, refresh, ended)) { guarded { store.load(c, model.playbacks) } }
    // Die Kollektionen des Titels fragen gleich mit; was sie nicht nennt (aelterer Server, Netz), fehlt ohne Hinweis
    val reloadCollections = loadInStack("collections", listOf(c.userId, refresh, ended)) {
        try { store.loadCollections(c) } catch (e: JellyfinError) { model.refused(c, e) }
    }
    dev.jellycloud.player.ui.shell.CollectInStack("itemChanged", c, model.itemChanged) { id -> guarded { store.refresh(c, id) } }
    // "Empfohlen" (Seerr): neu, wenn der Titel geladen ist oder sich Seerr bzw. das Konto dort aendert; die Staffeln auch nach einer Anfrage
    val tmdb = ExternalLinks.providerId(store.item, "Tmdb")
    val requestsTick by model.seerr.requestsTick.collectAsState()
    loadInStack("recommended", listOf(store.item?.id, tmdb, seerrClient, seerrUser?.id)) { store.loadRecommended(seerrClient, seerrUser != null) }
    loadInStack("missingSeasons", listOf(store.item?.id, tmdb, seerrClient, seerrUser?.id, seerrUser?.permissions, requestsTick)) {
        store.loadMissingSeasons(seerrClient, seerrUser?.permissions)
    }

    val shown = store.item
    Box(Modifier.fillMaxSize()) {
        when {
            shown == null && store.error != null -> Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                Spacer(Modifier.height(56.dp))
                PageStatus(PageState.Failed(page.name ?: stringResource(R.string.title), store.error.orEmpty()) {
                    work.launch { reloadCollections() }
                    reload()
                    store.error
                }, Modifier.weight(1f))
            }
            shown == null -> PageStatus(PageState.Loading)
            else -> {
                // Tonspur wie beim Abspielen: an Lautsprecher und Kopfhoerer die Stereo-Spur, an einer Mehrkanal-Ausgabe die Mehrkanalspur
                val channels = remember { dev.jellycloud.player.playback.DeviceInfo.audioChannels(context) }
                val tracks = remember(shown, store.choice, prefs, channels) {
                    PageTracks(shown, store.choice, PlaybackPlanner.how(prefs, java.util.Locale.getDefault().language, channels))
                }
                val source = tracks.source
                // Wie der Server liefern wuerde (dieselbe Planung wie beim Abspielen, ohne zu spielen); bis zur Antwort bleibt die vorige Angabe
                val playable = (shown.isMovie || shown.isEpisode) && source != null
                val outlookKey = if (!playable || !store.detailsReady) "" else listOf(shown.id, source?.id, tracks.audioIndex, tracks.subtitleIndex, prefs.maxBitrateMbps).joinToString("|")
                LaunchedEffect(outlookKey) {
                    if (outlookKey.isEmpty()) return@LaunchedEffect
                    store.loadOutlook(model, context, PlaybackPlanner.Request(shown.id, tracks.choice.inside(source), resume = false))
                }
                val collections = store.collections.associateBy { "collection-${it.id}" }
                val ending = collections.keys + listOf("recommended", "similar", "info", "end")
                val ready = collections.keys + listOfNotNull("recommended".takeIf { store.recommended.isNotEmpty() }, "similar".takeIf { store.similar.isNotEmpty() })
                val rows = if (store.detailsReady) lateRows.shown(ending.toList(), ready.toList()) else emptySet()
                fun Modifier.notesFocus(key: String) = with(lateRows) { notesFocus(key) { entry == null || nav.top === entry } }
                // Fernseher: der Bildkopf fuellt den ersten Bildschirm, Rollen zum Fokus wie Apple TV (`TvHeaderScroll`)
                TvHeaderScroll(list) {
                LazyColumn(Modifier.fillMaxSize(), state = list) {
                    // Fernseher: Handlung und Knoepfe im Bildkopf (die Spurwahl im Menue "…"), die Folgen als Liste
                    item("top") {
                        if (layout.isTV) TvDetailTop(shown, store, tracks, toggle, Modifier.fillParentMaxHeight())
                        else DetailTop(shown, store, tracks, toggle)
                    }
                    if (store.detailsReady) {
                        // 18 unter den Knoepfen wie bei Apple (`DetailView`, VStack spacing 18)
                        if (!layout.isTV) item("overview") { Overview(shown, Modifier.padding(start = layout.pad, end = layout.pad, top = 18.dp, bottom = 10.dp)) }
                        if (shown.isSeries && store.seasons.isNotEmpty()) {
                            val pick: (String) -> Unit = { id -> work.launch { guarded { store.selectSeason(c, id) } } }
                            item("seasons") {
                                // Fernseher (Apple TV, Plan-Apple-B118 TV2c): "Folgen" mit der Staffelwahl als Feld daneben, darunter die Folgen als Liste
                                if (layout.isTV) TvEpisodesHeader(store, pick, Modifier.padding(start = layout.pad, end = layout.pad, top = 18.dp, bottom = 3.dp))
                                else TabChips(store.seasons.map { it.id to seasonName(it) }, store.selectedSeason, pick,
                                    Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), PaddingValues(horizontal = layout.pad))
                            }
                            // Eine andere Staffel (Apple 115.5): die gezeigten Folgen blenden aus und nehmen nichts mehr an, oben dreht ein Kreisel; die
                            // Hoehe bleibt, die Seite rollt nicht. Die neuen treten gemeinsam auf (Fernseher: gestaffelt)
                            val shownFor = store.episodesFor
                            val swapping = store.seasonSwapping
                            val retry: suspend () -> String? = {
                                val focused = retryFocus.noteFocused
                                guarded {
                                    if (store.loadEpisodes(c) && focused && store.episodesError == null && store.episodes.isNotEmpty()) retryFocus.pending = true
                                }
                                store.episodesError
                            }
                            when {
                                store.episodes.isEmpty() -> item("episodes-note") {
                                    EpisodesNote(store, swapping, retry, Modifier.padding(horizontal = layout.pad)
                                        .then(if (layout.isTV) Modifier.padding(vertical = 8.dp).onFocusChanged { retryFocus.noteFocused = it.hasFocus } else Modifier))
                                }
                                layout.isTV -> itemsIndexed(store.episodes, key = { _, e -> "ep-$shownFor-${e.id}" }) { i, e ->
                                    Box {
                                        TvEpisodeRow(e, store.savingPlayed, Modifier.padding(horizontal = layout.pad, vertical = 10.dp).resultSwap(swapping)
                                            .appearRise(i, stepMs = 70, enabled = arrival.rises(shownFor, e.id)), retryFocus.takeIf { i == 0 })
                                        if (i == 0) SeasonSwapSpinner(swapping)
                                    }
                                }
                                else -> itemsIndexed(store.episodes, key = { _, e -> "ep-$shownFor-${e.id}" }) { i, e ->
                                    Box {
                                        EpisodeRow(e, store.savingPlayed, Modifier.padding(horizontal = layout.pad, vertical = 6.dp).resultSwap(swapping)
                                            .appearRise(enabled = i < 6 && arrival.rises(shownFor, e.id)))
                                        if (i == 0) SeasonSwapSpinner(swapping)
                                    }
                                }
                            }
                        }
                        if (shown.isCollection && store.collection.isNotEmpty()) item("collection") {
                            CardRow("collection", stringResource(R.string.collection_titles), store.collection)
                        }
                        val cast = PersonRules.libraryCast(shown.people)
                        if (cast.isNotEmpty()) item("cast") { CastRow(cast) }
                        // Die Kollektionen, in denen der Titel liegt (Apple-App ab Build 150): der Name fuehrt zu ihrer Seite
                        collections.forEach { (key, of) ->
                            if (key in rows) item(key) { CardRow(key, of.name, of.items, Modifier.notesFocus(key)) { nav.openOrReturn(Page.Detail(of.id, of.name)) } }
                        }
                        // Wie auf der Seite eines Seerr-Titels (Apple Build 113): ueber "Aehnliche Titel", bei Filmen und Serien
                        if ("recommended" in rows) item("recommended") {
                            SeerrRow(stringResource(R.string.recommended), store.recommended, Modifier.notesFocus("recommended"), cards = rowMemory("recommended")) {
                                opening.open(it, model, nav)
                            }
                        }
                        if ("similar" in rows) item("similar") { CardRow("similar", stringResource(R.string.similar), store.similar, Modifier.notesFocus("similar")) }
                        item("info") {
                            val groups = DetailFacts.informationGroups(shown, source, DetailFacts.Playback(store.outlook?.kind?.method, store.outlookFailed, store.outlook?.label),
                                parts = store.parts)
                            // Die Links zu IMDb und TMDB unten im Block (Apple 112.31); auf dem Fernseher oeffnet sich kein Browser
                            val links = if (layout.isTV) emptyList() else ExternalLinks.forItem(shown)
                            if (groups.isNotEmpty() || links.isNotEmpty()) Information(groups, links, Modifier.notesFocus("info").padding(horizontal = layout.pad, vertical = 18.dp))
                        }
                    }
                    item("end") { BottomBarSpace() }
                }
                }
                TopVeil(headerPassed(list))
                // "…" oben rechts, gegenueber dem Zurueck-Knopf und im selben Abstand zum Rand (Apple Build 112); auf dem Fernseher Knoepfe im Kopf
                if (!layout.isTV) Row(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(end = layout.pad - 2.dp, top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CastButton(overImage = true)
                    DetailMoreButton(shown, store, tracks, toggle)
                }
            }
        }
        ImageBackButton({ nav.pop() }, Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = layout.pad - 2.dp, top = 6.dp))
    }
}

/**
 * Gesehen bzw. Favorit des Titels der Seite umschalten (`DetailStore.toggle`): der neue Stand steht sofort da; nimmt der Server ihn nicht an, steht
 * der alte wieder da und ein Hinweis sagt es, mit kurzem Grund (Apple `noteNotDone`, Build 112, 121.5). Danach zeigen alle Seiten den neuen Stand.
 */
@Composable
internal fun rememberToggle(store: DetailStore): (DetailStore.Toggle) -> Unit {
    val model = LocalAppModel.current
    val context = LocalContext.current.applicationContext
    return remember(store, model) {
        { which ->
            model.client.value?.let { c ->
                // Im Bereich der App: er setzt auf dem Hauptfaden fort, den der Hinweis (Toast) braucht, und endet nicht mit der Seite. Bis 1.2.127 war
                // die Aenderung verloren, wenn man gleich danach zurueckging
                model.viewModelScope.launch {
                    val saved = try { store.toggle(c, which) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        store.item?.let { noteStateNotSaved(context, model, c, it, isFavorite = which == DetailStore.Toggle.FAVORITE, e) }
                        false
                    }
                    if (saved) store.item?.let(model::itemStateChanged)
                }
            }
        }
    }
}

/**
 * Kopf der Detailseite auf Handy und Tablet, auch bei einem Titel aus Seerr: Hoehe des Bildes (Apple `DetailMetrics.headerHeight`), wie weit der
 * Titelblock darin hinaufreicht, hoechste Hoehe seines Logos. In einem niedrigen Fenster (Handy quer, geteilter Bildschirm, kleines Handy, kleines Tablet
 * quer) endet das Bild ueber der Reiterleiste, und "Abspielen" und "Gesehen" sind beim Oeffnen zu sehen. Bis 1.2.127 war das Bild auf dem Handy quer hoeher
 * als der Bildschirm: zu sehen war nur sein leerer oberer Teil.
 */
internal data class HeaderFrame(val height: Dp, val overlap: Dp, val logo: Dp) {
    /**
     * So breit ist der Titel (Logo oder Text) hoechstens: beginnt der Block schon auf der Hoehe des Zurueck-Knopfs und von "…" (geteilter Bildschirm),
     * bleibt er zwischen ihnen (je 44 breit, 2 naeher am Rand als der Inhalt, 8 Abstand); sonst ist er frei.
     */
    fun titleWidth(layout: JcLayout): Dp = if (height - overlap < BUTTONS.dp) layout.width - (layout.pad + 50.dp) * 2 else Dp.Infinity

    companion object {
        /** Die Reiterleiste mit Abstand darunter und darueber (bei Gestensteuerung; ueber den drei Tasten steht sie hoeher). */
        const val BAR = 96f
        /** Der Titelblock: Logo, Angaben, eine Zeile Tags, Knoepfe; auf dem Tablet ist das Logo hoeher. */
        const val BLOCK = 280f
        const val TABLET_BLOCK = 290f
        /** So weit reicht er auf einem gewoehnlichen Handy bzw. Tablet in das Bild. */
        private const val OVERLAP = 170f
        private const val TABLET_OVERLAP = 240f
        /** Hoeher als unter die Statusleiste geht er nicht. */
        const val TOP = 30f
        /** Bis hier reichen der Zurueck-Knopf und "…": Statusleiste, 6 Abstand, 44 hoch. */
        const val BUTTONS = 80f

        /** `page`: Hoehe der Seite, `bar`: wie viel davon unten die Reiterleiste braucht. */
        fun of(page: Float, tablet: Boolean, bar: Float = BAR): HeaderFrame {
            val room = page - bar
            if (tablet) {
                val height = minOf((page * 0.44f).coerceIn(520f, 640f), maxOf(room, BUTTONS + TABLET_OVERLAP))
                return HeaderFrame(height.dp, TABLET_OVERLAP.dp, if (room - height < TABLET_BLOCK - TABLET_OVERLAP) 96.dp else 150.dp)
            }
            val height = minOf((page * 0.5f).coerceIn(430f, 560f), maxOf(room, 250f))
            val top = (room - BLOCK).coerceIn(TOP, height - OVERLAP)
            return HeaderFrame(height.dp, (height - top).dp, if (height < 430f) 96.dp else 130.dp)
        }
    }
}

@Composable
internal fun headerFrame(): HeaderFrame = LocalLayout.current.let { layout ->
    HeaderFrame.of((LocalPageHeight.current ?: layout.height).value, layout.isTablet, (LocalChromeInsets.current.bottom + 8.dp).value)
}

/**
 * Der Titelblock kommt oben bei Uhr und Knoepfen an (Apple `scrolledDown`): ab hier steht dort `TopVeil`. Vorher reicht das Bild bis an den Rand, in Ruhe
 * auch in einem niedrigen Fenster, wo der Block schon so hoch beginnt.
 */
@Composable
internal fun headerPassed(list: LazyListState): Boolean {
    val frame = headerFrame()
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val at = with(LocalDensity.current) { (frame.height - frame.overlap - status - TOP_VEIL - VEIL_LEAD).coerceAtLeast(8.dp).toPx() }
    val passed by remember(list, at) { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > at } }
    return passed
}

/** So viel frueher beginnt der Verlauf oben zu erscheinen, damit er steht, wenn der Titelblock ihn erreicht. */
private val VEIL_LEAD = 32.dp

/**
 * Kopf auf Handy und Tablet (Apple `centeredHead` und `actions`, Build 112): Logo (bei einer Folge das der Serie als Weg zu ihr, darunter der Titel
 * der Folge), Angabenzeile, Tags, Abspielen und Gesehen. Auf dem Handy mittig, auf dem Tablet links buendig mit dem Text darunter (Apple
 * `DetailMetrics.headLeading`).
 */
@Composable
private fun DetailTop(
    shown: BaseItem, store: DetailStore, tracks: PageTracks, onToggle: (DetailStore.Toggle) -> Unit,
) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val artwork = LocalArtwork.current
    val frame = headerFrame()
    val (height, overlap, logoHeight) = frame
    val tablet = layout.isTablet
    val side = if (tablet) Alignment.Start else Alignment.CenterHorizontally
    val alignment = if (tablet) Alignment.CenterStart else Alignment.Center
    val textAlign = if (tablet) TextAlign.Start else TextAlign.Center
    val backdropItem = backdropSource(shown, store)
    // Folgen dem, was der Server zeigt (Apple 118.1): ein getauschtes Bild oder Logo erscheint nach dem stillen Nachladen an seinem Platz
    val backdrop = remember(backdropItem.id, backdropItem.face) { artwork?.backdrop(backdropItem, 1280) }
    // Bei einer Folge das Logo ihrer Serie (`Artwork.logo` nimmt das des Eintrags, der es traegt)
    val logo = remember(shown.id, shown.face) { artwork?.logo(shown, 700) }
    val target = playTarget(shown, store)
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(height)) {
            // Ohne Bild derselbe Farbverlauf wie auf den Karten und der Seite aus Seerr; das Filmsymbol stand quer hinter dem Titel
            RemoteImage(backdrop?.url, Modifier.fillMaxSize(), placeholderTitle = shown.name, placeholderText = false, blurHash = backdrop?.blurHash)
            Box(Modifier.fillMaxWidth().height(150.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent))))
            Box(Modifier.fillMaxWidth().height(300.dp).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.62f to theme.bg.copy(alpha = 0.7f), 1f to theme.bg)))
        }
        // Wenig Inhalt (kurzer Titel ohne Tags) steht unten im Bild: die Knoepfe schliessen mit ihm ab, darunter bleibt keine Luecke
        Column(
            Modifier.padding(top = height - overlap).padding(horizontal = layout.pad).fillMaxWidth().heightIn(min = overlap),
            horizontalAlignment = side,
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
        ) {
            Column(Modifier.widthIn(max = frame.titleWidth(layout)), Arrangement.spacedBy(10.dp), side) {
                if (shown.isEpisode) {
                    if (shown.seriesId != null) SeriesLogoLink(shown, logo?.url, alignment)
                    Text(shown.name.orEmpty(), style = JcType.title2.copy(fontWeight = FontWeight.Bold), color = theme.text, textAlign = textAlign,
                        modifier = Modifier.semantics { heading() })
                } else {
                    LogoTitle(logo?.url, shown.name.orEmpty(), width = if (tablet) 480.dp else 320.dp, height = logoHeight, alignment = alignment) {
                        Text(shown.name.orEmpty(), style = JcType.largeTitle, color = theme.text, textAlign = textAlign, modifier = Modifier.semantics { heading() })
                    }
                }
            }
            HeadMeta(shown, store, tablet)
            DetailTags(shown, store, tracks.source, tracks.audio, Modifier.padding(top = 2.dp))
            // "Abspielen" so breit wie sein Inhalt; wird es eng, gibt sein Balken nach, nicht die Kapsel daneben
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (shown.isMovie || shown.isEpisode || shown.isSeries || shown.isCollection) {
                    PlayAction(shown, target, store, tracks, Modifier.weight(1f, fill = false))
                }
                PlayedCapsule(store.played) { onToggle(DetailStore.Toggle.PLAYED) }
            }
        }
    }
}

/** Wessen Bild oben steht: eine Kollektion ohne eigenes nimmt das des ersten Titels mit einem. */
internal fun backdropSource(shown: BaseItem, store: DetailStore): BaseItem =
    if (shown.isCollection && shown.backdropImageTags.isNullOrEmpty()) store.collection.firstOrNull { !it.backdropImageTags.isNullOrEmpty() } ?: shown else shown

/**
 * Folge: das Logo der Serie (ohne Logo ihr Name) ueber dem Titel der Folge, als Weg zur Serie (Apple `seriesLink`; Fernseher 220 x 55, Apple 440 x 110
 * Punkte, erreichbar mit "nach oben" von den Knoepfen).
 */
@Composable
internal fun SeriesLogoLink(shown: BaseItem, logoUrl: String?, alignment: Alignment, modifier: Modifier = Modifier) {
    val theme = LocalTheme.current
    val layout = LocalLayout.current
    val (width, height) = when {
        layout.isTV -> 220.dp to 55.dp
        // Darunter steht noch der Titel der Folge: dem Logo der Serie bleibt entsprechend weniger als dem eines Films, auch in einem niedrigen Fenster
        layout.isTablet -> 380.dp to headerFrame().logo - 40.dp
        else -> 270.dp to minOf(80.dp, headerFrame().logo - 40.dp)
    }
    val open = rememberSeriesOpener(shown)
    val name = shown.seriesName.orEmpty()
    val spoken = stringResource(R.string.go_to_named_show, name)
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier.pressFeedback(interaction, 0.96f, fade = false, focusShape = RoundedCornerShape(12.dp))
            .clickable(interaction, null, role = Role.Button, onClick = open)
            .clearAndSetSemantics { contentDescription = spoken; role = Role.Button },
    ) {
        LogoTitle(logoUrl, name, width = width, height = height, alignment = alignment) {
            Text(name, style = JcType.headline, color = theme.muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = if (alignment == Alignment.Center) TextAlign.Center else TextAlign.Start)
        }
    }
}

/** Zur Seite der Serie einer Folge. */
@Composable
private fun rememberSeriesOpener(shown: BaseItem): () -> Unit {
    val nav = LocalNavigator.current
    return remember(shown.id, shown.seriesId) { { shown.seriesId?.let { nav.openOrReturn(Page.Detail(it, shown.seriesName)) } } }
}

/**
 * Die Teile der Angabenzeile (Apple `metaLine`): bei Folgen "S1 · E3", Jahr, Freigabe, Laufzeit (bei einem Film aus mehreren Dateien die aller Teile,
 * `runtime`), Staffeln bzw. Titel einer Kollektion (`count`, `DetailStore.metaCount`), Bewertung. Ohne `officialRating` (Fernseher): die Freigabe steht
 * dort als Marke (`TvRatingBadge`).
 */
private fun metaParts(item: BaseItem, count: Int? = null, runtime: Double? = null, officialRating: Boolean = true): List<String> = buildList {
    if (item.isEpisode) Format.episodeNumbers(item).takeIf { it.isNotEmpty() }?.let { add(it) }
    item.productionYear?.let { add(it.toString()) }
    if (officialRating) item.officialRating?.takeIf { it.isNotBlank() }?.let { add(it) }
    Format.runtime(runtime ?: item.runtimeSeconds)?.let { add(it) }
    if (item.isSeries) count?.let { n -> Format.seasonCount(n).takeIf { it.isNotEmpty() }?.let { add(it) } }
    if (item.isCollection) (count ?: item.childCount)?.takeIf { it > 0 }?.let { add(Libraries.countLabel(it)) }
    item.communityRating?.let { r -> Format.rating(r).takeIf { it.isNotEmpty() }?.let { add(it) } }
}

/**
 * Angabenzeile auf dem Fernseher (Apple TV `tvTail`): Jahr, Laufzeit, Staffeln bzw. Titel, Bewertung; Art und Genres stehen in der Zeile darueber, die
 * Freigabe als Marke daneben.
 */
internal fun tvMetaLine(item: BaseItem, count: Int? = null, runtime: Double? = null): String =
    metaParts(item, count, runtime, officialRating = false).joinToString(" · ")

/**
 * Angabenzeile im Kopf (Apple `HeadMetaLine` und `metaBlock`, 112.34): vorn bis zu zwei Genres (Tablet drei), dann Jahr, Freigabe, Laufzeit, Bewertung.
 * Sie bleibt einzeilig: passen nicht alle Genres, nennt sie eins weniger, zuletzt keins; erst dann bricht sie um. Eine Folge nennt vorn den Namen ihrer
 * Serie als Weg zu ihr (heller und kraeftiger); passt beides nicht in eine Zeile, steht er darueber.
 */
@Composable
private fun HeadMeta(shown: BaseItem, store: DetailStore, leading: Boolean) {
    val parts = metaParts(shown, store.metaCount, store.parts?.totalSeconds)
    val series = shown.seriesName?.takeIf { shown.isEpisode && shown.seriesId != null && it.isNotEmpty() }
    if (series == null) {
        FittedMetaLine(if (shown.isEpisode) emptyList() else shown.genres.orEmpty(), parts, leading)
        return
    }
    val theme = LocalTheme.current
    val style = JcType.subheadline
    val muted = theme.text.copy(alpha = 0.7f)
    val measurer = rememberTextMeasurer()
    val openSeries = rememberSeriesOpener(shown)
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = if (leading) Alignment.TopStart else Alignment.TopCenter) {
        val linkStyle = TextLinkStyles(SpanStyle(fontWeight = FontWeight.SemiBold, color = theme.text))
        val link = LinkAnnotation.Clickable("series", linkStyle) { openSeries() }
        val line = parts.joinToString(" · ")
        val single = buildAnnotatedString {
            withLink(link) { append(series) }
            if (line.isNotEmpty()) append(" · $line")
        }
        if (measurer.ratingWidth(single, style) <= constraints.maxWidth) {
            RatingText(single, style = style, color = muted, maxLines = 1, softWrap = false)
        } else {
            Column(horizontalAlignment = if (leading) Alignment.Start else Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(buildAnnotatedString { withLink(link) { append(series) } }, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (line.isNotEmpty()) RatingText(wrappingLine(parts), style = style.copy(textAlign = if (leading) TextAlign.Start else TextAlign.Center), color = muted)
            }
        }
    }
}

/**
 * Angabenzeile, die umbrechen muss (grosse Schrift, schmale Spalte): nur nach einem Punkt, nie innerhalb einer Angabe ("1 Std. 30 Min.", "★ 6.3"
 * stand sonst als "★" am Zeilenende und "6.3" allein darunter) und nie vor dem Punkt (eine Zeile beginnt nicht mit "·").
 */
internal fun wrappingLine(parts: List<String>): String = parts.joinToString(" · ") { it.replace(' ', ' ') }

/**
 * Einzeilige Angabenzeile mit den Genres vorn (Apple `HeadMetaLine`): bis zu zwei Genres (Tablet drei), passen nicht alle, eins weniger, zuletzt
 * keins; erst dann bricht sie um. Gemeinsam fuer die Detailseite und die Seite eines Seerr-Titels.
 */
@Composable
internal fun FittedMetaLine(genres: List<String>, parts: List<String>, leading: Boolean, modifier: Modifier = Modifier) {
    val style = JcType.subheadline
    val muted = LocalTheme.current.text.copy(alpha = 0.7f)
    val names = genres.filter { it.isNotBlank() }
    val most = minOf(names.size, if (LocalLayout.current.isTablet) 3 else 2)
    if (most == 0 && parts.isEmpty()) return
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = if (leading) Alignment.TopStart else Alignment.TopCenter) {
        val max = constraints.maxWidth
        val single = (most downTo 0).map { n -> (names.take(n) + parts).joinToString(" · ") }
            .firstOrNull { it.isNotEmpty() && measurer.ratingWidth(it, style) <= max }
        if (single != null) RatingText(single, style = style, color = muted, maxLines = 1, softWrap = false)
        else RatingText(wrappingLine(parts.ifEmpty { names.take(1) }), style = style.copy(textAlign = if (leading) TextAlign.Start else TextAlign.Center), color = muted)
    }
}

/**
 * Tags der Fassung: nur die hervorgehobenen (Bild, Ton, Wiedergabe), die Wiedergabe vorn (Apple 112.17, auch auf dem Fernseher). Die Marke "Gesehen"
 * davor ist entfallen, den Stand zeigt der Knopf. Ohne Datei (Serie, Kollektion) keine Tags. Der Platz des Wiedergabe-Tags steht schon, bis der Server
 * geantwortet hat; dann blendet es ein. Es gilt fuer den Player dieses Geraets: mit einem Fernseher verbunden (`CastHub`) steht es nicht da.
 */
@Composable
internal fun DetailTags(shown: BaseItem, store: DetailStore, source: MediaSource?, audio: MediaStream?, modifier: Modifier = Modifier) {
    if (source == null) return
    val casting by LocalAppModel.current.cast.state.collectAsState()
    val playable = shown.isMovie || shown.isEpisode
    val outlook = store.outlook
    val playback = if (playable && !store.outlookFailed && !casting.connected) (outlook?.kind?.method ?: "DirectStream") else null
    val tags = remember(source, audio, playback) { MediaTags.page(source, audio, playback) }
    if (tags.isEmpty()) return
    MediaTagRow(tags, size = TagSize.REGULAR, surface = TagSurface.PAGE, modifier = modifier.padding(vertical = 4.dp),
        concealed = { it.kind.group == MediaTag.Group.PLAYBACK && outlook == null })
}

/**
 * Was "Abspielen" startet: der Titel selbst (bei einem Film aus mehreren Dateien der gewaehlte Teil, sonst der, in dem es weitergeht), bei Serien die
 * naechste bzw. angefangene Folge, sonst die erste der gezeigten Staffel, bei Kollektionen der erste ungesehene Titel. Kamen die Folgen nicht, startet die
 * Serie selbst: der Start sucht ihre Folge dann noch einmal und sagt sonst den Grund.
 */
internal fun playTarget(shown: BaseItem, store: DetailStore): BaseItem? = when {
    shown.isSeries -> store.seriesTarget ?: shown.takeIf { store.detailsReady && store.seasons.isNotEmpty() }
    shown.isCollection -> store.collection.firstOrNull { it.userData?.played != true } ?: store.collection.firstOrNull()
    // Der erste Teil ist der Eintrag der Seite selbst, nicht die Abschrift in der Liste der Teile
    else -> store.parts?.let { p -> p.parts[store.partIndex].takeIf { it.id != shown.id } } ?: shown
}

/**
 * Fassung und Spuren des Titels der Seite, wie sie im Menue "…" stehen und mit "Abspielen" laufen: was gewaehlt ist (`DetailStore.choice`), sonst nach den
 * Einstellungen (`TrackWish.tracks`, wie im Player).
 */
internal class PageTracks(private val item: BaseItem, val choice: TrackWish.Choice, private val how: TrackWish.How) {
    val sources: List<MediaSource> = item.mediaSources.orEmpty()
    val source: MediaSource? = sources.firstOrNull { it.id == choice.mediaSourceId } ?: sources.firstOrNull()
    private val running = TrackWish.tracks(source, choice, how)
    val audioIndex: Int? get() = running.audioIndex
    val subtitleIndex: Int get() = running.subtitleIndex
    val audio: MediaStream? = source?.audios?.firstOrNull { it.index == audioIndex }

    /** Eine andere Fassung: mit denselben Spuren unter ihren Nummern dort. Dieselbe noch einmal aendert nichts. */
    fun version(id: String?): TrackWish.Choice = if (id == source?.id) choice.inside(source) else TrackWish.forVersion(id, item, source, choice, how)
    fun audio(index: Int): TrackWish.Choice = choice.inside(source).copy(audioIndex = index)
    fun subtitle(index: Int): TrackWish.Choice = choice.inside(source).copy(subtitleIndex = index)
    /** Ein spaeterer Teil des Films ist ein eigener Eintrag mit eigenen Spuren: er bekommt, was hier gewaehlt ist, als Wunsch. */
    fun laterPart(part: BaseItem): TrackWish.Choice = TrackWish.forLaterPart(part, source, choice, how)
}

/**
 * Startet `target`; beim Titel selbst mit der gewaehlten Fassung und den gewaehlten Spuren, bei einem spaeteren Teil mit denselben, soweit er sie hat; die
 * Wiedergabe erfaehrt den ersten Teil, um die Teile zu kennen. Von vorn auch, waehrend "Gesehen" gespeichert wird (`savingPlayed`).
 */
private fun playRequest(shown: BaseItem, t: BaseItem, store: DetailStore, tracks: PageTracks, fromStart: Boolean = false): PlayRequest {
    val choice = when {
        t.id == shown.id -> tracks.choice
        store.parts != null -> tracks.laterPart(t)
        else -> TrackWish.Choice()
    }
    return PlayRequest(t, choice, fromStart = fromStart || store.savingPlayed, partsOf = shown.id.takeIf { store.parts != null })
}

/**
 * Handy und Tablet (Apple `PlayButtonLabel`, Build 112 und 112.36): das Abspiel-Symbol, bei einer Serie die Folge, bei einem angefangenen Titel ein
 * Balken mit dem Stand, dahinter die Laufzeit bzw. die Restzeit (`Format.playContent`); ohne bekannte Laufzeit und bei einem nicht angefangenen Film
 * "Abspielen". Wird es eng, gibt der Balken nach, die Zeit wird nie gekuerzt. Fuer die Bedienungshilfen die Beschriftung in Worten.
 */
@Composable
private fun PlayAction(shown: BaseItem, target: BaseItem?, store: DetailStore, tracks: PageTracks, modifier: Modifier) {
    val play = rememberPlayStart()
    PlayContentButton(target, shown, play.busy, { play.start(playRequest(shown, it, store, tracks)) }, modifier)
}

/** `busy`: von der Serie, die starten soll, wird gerade die Folge gesucht. */
private class PlayStart(val busy: Boolean, val start: (PlayRequest) -> Unit)

/** "Abspielen" der Seite. Kennt sie von einer Serie nur diese selbst (`playTarget`), geht der Player erst mit ihrer Folge auf (`PlaybackHost.seriesRequest`). */
@Composable
private fun rememberPlayStart(): PlayStart {
    val model = LocalAppModel.current
    val context = LocalContext.current.applicationContext
    val nav = LocalNavigator.current
    val entry = LocalEntry.current
    val scope = rememberPageScope()
    var busy by retained("playSearch") { mutableStateOf(false) }
    return PlayStart(busy) { request ->
        if (!request.item.isSeries) model.play(request)
        else if (!busy) {
            busy = true
            scope.launch {
                // Inzwischen auf einer anderen Seite: der Player geht nicht mehr darueber auf
                try { PlaybackHost.seriesRequest(context, model, request.item)?.takeIf { entry == null || nav.top === entry }?.let(model::play) } finally { busy = false }
            }
        }
    }
}

/** Der Knopf selbst (bis 1.2.87 auch auf der Seite eines Seerr-Titels; dort steht seit Apple 121.6 "Zur Serie" / "Zum Film"). */
@Composable
private fun PlayContentButton(target: BaseItem?, shown: BaseItem?, busy: Boolean, onPlay: (BaseItem) -> Unit, modifier: Modifier = Modifier) {
    val content = remember(target, shown) { Format.playContent(target, shown) }
    val label = Format.playLabel(target, shown)
    PrimaryContentButton(
        { target?.let(onPlay) }, label, modifier, state = if (busy) stringResource(R.string.loading) else content?.value,
        enabled = target != null, minWidth = if (LocalLayout.current.isTablet) 170.dp else 130.dp,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp) else Icon(JcIcons.Play, null, Modifier.size(20.dp))
        if (content == null) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        } else {
            if (content.episode.isNotEmpty()) Text(content.episode, maxLines = 1, softWrap = false)
            content.progress?.let { PlayBar(it.toFloat(), Modifier.weight(1f, fill = false)) }
            // Ziffern gleich breit: die Restzeit springt nicht, wenn sie sich aendert
            Text(content.time, style = androidx.compose.material3.LocalTextStyle.current.copy(fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
        }
    }
}

/** Balken im Knopf "Abspielen": in der Schriftfarbe des Knopfs, 24 bis 56 breit, 5 hoch. */
@Composable
private fun PlayBar(fraction: Float, modifier: Modifier) {
    val ink = LocalContentColor.current
    Box(modifier.widthIn(min = 24.dp, max = 56.dp).fillMaxWidth().height(5.dp).clip(CircleShape).background(ink.copy(alpha = 0.32f))) {
        Box(Modifier.widthIn(min = 5.dp).fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(ink))
    }
}

/**
 * Gesehen (Apple `playedButton`, Build 112): ungesehen ein runder Knopf mit dem Haken, gesehen faehrt er zur Kapsel "✓ Gesehen" aus; die Schrift
 * erscheint dabei in der wachsenden Kapsel. Mit "Bewegung reduzieren" ohne Bewegung.
 */
@Composable
private fun PlayedCapsule(played: Boolean, onToggle: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val reduced = LocalMotionReduced.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val container by animateColorAsState(if (played) scheme.primaryContainer else scheme.secondaryContainer, if (reduced) snap() else Motion.fade(), label = "played")
    val ink by animateColorAsState(if (played) scheme.onPrimaryContainer else scheme.onSecondaryContainer, if (reduced) snap() else Motion.fade(), label = "playedInk")
    val pad by animateDpAsState(if (played) 14.dp else 0.dp, if (reduced) snap() else Motion.move(), label = "playedPad")
    val label = stringResource(if (played) R.string.mark_unwatched else R.string.mark_watched)
    val state = stringResource(if (played) R.string.watched else R.string.not_watched)
    // So hoch wie die runden Knoepfe (Apple `GlassStateButtonStyle`: 46, hier die Mindestgroesse fuer Beruehrung); mittig neben "Abspielen"
    Row(
        Modifier.height(48.dp).widthIn(min = 48.dp)
            .pressFeedback(interaction, scale = 1f, fade = false, focusShape = CircleShape)
            .clip(CircleShape).background(container)
            .clickable(interaction, ripple(), role = Role.Button) {
                haptic.performHapticFeedback(if (played) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                onToggle()
            }
            .clearAndSetSemantics { contentDescription = label; stateDescription = state; role = Role.Button }
            .padding(horizontal = pad),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (played) JcIcons.CheckCircleFill else JcIcons.CheckCircle, null, tint = ink, modifier = Modifier.size(22.dp))
        AnimatedVisibility(
            played,
            enter = if (reduced) fadeIn(snap()) else fadeIn(Motion.fade()) + expandHorizontally(Motion.move(), expandFrom = Alignment.Start),
            exit = if (reduced) fadeOut(snap()) else fadeOut(Motion.fade()) + shrinkHorizontally(Motion.move(), shrinkTowards = Alignment.Start),
        ) {
            CappedFontScale {
                Text(stringResource(R.string.watched), style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

private enum class MoreSub { PART, VERSION, AUDIO, SUBTITLES }

/**
 * "…" oben rechts (Apple `moreActions`, Build 112): Von vorn und Trailer; Version, Ton und Untertitel als Untermenues mit dem gewaehlten Wert (die
 * Felder dafuer stehen nicht mehr auf der Seite); Favorit (der Eintrag zeigt den Stand) und, mit verbundenem Seerr und dem Recht dazu, "Problem
 * melden". Ein Untermenue zeigt oben "Zurueck" ins Hauptmenue; eine Wahl schliesst das Menue.
 */
@Composable
private fun DetailMoreButton(shown: BaseItem, store: DetailStore, tracks: PageTracks, onToggle: (DetailStore.Toggle) -> Unit) {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val seerrConnection by model.seerr.connection.collectAsState()
    val seerrUser by model.seerr.user.collectAsState()
    var open by remember { mutableStateOf(false) }
    val sub = remember { SubmenuState<MoreSub>() }
    var report by rememberIssueReport(shown)
    val playable = shown.isMovie || shown.isEpisode
    val trailer = remember(shown.id) { Media.trailerVideoId(shown) }
    // "Von vorn", wenn es eine Stelle zum Fortsetzen gibt, bei Teilen auch, wenn es in einem spaeteren weiterginge (beginnt beim ersten Teil)
    val canRestart = playable && (shown.resumeSeconds != null || (store.parts?.resumeIndex ?: 0) > 0)
    val selectors = playable && store.detailsReady && tracks.source != null
    val canReport = seerrConnection.status == dev.jellycloud.player.app.SeerrHub.Status.CONNECTED && (shown.isMovie || shown.isSeries || shown.isEpisode) &&
        dev.jellycloud.player.core.SeerrRequests.Issues.canReport(seerrUser?.permissions)
    val favorite = shown.userData?.isFavorite == true
    fun close() { open = false }
    Box {
        TonalIconButton(JcIcons.More, stringResource(R.string.more), { sub.reset(); open = true }, size = 44.dp, iconSize = 22.dp, shade = Color.Black.copy(alpha = 0.4f))
        AppMenu(open, ::close, title = shown.name, modifier = Modifier.animateContentSize(if (LocalMotionReduced.current) snap() else Motion.move()), submenu = sub) {
            when (val at = sub.sub) {
                null -> {
                    if (canRestart || trailer != null) {
                        if (canRestart) AppMenuItem(stringResource(R.string.start_over), { close(); model.play(playRequest(shown, shown, store, tracks, fromStart = true)) }, JcIcons.Restart)
                        // Trailer (YouTube): in der YouTube-App oder im Browser des Geraets (YouTube verweigert eingebettete Videos in WebViews)
                        if (trailer != null) AppMenuItem("Trailer", {
                            close()
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$trailer"))) }
                        }, JcIcons.PlayRect)
                        AppMenuDivider()
                    }
                    if (selectors) {
                        SelectorEntries(store, tracks, sub)
                        AppMenuDivider()
                    }
                    AppMenuItem(if (favorite) stringResource(R.string.favorite_remove) else stringResource(R.string.favorite_add), {
                        close()
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        onToggle(DetailStore.Toggle.FAVORITE)
                    }, if (favorite) JcIcons.HeartFill else JcIcons.Heart)
                    // Bei Seerr sind noch Staffeln offen: die Seite der Serie dort, mit der Staffelwahl (Apple Build 94)
                    store.missingSeasonsAt?.let { tmdb ->
                        AppMenuItem(stringResource(R.string.request_more_seasons), { close(); nav.push(Page.SeerrTitle("tv", tmdb, shown.name)) }, JcIcons.Plus)
                    }
                    if (canReport) AppMenuItem(stringResource(R.string.report_problem), { close(); report = IssueReport(model, shown) }, JcIcons.Warning)
                }
                else -> SelectorSubmenu(at, store, tracks, { sub.back() }, ::close)
            }
        }
    }
    report?.let { ReportIssue(it) { report = null } }
}

/**
 * Die Eintraege der Spurwahl im Menue "…": Teil (Film aus mehreren Dateien: welcher "Abspielen" startet, "1 von 2", Apple-App 109.7), Version, Ton und
 * Untertitel, je mit dem gewaehlten Wert und als Untermenue. Fassung und Spuren gehoeren zum ersten Teil: ist ein spaeterer gewaehlt, stehen sie
 * nicht da; was vorher gewaehlt war, geht mit (`PageTracks.laterPart`). Zurueck aus einem Untermenue liegt der Fokus des Fernsehers wieder auf seinem
 * Eintrag (`SubmenuState.from`).
 */
@Composable
private fun SelectorEntries(store: DetailStore, tracks: PageTracks, sub: SubmenuState<MoreSub>) {
    val parts = store.parts
    val source = tracks.source ?: return
    val audios = source.audios
    val subs = source.subtitles
    if (parts != null) AppMenuItem(stringResource(R.string.part), { sub.open(MoreSub.PART) }, JcIcons.Parts,
        detail = stringResource(R.string.n_of_m, store.partIndex + 1, parts.count), next = true, startFocus = sub.from == MoreSub.PART)
    if (store.partIndex != 0) return
    if (tracks.sources.size > 1) AppMenuItem("Version", { sub.open(MoreSub.VERSION) }, JcIcons.Layers, detail = source.name ?: "Version", next = true,
        startFocus = sub.from == MoreSub.VERSION)
    if (audios.isNotEmpty()) AppMenuItem(stringResource(R.string.audio), { sub.open(MoreSub.AUDIO) }, JcIcons.Audio, next = true, startFocus = sub.from == MoreSub.AUDIO,
        detail = tracks.audio?.let { TrackLabel.fieldTitle(it, stringResource(R.string.audio), audios) } ?: stringResource(R.string.automatic))
    AppMenuItem(stringResource(R.string.subtitles), { sub.open(MoreSub.SUBTITLES) }, JcIcons.Subtitles, next = true, startFocus = sub.from == MoreSub.SUBTITLES,
        detail = subs.firstOrNull { it.index == tracks.subtitleIndex }?.let { TrackLabel.fieldTitle(it, stringResource(R.string.subtitles), subs) } ?: stringResource(R.string.off))
}

/** Ein Untermenue der Spurwahl: oben "Zurueck" ins Hauptmenue, die Ueberschrift, darunter die Werte mit Haken an der Wahl; eine Wahl schliesst das Menue. */
@Composable
private fun SelectorSubmenu(which: MoreSub, store: DetailStore, tracks: PageTracks, back: () -> Unit, close: () -> Unit) {
    AppMenuItem(stringResource(R.string.back), back, JcIcons.ChevronLeft)
    when (which) {
        MoreSub.PART -> {
            val parts = store.parts
            AppMenuHeading(stringResource(R.string.part))
            parts?.parts?.indices?.forEach { i ->
                AppMenuItem(stringResource(R.string.part_n, i + 1), { close(); store.partChoice = i }, checked = i == store.partIndex, detail = parts.detail(i))
            }
        }
        MoreSub.VERSION -> {
            AppMenuHeading("Version")
            tracks.sources.forEach { s ->
                AppMenuItem(s.name ?: "Version", { close(); store.choose(tracks.version(s.id), version = true) }, checked = s.id == tracks.source?.id)
            }
        }
        MoreSub.AUDIO -> {
            val audios = tracks.source?.audios.orEmpty()
            AppMenuHeading(stringResource(R.string.audio))
            audios.forEach { a ->
                AppMenuItem(TrackLabel.menuTitle(a, stringResource(R.string.audio), audios), { close(); store.choose(tracks.audio(a.index)) }, checked = a.index == tracks.audioIndex)
            }
        }
        MoreSub.SUBTITLES -> {
            val subs = tracks.source?.subtitles.orEmpty()
            AppMenuHeading(stringResource(R.string.subtitles))
            AppMenuItem(stringResource(R.string.off), { close(); store.choose(tracks.subtitle(-1)) }, checked = subs.none { it.index == tracks.subtitleIndex })
            subs.forEach { s ->
                AppMenuItem(TrackLabel.menuTitle(s, stringResource(R.string.subtitles), subs), { close(); store.choose(tracks.subtitle(s.index)) },
                    checked = s.index == tracks.subtitleIndex)
            }
        }
    }
}

/**
 * Fernseher: "…" als letzter runder Knopf neben "Abspielen" (Apple TV 145.23): Teil, Version, Ton und Untertitel als Untermenues in der Glaskarte am
 * Knopf, je mit dem gewaehlten Wert (bis 1.2.104 eine Reihe von Feldern unter dem Bild). "Zurueck" der Fernbedienung schliesst im Untermenue nur
 * dieses; eine Wahl schliesst die Karte, der Fokus steht wieder auf "…".
 */
@Composable
private fun TvMoreButton(shown: BaseItem, store: DetailStore, tracks: PageTracks, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    val sub = remember { SubmenuState<MoreSub>() }
    fun close() { open = false }
    Box {
        TonalIconButton(JcIcons.More, stringResource(R.string.more), { sub.reset(); open = true }, modifier)
        AppMenu(open, ::close, title = shown.name, submenu = sub) {
            when (val at = sub.sub) {
                null -> SelectorEntries(store, tracks, sub)
                else -> SelectorSubmenu(at, store, tracks, { sub.back() }, ::close)
            }
        }
    }
}

/** Ein runder Knopf neben "Abspielen" auf dem Fernseher. */
private class TvAction(val icon: androidx.compose.ui.graphics.vector.ImageVector, val label: String, val onClick: () -> Unit)

/**
 * Fernseher (Apple TV `actions`, Plan-Apple-B118 TV2b): "Abspielen" bzw. "Fortsetzen ab …" immer weiss, daneben runde Knoepfe fuer Von vorn (mit einer
 * Stelle zum Fortsetzen), Trailer, Favorit, Gesehen und Problem melden (Seerr); jede Aktion ein eigener Knopf (bis 1.2.75: Gesehen, Favorit, Trailer,
 * Melden und "Mehr" mit denselben Aktionen und "Zur Serie", die jetzt das Logo der Serie ist). Am Ende "…" mit der Spurwahl als Untermenues
 * (`TvMoreButton`, Apple TV 145.23), bei Filmen und Folgen, sobald die Dateien bekannt sind. Den Stand zeigt das Symbol (gefuellt: Favorit, gesehen)
 * wie bei Apple, nicht eine Akzentflaeche. Nach links aus dem ersten und nach rechts aus dem letzten Knopf geht der Fokus nicht weiter (er sprang
 * sonst schraeg in die Abschnitte darunter). `play` bekommt den Fokus, wer von oben oder unten in den Bildkopf kommt (ohne "Abspielen" der erste
 * Knopf).
 */
@Composable
internal fun TvActions(
    shown: BaseItem, target: BaseItem?, store: DetailStore, tracks: PageTracks, onToggle: (DetailStore.Toggle) -> Unit, play: FocusRequester,
) {
    val model = LocalAppModel.current
    val playItem = rememberPlayStart()
    val context = LocalContext.current
    val seerrConnection by model.seerr.connection.collectAsState()
    val seerrUser by model.seerr.user.collectAsState()
    var report by rememberIssueReport(shown)
    val playable = shown.isMovie || shown.isEpisode
    val canRestart = playable && (shown.resumeSeconds != null || (store.parts?.resumeIndex ?: 0) > 0)
    val trailer = remember(shown.id) { Media.trailerVideoId(shown) }
    val played = store.played
    val favorite = shown.userData?.isFavorite == true
    val canReport = seerrConnection.status == dev.jellycloud.player.app.SeerrHub.Status.CONNECTED && (shown.isMovie || shown.isSeries || shown.isEpisode) &&
        dev.jellycloud.player.core.SeerrRequests.Issues.canReport(seerrUser?.permissions)
    val actions = buildList {
        if (canRestart) add(TvAction(JcIcons.Restart, stringResource(R.string.start_over)) {
            playItem.start(playRequest(shown, shown, store, tracks, fromStart = true))
        })
        // YouTube: in der YouTube-App oder im Browser des Geraets (YouTube verweigert eingebettete Videos in WebViews)
        if (trailer != null) add(TvAction(JcIcons.PlayRect, "Trailer") {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$trailer"))) }
        })
        add(TvAction(if (favorite) JcIcons.HeartFill else JcIcons.Heart,
            stringResource(if (favorite) R.string.favorite_remove else R.string.favorite_add)) { onToggle(DetailStore.Toggle.FAVORITE) })
        add(TvAction(if (played) JcIcons.CheckCircleFill else JcIcons.CheckCircle,
            stringResource(if (played) R.string.mark_unwatched else R.string.mark_watched)) { onToggle(DetailStore.Toggle.PLAYED) })
        if (canReport) add(TvAction(JcIcons.Warning, stringResource(R.string.report_problem)) { report = IssueReport(model, shown) })
    }
    val hasPlay = hasTvPlay(shown)
    val playEnabled = hasPlay && target != null
    val selectors = playable && store.detailsReady && tracks.source != null
    // Abstand 19 (Apple 38 pt): Platz fuer das Anheben mit dem Fokus, nichts beruehrt sich. Ohne "Abspielen" fuehrt `play` auf den ersten Knopf. Kein
    // Fokusgedaechtnis an den runden Knoepfen: keiner fuehrt auf eine andere Seite, und es naehme "Abspielen" den Fokus, der beim Laden zuerst auf
    // ihnen liegt (`FocusMemory.wantsPrimary`)
    Row(horizontalArrangement = Arrangement.spacedBy(19.dp), verticalAlignment = Alignment.CenterVertically) {
        if (hasPlay) {
            PrimaryButton(Format.playLabel(target, shown), { target?.let { playItem.start(playRequest(shown, it, store, tracks)) } },
                Modifier.focusRequester(play).focusProperties { left = FocusRequester.Cancel }, fullWidth = false, enabled = playEnabled, busy = playItem.busy,
                icon = JcIcons.Play)
        }
        actions.forEachIndexed { i, a ->
            TonalIconButton(a.icon, a.label, a.onClick, Modifier.then(if (i == 0 && !hasPlay) Modifier.focusRequester(play) else Modifier).focusProperties {
                if (i == 0 && !playEnabled) left = FocusRequester.Cancel
                if (i == actions.lastIndex && !selectors) right = FocusRequester.Cancel
            })
        }
        if (selectors) TvMoreButton(shown, store, tracks, Modifier.focusProperties { right = FocusRequester.Cancel })
    }
    report?.let { ReportIssue(it) { report = null } }
}

/** Fernseher: hat die Seite "Abspielen" (Film, Folge, Serie, Kollektion)? */
internal fun hasTvPlay(shown: BaseItem): Boolean = shown.isMovie || shown.isEpisode || shown.isSeries || shown.isCollection

/** Slogan ueber der Handlung (Apple 112.33), die Handlung aufklappbar. Die Genres nennen die Angabenzeile im Kopf und der Block "Informationen". */
@Composable
private fun Overview(item: BaseItem, modifier: Modifier) {
    val theme = LocalTheme.current
    val tagline = item.taglines?.firstOrNull()?.takeIf { it.isNotBlank() }
    val overview = item.overview?.takeIf { it.isNotBlank() }
    if (tagline == null && overview == null) return
    Column(modifier.widthIn(max = LocalLayout.current.readable), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        tagline?.let { Text(it, style = JcType.body.copy(fontWeight = FontWeight.SemiBold), color = theme.text) }
        overview?.let { ExpandableText(it) }
    }
}

@Composable
fun ExpandableText(text: String, collapsedLines: Int = 4) {
    val theme = LocalTheme.current
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    Column(Modifier.animateContentSize().clickable(enabled = overflows || expanded, onClickLabel = if (expanded) stringResource(R.string.less) else stringResource(R.string.more)) { expanded = !expanded }) {
        Text(text, style = JcType.body, color = theme.text, maxLines = if (expanded) Int.MAX_VALUE else collapsedLines, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow })
        if (overflows || expanded) Text(if (expanded) stringResource(R.string.less) else stringResource(R.string.more), style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.accentFg,
            modifier = Modifier.padding(top = 4.dp))
    }
}

/**
 * Zeile einer Folge: Standbild (Tippen spielt), Titel, Laufzeit, Handlung. Die Zeile ist ein Ziel (Apple 145.1): langes Druecken oeffnet das Menue
 * ueberall auf ihr, auch am Rand, im Abstand zwischen Bild und Text und auf dem Bild; ein Tipp neben dem Bild oeffnet die Folge. Bis 1.2.101 nahm
 * nur der Text beides an, Rand und Abstand taten nichts, und die Welle fuellte ein Rechteck in der runden Zeile. `fromStart`: von vorn
 * (`DetailStore.savingPlayed`).
 */
@Composable
private fun EpisodeRow(e: BaseItem, fromStart: Boolean, modifier: Modifier) {
    val theme = LocalTheme.current
    val artwork = LocalArtwork.current
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val thumb = remember(e.id, e.face) { artwork?.thumb(e, 480) }
    val row = remember { MutableInteractionSource() }
    val image = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(22.dp)
    val title = listOfNotNull(e.indexNumber?.let { "$it." }, e.name).joinToString(" ")
    val more = stringResource(R.string.more)
    val playTitle = stringResource(R.string.play_title, title)
    WithItemActions(e, modifier) { onLong ->
        Box(Modifier.fillMaxWidth().contentCard(22.dp)) {
            // Die Welle in der Rundung der Zeile, als eigene Lage: beschnitte die Zeile sich selbst, verloere das Bild seinen Schatten
            Box(Modifier.matchParentSize().clip(shape).indication(row, ripple()))
            Row(
                Modifier.fillMaxWidth().pressFeedback(row, scale = 1f, fade = false, focusShape = shape)
                    .combinedClickable(row, null, role = Role.Button, onClickLabel = stringResource(R.string.open_episode), onLongClickLabel = more,
                        onClick = { nav.push(Page.Detail(e.id, e.name)) }, onLongClick = onLong)
                    .testTag("episodeRow").padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.width(150.dp).height(84.dp).cardPress(image).cardChrome(14.dp)
                    .combinedClickable(image, null, role = Role.Button, onClickLabel = stringResource(R.string.play), onLongClickLabel = more,
                        onClick = { model.play(PlayRequest(e, fromStart = fromStart)) }, onLongClick = onLong)
                    .semantics { contentDescription = playTitle }) {
                    RemoteImage(thumb?.url, Modifier.fillMaxSize(), placeholderTitle = e.name, placeholderText = false, blurHash = thumb?.blurHash)
                    Icon(JcIcons.PlayCircle, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.align(Alignment.Center).size(30.dp))
                    ProgressBar(e, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp))
                    Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) { PlayedMark(e) }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, style = JcType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = theme.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Format.runtime(e.runtimeSeconds)?.let { Text(it, style = JcType.caption, color = theme.muted) }
                    e.overview?.takeIf { it.isNotBlank() }?.let { Text(it, style = JcType.caption, color = theme.muted, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}

/**
 * Welche Folgen auftreten: die einer Staffel, die an die Stelle einer anderen tritt (Apple 115.5, `pageArrival`), jede einmal; beim Zurueckrollen
 * zu ihr steht sie einfach da. Die Folgen, mit denen die Seite oeffnet, stehen mit ihr da.
 */
internal class EpisodeArrival {
    private var season: String? = null
    private var swapped = false
    private val risen = HashSet<String>()

    fun rises(shownFor: String?, id: String): Boolean {
        if (shownFor == null) return false
        if (shownFor != season) { swapped = season != null; season = shownFor; risen.clear() }
        return swapped && risen.add(id)
    }
}

/** Kreisel ueber der ausgeblendeten Staffel (Apple: oben, 12 Abstand); zaehlt fuer die Groesse nicht mit, die Hoehe der Liste bleibt. */
@Composable
internal fun BoxScope.SeasonSwapSpinner(visible: Boolean) {
    Box(Modifier.matchParentSize().wrapContentSize(Alignment.TopCenter, unbounded = true)) {
        AnimatedVisibility(visible, Modifier.padding(top = 12.dp), enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
            val loading = stringResource(R.string.loading)
            CircularProgressIndicator(Modifier.size(24.dp).semantics { contentDescription = loading }, color = LocalTheme.current.muted, strokeWidth = 2.dp)
        }
    }
}

/**
 * Statt der Folgen: bis zur ersten Antwort der Kreisel; kamen sie nicht, der Grund mit "Erneut versuchen" (Apple R115-15, sonst stand
 * faelschlich "keine Folgen" da); hat die Staffel keine, ein Satz. Blendet beim Wechsel der Staffel aus wie die Folgen.
 */
@Composable
internal fun EpisodesNote(store: DetailStore, swapping: Boolean, retry: suspend () -> String?, modifier: Modifier) {
    val theme = LocalTheme.current
    Box(modifier.fillMaxWidth()) {
        val note = Modifier.resultSwap(swapping)
        val error = store.episodesError
        when {
            store.episodesFor == null -> PageStatus(PageState.Loading, note, inline = true)
            error != null -> PageStatus(PageState.Failed(stringResource(R.string.episodes_failed), error, retry), note, inline = true)
            else -> Text(stringResource(R.string.no_episodes), style = JcType.subheadline, color = theme.muted, modifier = note.padding(vertical = 6.dp))
        }
        SeasonSwapSpinner(swapping)
    }
}

/** Fernseher: das Fokusgedaechtnis einer Reihe der Seite. Derselbe Titel kann in mehreren stehen (Kollektionen, "Empfohlen", "Aehnliche Titel"). */
@Composable
private fun rowMemory(key: String): CardFocusList? = if (LocalLayout.current.isTV) retained("cards-$key") { CardFocusList() } else null

/**
 * Reihe von Plakaten mit Titel (Titel einer Kollektion, Kollektionen des Titels, Aehnliche). `onTitle`: der Titel fuehrt weiter, mit Pfeil; auf dem Fernseher
 * ist er dann eine Kapsel, die den Fokus annimmt, wie auf der Startseite.
 */
@Composable
private fun CardRow(key: String, title: String, items: List<BaseItem>, modifier: Modifier = Modifier, onTitle: (() -> Unit)? = null) {
    val layout = LocalLayout.current
    val nav = LocalNavigator.current
    val cards = rowMemory(key)
    val capsule = remember { FocusRequester() }
    val titleFocus = layout.isTV && onTitle != null
    // Von oben zuerst auf den Titel, auch von weit rechts; als Gruppe fuehrt "nach oben" ebenso von jeder Karte auf ihn
    val group = if (titleFocus) Modifier.focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Down) capsule.requestFocus() } }.focusGroup() else Modifier
    Column(modifier.then(group).fillMaxWidth().padding(top = 18.dp).testTag("titleRow-$key"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val side = Modifier.padding(horizontal = layout.pad)
        if (titleFocus && onTitle != null) TvRowTitleButton(title, onTitle, side.focusRequester(capsule).focusMemorySlot("rowTitle-$key"))
        // Der Name einer Kollektion kommt vom Server: ein langer bricht auf dem Handy um, statt abzureissen
        else RowTitle(title, side, showsChevron = onTitle != null, maxLines = if (onTitle != null) 2 else 1, onClick = onTitle)
        dev.jellycloud.player.design.TvRowScroll {
            LazyRow(Modifier.cardFocusList(cards, items.map { it.id }), contentPadding = PaddingValues(horizontal = layout.pad),
                horizontalArrangement = Arrangement.spacedBy(layout.gap)) {
                itemsIndexed(items, key = { _, it -> it.id }) { i, item ->
                    WithItemActions(item) { onLong ->
                        PosterCard(item, Modifier.cardFocusSlot(cards, item.id, i), onLongClick = onLong, onClick = { nav.push(Page.Detail.of(item)) })
                    }
                }
            }
        }
    }
}

/**
 * Masse der Besetzung (Apple `CastRow`, Build 112: "Besetzung ist auch recht klein"): Handy und Tablet groesser, Name eine Stufe groesser in einer
 * Zeile, die Rolle darunter; der Fernseher bleibt, wie er ist. Gemeinsam fuer die Detailseite und die Seite eines Seerr-Titels.
 */
internal class CastMetrics(val image: Dp, val width: Dp, val spacing: Dp, val name: TextStyle, val role: TextStyle, val nameLines: Int)

@Composable
internal fun castMetrics(): CastMetrics {
    val layout = LocalLayout.current
    return when {
        layout.isTV -> CastMetrics(84.dp, 96.dp, 14.dp, JcType.caption.copy(fontWeight = FontWeight.SemiBold), JcType.caption2, 2)
        layout.isTablet -> CastMetrics(104.dp, 128.dp, 18.dp, JcType.subheadline.copy(fontWeight = FontWeight.Medium), JcType.footnote, 1)
        else -> CastMetrics(88.dp, 108.dp, 18.dp, JcType.subheadline.copy(fontWeight = FontWeight.Medium), JcType.footnote, 1)
    }
}

/**
 * Eine Person der Besetzung: rundes Bild (darunter die Initialen, bis es da ist), Name und Rolle. Alle Karten gleich hoch (mit der Schriftgroesse des
 * Systems): sonst gilt eine hoehere Karte daneben fuer die Fernbedienung als "weiter unten", und nach unten sprang der Fokus seitwaerts in der Reihe.
 * Der helle Rand des Fokus liegt um das runde Bild (wie Apple TV), nicht als Kasten um Bild und Namen. Zurueck von der Seite der Person liegt er wieder
 * auf ihr (`focusMemorySlot`; bis 1.2.128 auf der Karte, die ihn davor hatte, sonst auf "Abspielen").
 */
@Composable
internal fun CastCard(person: PersonRules.CastEntry, imageUrl: String?, metrics: CastMetrics, onClick: (() -> Unit)?) {
    val theme = LocalTheme.current
    val interaction = remember { MutableInteractionSource() }
    val name = person.name
    val role = PersonRules.roleLabel(person.roles)
    val height = with(LocalDensity.current) { metrics.image + 6.dp + (metrics.name.lineHeight * metrics.nameLines).toDp() + 6.dp + metrics.role.lineHeight.toDp() }
    Column(
        Modifier.focusMemorySlot("cast-" + person.key).width(metrics.width).height(height).pressFeedback(interaction, 0.95f, fade = false, focusShape = null)
            .clickable(interaction, null, enabled = onClick != null, role = Role.Button) { onClick?.invoke() }
            .semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(metrics.image).focusRing(interaction, CircleShape).clip(CircleShape).background(theme.surface2), contentAlignment = Alignment.Center) {
            Text(name.split(" ").mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""), style = JcType.title2, color = theme.muted)
            if (imageUrl != null) RemoteImage(imageUrl, Modifier.fillMaxSize(), bare = true)
        }
        Text(name, style = metrics.name, color = theme.text, maxLines = metrics.nameLines, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        if (role.isNotEmpty()) Text(role, style = metrics.role, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Besetzung (person.js libraryCast, CastMember der Apple-App): Schauspiel, Regie und Gastrollen, hoechstens 30; runde Bilder mit Name und Rolle
 * (bei Schauspiel die Figur, sonst die Aufgabe auf Deutsch). Fuehrt zur Seite der Person; ohne gueltige Kennung nur angezeigt.
 */
@Composable
private fun CastRow(cast: List<PersonRules.CastEntry>) {
    val layout = LocalLayout.current
    val artwork = LocalArtwork.current
    val nav = LocalNavigator.current
    val metrics = castMetrics()
    val pixels = with(LocalDensity.current) { metrics.image.roundToPx() }
    Column(Modifier.fillMaxWidth().padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle(stringResource(R.string.cast), Modifier.padding(horizontal = layout.pad))
        dev.jellycloud.player.design.TvRowScroll {
            LazyRow(contentPadding = PaddingValues(horizontal = layout.pad), horizontalArrangement = Arrangement.spacedBy(metrics.spacing)) {
                items(cast, key = { it.key }) { c ->
                    val image = remember(c.libraryId, pixels) { c.person?.let { artwork?.person(it, maxOf(240, pixels)) } }
                    CastCard(c, image?.url, metrics, c.libraryId?.let { id -> { nav.push(Page.Person(id, c.name)) } })
                }
            }
        }
    }
}

/** Das Leerzeichen zwischen einer Zahl und dem Wort danach. */
private val NUMBER_AND_UNIT = Regex("(\\d) (?=\\p{L})")

/**
 * Informationsblock (immer offen, kurz): Allgemein, Sprachen, Datei; unten die Links zu IMDb und TMDB (Apple `InformationBlock`, 112.31). Die
 * Bezeichnungen sind so breit wie die laengste (bis 1.2.127 fest 110 dp: "Erstausstrahlung" brach mitten im Wort um); wird sie mit grosser Schrift zu
 * breit, steht der Wert darunter.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Information(groups: List<DetailFacts.Group>, links: List<ExternalLinks.Link>, modifier: Modifier) {
    val theme = LocalTheme.current
    if (LocalLayout.current.isTV) return TvInformation(groups, modifier)
    val measurer = rememberTextMeasurer()
    val style = JcType.subheadline
    val labels = groups.flatMap { g -> g.rows.map { it.label } }
    val widest = remember(labels, style, measurer) { labels.maxOfOrNull { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width } ?: 0 }
    val labelWidth = with(LocalDensity.current) { widest.toDp() } + 1.dp
    val stacked = labelWidth > 160.dp
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.information), style = JcType.rowTitle, color = theme.text, modifier = Modifier.semantics { heading() })
        Column(Modifier.fillMaxWidth().contentCard().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            groups.forEach { g ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(g.title, style = JcType.headline, color = theme.text, modifier = Modifier.semantics { heading() })
                    g.rows.forEach { r ->
                        // TalkBack liest Bezeichnung und Wert zusammen
                        val together = Modifier.semantics(mergeDescendants = true) {}
                        // Bricht der Wert um, dann nach dem Punkt: keine Zeile beginnt mit "·" (wie die Angabenzeile im Kopf), und Zahl und Einheit bleiben
                        // beisammen ("24 Folgen", "57,7 GB")
                        val value = r.value.replace(" · ", "\u00A0· ").replace(NUMBER_AND_UNIT, "$1\u00A0")
                        if (stacked) Column(together) {
                            Text(r.label, style = style, color = theme.muted)
                            Text(value, style = style, color = theme.text)
                        } else Row(together, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            // Auf einer Grundlinie: der Stern der Bewertung macht seine Zeile hoeher, der Wert saesse sonst tiefer als die Bezeichnung
                            Text(r.label, style = style, color = theme.muted, modifier = Modifier.width(labelWidth).alignByBaseline())
                            Text(value, style = style, color = theme.text, modifier = Modifier.weight(1f).alignByBaseline())
                        }
                    }
                }
            }
            if (links.isNotEmpty()) LinkTags(links)
        }
    }
}

/**
 * Fernseher (Apple TV `InformationBlock`, Plan-Apple-B118 TV2c): die Gruppen als gleich breite Spalten nebeneinander in einem Glasfeld, das den Fokus
 * annimmt; so erreicht ihn die Fernbedienung, und die Seite rollt bis ans Ende (vorher stand der Block unter allem, was den Fokus annimmt, und war
 * nicht zu erreichen). Ueberschrift der Gruppe in Grossbuchstaben, darunter je Zeile Bezeichnung und Wert untereinander; keine Links (kein Browser).
 */
@Composable
private fun TvInformation(groups: List<DetailFacts.Group>, modifier: Modifier) {
    val theme = LocalTheme.current
    if (groups.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.information), style = JcType.rowTitle, color = theme.text, modifier = Modifier.semantics { heading() })
        TvGlassPanel(Modifier.fillMaxWidth().testTag("tvInformation")) {
            // Innen 14 x 12, zwischen den Spalten 35 (Apple 28 x 24,5 und 70 Punkte)
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(35.dp)) {
                groups.forEach { g ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(g.title.uppercase(), style = InfoHeading, color = theme.muted, modifier = Modifier.semantics { heading() })
                        g.rows.forEach { r ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(r.label, style = InfoLabel, color = theme.muted)
                                Text(r.value, style = InfoValue, color = theme.text)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Schrift im Block "Informationen" auf dem Fernseher (Apple TV 20, 21 und 24,5 Punkte). */
private val InfoHeading = TextStyle(fontSize = JcType.tvPoints(20f), fontWeight = FontWeight.SemiBold, letterSpacing = 0.03.em)
private val InfoLabel = TextStyle(fontSize = JcType.tvPoints(21f))
private val InfoValue = TextStyle(fontSize = JcType.tvPoints(24.5f))

/** Die Links als grosse Tags in den Farben der Seiten (Apple `ExternalLinkRow`); Tippen oeffnet die Seite im Browser. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkTags(links: List<ExternalLinks.Link>) {
    val context = LocalContext.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(TagSize.LARGE.spacing)) {
        links.forEach { link ->
            val interaction = remember { MutableInteractionSource() }
            Box(
                Modifier.minimumInteractiveComponentSize().pressFeedback(interaction, 0.96f, fade = false, focusShape = CircleShape)
                    .clickable(interaction, null, role = Role.Button, onClickLabel = stringResource(R.string.open_in_browser)) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.url))) }
                    },
                contentAlignment = Alignment.Center,
            ) {
                CappedFontScale { MediaTagChip(MediaTags.link(link.site, link.label), TagSize.LARGE, TagSurface.PAGE) }
            }
        }
    }
}

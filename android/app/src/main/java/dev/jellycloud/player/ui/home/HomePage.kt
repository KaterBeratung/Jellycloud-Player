package dev.jellycloud.player.ui.home

import dev.jellycloud.player.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.derivedStateOf
import dev.jellycloud.player.core.Glow
import dev.jellycloud.player.design.GlowVeil
import dev.jellycloud.player.design.Motion
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InfiniteAnimationPolicy
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.LocalPlayItem
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.HomeRows
import dev.jellycloud.player.core.JellyfinError
import dev.jellycloud.player.core.MediaTags
import dev.jellycloud.player.design.LogoTitle
import dev.jellycloud.player.design.TonalIconButton
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalPageHeight
import dev.jellycloud.player.design.LocalRetryCapsule
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.PageState
import dev.jellycloud.player.design.PageStatus
import dev.jellycloud.player.design.PosterCard
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.RemoteImage
import dev.jellycloud.player.design.RowTitle
import dev.jellycloud.player.design.ThumbCard
import dev.jellycloud.player.design.appearRise
import dev.jellycloud.player.design.balanced
import dev.jellycloud.player.design.rowRise
import dev.jellycloud.player.design.CardFocusList
import dev.jellycloud.player.design.cardFocusList
import dev.jellycloud.player.design.cardFocusSlot
import dev.jellycloud.player.design.TvRowTitleButton
import dev.jellycloud.player.design.focusMemorySlot
import dev.jellycloud.player.ui.detail.wrappingLine
import dev.jellycloud.player.ui.shell.BottomBarSpace
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.MainTab
import dev.jellycloud.player.ui.shell.OnReselect
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.PageHeader
import dev.jellycloud.player.ui.shell.TAB_BAR_HEIGHT
import dev.jellycloud.player.ui.shell.loadInStack
import dev.jellycloud.player.ui.shell.rememberPageScope
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Startseite (Vorlage: HomeView.swift, HeroBanner.swift, HeroSlideView.swift, HomeRowView.swift der Apple-App): Banner mit Neuem aus der Mediathek
// bis an den oberen Rand, darunter die Reihen in der Reihenfolge des Profils; Ziehen zum Aktualisieren; ein geaenderter Eintrag (gesehen,
// Favorit) wird einzeln ersetzt, ohne die Seite neu aufzubauen.

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomePage() {
    val model = LocalAppModel.current
    val nav = LocalNavigator.current
    val theme = LocalTheme.current
    val client by model.client.collectAsState()
    val prefs by model.prefs.collectAsState()
    val account by model.account.collectAsState()
    val refresh by model.refresh.collectAsState()
    val ended by model.playbackEndedTick.collectAsState()
    val stopped by model.playbackStoppedTick.collectAsState()
    val store = retained("home") { HomeStore(model.rankings).also { it.seenStop = model.playbackStoppedTick.value } }
    // Was geladen wurde, nennt der Kurzbefehl "Weiterschauen" am App-Symbol
    store.onResume = model::rememberResume
    val profile = account?.id
    val c = client ?: return

    suspend fun guarded(work: suspend () -> Unit) { try { work() } catch (e: JellyfinError) { if (e.isUnauthorized) model.sessionExpired(c) } }
    // Geladen wird beim ersten Erscheinen, bei einem anderen Profil, beim Aktualisieren und wenn der Server das Ende einer Wiedergabe bestaetigt
    // hat (still: die Reihen bleiben stehen, bis die neuen da sind), nicht bei jeder Rueckkehr von einer Unterseite
    val pulling = retained("pulling") { androidx.compose.runtime.mutableStateOf(false) }
    val rankingAsked = retained("rankingAsked") { androidx.compose.runtime.mutableStateOf(false) }
    // Der Player wurde geschlossen: die neue Stelle sofort, vor der Antwort des Servers (Apple `applyLocalStop`)
    LaunchedEffect(stopped) {
        if (store.seenStop != stopped) {
            store.seenStop = stopped
            model.lastStop?.let { store.applyLocalStop(it.item, it.seconds) }
        }
    }
    val capsule = LocalRetryCapsule.current
    val reload = loadInStack("home", listOf(c.baseUrl, c.userId, refresh, ended)) {
        val pulled = pulling.value
        guarded { store.load(c, { model.prefs.value }, profile, model.seerr.rememberedAddress) }
        // Heruntergezogen, und es kam nichts: der Grund kurz in der Kapsel wie in der Mediathek (die leere Seite nennt ihn selbst). Bis 1.2.127 verschwand
        // nur der Kreisel. Stilles Nachladen bleibt still
        if (pulled && !store.isEmptyPage) store.loadError?.let { capsule?.invoke(it) }
        pulling.value = false
    }
    // Nur die Anordnung hat sich geaendert (Reihen, Banner, Folien): ohne Anfrage an den Server
    LaunchedEffect(prefs.homeRows(profile), prefs.homeHero, prefs.heroSlides) { store.arrange(prefs, profile) }
    // Auch unter einer Detailseite: als gesehen markiert oder aus den Favoriten genommen, ist die Karte bei der Rueckkehr schon fort
    dev.jellycloud.player.ui.shell.CollectInStack("itemChanged", c, model.itemChanged) { id -> store.refreshItem(c, id) }
    // Seerr-Reihen (Filme im Trend, Top 10, Meine Anfragen, Entdecken): neben der Startseite her, sobald sie steht; neu bei einer Anfrage, beim
    // Aktualisieren, nach einer Wiedergabe und wenn sich der Zeitraum der Top 10 aendert. Ohne Seerr fallen sie weg.
    val seerrConnection by model.seerr.connection.collectAsState()
    val seerrUser by model.seerr.user.collectAsState()
    val seerrTick by model.seerr.requestsTick.collectAsState()
    val seerr = model.seerr.client.collectAsState().value.takeIf { seerrConnection.status == dev.jellycloud.player.app.SeerrHub.Status.CONNECTED }
    // Seerr prueft noch (Start der App) oder antwortet gerade nicht: die Top 10 von vorhin bleiben stehen, die uebrigen Seerr-Reihen fallen weg
    val seerrWaits = seerrConnection.keepsRemembered
    // Eine ausgeblendete Reihe laedt nicht mit; wieder eingeblendet, holt die Startseite sie nach
    val seerrHidden = prefs.homeRows(profile).hidden.filter { it in HomeRows.SEERR_ROWS }.sorted()
    loadInStack("homeSeerr", if (!store.hasLoaded) null else listOf(c.baseUrl, c.userId, seerr?.baseUrl, seerrUser?.id, seerrTick, refresh, ended, prefs.rankingWindow, seerrWaits, seerrHidden)) {
        // Ziehen zum Aktualisieren laedt auch die Rangfolge neu; sonst gilt sie 30 Minuten. Bis 1.2.126 lud sie auch jede stille Aktualisierung neu
        val asked = rankingAsked.value
        rankingAsked.value = false
        guarded { store.loadSeerr(seerr, c, seerrUser?.id, { model.prefs.value }, profile, force = asked, keepRanking = seerrWaits) }
    }

    // Steht die Startseite (oder ist sie gescheitert), darf die Startanimation loslaufen
    LaunchedEffect(store.hasLoaded, store.loadError) { if (store.hasLoaded || store.loadError != null) model.markStartReady() }
    // Sitzungen auf anderen Geraeten: abgefragt nur, solange die Startseite vorne ist (erste Seite des Reiters Start). Fernseher: die Huelle fragt ab,
    // solange die obere Leiste mit "Hier fortsetzen" steht (`MainShell`)
    if (!LocalLayout.current.isTV) HandoffPolling(front = nav.tab == MainTab.HOME && nav.stack(MainTab.HOME).size == 1)
    var handoffShown by remember { androidx.compose.runtime.mutableStateOf(false) }

    val list = retained("homeList") { androidx.compose.foundation.lazy.LazyListState() }
    val still = LocalMotionReduced.current
    OnReselect { if (still) list.scrollToItem(0) else list.animateScrollToItem(0) }
    // Reihen treten nur auf, bis die Seite rollt (Apple `RiseGate`): was das Rollen hereinholt, steht mit seinen Karten sofort da. Bis 1.2.97 blendete
    // jede Reihe, die ins Bild rollte, erst nach 0,18 s ein, und wieder, wenn man zurueckrollte
    val rowsGate = dev.jellycloud.player.design.rememberRiseGate(list)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val layout = LocalLayout.current
    val pageHeight = (LocalPageHeight.current ?: layout.height).value
    // Das Banner endet so weit ueber der Reiterleiste, dass die Ueberschrift der ersten Reihe zu sehen ist. Bis 1.2.127 war es bis Android 14 um die Leisten
    // des Systems zu niedrig, und ueber den drei Tasten lag die Ueberschrift hinter der Reiterleiste. Fernseher: es fuellt den Bildschirm wie ein Tablet (die
    // Leiste steht oben ueber ihm, unten schaut die erste Reihe hervor)
    val barRoom = if (layout.isTV) TAB_BAR_HEIGHT + 24f else LocalChromeInsets.current.bottom.value
    val bannerHeight = HomeStore.bannerHeight(pageHeight - statusTop.value - barRoom, layout.isTablet || layout.isTV).dp
    // Flaeche oben (`GlowVeil`, wie homeBar in HomeView+iOS.swift): laeuft Inhalt unter die feste Kopfzeile, liegt hinter ihr und der Uhr die Flaeche der
    // Seite; in Ruhe ueber dem Banner bleibt sie weg. Der obere Glow, der der Seite wie der in dieser Flaeche, erst, wenn das Banner ganz hinaus ist, mit
    // 120 dp Vorlauf: beim Zurueckscrollen ist er weg, bevor die Unterkante des Banners erscheint. Fernseher: keine Flaeche, unter seiner Leiste laeuft
    // nichts durch und sein Bild reicht bis an den oberen Rand
    val density = LocalDensity.current
    val banner = store.hasLoaded && !store.isEmptyPage && store.slides.isNotEmpty()
    val underBarPx = with(density) { 8.dp.toPx() }
    val leadPx = with(density) { 120.dp.toPx() }
    // Die Flaeche kommt erst, wenn der Block des Banners mit Logo und Knoepfen ihre Unterkante erreicht: bis dahin bleibt das Banner hinter der
    // Kopfzeile sichtbar (Apple 145.13, `HomeStore.barSurfaceAt`). Gemessen: die Flaeche (`veil`) und der Block der gezeigten Folie
    var veilHeight by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val heroContent = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val fadePx = with(density) { BAR_FADE.roundToPx() }
    val veilPx = if (veilHeight > 0) veilHeight else with(density) { (statusTop + HEAD_HEIGHT).roundToPx() } + fadePx
    val bannerPx = with(density) { bannerHeight.toPx() }
    val underBar by remember(list, banner, bannerPx, veilPx, underBarPx) {
        derivedStateOf {
            val at = HomeStore.barSurfaceAt(bannerPx.takeIf { banner }, heroContent.intValue.toFloat(), veilPx.toFloat(), underBarPx)
            list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > at
        }
    }
    // Das Banner ist der erste Eintrag der Liste: seine Unterkante liegt so weit ueber dem Rand, wie in den zweiten hineingescrollt ist
    val bannerGone by remember(list, banner, leadPx) {
        derivedStateOf { !banner || list.firstVisibleItemIndex > 1 || (list.firstVisibleItemIndex == 1 && list.firstVisibleItemScrollOffset > leadPx) }
    }
    // Reicht der aufgeklappte Stapel "Neu verfügbar" bis an Logo, Angaben und Knoepfe des Banners, weichen sie: sie schienen sonst durch seine Karten
    // und standen in den Luecken dazwischen
    val stackHeight = remember { mutableFloatStateOf(0f) }
    val hintGapPx = with(density) { HINT_GAP.toPx() }
    val heroCovered by remember(list, bannerPx, veilPx, hintGapPx) {
        derivedStateOf {
            stackHeight.floatValue > 0f && list.firstVisibleItemIndex == 0 &&
                veilPx - fadePx + hintGapPx + stackHeight.floatValue > bannerPx - heroContent.intValue - list.firstVisibleItemScrollOffset
        }
    }
    // Fuellt er den ganzen Platz und rollt (Handy quer), tritt die Seite dahinter zurueck: in der Karte, die unten auslaeuft, stand sonst die
    // Ueberschrift der naechsten Reihe
    var stackFills by remember { mutableStateOf(false) }
    val behindStack = animateFloatAsState(if (stackFills) 0.2f else 1f, Motion.fade(), label = "homeBehindStack")
    // Die oberste Reihe unter der Kopfzeile bleibt stehen, wenn darueber eine Reihe kommt, geht oder sich aendert (Apple 140.8,
    // `HomeStore.heldRow`). Vor dem Messen der neuen Reihen angefordert: sie stehen gleich richtig, statt erst zu rutschen. Bis 1.2.101 hielt die
    // Liste nur ihren ersten Eintrag fest, auch wenn der schon hinter der Kopfzeile lag (die Top 10 schoben dann alles Sichtbare nach unten)
    if (!layout.isTV) {
        val rows = store.rows
        val lastRows = remember { arrayOf(rows) }
        val hold = if (lastRows[0] === rows) null else androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
            HomeStore.heldRow(list.layoutInfo.visibleItemsInfo.map { HomeStore.Placed(it.key, it.offset, it.offset + it.size) }, veilPx - fadePx,
                lastRows[0].map { it.id to it.content }, rows.map { it.id to it.content })
        }
        SideEffect {
            // Das Banner ist der erste Eintrag der Liste, die Reihen folgen
            if (hold != null) list.requestScrollToItem(1 + rows.indexOfFirst { it.id == hold.key }, -hold.top)
            lastRows[0] = rows
        }
    }
    // Laden, Fehler und leere Seite stehen unter der Kopfzeile; die Reihen laufen unter ihr durch
    val content = (store.hasLoaded || store.loadError != null) && !store.isEmptyPage
    Box(Modifier.fillMaxSize()) {
        // Ambient Glow: oben nur ohne Banner (bis 1.2.127 lag er immer hinter ihm, und beim Rollen wanderte seine Unterkante als harte Kante ueber den Schein),
        // unten nur bis unter das Banner in Ruhelage. Fernseher: beide Scheine so weit wie auf jeder Seite; das Bild des Bildkopfs deckt sie bis auf seinen
        // unteren Rand und weicht ihnen, sobald der Fokus in den Reihen ist (`TvHome`)
        dev.jellycloud.player.design.AmbientGlow(dev.jellycloud.player.core.Glow.Scope.HOME, bottomReach = if (layout.isTV) null else
            dev.jellycloud.player.core.Glow.homeReach(pageHeight, if (store.slides.isNotEmpty()) bannerHeight.value else null,
                dev.jellycloud.player.design.glowReachLimit()).dp, top = layout.isTV || bannerGone)
        HeaderAbove(
            overlap = content,
            body = {
                when {
                    !store.hasLoaded && store.loadError == null -> PageStatus(PageState.Loading, Modifier.fillMaxSize())
                    store.loadError != null && store.isEmptyPage ->
                        PageStatus(PageState.Failed(stringResource(R.string.home_failed), store.loadError.orEmpty()) { reload(); store.loadError }, Modifier.fillMaxSize())
                    store.isEmptyPage -> PageStatus(
                        if (store.emptyByChoice) PageState.Action(stringResource(R.string.home_all_hidden), JcIcons.Home, stringResource(R.string.home_all_hidden_message),
                            stringResource(R.string.home_customize)) { nav.push(Page.HomeRowsEditor) }
                        else PageState.Empty(stringResource(R.string.home_empty), JcIcons.Film, stringResource(R.string.home_empty_message)),
                        Modifier.fillMaxSize(),
                    )
                    // Fernseher: Bildkopf ueber den ganzen Bildschirm wie Apple TV, Reihen darunter (kein Ziehen zum Aktualisieren)
                    layout.isTV -> TvHome(store)
                    else -> PullToRefreshBox(isRefreshing = pulling.value, onRefresh = { pulling.value = true; rankingAsked.value = true; model.refreshAll() }) {
                        LazyColumn(Modifier.fillMaxSize().graphicsLayer { alpha = behindStack.value }, state = list) {
                            item("hero") {
                                if (store.slides.isNotEmpty()) HeroBanner(store.slides, bannerHeight, store.seriesTargets, heroCovered) { heroContent.intValue = it }
                                else Spacer(Modifier.height(statusTop + HEAD_HEIGHT))
                            }
                            itemsIndexed(store.rows, key = { _, r -> r.id }) { index, row ->
                                HomeRowView(row, Modifier.appearRise(index.coerceAtMost(3), stepMs = 60, enabled = rowsGate.open), cardsRise = rowsGate.open)
                            }
                            item("footer") {
                                BottomBarSpace()
                                // Solange die Kapsel "Auf diesem Geraet fortsetzen" zu sehen ist, bekommt das Ende der Seite ihren Platz
                                if (handoffShown) Spacer(Modifier.height(HANDOFF_SPACE))
                            }
                        }
                    }
                }
            },
            // Flaeche hinter der Kopfzeile, sobald Reihen unter sie laufen (vorher liefen sie sichtbar durch "Start" und das Profil); auf dem Banner ohne.
            // Hinter Titel und Profil deckend (die Apple-App hat dort ihre Glaskapsel), darunter laeuft sie auf 16 dp aus
            veil = {
                if (content && !layout.isTV) {
                    val shown by animateFloatAsState(if (underBar) 1f else 0f, Motion.fade(), label = "homeBar")
                    // Leichte Abdunklung fuer Uhr und Kopfzeile ueber dem Banner. Sie gehoert zur Kopfzeile, nicht zum Bild: Titel und Profil bleiben
                    // lesbar, waehrend das Banner hinter ihnen durchlaeuft (bis 1.2.101 lag sie im Bild und rollte mit ihm weg). Mit der Flaeche der
                    // Seite weicht sie
                    if (banner) Box(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).fillMaxWidth().height(HERO_TOP_SHADE)
                        .graphicsLayer { alpha = 1f - shown }.background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent))))
                    val solid = if (veilHeight > 0) (1f - fadePx.toFloat() / veilHeight).coerceIn(0f, 1f) else 0.7f
                    GlowVeil(Glow.Scope.HOME, bannerGone, Modifier.onSizeChanged { veilHeight = it.height }.graphicsLayer { alpha = shown }
                        .then(if (underBar) Modifier.testTag("homeBarSurface") else Modifier), 0f to 1f, solid to 1f, 1f to 0f)
                }
            },
            // Kopfzeile "Start" mit Profil; auf dem Fernseher steht beides in der oberen Leiste, die Seite laesst nur ihren Platz frei
            header = {
                if (layout.isTV) Spacer(Modifier.height(LocalChromeInsets.current.top))
                else PageHeader(stringResource(R.string.tab_home), trailing = { HomeHeaderTrailing() })
            },
            // "Neu verfügbar" (Apple 116.11) haengt unter der Kopfzeile, ueber dem Inhalt; der Fernseher zeigt ihn nicht
            hint = {
                if (!layout.isTV) AvailableHint(Modifier.padding(horizontal = layout.pad)) { height, fills ->
                    stackHeight.floatValue = height
                    stackFills = fills
                }
            },
            // Er endet ueber der Reiterleiste bzw. ueber der Kapsel zum Fortsetzen; was nicht hineinpasst, rollt
            hintBottom = LocalChromeInsets.current.bottom + 8.dp + if (handoffShown) HANDOFF_SPACE else 0.dp,
        )
        HandoffCapsule { handoffShown = it }
    }
}

/**
 * Kopfzeile ueber dem Inhalt der Startseite, in jedem Zustand an derselben Stelle im Aufbau: kommt der Inhalt, waehrend ein Finger auf dem Profil liegt,
 * bleibt es derselbe Knopf, und das Loslassen oeffnet das Menue (bis 1.2.53 baute die Seite die Kopfzeile beim Wechsel vom Laden zum Inhalt an anderer
 * Stelle neu auf, und der Tipp ging verloren). `overlap`: der Inhalt beginnt oben und laeuft unter der Kopfzeile durch (Reihen), sonst steht er
 * darunter (Laden, Fehler, leere Seite). `veil` liegt zwischen beiden und ist so hoch wie die Kopfzeile und [BAR_FADE]. `hint` haengt [HINT_GAP] unter
 * der Kopfzeile ueber allem (Apple: 10 pt unter der Zeile mit Titel und Profil, deren unterer Rand hier 6 dp ist) und veraendert weder die Kopfzeile
 * noch, wo der Inhalt beginnt. `hintBottom`: Platz, den er unten freilaesst.
 */
@Composable
private fun HeaderAbove(overlap: Boolean, body: @Composable () -> Unit, veil: @Composable () -> Unit, header: @Composable () -> Unit,
                        hint: @Composable () -> Unit = {}, hintBottom: Dp = 0.dp) {
    val fade = with(LocalDensity.current) { BAR_FADE.roundToPx() }
    val gap = with(LocalDensity.current) { HINT_GAP.roundToPx() }
    val below = with(LocalDensity.current) { hintBottom.roundToPx() }
    androidx.compose.ui.layout.Layout(listOf(body, veil, header, hint), Modifier.fillMaxSize()) { (bodies, veils, headers, hints), constraints ->
        val free = constraints.copy(minWidth = constraints.maxWidth, minHeight = 0)
        val heads = headers.map { it.measure(free) }
        val top = heads.maxOfOrNull { it.height } ?: 0
        val bodyTop = if (overlap) 0 else top
        val bodyHeight = (constraints.maxHeight - bodyTop).coerceAtLeast(0)
        val shown = bodies.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(constraints.maxWidth, bodyHeight)) }
        val veilHeight = (top + fade).coerceAtMost(constraints.maxHeight)
        val veiled = veils.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(constraints.maxWidth, veilHeight)) }
        val room = (constraints.maxHeight - top - gap - below).coerceAtLeast(0)
        val hinted = hints.map { it.measure(constraints.copy(minWidth = constraints.maxWidth, minHeight = 0, maxHeight = room)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            shown.forEach { it.place(0, bodyTop) }
            veiled.forEach { it.place(0, 0) }
            heads.forEach { it.place(0, 0) }
            hinted.forEach { it.place(0, top + gap) }
        }
    }
}

/** Abstand des Hinweises "Neu verfügbar" unter der Kopfzeile der Startseite (mit ihrem unteren Rand von 6 dp: 10 dp wie Apple). */
private val HINT_GAP = 4.dp

/** Wie weit die Flaeche hinter der Kopfzeile der Startseite unter ihr auslaeuft. */
private val BAR_FADE = 16.dp

/** Platz der Kopfzeile der Startseite unter der Statusleiste: so tief beginnen die Reihen ohne Banner. */
private val HEAD_HEIGHT = 76.dp

/** Hoehe der leichten Abdunklung fuer Uhr und Kopfzeile ueber dem Banner. */
private val HERO_TOP_SHADE = 160.dp

/**
 * Eine Reihe: Titel (mit Pfeil, wenn er zur ganzen Bibliothek fuehrt) und Karten nebeneinander. Fernseher: fuehrt der Titel zur Bibliothek ("Neu in
 * …"), ist er eine Kapsel, die den Fokus annimmt (Apple TV `RowTitleButtonStyle`, Plan-Apple-B118 TV2c; bis 1.2.76 nur Ueberschrift); die Reihe rollt
 * nur so weit, dass die Karte mit dem Fokus den Seitenrand frei laesst. `onUpOut`: "nach oben" aus der Reihe (erste Reihe: in den Bildkopf); mit der
 * Kapsel erst von ihr aus, von den Karten geht es auf sie. Die Karten treten nach `RowRise` auf (alle im Bild, von links nach rechts);
 * `cardsRise = false`: die Reihe kam erst durch das Rollen der Seite ins Bild, ihre Karten stehen sofort da. `cards` (Fernseher): verschwindet die Karte
 * mit dem Fokus (Menue der Karte, neu geladene Reihe), bekommt ihn die an ihrem Platz (Apple 115.6).
 */
@Composable
internal fun HomeRowView(row: HomeStore.Row, modifier: Modifier = Modifier, cardsRise: Boolean = true, onUpOut: (() -> Boolean)? = null, cards: CardFocusList? = null) {
    val nav = LocalNavigator.current
    val layout = LocalLayout.current
    val model = LocalAppModel.current
    val prefs by model.prefs.collectAsState()
    val scope = rememberCoroutineScope()
    val opening = remember { dev.jellycloud.player.ui.seerr.SeerrOpening(scope) }
    val open = { item: BaseItem -> nav.push(Page.Detail.of(item)) }
    val tv = layout.isTV
    val library = row.libraryId?.let { id -> Page.Library(id, row.libraryName ?: row.title, row.libraryKind.orEmpty()) }
    val capsule = tv && library != null
    val upOut = onUpOut?.let { out -> Modifier.onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp && out() } } ?: Modifier
    Column(modifier.fillMaxWidth().padding(top = if (tv) 12.dp else 18.dp).testTag("homeRow-" + row.id).then(if (capsule) Modifier else upOut),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.padding(horizontal = layout.pad), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Die Seite merkt sich die Kapsel wie eine Karte: zurueck aus der Bibliothek liegt der Fokus wieder auf ihr
            if (capsule && library != null) TvRowTitleButton(row.title, { nav.push(library) }, upOut.focusMemorySlot("rowTitle-" + row.id))
            else RowTitle(row.title, showsChevron = library != null, onClick = library?.let { { nav.push(it) } })
            row.caption?.let { Text(it, style = JcType.caption.copy(fontWeight = FontWeight.Medium), color = LocalTheme.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        val state = retained("row-" + row.id) { androidx.compose.foundation.lazy.LazyListState() }
        // Ein anderer Stand des Inhalts (`HomeStore.revised`, Apple 115.5) beginnt vorn: vor dem Messen der neuen Karten angefordert. Die Karten tragen
        // den Stand in ihrer Kennung (`c`) und treten damit gemeinsam neu auf; derselbe Stand laesst sie stehen, wo sie sind
        val lastContent = remember { intArrayOf(row.content) }
        val restart = lastContent[0] != row.content
        androidx.compose.runtime.SideEffect {
            if (restart) state.requestScrollToItem(0)
            lastContent[0] = row.content
        }
        val c = row.content
        val rise = dev.jellycloud.player.design.rememberRowRise(state, c, if (row.style == HomeStore.Style.THUMB) layout.landscapeWidth else layout.posterWidth, cardsRise)
        val ids: List<Any> = if (cards == null) emptyList() else when (row.style) {
            HomeStore.Style.SEERR -> row.seerr.map { it.key }
            HomeStore.Style.REQUESTS -> row.requests.map { it.first.id }
            else -> row.items.map { it.id }
        }
        dev.jellycloud.player.design.TvRowScroll {
            LazyRow(Modifier.cardFocusList(cards, ids), state = state, contentPadding = PaddingValues(horizontal = layout.pad),
                horizontalArrangement = Arrangement.spacedBy(layout.gap), verticalAlignment = Alignment.Top) {
                when (row.style) {
                    HomeStore.Style.SEERR -> itemsIndexed(row.seerr, key = { _, it -> "$c|${it.key}" }) { i, r ->
                        dev.jellycloud.player.ui.seerr.SeerrPosterCard(r, Modifier.rowRise(rise, i).cardFocusSlot(cards, r.key, i)) {
                            opening.open(r, model, nav)
                        }
                    }
                    HomeStore.Style.REQUESTS -> itemsIndexed(row.requests, key = { _, it -> "$c|${it.first.id}" }) { i, (req, media) ->
                        val image = remember(media?.posterPath) { dev.jellycloud.player.core.SeerrClient.imageUrl("w342", media?.posterPath)?.let { dev.jellycloud.player.core.Artwork.Image(it, null) } }
                        PosterCard(media?.title ?: "…", dev.jellycloud.player.core.SeerrRequests.detailLine(req, media?.year, false), image,
                            Modifier.rowRise(rise, i).cardFocusSlot(cards, req.id, i),
                            tags = listOf(dev.jellycloud.player.core.MediaTags.seerrRequest(req.facts)), placeholderTitle = media?.title,
                            onClick = { opening.open(dev.jellycloud.player.core.SeerrRequests.title(req, media), model, nav) })
                    }
                    HomeStore.Style.TOP_TEN -> {
                        // Rand und Schein in der Farbe des Ambient Glow ihres Bereichs ("Top 10 Filme": Filme, "Top 10 Serien": Serien)
                        val scope = if (row.id == dev.jellycloud.player.core.HomeRows.TOP_SERIES) dev.jellycloud.player.core.Glow.Scope.SERIES else dev.jellycloud.player.core.Glow.Scope.MOVIES
                        val aura = dev.jellycloud.player.core.Rankings.auraFor(dev.jellycloud.player.core.Glow.resolve(prefs, scope))
                        itemsIndexed(row.items, key = { _, it -> "$c|${it.id}" }) { i, item ->
                            // Jede Karte unter der vorigen: Schein und Lichtschein einer Ziffer reichen nach links und liegen hinter dem Plakat davor
                            // (Apple: "das Plakat der Karte davor, die ueber ihm liegt"), nicht darauf
                            Box(Modifier.zIndex(-i.toFloat())) {
                                dev.jellycloud.player.ui.detail.WithItemActions(item) { long ->
                                    TopTenCard(i + 1, item, aura, Modifier.rowRise(rise, i).cardFocusSlot(cards, item.id, i),
                                        onLongClick = long) { open(item) }
                                }
                            }
                        }
                    }
                    else -> itemsIndexed(row.items, key = { _, it -> "$c|${it.id}" }) { i, item ->
                        val m = Modifier.rowRise(rise, i).cardFocusSlot(cards, item.id, i)
                        when (row.style) {
                            HomeStore.Style.THUMB -> dev.jellycloud.player.ui.detail.WithItemActions(item) { long -> ThumbCard(item, m, onLongClick = long, onClick = { open(item) }) }
                            else -> dev.jellycloud.player.ui.detail.WithItemActions(item) { long -> PosterCard(item, m, onLongClick = long, onClick = { open(item) }) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Das Banner (Handy, Tablet): Folien zum Wischen, die gezeigte blaettert alle 8 s weiter (nach einer Beruehrung 6 s Pause). Ohne Punkte (Apple
 * Build 112: geblaettert wird mit dem Finger). `targets`: je Serie die Folge fuer "Abspielen" (`HomeStore.seriesTargets`). Hinausgescrollt ruht das
 * Banner von selbst: die Liste gibt die Folie dann ab (kein Weiterblaettern, kein Zoom), zurueck im Bild steht dieselbe Folie da und zoomt von vorn.
 * `covered`: ein aufgeklappter Stapel liegt ueber Logo, Angaben und Knoepfen, sie weichen so lange.
 */
@Composable
fun HeroBanner(slides: List<HomeStore.Slide>, height: Dp, targets: Map<String, BaseItem>, covered: Boolean = false, onContentHeight: (Int) -> Unit = {}) {
    val n = slides.size
    // Andere Zahl der Folien: der Pager beginnt neu, bei dem Titel, der gerade zu sehen ist. Bis 1.2.127 behielt er seine Stelle; wurden es weniger, lag
    // sie hinter dem Ende, und das Banner blieb auf der letzten Folie stehen
    val seen = remember { arrayOfNulls<String>(1) }
    val pager = androidx.compose.runtime.key(n) {
        rememberPagerState(initialPage = n * 500 + slides.indexOfFirst { it.item.id == seen[0] }.coerceAtLeast(0)) { n * 1000 }
    }
    SideEffect { seen[0] = slides[pager.currentPage % n].item.id }
    val lastTouch = remember { mutableLongStateOf(0L) }
    val reduced = LocalMotionReduced.current
    // Hoehe des Blocks mit Logo, Angaben und Knoepfen je Folie; gemeldet wird die der gezeigten (die Seite legt danach ihre Kopfflaeche)
    val contentHeights = remember(n) { androidx.compose.runtime.mutableStateMapOf<Int, Int>() }
    val shownContent = contentHeights[pager.currentPage]
    LaunchedEffect(shownContent) { shownContent?.let(onContentHeight) }
    LaunchedEffect(pager, n) {
        while (n > 1) {
            delay(8_000)
            if (!pager.isScrollInProgress && System.currentTimeMillis() - lastTouch.longValue > 6_000) {
                if (reduced) pager.scrollToPage(pager.currentPage + 1) else pager.animateScrollToPage(pager.currentPage + 1, animationSpec = tween(900))
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(height)
        .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(pass = PointerEventPass.Initial); lastTouch.longValue = System.currentTimeMillis() } }) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { it }) { page ->
            val slide = slides[page % n]
            HeroSlideView(slide, isCurrent = page == pager.currentPage, seriesTarget = if (slide.item.isSeries) targets[slide.item.id] else null, covered = covered) {
                contentHeights[page] = it
            }
        }
    }
}

/**
 * Eine Folie (Apple `HeroSlideView`, iPhone und iPad seit Build 112): Bild bis an den oberen Rand (die gezeigte zoomt langsam heraus), unten mittig
 * Logo oder Titel, Angaben, "Abspielen" und das Herz. Ein Tipp auf das Banner oeffnet die Seite des Titels (Build 111: "man soll auf den banner klicken
 * koennen und das i dann weg"); Logo und Angaben lassen ihn durch, die Knoepfe nehmen ihren eigenen. "Neu in ...", Beschreibung und Tags stehen nicht
 * mehr darin (sie stehen auf der Seite des Titels). "Abspielen" bleibt der gefuellte Hauptknopf von Material 3 (wie auf der Detailseite).
 */
@Composable
private fun HeroSlideView(slide: HomeStore.Slide, isCurrent: Boolean, seriesTarget: BaseItem?, covered: Boolean, onContentHeight: (Int) -> Unit) {
    val theme = LocalTheme.current
    val artwork = LocalArtwork.current
    val layout = LocalLayout.current
    val nav = LocalNavigator.current
    val play = LocalPlayItem.current
    val reduced = LocalMotionReduced.current
    val item = slide.item
    // Bild und Logo folgen dem, was der Server zeigt (Apple 118.1: getauscht, erscheint nach dem Nachladen); der Zoom bleibt beim Titel und laeuft weiter
    val backdrop = remember(item.id, item.face) { artwork?.backdrop(item, 1280) }
    val logo = remember(item.id, item.face) { artwork?.logo(item, 700) }
    val zoom = remember(item.id) { Animatable(if (reduced) 1f else ZOOM) }
    LaunchedEffect(isCurrent) {
        if (reduced) return@LaunchedEffect
        if (!isCurrent) zoom.snapTo(ZOOM)
        // Folie um Folie ohne Ende: wie eine Endlosanimation, auf die ein Test nicht wartet (`InfiniteAnimationPolicy`). Bis 1.2.121 lief jeder Test
        // der Startseite alle Folien ab, 7 Stunden auf seiner Uhr
        else endless { zoom.animateTo(1f, tween(16_000, easing = LinearEasing)) }
    }
    // Was "Abspielen" startet: den Film selbst, bei einer Serie ihre Folge aus den Reihen (fehlt sie, sucht sie erst der Tipp)
    val target = if (item.isSeries) seriesTarget else item
    val open = { nav.push(Page.Detail(item.id, item.name)) }
    // Gewichen nimmt die Folie auch keine Tipps an (ihr Titel und ihre Knoepfe sind nicht zu sehen)
    val block = animateFloatAsState(if (covered) 0f else 1f, Motion.fade(), label = "heroBlock")
    val gone by remember { derivedStateOf { block.value == 0f } }
    // Beschnitten: das vergroesserte Bild einer Nachbarfolie ragte sonst als Streifen in die gezeigte. Die ganze Folie oeffnet die Seite des Titels,
    // ohne Welle ueber dem Bild; fuer TalkBack heisst die Aktion "Details"
    Box(Modifier.fillMaxSize().clipToBounds()
        .clickable(remember { MutableInteractionSource() }, indication = null, enabled = !gone, onClickLabel = stringResource(R.string.details), role = Role.Button, onClick = open)
        .testTag("heroSlide")) {
        RemoteImage(backdrop?.url, Modifier.fillMaxSize().graphicsLayer { scaleX = zoom.value; scaleY = zoom.value }, blurHash = backdrop?.blurHash)
        // Unten das untere Drittel fuer Text und Knoepfe; die leichte Abdunklung oben fuer Uhr und Kopfzeile liegt an der Kopfzeile (`HomePage`)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Color.Transparent, 0.56f to Color.Transparent, 0.73f to theme.bg.copy(alpha = 0.34f), 0.89f to theme.bg.copy(alpha = 0.86f), 1f to theme.bg,
        )))
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().graphicsLayer { alpha = block.value }.onSizeChanged { onContentHeight(it.height) }
                .padding(start = layout.pad, end = layout.pad, bottom = HERO_BOTTOM_INSET),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val shadow = Shadow(Color.Black.copy(alpha = 0.5f), blurRadius = 16f)
            // Logos groesser seit Apple Build 111 (iPhone 112 x 340, iPad 150 x 480); unten mittig in ihrem Rahmen, direkt ueber den Angaben
            LogoTitle(logo?.url, item.name.orEmpty(), width = if (layout.isTablet) 480.dp else 340.dp, height = if (layout.isTablet) 150.dp else 112.dp,
                alignment = Alignment.BottomCenter) {
                Text(item.name.orEmpty(), style = TextStyle(fontSize = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.04).em, shadow = shadow, lineHeight = 40.sp,
                    textAlign = TextAlign.Center).balanced(), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            }
            // Grosse Schrift: die Angaben brechen nach einem Punkt um, statt mitten in der Laufzeit zu enden (wie die Angabenzeile der Detailseite)
            Text(wrappingLine(heroMeta(item).split(" · ")),
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, shadow = shadow, textAlign = TextAlign.Center),
                color = Color.White.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item.isMovie || item.isSeries) {
                    // Tablet: der Hauptknopf ist breiter (Apple: mindestens 200 pt auf dem iPad)
                    PrimaryButton(if (target?.resumeSeconds != null) stringResource(R.string.resume) else stringResource(R.string.play), { play(dev.jellycloud.player.app.PlayRequest(target ?: item)) },
                        Modifier.then(if (layout.isTablet) Modifier.widthIn(min = 200.dp) else Modifier), fullWidth = false, enabled = !gone, icon = JcIcons.Play)
                }
                if (item.isMovie || item.isSeries) HeroFavoriteButton(item, enabled = !gone)
            }
        }
    }
}

private suspend fun <R> endless(animation: suspend () -> R): R =
    currentCoroutineContext()[InfiniteAnimationPolicy]?.onInfiniteOperation(animation) ?: animation()

private const val ZOOM = 1.08f

/** Abstand der Knoepfe zum unteren Rand des Banners (Apple Build 112: 16 statt 62 pt, ohne die Punkte darunter rueckt die erste Reihe naeher). */
private val HERO_BOTTOM_INSET = 16.dp

/**
 * Favorit im Banner (Apple `HeroFavoriteButton`, Build 112): runder Knopf neben "Abspielen" wie der Favorit der Detailseite. Der Stand kommt aus dem
 * Titel der Folie (keine eigene Abfrage); der Knopf zeigt den neuen Stand sofort und nimmt ihn mit einem Hinweis zurueck, wenn der Server ihn nicht
 * annimmt. Danach zeigen alle Seiten den neuen Stand (`itemStateChanged`: Reihe "Favoriten", Banner). Ein zweiter Tipp waehrend der Antwort zaehlt nicht.
 */
@Composable
private fun HeroFavoriteButton(item: BaseItem, enabled: Boolean = true) {
    val model = LocalAppModel.current
    val client by model.client.collectAsState()
    val context = LocalContext.current.applicationContext
    // Im Bereich der Seite, nicht des Banners: die Aenderung laeuft zu Ende, auch wenn man gleich den Titel oeffnet, weiterblaettert oder den Reiter
    // wechselt. Bis 1.2.127 brach sie damit ohne Hinweis ab
    val scope = rememberPageScope()
    val server = item.userData?.isFavorite == true
    var favorite by remember(item.id) { androidx.compose.runtime.mutableStateOf(server) }
    var saving by remember(item.id) { androidx.compose.runtime.mutableStateOf(false) }
    // Neuer Stand vom Server (die Startseite hat den Titel neu gelesen); waehrend einer Aenderung gilt der gezeigte
    LaunchedEffect(server) { if (!saving) favorite = server }
    TonalIconButton(if (favorite) JcIcons.HeartFill else JcIcons.Heart, if (favorite) stringResource(R.string.favorite_remove) else stringResource(R.string.favorite_add), {
        val c = client
        if (!saving && c != null) {
            val next = !favorite
            favorite = next
            saving = true
            scope.launch {
                try {
                    c.setFavorite(item.id, next)
                    model.itemStateChanged(item.id)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    favorite = !next
                    dev.jellycloud.player.ui.detail.noteStateNotSaved(context, model, c, isFavorite = true, e)
                } finally {
                    saving = false
                }
            }
        }
    }, Modifier.testTag("heroFavorite"), enabled = enabled, selected = favorite)
}

/** Jahr · Freigabe · Laufzeit · Staffeln · Bewertung (Banner, Kopfbereich auf dem Fernseher). */
internal fun heroMeta(item: BaseItem): String = buildList {
    item.productionYear?.let { add(it.toString()) }
    item.officialRating?.let { add(it) }
    Format.runtime(item.runtimeSeconds)?.let { add(it) }
    if (item.isSeries) item.childCount?.let { n -> Format.seasonCount(n).takeIf { it.isNotEmpty() }?.let { add(it) } }
    item.communityRating?.let { r -> Format.rating(r).takeIf { it.isNotEmpty() }?.let { add(it) } }
}.joinToString(" · ")

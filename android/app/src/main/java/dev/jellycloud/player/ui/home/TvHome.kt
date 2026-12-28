package dev.jellycloud.player.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import dev.jellycloud.player.R
import dev.jellycloud.player.app.LocalAppModel
import dev.jellycloud.player.app.PlayRequest
import dev.jellycloud.player.core.BaseItem
import dev.jellycloud.player.core.CardFocusRules
import dev.jellycloud.player.core.Format
import dev.jellycloud.player.core.SeasonChoice
import dev.jellycloud.player.core.TvScrollRule
import dev.jellycloud.player.design.CardFocusList
import dev.jellycloud.player.design.JcIcons
import dev.jellycloud.player.design.JcType
import dev.jellycloud.player.design.LocalArtwork
import dev.jellycloud.player.design.LocalLayout
import dev.jellycloud.player.design.LocalMotionReduced
import dev.jellycloud.player.design.LocalTheme
import dev.jellycloud.player.design.LogoTitle
import dev.jellycloud.player.design.Motion
import dev.jellycloud.player.design.PrimaryButton
import dev.jellycloud.player.design.RatingText
import dev.jellycloud.player.design.RemoteImage
import dev.jellycloud.player.design.TonalIconButton
import dev.jellycloud.player.design.TvRatingBadge
import dev.jellycloud.player.design.focusMemorySlot
import dev.jellycloud.player.ui.shell.LocalChromeInsets
import dev.jellycloud.player.ui.shell.LocalEntry
import dev.jellycloud.player.ui.shell.LocalNavigator
import dev.jellycloud.player.ui.shell.LocalTvBar
import dev.jellycloud.player.ui.shell.Page
import dev.jellycloud.player.ui.shell.TvTopOnBar
import dev.jellycloud.player.ui.shell.rememberPageScope
import dev.jellycloud.player.ui.shell.retained
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Startseite auf dem Fernseher (Plan-Apple-B118 TV2, Vorbild Apple TV `HomeView+TV` und `TVHome` nach der TV-App von Apple): das Bild des gezeigten
// Titels fuellt den ganzen Bildschirm und steht fest hinter allem; unten links Logo oder Titel, Angaben, Beschreibung, die Reihe ("Neu in Filme") und
// die Knoepfe Abspielen, Gesehen, Details und "Naechster Titel", mittig darunter die Punkte; am unteren Rand schaut die erste Reihe hervor. Geht der
// Fokus in die Reihen, rollt die Seite hinauf und das Bild weicht der Seitenfarbe mit dem Ambient Glow; "nach oben" aus der ersten Reihe und Zurueck
// fuehren in den Bildkopf, aus ihm "nach oben" und Zurueck in die Leiste. Bis 1.2.74 ein Kopfbereich zum Titel mit dem Fokus (Bild oben rechts) ueber
// einrastenden Reihen wie Google TV (Plan 8 T2).

/** So viel vom Bildschirm bleibt unter dem Bildkopf frei: dort schaut die erste Reihe hervor, Ueberschrift und Anfang der Karten (Apple 196 von 1080 pt). */
private val PEEK = 98.dp

/** Mit dem Fokus in den Reihen steht ihr Anfang so weit unter dem oberen Rand: am Fokusrand, einem Sechstel der Hoehe (Apple 180 von 1080 pt). */
private val ROWS_INSET = 90.dp

/** So lange steht eine Folie, solange niemand im Bildkopf ist (Apple: 8 s). */
private const val SLIDE_MS = 8_000L

/** Zustand der Startseite, solange sie im Stapel liegt (`retained`): nach der Rueckkehr von einer Detailseite steht sie wie vorher. */
@Stable
internal class TvHomeState {
    val scroll = ScrollState(0)
    /** Der Fokus liegt in den Reihen (Apple `inRows`): gilt, bis er in den Bildkopf oder die Leiste geht, auch ueber eine geoeffnete Seite hinweg. */
    var inRows by mutableStateOf(false)
    var slide by mutableIntStateOf(0)
    /** Das Fokusgedaechtnis der Karten jeder Reihe (Kennung der Reihe). */
    val cards = HashMap<String, CardFocusList>()
    /** Platz der Reihe mit dem Fokus (`CardFocusRules.place`); keine Ansicht haengt daran. */
    var place: Int? = null
}

/** Die Knoepfe des Bildkopfs, zwischen denen der Fokus wandert (Apple `TVHeroField`). */
private enum class HeroField { PLAY, PLAYED, INFO, NEXT }

/** "Abspielen" gibt es fuer Filme und Serien (Apple `TVHomeHero.isPlayable`; eine einzelne Folge steht nie im Bildkopf, `HomeRows.bannerItems`). */
private fun playable(item: BaseItem): Boolean = item.isMovie || item.isSeries

/** Wohin der Fokus geht, wenn er von aussen in den Bildkopf kommt: "Abspielen", ohne ihn "Gesehen" (Apple `TVHomeHero.entry`). */
private class HeroFocus {
    val play = FocusRequester()
    val played = FocusRequester()

    fun enter(slide: HomeStore.Slide?): Boolean =
        runCatching { (if (slide == null || playable(slide.item)) play else played).requestFocus() }.getOrDefault(false)
}

/**
 * Angaben im Bildkopf (Apple TV `kindLine`, Jahr und Bewertung seit Build 110): "Film · 2024 · Animation · Abenteuer"; dahinter stehen die Bewertung
 * ("· ★ 8.1") und die Altersfreigabe als Marke (`ratingBadge`).
 */
internal fun kindLine(item: BaseItem): String = buildList {
    add(Format.kindName(item.type))
    item.productionYear?.let { add(it.toString()) }
    addAll(item.genres.orEmpty().filter { it.isNotBlank() }.take(2))
}.joinToString(" · ")

/** Die Altersfreigabe als Marke neben den Angaben; keine, wenn der Server keine nennt. */
internal fun ratingBadge(item: BaseItem): String? = item.officialRating?.takeIf { it.isNotBlank() }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvHome(store: HomeStore) {
    val state = retained("tvHome") { TvHomeState() }
    val nav = LocalNavigator.current
    val entry = LocalEntry.current
    val bar = LocalTvBar.current
    val slides = store.slides
    val hasHero = slides.isNotEmpty()
    val index = if (hasHero) state.slide.mod(slides.size) else 0
    val slide = slides.getOrNull(index)
    val focus = remember { HeroFocus() }
    val scope = rememberCoroutineScope()
    var heroFocused by remember { mutableStateOf(false) }

    // Der Bildkopf blaettert von selbst weiter, solange niemand darin ist und die Seite vorn steht: liegt der Fokus auf seinen Knoepfen, bleibt der
    // Titel (sonst wechselte unter "Abspielen" der Film); in den Reihen ist er hinaufgerollt. Jede Aenderung laesst die Wartezeit neu beginnen
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    val front = entry == null || nav.top.key == entry.key
    val idle = slides.size > 1 && !heroFocused && !state.inRows && resumed && front
    LaunchedEffect(idle, index, slides.size) {
        if (!idle) return@LaunchedEffect
        delay(SLIDE_MS)
        state.slide = (index + 1) % slides.size
    }
    // Fokus in der Leiste: die Seite steht wieder am Anfang, mit dem Bild (ohne Bildkopf rollt sie nur an den Anfang)
    if (bar != null) LaunchedEffect(bar.focused) { if (bar.focused) { state.inRows = false; store.focusedRow = null } }
    LaunchedEffect(hasHero) { if (!hasHero) state.inRows = false }
    TvTopOnBar { animate -> if (animate) state.scroll.animateScrollTo(0) else state.scroll.scrollTo(0) }
    // Zurueck aus den Reihen: in den Bildkopf, die Seite rollt hinunter (Apple `onExitCommand`); aus ihm in die Leiste (`MainShell`)
    BackHandler(enabled = hasHero && state.inRows && front) { focus.enter(slide) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val heroHeight = if (hasHero) maxHeight - PEEK else 0.dp
        val heroPx = with(density) { heroHeight.toPx() }
        val insetPx = with(density) { ROWS_INSET.toPx() }
        // Rollen zum Fokus (`TvScrollRule.home`): im Bildkopf an den Anfang, in die Reihen mindestens bis an den Fokusrand, in ihnen wie jede Seite.
        // Die Bewegung ist die des Fokus selbst; keine zweite, die mit ihr um die Seite stritte
        val spec = remember(state, heroPx, insetPx) {
            object : BringIntoViewSpec {
                override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                    TvScrollRule.home(offset, size, containerSize, state.scroll.value.toFloat(), heroPx, insetPx)
            }
        }
        HeroBackdrop(slide, dimmed = state.inRows)
        CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
            // Kein LazyColumn (Apple: kein LazyVStack): der Bildkopf muss stehen, wenn Zurueck aus einer tiefen Reihe in ihn fuehrt, und "nach unten"
            // findet jede Reihe. Es sind wenige Reihen; ihre Karten entstehen weiterhin erst beim Blaettern (`LazyRow`)
            Column(Modifier.fillMaxSize().verticalScroll(state.scroll)) {
                if (slide != null) {
                    Hero(slides, index, slide, heroHeight, scrolledAway = state.inRows, focus = focus, store = store,
                        onFocus = { has ->
                            heroFocused = has
                            if (has) { state.inRows = false; store.focusedRow = null }
                        },
                        next = { state.slide = (index + 1) % slides.size })
                } else {
                    Spacer(Modifier.height(LocalChromeInsets.current.top))
                }
                // Kommt oder geht eine Reihe ueber der mit dem Fokus (die von Seerr kommen einzeln nach), rollt die Seite im selben Bild mit: die Karte mit dem
                // Fokus bleibt, wo sie ist (auf dem Handy haelt `HomeStore.heldRow` die Reihe). Sonst rutschte sie aus dem Bild
                val tops = remember { HashMap<String, Float>() }
                fun ids() = store.rows.map { it.id }
                /** Die Reihe, die an den Platz der verschwundenen `lost` gerueckt ist. */
                fun next(lost: String): CardFocusList? = CardFocusRules.target(lost, ids(), state.place)?.let { state.cards[it] }
                SideEffect {
                    state.place = CardFocusRules.place(store.focusedRow, ids(), state.place)
                    // Ging sie, waehrend die Seite ihres letzten Titels offen war (dort gesehen oder kein Favorit mehr), gilt bei der Rueckkehr dasselbe. Bis
                    // 1.2.127 lag der Fokus danach im Bildkopf, und die Seite rollte an den Anfang
                    entry?.focus?.nextRow = { next(lost = "")?.enter() == true }
                }
                Column(Modifier.fillMaxWidth().padding(bottom = 40.dp).onFocusChanged {
                    if (it.hasFocus) return@onFocusChanged
                    val lost = store.focusedRow
                    store.focusedRow = null
                    // Mit ihrer letzten Karte ging die Reihe selbst und mit ihr das Gedaechtnis, das den Fokus sonst weitergibt (`cardFocusList`). Bis 1.2.127
                    // setzte ihn dann Android auf irgendetwas oben auf dem Bildschirm, meist den Reiter der Leiste, und die Seite rollte an den Anfang. Gleich
                    // danach geht er in die Reihe, die an ihren Platz gerueckt ist, ohne eine in den Bildkopf. Welche das ist, steht fest, bevor Android ihn
                    // setzt: landet er dabei in einer anderen Reihe, gaelte sonst deren Platz
                    if (front && lost != null && CardFocusRules.vanished(lost, ids())) {
                        val next = next(lost)
                        scope.launch { if (next?.enter() != true) focus.enter(slide) }
                    }
                }) {
                    store.rows.forEachIndexed { i, row ->
                        key(row.id) {
                            // Die Reihe mit dem Fokus behaelt beim Neuladen ihre Karten (`HomeStore.revised`), der Fokus bleibt auf seiner Karte.
                            // "Nach oben" aus der ersten Reihe in den Bildkopf (Apple: die Leiste nimmt den Fokus dann nicht an, sie laege naeher); hat
                            // sie eine Kapsel als Titel, erst von ihr aus
                            HomeRowView(row, Modifier.onFocusChanged {
                                if (it.hasFocus) { store.focusedRow = row.id; state.place = i; if (hasHero) state.inRows = true }
                            }.onPlaced {
                                val top = it.positionInParent().y
                                val before = tops.put(row.id, top)
                                if (before != null && before != top && store.focusedRow == row.id) state.scroll.dispatchRawDelta(top - before)
                            }, onUpOut = if (i == 0 && hasHero) { { focus.enter(slide) } } else null, cards = state.cards.getOrPut(row.id) { CardFocusList() })
                        }
                    }
                }
            }
        }
    }
}

/** Der Bildkopf: Text unten links, darunter die Knoepfe, mittig am unteren Rand die Punkte. Hinaufgerollt (`scrolledAway`) blendet er aus. */
@Composable
private fun Hero(
    slides: List<HomeStore.Slide>, index: Int, slide: HomeStore.Slide, height: Dp, scrolledAway: Boolean, focus: HeroFocus, store: HomeStore,
    onFocus: (Boolean) -> Unit, next: () -> Unit,
) {
    val layout = LocalLayout.current
    val reduced = LocalMotionReduced.current
    // Ganz aus: ueber den Reihen stuende sonst die Unterkante der Knoepfe am oberen Rand. Den Fokus nehmen sie weiter an (Zurueck, "nach oben")
    val shown by animateFloatAsState(if (scrolledAway) 0f else 1f, if (reduced) snap() else Motion.fade(), label = "heroShown")
    Box(Modifier.fillMaxWidth().height(height).testTag("tvHero")) {
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = layout.pad, end = layout.pad, bottom = 56.dp).graphicsLayer { alpha = shown },
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Der Text tauscht sich beim Weiterschalten weich aus; die Knoepfe bleiben dieselben, der Fokus bleibt, wo er war
            AnimatedContent(slide, Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomStart, contentKey = { it.id }, label = "heroText",
                transitionSpec = { if (reduced) fadeIn(snap()) togetherWith fadeOut(snap()) else fadeIn(tween(400)) togetherWith fadeOut(tween(250)) }) { s ->
                HeroText(s)
            }
            HeroButtons(slide, many = slides.size > 1, store = store, focus = focus, onFocus = onFocus, next = next)
        }
        if (slides.size > 1) HeroDots(slides.size, index, Modifier.align(Alignment.BottomCenter).padding(bottom = 15.dp).graphicsLayer { alpha = shown })
    }
}

/** Logo oder Titel, Angaben mit der Freigabe, zwei Zeilen Beschreibung, die Reihe ("Neu in Filme"). */
@Composable
private fun HeroText(slide: HomeStore.Slide) {
    val artwork = LocalArtwork.current
    val item = slide.item
    val logo = remember(item.id, item.face) { artwork?.logo(item, 700) }
    val title = item.name.orEmpty()
    val shadow = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 2f), blurRadius = 10f)
    val text = TextStyle(fontSize = JcType.tvPoints(27f), lineHeight = JcType.tvPoints(34f), shadow = shadow)
    // wrapContentWidth: AnimatedContent gibt die volle Breite als Mindestbreite weiter, sonst griffe widthIn nicht (Apple: 800 von 1920 pt)
    Column(Modifier.wrapContentWidth(Alignment.Start).widthIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        LogoTitle(logo?.url, title, width = 280.dp, height = 75.dp, alignment = Alignment.BottomStart) {
            Text(title, style = TextStyle(fontSize = JcType.tvPoints(84f), lineHeight = JcType.tvPoints(88f), fontWeight = FontWeight.Bold,
                letterSpacing = (-0.018).em, shadow = shadow), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            val ink = Color.White.copy(alpha = 0.9f)
            // Die Bewertung steht fuer sich: ist die Zeile zu lang, kuerzen sich die Genres (bis 1.2.127 blieb von ihr nur "★ …")
            Row(Modifier.weight(1f, fill = false).semantics(mergeDescendants = true) { }) {
                val line = text.copy(fontWeight = FontWeight.SemiBold)
                Text(kindLine(item), style = line, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).alignByBaseline())
                Format.rating(item.communityRating).takeIf { it.isNotEmpty() }?.let {
                    RatingText(" · $it", style = line, color = ink, maxLines = 1, modifier = Modifier.alignByBaseline())
                }
            }
            ratingBadge(item)?.let { TvRatingBadge(it, ink) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            item.overview?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = text, color = Color.White.copy(alpha = 0.88f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(slide.label, style = text.copy(fontWeight = FontWeight.Bold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Die Knoepfe: Abspielen bzw. Fortsetzen (bei einer Serie mit der Folge), Gesehen, Details und "Naechster Titel" (Apple `TVHomeHero.buttons`). Eine
 * Fokusgruppe ueber die ganze Breite: wer von aussen kommt (Leiste, Reihen), landet auf "Abspielen"; nach links und rechts verlaesst der Fokus sie nicht
 * (er sprang sonst schraeg in die Reihe darunter).
 */
@Composable
private fun HeroButtons(slide: HomeStore.Slide, many: Boolean, store: HomeStore, focus: HeroFocus, onFocus: (Boolean) -> Unit, next: () -> Unit) {
    val model = LocalAppModel.current
    val client by model.client.collectAsState()
    val nav = LocalNavigator.current
    val context = LocalContext.current.applicationContext
    val scope = rememberPageScope()
    val item = slide.item
    // Bei einer Serie die Folge, die "Abspielen" startet: aus den Reihen der Startseite, sonst einmal je Serie beim Server gefragt (Apple TV nennt die
    // Folge im Knopf, "S1 E1 Abspielen"), solange die Folien dieselben bleiben. Bis zur neuen Antwort bleibt die vorige Folge stehen
    val fetched = remember { mutableStateMapOf<String, BaseItem>() }
    val asked = remember(store.slides) { HashSet<String>() }
    // "Gesehen", eben hier umgeschaltet: gilt, bis die Startseite den Stand des Servers neu geladen hat (andere Folien)
    var playedLocal by remember(store.slides) { mutableStateOf(emptyMap<String, Boolean>()) }
    /** Der Titel, dessen "Gesehen" gerade gespeichert wird: beim Server steht noch die alte Stelle, wer jetzt startet, beginnt vorn. */
    var saving by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(item.id, client, store.slides) {
        val c = client ?: return@LaunchedEffect
        if (!item.isSeries || store.seriesTargets[item.id] != null || item.id in asked) return@LaunchedEffect
        val episode = SeasonChoice.previewEpisode(c, item.id) ?: return@LaunchedEffect
        if (item.id !in playedLocal) { fetched[item.id] = episode; asked += item.id }
    }
    val local = playedLocal[item.id]
    val played = local ?: (item.userData?.played == true)
    val shown = if (local != null) item.markedPlayed(local) else item
    val target = when {
        !item.isSeries -> null
        local != null -> fetched[item.id] ?: store.seriesTargets[item.id]?.markedPlayed(local)
        else -> store.seriesTargets[item.id] ?: fetched[item.id]
    }
    val toggle = {
        val c = client
        if (c != null && saving == null) {
            val want = !played
            val before = fetched.remove(item.id)
            saving = item.id
            playedLocal = playedLocal + (item.id to want)
            scope.launch {
                // Mit "Gesehen" beginnt eine Serie wieder bei ihrer ersten Folge: der Knopf nennt sie, waehrend der Server noch speichert
                if (item.isSeries) launch {
                    SeasonChoice.previewEpisode(c, item.id, fromStart = true)?.let { if (playedLocal[item.id] == want) fetched[item.id] = it.markedPlayed(want) }
                }
                try {
                    c.setPlayed(item, want)
                    model.itemStateChanged(item)
                    // Blendet der Server Gesehenes aus "Neu in ..." aus, verlaesst der Titel den Bildkopf und der naechste rueckt unter den Fokus: ein
                    // schnelles zweites Druecken darf nicht auch ihn markieren
                    delay(1_000)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    playedLocal = playedLocal - item.id
                    if (before != null) fetched[item.id] = before else fetched.remove(item.id)
                    dev.jellycloud.player.ui.detail.noteStateNotSaved(context, model, c, item, isFavorite = false, e)
                } finally {
                    saving = null
                }
            }
        }
    }
    val fields = listOfNotNull(HeroField.PLAY.takeIf { playable(item) }, HeroField.PLAYED, HeroField.INFO, HeroField.NEXT.takeIf { many })
    var current by remember { mutableStateOf<HeroField?>(null) }
    fun Modifier.field(f: HeroField) = onFocusChanged { if (it.isFocused) current = f }
    Row(
        Modifier.fillMaxWidth()
            .onFocusChanged { onFocus(it.hasFocus) }
            .onPreviewKeyEvent { e ->
                e.type == KeyEventType.KeyDown &&
                    ((e.key == Key.DirectionRight && current == fields.last()) || (e.key == Key.DirectionLeft && current == fields.first()))
            }
            .focusProperties {
                onEnter = {
                    when (requestedFocusDirection) {
                        FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right -> focus.enter(slide)
                        else -> Unit
                    }
                }
            }
            .focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (playable(item)) {
            PrimaryButton(Format.heroPlayLabel(shown, target), { model.play(PlayRequest(target ?: shown, fromStart = saving == item.id)) },
                Modifier.focusRequester(focus.play).focusMemorySlot("hero-play").field(HeroField.PLAY), fullWidth = false, icon = JcIcons.Play)
        }
        TonalIconButton(if (played) JcIcons.CheckCircleFill else JcIcons.CheckCircle,
            if (played) stringResource(R.string.mark_unwatched) else stringResource(R.string.mark_watched), toggle,
            Modifier.focusRequester(focus.played).focusMemorySlot("hero-played").field(HeroField.PLAYED), tint = Color.White)
        TonalIconButton(JcIcons.Info, stringResource(R.string.details), { nav.push(Page.Detail(item.id, item.name)) },
            Modifier.focusMemorySlot("hero-info").field(HeroField.INFO), tint = Color.White)
        if (many) TonalIconButton(JcIcons.ChevronRight, stringResource(R.string.next_title), next,
            Modifier.focusMemorySlot("hero-next").field(HeroField.NEXT), tint = Color.White)
    }
}

/** Punkte der Folien (Apple `HeroDots`): die gezeigte als laengere Kapsel, auf einer Kapsel aus Glas. */
@Composable
private fun HeroDots(count: Int, index: Int, modifier: Modifier) {
    val label = stringResource(R.string.n_of_m, index + 1, count)
    Row(
        modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 1.dp)
            .clearAndSetSemantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { i ->
            val width by animateDpAsState(if (i == index) 19.dp else 6.dp, Motion.fade(), label = "heroDot")
            val alpha by animateFloatAsState(if (i == index) 0.95f else 0.45f, Motion.fade(), label = "heroDotAlpha")
            Box(Modifier.padding(vertical = 5.dp).size(width, 6.dp).clip(CircleShape).background(Color.White.copy(alpha = alpha)))
        }
    }
}

/**
 * Das Bild des gezeigten Titels ueber den ganzen Bildschirm, fest hinter der Seite (Apple `TVHomeBackdrop`): von links und unten in die Seitenfarbe
 * abgedunkelt (Titel, Angaben und Knoepfe sind weiss), oben leicht fuer die Leiste. Ganz unten, wo die erste Reihe hervorschaut, laeuft es aus: dort
 * steht der Ambient Glow der Seite darunter (Apple Build 95). Mit dem Fokus in den Reihen (`dimmed`) weicht es ganz der Seitenfarbe mit dem Schein.
 */
@Composable
private fun HeroBackdrop(slide: HomeStore.Slide?, dimmed: Boolean) {
    val theme = LocalTheme.current
    val artwork = LocalArtwork.current
    val reduced = LocalMotionReduced.current
    val shown by animateFloatAsState(if (dimmed || slide == null) 0f else 1f, if (reduced) snap() else tween(400, easing = Motion.Ease), label = "heroBackdrop")
    if (slide == null && shown == 0f) return
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = shown; compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0.77f to Color.Black, 0.835f to Color.Black.copy(alpha = 0.3f), 1f to Color.Black.copy(alpha = 0.1f)),
                    blendMode = BlendMode.DstIn)
            }
            .background(theme.bg),
    ) {
        // Das neue Bild blendet ueber dem alten ein, das alte geht erst danach: dazwischen schiene sonst die Seitenfarbe durch
        // Auch ein getauschtes Bild desselben Titels (Apple 118.1, neues Tag nach dem Nachladen) blendet so ein
        AnimatedContent(slide, Modifier.fillMaxSize(), contentKey = { s -> s?.item?.let { it.id to it.face } }, label = "heroImage",
            transitionSpec = {
                (if (reduced) fadeIn(snap()) togetherWith fadeOut(snap()) else fadeIn(tween(550, easing = Motion.Ease)) togetherWith fadeOut(snap(550)))
                    .apply { targetContentZIndex = 1f }
            }) { s ->
            val image = remember(s?.item?.id, s?.item?.face) { s?.let { artwork?.backdrop(it.item, 1920) } }
            if (image != null) RemoteImage(image.url, Modifier.fillMaxSize(), blurHash = image.blurHash, bare = true) else Box(Modifier.fillMaxSize())
        }
        val shade = theme.bg
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to shade.copy(alpha = 0.78f), 0.3f to shade.copy(alpha = 0.26f), 0.6f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.34f to Color.Transparent, 0.72f to shade.copy(alpha = 0.5f), 1f to shade.copy(alpha = 0.5f))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.4f), 0.14f to Color.Transparent)))
    }
}
